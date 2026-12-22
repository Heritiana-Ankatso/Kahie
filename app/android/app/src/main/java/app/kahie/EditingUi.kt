package app.kahie

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.CheckBox
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import uniffi.nb_ffi.AttachmentBlock
import uniffi.nb_ffi.PageDoc
import java.io.File
import java.util.concurrent.Executor

/** Attached files (P1-19): drawn as a labelled card on the page and in exports. */
object Attachments {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF1F4FA.toInt() }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF8EA2C8.toInt() }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1D1D1F.toInt() }
    private val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF6B6F78.toInt() }

    /** Short type label for a file ("PDF", "DOCX"…). */
    fun kind(a: AttachmentBlock): String =
        a.name.substringAfterLast('.', "").takeIf { it.isNotEmpty() && it.length <= 5 }?.uppercase()
            ?: a.mime.substringAfter('/').take(8).uppercase()

    /** `unit` is one screen pixel in page units (for hairlines). */
    fun draw(canvas: Canvas, a: AttachmentBlock, unit: Float) {
        val r = RectF(a.x, a.y, a.x + a.width, a.y + a.height)
        val corner = minOf(8f, a.height / 4)
        canvas.drawRoundRect(r, corner, corner, fill)
        border.strokeWidth = unit
        canvas.drawRoundRect(r, corner, corner, border)
        // A sheet with a folded corner, then the name and type.
        val h = a.height * 0.6f
        val w = h * 0.75f
        val x = a.x + a.height * 0.2f
        val y = a.y + a.height * 0.2f
        val sheet = android.graphics.Path().apply {
            moveTo(x, y); lineTo(x + w * 0.7f, y); lineTo(x + w, y + w * 0.3f); lineTo(x + w, y + h); lineTo(x, y + h); close()
        }
        canvas.drawPath(sheet, border)
        label.textSize = a.height * 0.3f
        sub.textSize = a.height * 0.22f
        val tx = x + w + a.height * 0.2f
        val avail = a.x + a.width - tx - 4f
        val n = label.breakText(a.name, true, avail.coerceAtLeast(1f), null)
        val name = if (n < a.name.length) a.name.take((n - 1).coerceAtLeast(1)) + "…" else a.name
        canvas.drawText(name, tx, a.y + a.height * 0.45f, label)
        canvas.drawText(kind(a), tx, a.y + a.height * 0.8f, sub)
    }
}

/**
 * Phase 1 editing UI (P1-06…P1-19) kept out of [MainActivity]: tool options (pen, pencil,
 * brush, highlighter; 12 colours and a custom one; 5 widths; eraser and stylus button
 * mapping), the Insert menu (camera, clipboard, attachments), system clipboard, groups and
 * image crop/rotate.
 */
