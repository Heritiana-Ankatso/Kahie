package app.kahie

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * The visual colour picker, opened from the colour-wheel button next to the quick colours (or
 * by a long press on a quick colour, to change that one): a hue and saturation wheel, a
 * brightness slider, a row of ready-made colours and the hex code. What it shows is applied as
 * it changes ([onChange]); when it closes, [onDone] gets the final colour (once, and only if it
 * changed).
 */
object ColorPicker {

    fun show(
        a: Activity,
        anchor: View,
        initial: Int,
        presets: IntArray,
        title: String,
        onChange: (Int) -> Unit,
        onDone: (Int) -> Unit,
    ) {
        val dp = a.resources.displayMetrics.density
        fun px(v: Float) = (v * dp).toInt()
        val onSurface = a.getColor(R.color.kahie_on_surface)
        val muted = a.getColor(R.color.kahie_on_surface_muted)
        val divider = a.getColor(R.color.kahie_divider)

        val hsv = FloatArray(3)
        Color.colorToHSV(initial or QuickColors.OPAQUE, hsv)
        var current = initial or QuickColors.OPAQUE
        var updatingHex = false

        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16f), px(12f), px(16f), px(16f))
            background = GradientDrawable().apply {
                cornerRadius = 20 * dp
                setColor(a.getColor(R.color.kahie_surface_raised))
                setStroke(dp.toInt().coerceAtLeast(1), divider)
            }
            elevation = 12 * dp
        }

        // Title, and the colour before → now.
        val preview = PreviewChip(a, initial or QuickColors.OPAQUE)
        box.addView(LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(a).apply {
                text = title
                textSize = 16f
                typeface = Ui.MEDIUM
                setTextColor(onSurface)
                isAccessibilityHeading = true
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(preview, LinearLayout.LayoutParams(px(56f), px(28f)))
        })

        val wheel = HueSatWheel(a)
        val brightness = SeekBar(a)
        val hex = EditText(a)

        fun brightnessTrack() {
            val full = Color.HSVToColor(floatArrayOf(hsv[0], hsv[1], 1f))
            brightness.progressDrawable = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.BLACK, full)).apply {
                cornerRadius = 12 * dp
                setStroke(dp.toInt().coerceAtLeast(1), divider)
            }
        }

        fun apply(fromHex: Boolean = false) {
            current = Color.HSVToColor(hsv) or QuickColors.OPAQUE
            wheel.set(hsv[0], hsv[1], hsv[2])
            brightness.progress = (hsv[2] * 100).toInt()
            brightness.stateDescription = "${brightness.progress} %"
            brightnessTrack()
            preview.now = current
            preview.invalidate()
            if (!fromHex) {
                updatingHex = true
                hex.setText("%06X".format(current and 0xFFFFFF))
                updatingHex = false
            }
            onChange(current)
        }

        wheel.set(hsv[0], hsv[1], hsv[2])
        wheel.onPick = { h, s -> hsv[0] = h; hsv[1] = s; if (hsv[2] < 0.15f) hsv[2] = 1f; apply() }
        wheel.contentDescription = a.getString(R.string.color_wheel)
        box.addView(wheel, LinearLayout.LayoutParams(px(232f), px(232f)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = px(8f)
        })

        brightness.apply {
            max = 100
            progress = (hsv[2] * 100).toInt()
            contentDescription = a.getString(R.string.color_brightness)
            splitTrack = false
            thumbTintList = ColorStateList.valueOf(onSurface)
            minHeight = px(24f)
            maxHeight = px(24f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    if (fromUser) { hsv[2] = p / 100f; apply() }
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        brightnessTrack()
        box.addView(brightness, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.resources.getDimensionPixelSize(R.dimen.kahie_touch)).apply {
            topMargin = px(4f)
        })

        // Ready-made colours, one tap each.
        val grid = GridLayout(a).apply { columnCount = 6 }
        val cell = px(32f)
        for (c in presets) {
            grid.addView(View(a).apply {
                background = android.graphics.drawable.RippleDrawable(
                    ColorStateList.valueOf(Ui.alpha(onSurface, 0x33)),
                    GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c); setStroke(dp.toInt().coerceAtLeast(1), divider) },
                    null,
                )
                contentDescription = a.getString(R.string.color) + " #%06X".format(c and 0xFFFFFF)
                isClickable = true
                isFocusable = true
                setOnClickListener { Color.colorToHSV(c or QuickColors.OPAQUE, hsv); apply() }
            }, GridLayout.LayoutParams().apply {
                width = cell
                height = cell
                val m = px(4f)
                setMargins(m, m, m, m)
            })
        }
        box.addView(grid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = px(4f)
        })

        // Hex code: applied as soon as it has six digits.
        hex.apply {
            setText("%06X".format(current and 0xFFFFFF))
            setSingleLine()
            filters = arrayOf(InputFilter.LengthFilter(6), InputFilter.AllCaps())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            textSize = 15f
            setTextColor(onSurface)
            typeface = android.graphics.Typeface.MONOSPACE
            contentDescription = a.getString(R.string.color_hex)
            background = GradientDrawable().apply { cornerRadius = 10 * dp; setStroke(dp.toInt().coerceAtLeast(1), divider) }
            setPadding(px(10f), 0, px(10f), 0)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(e: Editable?) {
                    if (updatingHex) return
                    val t = e?.toString().orEmpty()
                    val v = if (t.length == 6) t.toIntOrNull(16) else null
                    if (v != null) { Color.colorToHSV(v or QuickColors.OPAQUE, hsv); apply(fromHex = true) }
                }
            })
        }
        box.addView(LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(a).apply {
                text = "#"
                textSize = 15f
                setTextColor(muted)
                setPadding(0, 0, px(6f), 0)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            addView(hex, LinearLayout.LayoutParams(0, px(40f), 1f))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(8f) })

        // Take the colour of something already on the screen: the picker closes and the next tap is read.
        var popupRef: PopupWindow? = null
        box.addView(TextView(a).apply {
            text = a.getString(R.string.color_capture)
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(a.getColor(R.color.kahie_accent))
            minHeight = a.resources.getDimensionPixelSize(R.dimen.kahie_touch)
            isClickable = true
            isFocusable = true
            setOnClickListener { popupRef?.dismiss(); ColorCapture.start(a) { c -> onDone(c) } }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(4f) })

        val popup = PopupWindow(box, px(296f), ViewGroup.LayoutParams.WRAP_CONTENT, true)
        popupRef = popup
        popup.animationStyle = R.style.Kahie_Animation_Popup
        popup.elevation = 12 * dp
        popup.setOnDismissListener {
            if ((current or QuickColors.OPAQUE) != (initial or QuickColors.OPAQUE)) onDone(current)
        }
        popup.showAsDropDown(anchor, 0, px(4f))
    }

    /** Two halves: the colour before (left) and the colour now (right). */
    private class PreviewChip(a: Activity, private val before: Int) : View(a) {
        var now = before
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dp = a.resources.displayMetrics.density
        private val border = a.getColor(R.color.kahie_divider)
        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        override fun onDraw(c: Canvas) {
            val r = height / 2f
            val path = android.graphics.Path().apply {
                addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, android.graphics.Path.Direction.CW)
            }
            c.save()
            c.clipPath(path)
            paint.style = Paint.Style.FILL
            paint.color = before; c.drawRect(0f, 0f, width / 2f, height.toFloat(), paint)
            paint.color = now; c.drawRect(width / 2f, 0f, width.toFloat(), height.toFloat(), paint)
            c.restore()
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp
            paint.color = border
            c.drawPath(path, paint)
        }
    }

    /**
     * Hue around the circle, saturation from the centre (white) to the edge; the brightness is
     * shown as a shade over it. Drag anywhere on it. TalkBack: swipe up or down to turn the hue.
     */
    private class HueSatWheel(a: Activity) : View(a) {
        var onPick: ((Float, Float) -> Unit)? = null
        private var hue = 0f
        private var sat = 0f
        private var value = 1f
        private val dp = a.resources.displayMetrics.density
        private val wheel = Paint(Paint.ANTI_ALIAS_FLAG)
        private val shade = Paint(Paint.ANTI_ALIAS_FLAG)
        private val thumb = Paint(Paint.ANTI_ALIAS_FLAG)
        private val border = a.getColor(R.color.kahie_divider)
        private var cx = 0f
        private var cy = 0f
        private var r = 0f

        init {
            isFocusable = true
            isClickable = true
        }

        fun set(h: Float, s: Float, v: Float) {
            hue = h; sat = s; value = v
            stateDescription = "%.0f°, %.0f %%".format(hue, sat * 100)
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            cx = w / 2f
            cy = h / 2f
            r = min(w, h) / 2f - 12 * dp
            val hues = IntArray(7) { Color.HSVToColor(floatArrayOf((it * 60f) % 360f, 1f, 1f)) }
            val sweep = SweepGradient(cx, cy, hues, null)
            val radial = RadialGradient(cx, cy, r.coerceAtLeast(1f), Color.WHITE, 0x00FFFFFF, Shader.TileMode.CLAMP)
            wheel.shader = ComposeShader(sweep, radial, PorterDuff.Mode.SRC_OVER)
        }

        override fun onDraw(c: Canvas) {
            c.drawCircle(cx, cy, r, wheel)
            if (value < 1f) {
                shade.color = Color.argb(((1f - value) * 255).toInt(), 0, 0, 0)
                c.drawCircle(cx, cy, r, shade)
            }
            thumb.style = Paint.Style.STROKE
            thumb.strokeWidth = dp
            thumb.color = border
            c.drawCircle(cx, cy, r, thumb)
            val ang = Math.toRadians(hue.toDouble())
            val tx = cx + (cos(ang) * sat * r).toFloat()
            val ty = cy + (sin(ang) * sat * r).toFloat()
            thumb.style = Paint.Style.FILL
            thumb.color = Color.HSVToColor(floatArrayOf(hue, sat, value))
            c.drawCircle(tx, ty, 11 * dp, thumb)
            thumb.style = Paint.Style.STROKE
            thumb.strokeWidth = 3 * dp
            thumb.color = Color.WHITE
            c.drawCircle(tx, ty, 11 * dp, thumb)
            thumb.strokeWidth = dp
            thumb.color = 0x66000000
            c.drawCircle(tx, ty, 12.5f * dp, thumb)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    val dx = e.x - cx
                    val dy = e.y - cy
                    // Screen y points down, so atan2 turns clockwise, like the sweep gradient.
                    var deg = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()
                    if (deg < 0) deg += 360f
                    val s = (hypot(dx, dy) / r).coerceIn(0f, 1f)
                    onPick?.invoke(deg, s)
                    return true
                }
                MotionEvent.ACTION_UP -> { performClick(); return true }
            }
            return super.onTouchEvent(e)
        }

        override fun performClick(): Boolean = super.performClick()

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        }

        override fun performAccessibilityAction(action: Int, args: Bundle?): Boolean {
            val step = when (action) {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> 15f
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> -15f
                else -> return super.performAccessibilityAction(action, args)
            }
            onPick?.invoke((hue + step + 360f) % 360f, if (sat < 0.2f) 1f else sat)
            return true
        }
    }
}
