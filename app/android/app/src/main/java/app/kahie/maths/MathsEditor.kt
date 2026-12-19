package app.kahie.maths

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Picture
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.kahie.MathRenderer
import app.kahie.R
import app.kahie.Ui
import app.kahie.Ui.medium

/**
 * Maths mode's editor, self-contained so it can become an optional module: the rest of the app
 * only calls [MathsMode.edit]. The formula is built with keys, like on a calculator: each
 * structure lands at the cursor with grey boxes to fill, ⇥ jumps to the next box, ◀ ▶ move,
 * ⌫ deletes without breaking the formula, and A− A+ set its size on the page. The LaTeX source
 * stays visible (and typable with the keyboard key) for those who know it.
 */
object MathsMode {
    const val DEFAULT_SIZE = MathSizes.DEFAULT

    /**
     * Opens the editor. `onDone(latex, size)` is called with the formula (blank: delete it);
     * `onDelete` is offered for an existing formula.
     */
    fun edit(
        activity: Activity,
        renderer: MathRenderer,
        initial: String,
        size: Float,
        color: Int,
        isNew: Boolean,
        onDone: (latex: String, size: Float) -> Unit,
        onDelete: (() -> Unit)?,
    ) {
        val ui = MathsEditorView(activity, renderer, initial, size, color)
        val builder = AlertDialog.Builder(activity)
            .setTitle(if (isNew) R.string.add_math else R.string.edit_math)
            .setView(ui.root)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ -> onDone(ui.latex(), ui.size) }
        if (onDelete != null) builder.setNeutralButton(R.string.maths_delete_block) { _, _ -> onDelete() }
        val dialog = builder.create()
        // The keys are the main way in: no keyboard until the keyboard key asks for it.
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        // Some keyboards show themselves again when a field takes focus; with this flag the window
        // keeps the keyboard away until the keyboard key clears it (typing on a hardware keyboard still works).
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        ui.window = dialog.window
        dialog.setOnShowListener { ui.start() }
        dialog.show()
        // Wide enough for a row of keys, narrower than a landscape tablet.
        dialog.window?.setLayout(MathsEditorView.dialogWidth(activity), ViewGroup.LayoutParams.WRAP_CONTENT)
    }
}