class EditingUi(
    private val activity: Activity,
    private val ink: InkView,
    private val doc: () -> PageDoc?,
    private val io: Executor,
) {
    companion object {
        const val REQ_CAMERA = 61
        const val REQ_ATTACH = 62
        const val REQ_PICK_IMAGE = 63
        /** Label of clips Kahie puts on the system clipboard (so Paste prefers its own copy). */
        const val CLIP_LABEL = "Kahie"
        /**
         * Setting: convert new handwriting to typeset text after a pause (default off). The key
         * changed when the default went from on to off (alpha.11), so every install starts off
         * once; [OLD_PREF_AUTO_CONVERT] is removed.
         */
        const val PREF_AUTO_CONVERT = "autoConvertTextOn"
        const val AUTO_CONVERT_DEFAULT = false
        private const val OLD_PREF_AUTO_CONVERT = "autoConvertText"
        /** Pause after the last stroke before automatic conversion. */
        const val AUTO_PAUSE_MS = 2500L
        /** The pen as it was left ([restore], [rememberPen]). */
        private const val PREF_PEN_COLOR = "penColor"
        private const val PREF_HL_COLOR = "highlighterColor"
        private const val PREF_TOOL = "lastTool"
        private const val PREF_PEN_WIDTH = "penWidthExact"
        private const val PREF_HL_WIDTH = "highlighterWidthExact"
        private const val PREF_ERASER_SIZE = "eraserSizeExact"
        /** Every tool's own size and colour ([ToolSettings.encode]); replaces the shared prefs above. */
        private const val PREF_TOOL_SETTINGS = "toolSettings"
        /** What one finger does once a stylus is used ([FingerAction.pref]); unset means erase. */
        private const val PREF_FINGER_ACTION = "fingerAction"
        /** A stylus has touched or hovered over the page on this tablet. */
        private const val PREF_STYLUS_SEEN = "stylusSeen"
        /** A finger holding the page turns the pen into a lasso ([PalmRejection.holdEnabled]). */
        private const val PREF_HOLD_LASSO = "holdLasso"
        /** Tools worth reopening on: the drawing ones (not select, text, maths or plot, which act on a tap). */
        private val RESTORED_TOOLS = setOf(InkView.Tool.PEN, InkView.Tool.PENCIL, InkView.Tool.BRUSH, InkView.Tool.HIGHLIGHTER, InkView.Tool.ERASER)
        /** Largest attachment stored in a page (they sync with it). */
        const val MAX_ATTACHMENT = 25 * 1024 * 1024
        /** Largest TIFF file read for insertion (scans can be big; decoded and downsized by the core). */
        const val MAX_TIFF = 200 * 1024 * 1024

        val penPalette = intArrayOf(
            0xFF1D1D1F.toInt(), 0xFF6B6F78.toInt(), 0xFF2B59C3.toInt(), 0xFF4FA3E0.toInt(),
            0xFFD1495B.toInt(), 0xFFE67E22.toInt(), 0xFFD4A017.toInt(), 0xFF2A9D8F.toInt(),
            0xFF5BAA3C.toInt(), 0xFF8E44AD.toInt(), 0xFFE06AA3.toInt(), 0xFF8B5A2B.toInt(),
        )
        val highlighterPalette = intArrayOf(
            0xFFFFE066.toInt(), 0xFF9BE564.toInt(), 0xFF7CC6FE.toInt(), 0xFFFF99C8.toInt(),
            0xFFFFB86B.toInt(), 0xFFC9A7FF.toInt(), 0xFF7FE0D0.toInt(), 0xFFFFD1A1.toInt(),
            0xFFD0D0D0.toInt(), 0xFFB5E48C.toInt(), 0xFFFFADAD.toInt(), 0xFFA0C4FF.toInt(),
        )
        /** Width presets, as factors of each tool's own base size ([ToolSettings.base]). */
        val widths = ToolSettings.PRESETS

        /** A grid of `colors`, plus "Custom…" (hex) and, with `allowDefault`, "Default" (null). */
        fun pickColor(activity: Activity, colors: IntArray, title: Int, allowDefault: Boolean = true, onPick: (Int?) -> Unit) {
            val dp = activity.resources.displayMetrics.density
            var dialog: AlertDialog? = null
            val grid = GridLayout(activity).apply { columnCount = 6; setPadding((12 * dp).toInt(), (8 * dp).toInt(), (12 * dp).toInt(), 0) }
            for ((i, c) in colors.withIndex()) {
                grid.addView(View(activity).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c); setStroke((1 * dp).toInt(), activity.getColor(R.color.kahie_divider)) }
                    contentDescription = activity.getString(R.string.color) + " " + (i + 1)
                    layoutParams = GridLayout.LayoutParams().apply {
                        width = (36 * dp).toInt(); height = (36 * dp).toInt(); setMargins((5 * dp).toInt(), (5 * dp).toInt(), (5 * dp).toInt(), (5 * dp).toInt())
                    }
                    setOnClickListener { onPick(c); dialog?.dismiss() }
                })
            }
            val b = AlertDialog.Builder(activity)
                .setTitle(title)
                .setView(grid)
                .setNeutralButton(R.string.custom_color) { _, _ -> customColor(activity, onPick) }
                .setNegativeButton(android.R.string.cancel, null)
            if (allowDefault) b.setPositiveButton(R.string.default_color) { _, _ -> onPick(null) }
            dialog = b.show()
        }

        private fun customColor(activity: Activity, onPick: (Int?) -> Unit) {
            val input = android.widget.EditText(activity).apply { hint = "#2B59C3"; setSingleLine() }
            AlertDialog.Builder(activity)
                .setTitle(R.string.custom_color)
                .setView(input)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    val hex = input.text.toString().trim().removePrefix("#")
                    val v = if (hex.length == 6) hex.toIntOrNull(16) else null
                    if (v == null) Toast.makeText(activity, R.string.custom_color_bad, Toast.LENGTH_SHORT).show()
                    else onPick(v or (0xFF shl 24))
                }
                .show()
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val prefs = activity.getSharedPreferences("kahie", Activity.MODE_PRIVATE)
    private val dp = activity.resources.displayMetrics.density

    private fun toast(msg: String) = Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
    private fun changed() { ink.refresh(); ink.onChanged() }

    /**
     * Apply the saved tool settings to the canvas: eraser modes, stylus button, and the pen as it
     * was left (tool, colours, widths), so a restart, a language or theme change, or a new toolbar
     * layout (all of which recreate the activity) does not reset it to a black medium pen.
     */
    fun restore() {
        if (prefs.contains(OLD_PREF_AUTO_CONVERT)) prefs.edit().remove(OLD_PREF_AUTO_CONVERT).apply()
        ink.partialEraser = prefs.getBoolean("partialEraser", false)
        ink.eraserEndPartial = prefs.getBoolean("eraserEndPartial", false)
        ink.sideButton = prefs.getInt("sideButton", 0)
        // Stylus draws, finger erases by default; the choice is in the tool options.
        ink.fingerAction = FingerAction.fromPref(prefs.getInt(PREF_FINGER_ACTION, FingerAction.ERASE.pref))
        ink.stylusSeen = prefs.getBoolean(PREF_STYLUS_SEEN, false)
        ink.onStylusSeen = { prefs.edit().putBoolean(PREF_STYLUS_SEEN, true).apply() }
        // Palm rejection looks for the writing hand on this side of the pen.
        ink.palm.leftHanded = prefs.getBoolean(Toolbar.PREF_LEFT_HANDED, false)
        // A finger held still on the page turns the pen into a lasso while it stays (on by default).
        ink.palm.holdEnabled = prefs.getBoolean(PREF_HOLD_LASSO, true)
        // Each tool's own size and colour. On the first run after the update, take them from the
        // old shared preset (or exact widths) and colours, so nothing changes until a tool is.
        ink.toolSettings = prefs.getString(PREF_TOOL_SETTINGS, null)?.let { ToolSettings.decode(it) } ?: run {
            val f = widths[prefs.getInt("widthPreset", ToolSettings.DEFAULT_PRESET).coerceIn(0, widths.size - 1)]
            val exact = prefs.contains(PREF_PEN_WIDTH)
            ToolSettings.migrate(
                pen = if (exact) prefs.getFloat(PREF_PEN_WIDTH, 3f).toDouble() else 3.0 * f,
                highlighter = if (exact) prefs.getFloat(PREF_HL_WIDTH, 20f).toDouble() else 20.0 * f,
                eraser = if (exact) prefs.getFloat(PREF_ERASER_SIZE, 9f).toDouble() else 9.0 * f,
                penColor = prefs.getInt(PREF_PEN_COLOR, ToolSettings.PEN_COLOR),
                highlighterColor = prefs.getInt(PREF_HL_COLOR, ToolSettings.HIGHLIGHTER_COLOR),
            ).also { saveToolSettings(it) }
        }
        // Saved at every change, so a crash or a killed app keeps them too.
        ink.toolSettings.onChanged = { saveToolSettings(ink.toolSettings) }
        prefs.getString(PREF_TOOL, null)?.let { name ->
            runCatching { InkView.Tool.valueOf(name) }.getOrNull()?.takeIf { it in RESTORED_TOOLS }?.let { ink.tool = it }
        }
    }

    private fun saveToolSettings(t: ToolSettings) {
        prefs.edit().putString(PREF_TOOL_SETTINGS, t.encode()).apply()
    }

    /** Save the pen as it is now (see [restore]); called when the activity pauses. */
    fun rememberPen() {
        val e = prefs.edit().putString(PREF_TOOL_SETTINGS, ink.toolSettings.encode())
        if (ink.tool in RESTORED_TOOLS) e.putString(PREF_TOOL, ink.tool.name)
        e.apply()
    }

    /**
     * The thickness ([widths] index) the current tool is at, or -1 after its size was set exactly
     * (slider, style editor). Each tool has its own: the pen's says nothing about the eraser's.
     */
    fun activeWidthPreset(): Int = ink.toolSettings.presetIndex(ink.keyOf(ink.tool))

    /** Thickness [i] for the current tool only (pen, pencil, brush, highlighter or eraser mode). */
    fun setWidth(i: Int) {
        ink.toolSettings.setPreset(ink.keyOf(ink.tool), i)
    }

    // ---------- tool options (P1-10, P1-11) ----------

    /** Tool, colour, width, eraser mode and stylus button mapping. `onDone` refreshes the toolbar. */
    fun showToolOptions(onDone: () -> Unit) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * dp).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        fun heading(res: Int) = TextView(activity).apply {
            text = activity.getString(res); textSize = 13f; setTextColor(activity.getColor(R.color.kahie_on_surface_muted)); setPadding(0, (10 * dp).toInt(), 0, (4 * dp).toInt())
            isAccessibilityHeading = true
        }.also { box.addView(it) }
        heading(R.string.tool)
        val tools = listOf(
            InkView.Tool.PEN to R.string.pen, InkView.Tool.PENCIL to R.string.pencil,
            InkView.Tool.BRUSH to R.string.brush, InkView.Tool.HIGHLIGHTER to R.string.highlighter,
        )
        val group = RadioGroup(activity).apply { orientation = RadioGroup.HORIZONTAL }
        for ((i, t) in tools.withIndex()) {
            group.addView(RadioButton(activity).apply {
                id = 1000 + i
                text = activity.getString(t.second)
                isChecked = ink.tool == t.first
            })
        }
        // Each tool has its own width: the dots below follow the tool picked here.
        var showWidth: () -> Unit = {}
        group.setOnCheckedChangeListener { _, id -> tools.getOrNull(id - 1000)?.let { ink.clearSelection(); ink.tool = it.first; showWidth(); onDone() } }
        box.addView(group)

        heading(R.string.color)
        val swatches = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        fun refreshSwatch(v: View) {
            val hl = ink.tool == InkView.Tool.HIGHLIGHTER
            (v.background as GradientDrawable).setColor(if (hl) ink.highlighterColor else ink.penColor)
        }
        val current = View(activity).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke((1 * dp).toInt(), activity.getColor(R.color.kahie_divider)) }
            layoutParams = LinearLayout.LayoutParams((36 * dp).toInt(), (36 * dp).toInt())
            contentDescription = activity.getString(R.string.color)
        }
        refreshSwatch(current)
        swatches.addView(current)
        swatches.addView(TextView(activity).apply {
            text = activity.getString(R.string.choose_color)
            setPadding((12 * dp).toInt(), 0, 0, 0)
            gravity = Gravity.CENTER_VERTICAL
            minHeight = (36 * dp).toInt()
            setTextColor(activity.getColor(R.color.kahie_accent))
            setOnClickListener {
                val hl = ink.tool == InkView.Tool.HIGHLIGHTER
                pickColor(activity, if (hl) highlighterPalette else penPalette, R.string.color, allowDefault = false) { c ->
                    if (c == null) return@pickColor
                    if (hl) ink.highlighterColor = c else ink.penColor = c
                    refreshSwatch(current)
                    onDone()
                }
            }
        })
        box.addView(swatches)

        heading(R.string.width)
        val widthRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val selected = activeWidthPreset()
        val dots = ArrayList<View>()
        for ((i, f) in widths.withIndex()) {
            val dot = (4 + f * 7) * dp
            // Theme colours: a hard-coded near-black dot vanished on the dark dialog.
            val v = object : View(activity) {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = activity.getColor(R.color.kahie_on_surface) }
                val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (activity.getColor(R.color.kahie_accent) and 0xFFFFFF) or 0x40000000 }
                override fun onDraw(c: Canvas) {
                    if (isSelected) c.drawCircle(width / 2f, height / 2f, width / 2f - 2 * dp, selPaint)
                    c.drawCircle(width / 2f, height / 2f, dot.toFloat() / 2, paint)
                }
            }
            v.isSelected = i == selected
            v.contentDescription = activity.getString(R.string.width) + " " + (i + 1)
            v.layoutParams = LinearLayout.LayoutParams((44 * dp).toInt(), (44 * dp).toInt())
            v.setOnClickListener { setWidth(i); dots.forEachIndexed { k, d -> d.isSelected = k == i; d.invalidate() }; onDone() }
            dots.add(v)
            widthRow.addView(v)
        }
        showWidth = {
            refreshSwatch(current)
            val now = activeWidthPreset()
            dots.forEachIndexed { k, d -> d.isSelected = k == now; d.invalidate() }
        }
        box.addView(widthRow)

        heading(R.string.eraser)
        box.addView(CheckBox(activity).apply {
            text = activity.getString(R.string.partial_eraser)
            isChecked = ink.partialEraser
            setOnCheckedChangeListener { _, on -> ink.partialEraser = on; prefs.edit().putBoolean("partialEraser", on).apply() }
        })
        box.addView(CheckBox(activity).apply {
            text = activity.getString(R.string.eraser_end_partial)
            isChecked = ink.eraserEndPartial
            setOnCheckedChangeListener { _, on -> ink.eraserEndPartial = on; prefs.edit().putBoolean("eraserEndPartial", on).apply() }
        })
        heading(R.string.side_button)
        val side = RadioGroup(activity).apply { orientation = RadioGroup.VERTICAL }
        for ((i, res) in listOf(R.string.side_button_erase, R.string.side_button_partial, R.string.side_button_none).withIndex()) {
            side.addView(RadioButton(activity).apply { id = 2000 + i; text = activity.getString(res); isChecked = ink.sideButton == i })
        }
        side.setOnCheckedChangeListener { _, id -> ink.sideButton = id - 2000; prefs.edit().putInt("sideButton", id - 2000).apply() }
        box.addView(side)

        heading(R.string.finger)
        val finger = RadioGroup(activity).apply { orientation = RadioGroup.VERTICAL }
        val fingerChoices = listOf(
            FingerAction.ERASE to R.string.finger_erase,
            FingerAction.DRAW to R.string.finger_draw,
            FingerAction.NAVIGATE to R.string.finger_navigate,
        )
        for ((a, res) in fingerChoices) {
            finger.addView(RadioButton(activity).apply { id = 3000 + a.pref; text = activity.getString(res); isChecked = ink.fingerAction == a })
        }
        finger.setOnCheckedChangeListener { _, id ->
            val a = FingerAction.fromPref(id - 3000)
            ink.fingerAction = a
            prefs.edit().putInt(PREF_FINGER_ACTION, a.pref).apply()
        }
        box.addView(finger)
        box.addView(CheckBox(activity).apply {
            text = activity.getString(R.string.finger_hold_lasso)
            isChecked = ink.palm.holdEnabled
            setOnCheckedChangeListener { _, on -> ink.palm.holdEnabled = on; prefs.edit().putBoolean(PREF_HOLD_LASSO, on).apply() }
        })

        AlertDialog.Builder(activity)
            .setTitle(R.string.tool_options)
            .setView(android.widget.ScrollView(activity).apply { addView(box) })
            .setPositiveButton(android.R.string.ok) { _, _ -> onDone() }
            .show()
    }

    // ---------- insert (P1-18, P1-19) ----------

    /** Insert → PDF: import a PDF's pages after the page shown, to write on them. */
    var importPdf: () -> Unit = {}

    fun showInsertMenu() {
        val items = listOf(
            MenuEntry(R.drawable.ic_m_gallery, activity.getString(R.string.insert_photo_gallery)),
            MenuEntry(R.drawable.ic_m_camera, activity.getString(R.string.insert_camera)),
            MenuEntry(R.drawable.ic_m_paste, activity.getString(R.string.insert_clipboard)),
            MenuEntry(R.drawable.ic_m_attach, activity.getString(R.string.insert_file)),
            MenuEntry(R.drawable.ic_m_import_pdf, activity.getString(R.string.insert_pdf)),
        )
        AlertDialog.Builder(activity)
            .setTitle(R.string.insert)
            .setAdapter(IconMenu.adapter(activity, items)) { _, which ->
                when (which) {
                    0 -> activity.startActivityForResult(
                        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQ_PICK_IMAGE,
                    )
                    1 -> takePhoto()
                    2 -> if (!pasteFromSystem(forceSystem = true)) toast(activity.getString(R.string.clipboard_empty))
                    3 -> activity.startActivityForResult(
                        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_ATTACH,
                    )
                    else -> importPdf()
                }
            }
            .show()
    }

    private fun takePhoto() {
        val f = File(ShareProvider.dir(activity), "capture-${System.currentTimeMillis()}.jpg")
        runCatching { f.createNewFile() }
        prefs.edit().putString("captureFile", f.path).apply()
        val uri = ShareProvider.uriFor(f)
        val intent = Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)
            .putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = ClipData.newRawUri("", uri)
        try {
            activity.startActivityForResult(intent, REQ_CAMERA)
        } catch (e: android.content.ActivityNotFoundException) {
            toast(activity.getString(R.string.no_camera))
        }
    }

    /** Handles this class's activity results; returns false for other request codes. */
    fun onResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        when (requestCode) {
            REQ_CAMERA -> {
                val f = prefs.getString("captureFile", null)?.let { File(it) }
                if (resultCode == Activity.RESULT_OK && f != null && f.length() > 0) {
                    insertPicture({ f.delete() }) { raster(android.graphics.ImageDecoder.createSource(f)) }
                } else {
                    f?.delete()
                }
            }
            REQ_PICK_IMAGE -> data?.data?.takeIf { resultCode == Activity.RESULT_OK }?.let { insertImage(it) }
            REQ_ATTACH -> data?.data?.takeIf { resultCode == Activity.RESULT_OK }?.let { attach(it) }
            else -> return false
        }
        return true
    }

    /** A picture ready for the page: the bytes to store and its intrinsic size (for the box aspect). */
    private class Prepared(val bytes: ByteArray, val width: Float, val height: Float)

    /** The picked or pasted file is not a picture Kahie can read. */
    private class UnsupportedImage : Exception()

    /** The file is larger than Kahie reads for a picture of its kind. */
    private class TooLarge(val megabytes: Int) : Exception()

    /** Insert the picture at `uri` (gallery, file picker, clipboard): raster formats, SVG/SVGZ, TIFF. */
    fun insertImage(uri: Uri) = insertPicture { prepare(uri) }

    /**
     * Prepare and place a picture at the centre of the view: a box `min(420, page width − 40)`
     * wide with the picture's aspect.
     */
    private fun insertPicture(after: () -> Unit = {}, prepare: () -> Prepared) {
        val d = doc() ?: return
        val centre = ink.visibleCentre()
        io.execute {
            val result = runCatching(prepare)
            main.post {
                after()
                result.onSuccess { pic ->
                    val boxW = minOf(420f, if (d.isInfinite()) 420f else d.pageDims()[0] - 40f)
                    val boxH = boxW * pic.height / pic.width
                    d.addImage((centre[0] - boxW / 2).toDouble(), (centre[1] - boxH / 2).toDouble(), boxW.toDouble(), boxH.toDouble(), pic.bytes)
                    changed()
                }.onFailure { e ->
                    val msg = when (e) {
                        is UnsupportedImage, is android.graphics.ImageDecoder.DecodeException, is uniffi.nb_ffi.CoreException ->
                            activity.getString(R.string.image_unsupported)
                        is TooLarge -> activity.getString(R.string.attachment_too_large, e.megabytes)
                        else -> activity.getString(R.string.transfer_failed, e.message ?: "")
                    }
                    toast(msg)
                }
            }
        }
    }

    /**
     * Read the picture at `uri`. SVG (and gzipped SVGZ) is kept as its SVG text, so it stays
     * vector; formats Android decodes (JPEG, PNG, WebP, GIF's first frame, HEIF/HEIC, AVIF,
     * BMP, ICO, DNG) are downsized to ≤ 1600 px and stored as PNG (with transparency) or
     * JPEG; TIFF is decoded by the core and stored as PNG.
     */
    private fun prepare(uri: Uri): Prepared {
        val resolver = activity.contentResolver
        val mime = resolver.getType(uri)?.lowercase()
        val head = resolver.openInputStream(uri)?.use { readUpTo(it, 4096) } ?: throw java.io.FileNotFoundException(uri.toString())
        if (mime == "image/svg+xml" || SvgImages.isSvg(head) || SvgImages.isGzip(head)) {
            val bytes = resolver.openInputStream(uri)!!.use { readUpTo(it, SvgImages.MAX_BYTES + 1) }
            svg(bytes)?.let { return it }
            if (mime == "image/svg+xml") throw UnsupportedImage()
        }
        val raster = runCatching { raster(android.graphics.ImageDecoder.createSource(resolver, uri)) }
        raster.getOrNull()?.let { return it }
        if (uniffi.nb_ffi.isTiff(head)) {
            val bytes = resolver.openInputStream(uri)!!.use { readUpTo(it, MAX_TIFF + 1) }
            if (bytes.size > MAX_TIFF) throw TooLarge(MAX_TIFF / (1024 * 1024))
            val t = uniffi.nb_ffi.decodeTiff(bytes)
            return Prepared(t.png, t.width.toFloat(), t.height.toFloat())
        }
        throw raster.exceptionOrNull()?.takeIf { it !is android.graphics.ImageDecoder.DecodeException } ?: UnsupportedImage()
    }

    /** An SVG picture from SVG or SVGZ bytes (checked to parse), or null if they are not SVG. */
    private fun svg(bytes: ByteArray): Prepared? {
        if (bytes.size > SvgImages.MAX_BYTES) throw TooLarge(SvgImages.MAX_BYTES / (1024 * 1024))
        val text = SvgImages.normalise(bytes) ?: return null
        val parsed = runCatching { SvgImages.parse(text) }.getOrNull() ?: throw UnsupportedImage()
        val (w, h) = SvgImages.size(parsed)
        if (!(w > 0f && h > 0f) || w.isInfinite() || h.isInfinite()) throw UnsupportedImage()
        return Prepared(text, w, h)
    }

    private fun raster(src: android.graphics.ImageDecoder.Source): Prepared {
        val (bytes, w, h) = encode(decode(src))
        return Prepared(bytes, w.toFloat(), h.toFloat())
    }

    private fun readUpTo(inp: java.io.InputStream, max: Int): ByteArray {
        val buf = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(64 * 1024)
        while (buf.size() < max) {
            val n = inp.read(chunk, 0, minOf(chunk.size, max - buf.size()))
            if (n < 0) break
            buf.write(chunk, 0, n)
        }
        return buf.toByteArray()
    }

    private fun decode(src: android.graphics.ImageDecoder.Source): Bitmap =
        android.graphics.ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
            val w = info.size.width
            val h = info.size.height
            val scale = minOf(1f, 1600f / maxOf(w, h))
            decoder.setTargetSize(maxOf(1, (w * scale).toInt()), maxOf(1, (h * scale).toInt()))
            decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
        }

    private fun encode(bmp: Bitmap): Triple<ByteArray, Int, Int> {
        val out = java.io.ByteArrayOutputStream()
        val png = bmp.hasAlpha()
        bmp.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 85, out)
        return Triple(out.toByteArray(), bmp.width, bmp.height)
    }

    private fun displayName(uri: Uri): String? = runCatching {
        activity.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    /** Store any file in the page (P1-19). */
    private fun attach(uri: Uri) {
        val d = doc() ?: return
        val centre = ink.visibleCentre()
        val name = displayName(uri) ?: uri.lastPathSegment ?: "file"
        val mime = activity.contentResolver.getType(uri) ?: "application/octet-stream"
        io.execute {
            val result = runCatching {
                activity.contentResolver.openInputStream(uri)!!.use { inp ->
                    val buf = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(64 * 1024)
                    while (true) {
                        val n = inp.read(chunk)
                        if (n < 0) break
                        buf.write(chunk, 0, n)
                        if (buf.size() > MAX_ATTACHMENT) throw IllegalStateException(activity.getString(R.string.attachment_too_large, MAX_ATTACHMENT / (1024 * 1024)))
                    }
                    buf.toByteArray()
                }
            }
            main.post {
                result.onSuccess { bytes ->
                    d.addAttachment((centre[0] - 110f).toDouble(), (centre[1] - 28f).toDouble(), 220.0, 56.0, bytes, name, mime)
                    changed()
                }.onFailure { toast(activity.getString(R.string.transfer_failed, it.message ?: "")) }
            }
        }
    }

    /** Open an attached file with another app (a read-only copy in the share folder). */
    fun openAttachment(id: String) {
        val d = doc() ?: return
        val a = d.attachmentBlocks().firstOrNull { it.id == id } ?: return
        io.execute {
            val result = runCatching {
                val bytes = d.imageBytes(a.hash) ?: throw java.io.FileNotFoundException(a.name)
                val safe = a.name.replace(Regex("[^A-Za-z0-9._ -]"), "_").take(80).ifBlank { "file" }
                val f = File(ShareProvider.dir(activity), "att-${a.hash.take(8)}-$safe")
                f.writeBytes(bytes)
                f
            }
            main.post {
                result.onSuccess { f ->
                    val view = Intent(Intent.ACTION_VIEW)
                        .setDataAndType(ShareProvider.uriFor(f), a.mime)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    try {
                        activity.startActivity(Intent.createChooser(view, a.name))
                    } catch (e: android.content.ActivityNotFoundException) {
                        toast(activity.getString(R.string.no_app_for_file))
                    }
                }.onFailure { toast(activity.getString(R.string.transfer_failed, it.message ?: "")) }
            }
        }
    }

    // ---------- system clipboard (P1-15) ----------

    private val clipboard: ClipboardManager get() = activity.getSystemService(ClipboardManager::class.java)!!

    /** Put the selection on the system clipboard as well: its text, or a lone image. */
    fun copyToSystem(ids: List<String>) {
        val d = doc() ?: return
        val text = d.selectionText(ids)
        val images = d.imageBlocks().filter { it.id in ids }
        val clip = when {
            text.isNotBlank() -> ClipData.newPlainText(CLIP_LABEL, text)
            images.size == 1 -> d.imageBytes(images[0].hash)?.let { bytes ->
                val ext = when {
                    SvgImages.isSvg(bytes) -> "svg"
                    bytes.size > 3 && bytes[1] == 'P'.code.toByte() -> "png"
                    else -> "jpg"
                }
                val f = File(ShareProvider.dir(activity), "clip-${images[0].hash.take(16)}.$ext")
                f.writeBytes(bytes)
                ClipData.newUri(activity.contentResolver, CLIP_LABEL, ShareProvider.uriFor(f))
            }
            else -> null
        } ?: ClipData.newPlainText(CLIP_LABEL, "")
        runCatching { clipboard.setPrimaryClip(clip) }
    }

    /** Whether the system clipboard holds something copied in another app. */
    fun systemClipAvailable(): Boolean {
        val c = runCatching { clipboard.primaryClip }.getOrNull() ?: return false
        return c.description.label != CLIP_LABEL && c.itemCount > 0
    }

    /**
     * Paste from the system clipboard when it holds something copied outside Kahie (or
     * always with `forceSystem`): text becomes a text block, an image an image. Returns false
     * when there was nothing to paste from it.
     */
    fun pasteFromSystem(forceSystem: Boolean = false): Boolean {
        val c = runCatching { clipboard.primaryClip }.getOrNull() ?: return false
        if (c.itemCount == 0 || (!forceSystem && c.description.label == CLIP_LABEL)) return false
        val item = c.getItemAt(0)
        val uri = item.uri
        if (uri != null && (activity.contentResolver.getType(uri)?.startsWith("image/") == true || c.description.hasMimeType("image/*"))) {
            insertImage(uri)
            return true
        }
        val text = item.coerceToText(activity)?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return false
        val d = doc() ?: return false
        val centre = ink.visibleCentre()
        val width = 420f
        val size = 20f
        val h = ink.measureText(text, width, size)
        d.addText((centre[0] - width / 2).toDouble(), centre[1].toDouble(), width.toDouble(), h.toDouble(), text, size.toDouble(), (ink.penColor and 0xFFFFFF).toUInt())
        changed()
        return true
    }

    // ---------- selection extras (P1-16, P1-18) ----------

    /** Extra entries of the selection menu for `ids`, with their actions. */
    fun selectionExtras(ids: List<String>): List<MenuEntry> {
        val d = doc() ?: return emptyList()
        val out = ArrayList<MenuEntry>()
        if (ids.size >= 2 && !d.grouped(ids)) out.add(MenuEntry(R.drawable.ic_m_group, activity.getString(R.string.group)) { d.groupItems(ids); changed() })
        if (d.grouped(ids)) out.add(MenuEntry(R.drawable.ic_m_ungroup, activity.getString(R.string.ungroup)) { d.ungroupItems(ids); changed() })
        val img = d.imageBlocks().filter { it.id in ids }
        if (ids.size == 1 && img.size == 1) out.add(MenuEntry(R.drawable.ic_m_crop, activity.getString(R.string.crop_rotate)) { cropRotate(img[0]) })
        val att = d.attachmentBlocks().filter { it.id in ids }
        if (ids.size == 1 && att.size == 1) out.add(MenuEntry(R.drawable.ic_m_attach, activity.getString(R.string.open_attachment)) { openAttachment(att[0].id) })
        val texts = d.textBlocks().filter { it.id in ids }
        if (texts.isNotEmpty()) out.add(MenuEntry(R.drawable.ic_m_text_size, activity.getString(R.string.text_size)) { chooseTextSize(texts.map { it.id }) })
        if (d.selectionStrokes(ids).isNotEmpty()) {
            out.add(MenuEntry(R.drawable.ic_m_type, activity.getString(R.string.convert_to_text)) { convertToText(ids) })
            out.add(MenuEntry(R.drawable.ic_m_math, activity.getString(R.string.recognise_math)) { recogniseMath(ids) })
        }
        return out
    }

    /**
     * *Text size* for the selected text blocks: a size from [TextSizes.STEPS], shown in points,
     * with the current one marked. Each box is measured again at the new size; an auto-width box
     * keeps fitting its text.
     */
    private fun chooseTextSize(ids: List<String>) {
        val d = doc() ?: return
        val blocks = d.textBlocks().filter { it.id in ids }
        if (blocks.isEmpty()) return
        val now = TextSizes.nearest(blocks.first().size)
        val same = blocks.all { TextSizes.nearest(it.size) == now }
        val labels = TextSizes.STEPS.map { TextSizes.label(it) }.toTypedArray()
        AlertDialog.Builder(activity)
            .setTitle(R.string.text_size)
            .setSingleChoiceItems(labels, if (same) TextSizes.STEPS.indexOfFirst { it == now } else -1) { dialog, which ->
                val size = TextSizes.STEPS[which]
                for (b in d.textBlocks().filter { it.id in ids }) {
                    if (b.size == size) continue
                    val auto = RichText.isAutoWidth(b.text, b.spans, b.size, b.width)
                    val maxWidth = if (d.isInfinite()) 1600f else (d.pageDims()[0] - b.x - 24f).coerceAtLeast(120f)
                    val width = if (auto) minOf(RichText.naturalWidth(b.text, b.spans, size), maxWidth) else b.width
                    d.setTextSize(b.id, size.toDouble(), if (auto) width.toDouble() else 0.0, ink.measureRich(b.text, b.spans, width, size).toDouble())
                }
                changed()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * Converts the selected handwriting to typeset text: finds the lines, reads them with ML Kit,
     * recognises structure (title, headings, lists) with automatic numbering in the core, and
     * replaces the ink with one text block in the typeset font. One undo step brings the ink back.
     */
    private fun convertToText(ids: List<String>) {
        val d = doc() ?: return
        if (!TextRecognition.available(activity)) { Modules.offer(activity, Modules.RECOGNITION); return }
        val strokes = d.selectionStrokes(ids)
        val lines = uniffi.nb_ffi.splitTextLines(strokes)
        if (lines.isEmpty()) { toast(activity.getString(R.string.convert_none)); return }
        val pad = (16 * dp).toInt()
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        fun label(id: Int) = TextView(activity).apply { text = activity.getString(id); setPadding(0, pad / 2, 0, 0) }
        fun group(names: List<String>, selected: Int) = android.widget.RadioGroup(activity).apply {
            names.forEachIndexed { i, n -> addView(android.widget.RadioButton(activity).apply { id = 2000 + i; text = n }) }
            check(2000 + selected)
        }
        val langs = TextRecognition.LANGUAGES.map { it.first }
        val savedLang = prefs.getString("hwrLang", null) ?: java.util.Locale.getDefault().language
        val lang = group(listOf("Français", "English", "Malagasy"), langs.indexOf(savedLang).coerceAtLeast(0))
        val styles = listOf("decimal", "fr", "none")
        val num = group(
            listOf(activity.getString(R.string.numbering_decimal), activity.getString(R.string.numbering_french), activity.getString(R.string.numbering_none)),
            styles.indexOf(prefs.getString("hwrNumbering", "decimal")).coerceAtLeast(0),
        )
        box.addView(label(R.string.convert_language)); box.addView(lang)
        box.addView(label(R.string.convert_numbering)); box.addView(num)
        box.addView(TextView(activity).apply { text = activity.getString(R.string.convert_explain); textSize = 12f; setPadding(0, pad / 2, 0, 0) })
        AlertDialog.Builder(activity)
            .setTitle(R.string.convert_to_text)
            .setView(box)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.convert_action) { _, _ ->
                val l = langs[(lang.checkedRadioButtonId - 2000).coerceIn(0, langs.lastIndex)]
                val n = styles[(num.checkedRadioButtonId - 2000).coerceIn(0, styles.lastIndex)]
                prefs.edit().putString("hwrLang", l).putString("hwrNumbering", n).apply()
                runConversion(ids, strokes, lines, l, n)
            }
            .show()
    }

    // ---------- automatic conversion ----------

    private val autoHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val autoRun = Runnable { runAuto() }
    private var autoErrorShown = false

    /** Handwriting language: the saved choice, else the app language when supported, else French. */
    private fun handwritingLanguage(): String {
        val saved = prefs.getString("hwrLang", null)
        val codes = TextRecognition.LANGUAGES.map { it.first }
        return saved?.takeIf { it in codes } ?: java.util.Locale.getDefault().language.takeIf { it in codes } ?: "fr"
    }

    /** A pen stroke was committed: convert the new handwriting once the writer pauses. */
    fun strokeEnded() {
        autoHandler.removeCallbacks(autoRun)
        if (prefs.getBoolean(PREF_AUTO_CONVERT, AUTO_CONVERT_DEFAULT)) autoHandler.postDelayed(autoRun, AUTO_PAUSE_MS)
    }

    private fun runAuto() {
        val d = doc() ?: return
        if (ink.isDrawing) { strokeEnded(); return }
        val ids = d.freshStrokes()
        if (ids.isEmpty()) return
        d.clearFresh()
        val strokes = d.selectionStrokes(ids)
        val lines = uniffi.nb_ffi.splitTextLines(strokes)
        if (lines.isEmpty()) return
        runConversion(ids, strokes, lines, handwritingLanguage(), prefs.getString("hwrNumbering", "decimal") ?: "decimal", auto = true)
    }

    private fun runConversion(
        ids: List<String>,
        strokes: List<List<uniffi.nb_ffi.HwrPoint>>,
        lines: List<uniffi.nb_ffi.InkTextLine>,
        lang: String,
        numbering: String,
        auto: Boolean = false,
    ) {
        if (!TextRecognition.available(activity)) {
            // The basic app cannot read handwriting: offer the module once (never while writing).
            if (!auto) Modules.offer(activity, Modules.RECOGNITION)
            return
        }
        TextRecognition.ensureModel(activity, lang, { toast(activity.getString(R.string.convert_downloading)) }) { err ->
            if (err != null) {
                if (!auto || !autoErrorShown) toast(activity.getString(R.string.convert_failed, err))
                if (auto) autoErrorShown = true
                return@ensureModel
            }
            val perLine = lines.map { l -> l.strokes.map { strokes[it.toInt()] } }
            val sizes = lines.map { it.w.toFloat() to it.h.toFloat() }
            TextRecognition.recogniseLines(activity, lang, perLine, sizes) { texts, error ->
                val d = doc() ?: return@recogniseLines
                if (texts == null) {
                    if (!auto || !autoErrorShown) toast(activity.getString(R.string.convert_failed, error ?: ""))
                    if (auto) autoErrorShown = true
                    return@recogniseLines
                }
                // Automatic mode leaves drawings and doodles alone: it needs real words.
                if (auto && texts.joinToString("").count { it.isLetterOrDigit() } < 2) return@recogniseLines
                // The ink may have changed while recognition ran (undo, erase, a new stroke).
                if (auto && d.selectionStrokes(ids).size != strokes.size) return@recogniseLines
                val rec = lines.zip(texts).map { (l, t) -> uniffi.nb_ffi.RecognisedLine(t, l.x, l.y, l.w, l.h, l.underlined) }
                val typeset = uniffi.nb_ffi.typesetLines(rec, numbering)
                if (typeset.text.isBlank()) { toast(activity.getString(R.string.convert_none)); return@recogniseLines }
                val b = d.boundsOf(ids)
                if (b.size < 4) return@recogniseLines
                // One body size from a short scale, matched to the handwriting or fixed in
                // Settings, and the page's own size when it is close ([TextSizes.forHandwriting]).
                val size = TextSizes.forHandwriting(prefs, lines.map { it.h.toFloat() }, d.textBlocks().map { it.size })
                val width = maxOf(b[2], 240f)
                val h = ink.measureRich(typeset.text, typeset.spans, width, size)
                d.deleteItems(ids)
                val id = d.addRichText(b[0].toDouble(), b[1].toDouble(), width.toDouble(), h.toDouble(), typeset.text, typeset.spans, size.toDouble(), (ink.penColor and 0xFFFFFF).toUInt())
                ink.clearSelection()
                changed()
                if (auto) toast(activity.getString(R.string.convert_auto_done)) else ink.select(listOf(id))
            }
        }
    }

    /** Reads the selected ink as maths; the user picks a reading, which replaces the ink with a formula. */
    private fun recogniseMath(ids: List<String>) {
        val d = doc() ?: return
        if (!HandwritingMaths.ensureLoaded(activity)) {
            Toast.makeText(activity, R.string.recognise_math_no_model, Toast.LENGTH_SHORT).show()
            return
        }
        val readings = uniffi.nb_ffi.readMath(d.selectionStrokes(ids), 4u).filter { it.latex.isNotBlank() }
        if (readings.isEmpty()) {
            Toast.makeText(activity, R.string.recognise_math_none, Toast.LENGTH_SHORT).show()
            return
        }
        // Valid readings (the maths engine can compute them) first, most confident first.
        val ordered = readings.sortedWith(compareByDescending<uniffi.nb_ffi.MathReading> { it.valid }.thenByDescending { it.score })
        val entries = ordered.map { MenuEntry(R.drawable.ic_m_math, it.linear) }
        AlertDialog.Builder(activity)
            .setTitle(R.string.recognise_math)
            .setAdapter(IconMenu.adapter(activity, entries)) { _, which -> (activity as? MainActivity)?.replaceInkWithMath(ids, ordered[which].latex) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Crop and rotate an image (P1-18); the new picture replaces it in one undo step. */
    private fun cropRotate(img: uniffi.nb_ffi.ImageBlock) {
        val d = doc() ?: return
        val original = PageRenderer.bitmap(d, img.hash) ?: return
        val view = CropView(activity, original)
        val rotate = TextView(activity).apply {
            text = activity.getString(R.string.rotate_90)
            setTextColor(0xFF2B59C3.toInt())
            textSize = 15f
            gravity = Gravity.CENTER
            minHeight = (44 * dp).toInt()
            setOnClickListener { view.rotate() }
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (360 * dp).toInt()))
            addView(rotate)
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.crop_rotate)
            .setView(box)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val (bmp, frac) = view.result() ?: return@setPositiveButton
                io.execute {
                    val enc = runCatching { encode(bmp) }
                    main.post {
                        enc.onSuccess { (bytes, w, h) ->
                            // Keep the scale of the picture on the page: the kept part of the
                            // width (after rotation) sets the new box width.
                            val oldW = if (view.quarterTurns % 2 == 0) img.width else img.height
                            val boxW = (oldW * frac).coerceAtLeast(8f)
                            d.replaceImage(img.id, bytes, boxW.toDouble(), (boxW * h / w).toDouble())
                            changed()
                            ink.select(listOf(img.id))
                        }.onFailure { toast(activity.getString(R.string.transfer_failed, it.message ?: "")) }
                    }
                }
            }
            .show()
    }

    /** Shows a picture with a crop frame (drag its corners) and rotates by quarter turns. */
    private class CropView(context: android.content.Context, private val source: Bitmap) : View(context) {
        var quarterTurns = 0
            private set
        private var bmp: Bitmap = source
        /** Crop in fractions of the (rotated) picture. */
        private val crop = RectF(0f, 0f, 1f, 1f)
        private val shown = RectF()
        private var dragging = -1
        private val shade = Paint().apply { color = 0x88000000.toInt() }
        private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE; strokeWidth = 2 * resources.displayMetrics.density }
        private val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

        fun rotate() {
            quarterTurns = (quarterTurns + 1) % 4
            bmp = Bitmap.createBitmap(source, 0, 0, source.width, source.height, Matrix().apply { postRotate(90f * quarterTurns) }, true)
            crop.set(0f, 0f, 1f, 1f)
            invalidate()
        }

        /** Cropped picture and the kept fraction of its width, or null if nothing changed. */
        fun result(): Pair<Bitmap, Float>? {
            if (quarterTurns == 0 && crop.left <= 0f && crop.top <= 0f && crop.right >= 1f && crop.bottom >= 1f) return null
            val x = (crop.left * bmp.width).toInt().coerceIn(0, bmp.width - 1)
            val y = (crop.top * bmp.height).toInt().coerceIn(0, bmp.height - 1)
            val w = (crop.width() * bmp.width).toInt().coerceIn(1, bmp.width - x)
            val h = (crop.height() * bmp.height).toInt().coerceIn(1, bmp.height - y)
            return Bitmap.createBitmap(bmp, x, y, w, h) to crop.width()
        }

        override fun onDraw(c: Canvas) {
            val sc = minOf(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
            val w = bmp.width * sc
            val h = bmp.height * sc
            shown.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
            c.drawBitmap(bmp, null, shown, null)
            val r = RectF(shown.left + crop.left * w, shown.top + crop.top * h, shown.left + crop.right * w, shown.top + crop.bottom * h)
            c.drawRect(shown.left, shown.top, shown.right, r.top, shade)
            c.drawRect(shown.left, r.bottom, shown.right, shown.bottom, shade)
            c.drawRect(shown.left, r.top, r.left, r.bottom, shade)
            c.drawRect(r.right, r.top, shown.right, r.bottom, shade)
            c.drawRect(r, frame)
            val k = 8 * resources.displayMetrics.density
            for ((x, y) in corners(r)) c.drawCircle(x, y, k, knob)
        }

        private fun corners(r: RectF) = listOf(r.left to r.top, r.right to r.top, r.right to r.bottom, r.left to r.bottom)

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (shown.width() <= 0f) return false
            val fx = ((e.x - shown.left) / shown.width()).coerceIn(0f, 1f)
            val fy = ((e.y - shown.top) / shown.height()).coerceIn(0f, 1f)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val r = RectF(shown.left + crop.left * shown.width(), shown.top + crop.top * shown.height(), shown.left + crop.right * shown.width(), shown.top + crop.bottom * shown.height())
                    dragging = corners(r).indexOfFirst { (x, y) -> kotlin.math.hypot(x - e.x, y - e.y) < 32 * resources.displayMetrics.density }
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    val min = 0.05f
                    when (dragging) {
                        0 -> { crop.left = minOf(fx, crop.right - min); crop.top = minOf(fy, crop.bottom - min) }
                        1 -> { crop.right = maxOf(fx, crop.left + min); crop.top = minOf(fy, crop.bottom - min) }
                        2 -> { crop.right = maxOf(fx, crop.left + min); crop.bottom = maxOf(fy, crop.top + min) }
                        3 -> { crop.left = minOf(fx, crop.right - min); crop.bottom = maxOf(fy, crop.top + min) }
                    }
                    invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = -1
            }
            return true
        }
    }
}