/** The editor's content: preview, source, navigation row, categories and keys. */
internal class MathsEditorView(
    private val ctx: Context,
    private val renderer: MathRenderer,
    initial: String,
    var size: Float,
    private val color: Int,
) {
    companion object {
        fun dialogWidth(ctx: Context): Int {
            val m = ctx.resources.displayMetrics
            return minOf(m.widthPixels * 0.94f, 720 * m.density).toInt()
        }
    }

    private val dp = Ui.dp(ctx)
    private val main = Handler(Looper.getMainLooper())
    private var generation = 0
    private var keyboard = false
    /** The dialog's window, to let the keyboard in only while the keyboard key is on. */
    var window: Window? = null

    private val preview = PreviewView(ctx)
    private val previewScroll = HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = true
        isFillViewport = true
        addView(preview, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        background = Ui.rounded(ctx, 12f, Ui.color(ctx, R.color.kahie_paper), Ui.alpha(Ui.color(ctx, R.color.kahie_on_surface), 0x22))
        contentDescription = ctx.getString(R.string.math_preview)
    }
    private val status = TextView(ctx).apply {
        textSize = 12f
        setTextColor(Ui.color(ctx, R.color.kahie_error))
        visibility = View.GONE
    }
    val input = EditText(ctx).apply {
        setText(initial)
        setSelection(text.length)
        typeface = Typeface.MONOSPACE
        textSize = 15f
        isSingleLine = false
        maxLines = 3
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        showSoftInputOnFocus = false
        hint = "\\frac{a}{b} + \\sqrt{x}"
        contentDescription = ctx.getString(R.string.maths_source)
    }
    private val sizeLabel = TextView(ctx).apply { gravity = Gravity.CENTER; medium(14f); minWidth = (64 * dp).toInt() }
    private val keys = GridLayout(ctx)
    private val keysScroll = ScrollView(ctx).apply { addView(keys) }
    private val chips = LinearLayout(ctx)
    private var category = 0

    val root: View

    init {
        val pad = (16 * dp).toInt()
        val nav = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(navKey("◀", R.string.maths_left) { move(MathText.left(text(), cursor())) })
            addView(navKey("▶", R.string.maths_right) { move(MathText.right(text(), cursor())) })
            addView(navKey("⇤", R.string.maths_prev_slot) { MathText.prevSlot(text(), cursor())?.let(::move) })
            addView(navKey("⇥", R.string.maths_next_slot) { MathText.nextSlot(text(), cursor())?.let(::move) })
            addView(navKey("⌫", R.string.maths_backspace) {
                apply(MathText.backspace(text(), input.selectionStart, input.selectionEnd))
            })
        }
        val sizes = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(navKey("A−", R.string.maths_smaller) { changeSize(MathSizes.step(size, -1)) })
            addView(sizeLabel)
            addView(navKey("A+", R.string.maths_bigger) { changeSize(MathSizes.step(size, 1)) })
            addView(Ui.iconButton(ctx, R.drawable.ic_keyboard, ctx.getString(R.string.maths_keyboard)) { toggleKeyboard() })
        }
        // One row on a tablet; on a narrow screen the sizes go under the arrows so that none
        // of them is cut off.
        val touchDp = ctx.resources.getDimensionPixelSize(R.dimen.kahie_touch) / dp
        val oneRow = dialogWidth(ctx) / dp - 2 * 16f >= 9 * touchDp + 64f + 8f
        val navRows = LinearLayout(ctx).apply {
            if (oneRow) {
                addView(nav)
                addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                addView(sizes)
            } else {
                orientation = LinearLayout.VERTICAL
                addView(nav)
                addView(sizes)
            }
        }
        MathPalette.categories.forEachIndexed { i, c -> chips.addView(chip(c, i)) }
        val screenDp = ctx.resources.displayMetrics.let { minOf(it.widthPixels, it.heightPixels) / it.density }
        // Room for the keys without pushing the preview or the buttons off a landscape tablet.
        val keysHeight = (screenDp * 0.32f).coerceIn(150f, 300f)
        val cols = ((dialogWidth(ctx) / dp - 2 * 16f - 48f) / 62f).toInt().coerceIn(4, 10)
        keys.columnCount = cols
        root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(previewScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (PreviewView.HEIGHT_DP * dp).toInt()))
            addView(status)
            addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(navRows, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(chips) })
            addView(keysScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (keysHeight * dp).toInt()))
        }
        showKeys(0)
        showSize()
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = schedule()
        })
        // A tap in the source moves the red bar in the preview too.
        input.setOnClickListener { schedule() }
    }

    fun latex(): String = input.text.toString().trim()

    fun start() {
        input.requestFocus()
        // A keyboard left open by the text box before would squeeze the keys out of the dialog.
        input.post { if (!keyboard) hideKeyboard() }
        main.postDelayed({ if (!keyboard) hideKeyboard() }, 400)
        render()
    }

    private fun hideKeyboard() {
        input.windowInsetsController?.hide(WindowInsets.Type.ime())
        ctx.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(input.windowToken, 0)
    }

    private fun text() = input.text.toString()
    private fun cursor() = input.selectionEnd.coerceAtLeast(0)

    private fun move(at: Int) {
        input.setSelection(at.coerceIn(0, input.text.length))
        schedule()
    }

    private fun apply(e: MathText.Edit) {
        if (e.text != text()) input.setText(e.text)
        input.setSelection(e.start.coerceIn(0, input.text.length), e.end.coerceIn(0, input.text.length))
        schedule()
    }

    private fun insert(key: MathPalette.Key) {
        input.requestFocus()
        apply(MathText.insert(text(), input.selectionStart, input.selectionEnd, key.latex, key.wrap))
    }

    private fun changeSize(s: Float) {
        size = s
        showSize()
        render()
    }

    private fun showSize() {
        sizeLabel.text = ctx.getString(R.string.maths_size, size.toInt())
    }

    private fun toggleKeyboard() {
        keyboard = !keyboard
        input.showSoftInputOnFocus = keyboard
        if (keyboard) window?.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        else window?.addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        val imm = ctx.getSystemService(InputMethodManager::class.java)
        input.requestFocus()
        // With the keyboard up, it takes the keys' place.
        keysScroll.visibility = if (keyboard) View.GONE else View.VISIBLE
        if (keyboard) input.post { imm?.restartInput(input); imm?.showSoftInput(input, 0) }
        else imm?.hideSoftInputFromWindow(input.windowToken, 0)
    }

    private val renderSoon = Runnable { render() }
    private fun schedule() {
        main.removeCallbacks(renderSoon)
        main.postDelayed(renderSoon, 120)
    }

    /** Preview with boxes and cursor; if the cursor upsets MathJax, again without it. */
    private fun render() {
        val g = ++generation
        val t = text()
        val withCaret = MathText.preview(t, if (input.hasFocus()) cursor() else null)
        renderer.request(withCaret, size, color) { r ->
            if (g != generation) return@request
            if (!r.error && r.picture != null) return@request show(r, null)
            renderer.request(MathText.preview(t, null), size, color) { plain ->
                if (g != generation) return@request
                show(plain, if (plain.error || plain.picture == null) ctx.getString(R.string.maths_error_shown) else null)
            }
        }
    }

    private fun show(r: MathRenderer.Result, error: String?) {
        status.text = error ?: ""
        status.visibility = if (error == null) View.GONE else View.VISIBLE
        if (error == null) preview.set(r.picture, r.width, r.height) else preview.dim()
        // Keep the end of a long formula in view while it is being written at its end.
        if (cursor() >= input.text.length) previewScroll.post { previewScroll.fullScroll(View.FOCUS_RIGHT) }
    }

    private fun showKeys(i: Int) {
        category = i
        for (k in 0 until chips.childCount) {
            val c = chips.getChildAt(k) as TextView
            val on = k == i
            c.setTextColor(Ui.color(ctx, if (on) R.color.kahie_on_accent else R.color.kahie_accent))
            c.background = Ui.ripple(ctx, 16f, Ui.rounded(ctx, 16f, Ui.color(ctx, if (on) R.color.kahie_accent else R.color.kahie_accent_soft)))
            c.isSelected = on
        }
        keys.removeAllViews()
        val w = (58 * dp).toInt()
        val h = (48 * dp).toInt()
        for (key in MathPalette.categories[i].keys) {
            keys.addView(TextView(ctx).apply {
                text = key.label
                textSize = if (key.label.length > 5) 13f else 18f
                gravity = Gravity.CENTER
                isSingleLine = true
                setTextColor(Ui.color(ctx, R.color.kahie_on_surface))
                background = Ui.ripple(ctx, 10f, Ui.rounded(ctx, 10f, Ui.color(ctx, R.color.kahie_surface_raised), Ui.alpha(Ui.color(ctx, R.color.kahie_on_surface), 0x22)))
                contentDescription = key.label
                isClickable = true
                isFocusable = true
                setOnClickListener { insert(key) }
            }, GridLayout.LayoutParams().apply {
                width = if (key.label.length > 5) w * 2 + (4 * dp).toInt() else w
                height = h
                if (key.label.length > 5) columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 2)
                setMargins((2 * dp).toInt(), (2 * dp).toInt(), (2 * dp).toInt(), (2 * dp).toInt())
            })
        }
    }

    private fun chip(c: MathPalette.Category, i: Int) = TextView(ctx).apply {
        text = ctx.getString(categoryName(c.id))
        medium(14f)
        gravity = Gravity.CENTER
        val p = (14 * dp).toInt()
        setPadding(p, 0, p, 0)
        minHeight = ctx.resources.getDimensionPixelSize(R.dimen.kahie_touch)
        isClickable = true
        isFocusable = true
        setOnClickListener { showKeys(i); Ui.pop(this) }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (40 * dp).toInt()).apply {
            setMargins(0, (4 * dp).toInt(), (6 * dp).toInt(), (4 * dp).toInt())
        }
    }

    private fun navKey(label: String, desc: Int, onClick: () -> Unit) = TextView(ctx).apply {
        text = label
        medium(17f)
        gravity = Gravity.CENTER
        val t = ctx.resources.getDimensionPixelSize(R.dimen.kahie_touch)
        minWidth = t
        minHeight = t
        setTextColor(Ui.color(ctx, R.color.kahie_accent))
        background = Ui.ripple(ctx, 24f)
        contentDescription = ctx.getString(desc)
        tooltipText = ctx.getString(desc)
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun categoryName(id: String) = when (id) {
        "structures" -> R.string.maths_cat_structures
        "operators" -> R.string.maths_cat_operators
        "greek" -> R.string.maths_cat_greek
        "sets" -> R.string.maths_cat_sets
        "analysis" -> R.string.maths_cat_analysis
        "functions" -> R.string.maths_cat_functions
        "vectors" -> R.string.maths_cat_vectors
        "matrices" -> R.string.maths_cat_matrices
        "probability" -> R.string.maths_cat_probability
        else -> R.string.maths_cat_arrows
    }
}

/**
 * The formula at a readable size that never grows past its box: 1.3 dp per page unit, shrunk to
 * the box's height when taller, and as wide as it needs (the box scrolls sideways).
 */
internal class PreviewView(ctx: Context) : View(ctx) {
    companion object { const val HEIGHT_DP = 96f }
    private var picture: Picture? = null
    private var w = 0f
    private var h = 0f
    private var faded = false
    private val dp = ctx.resources.displayMetrics.density
    private val fade = Paint().apply { alpha = 90 }

    fun set(p: Picture?, width: Float, height: Float) {
        picture = p
        w = width
        h = height
        faded = false
        requestLayout()
        invalidate()
    }

    fun dim() {
        faded = true
        invalidate()
    }

    private fun scale(boxH: Int): Float {
        if (h <= 0f) return 1f
        val natural = 1.3f * dp
        val room = (boxH - 16 * dp).coerceAtLeast(8 * dp)
        return minOf(natural, room / h)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val boxH = MeasureSpec.getSize(heightMeasureSpec).takeIf { it > 0 } ?: (HEIGHT_DP * dp).toInt()
        val content = (w * scale(boxH) + 32 * dp).toInt()
        val minW = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(maxOf(content, if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) 0 else minW), boxH)
    }

    override fun onDraw(canvas: Canvas) {
        val p = picture ?: return
        if (p.width <= 0 || p.height <= 0) return
        val s = scale(height)
        val dw = w * s
        val dh = h * s
        val left = maxOf(16 * dp, (width - dw) / 2f)
        val top = (height - dh) / 2f
        if (faded) canvas.saveLayer(null, fade) else canvas.save()
        canvas.translate(left, top)
        canvas.scale(dw / p.width, dh / p.height)
        canvas.drawPicture(p)
        canvas.restore()
    }
}
