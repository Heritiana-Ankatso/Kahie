package app.kahie

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

/**
 * Folder colours: the ready-made palette and the shades a folder is drawn with. Plain Kotlin
 * (unit-tested, `FolderStyleTest`).
 */
object FolderColors {
    /** Twenty colours that read well with an icon on them, light to dark through the hues. */
    val PALETTE = intArrayOf(
        0xFF5B8DEF.toInt(), 0xFF4FB3E8.toInt(), 0xFF26A69A.toInt(), 0xFF43A047.toInt(), 0xFF9CCC65.toInt(),
        0xFFFDD835.toInt(), 0xFFFFB300.toInt(), 0xFFFB8C00.toInt(), 0xFFF4511E.toInt(), 0xFFE53935.toInt(),
        0xFFEC407A.toInt(), 0xFFAB47BC.toInt(), 0xFF7E57C2.toInt(), 0xFF3F51B5.toInt(), 0xFF1E3A8A.toInt(),
        0xFF8D6E63.toInt(), 0xFFD7CCC8.toInt(), 0xFFB0BEC5.toInt(), 0xFF607D8B.toInt(), 0xFF37474F.toInt(),
    )

    /** Relative luminance (WCAG), 0 black to 1 white. */
    fun luminance(c: Int): Double {
        fun ch(v: Int): Double {
            val s = v / 255.0
            return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * ch((c shr 16) and 0xFF) + 0.7152 * ch((c shr 8) and 0xFF) + 0.0722 * ch(c and 0xFF)
    }

    fun contrast(a: Int, b: Int): Double {
        val (x, y) = luminance(a) to luminance(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    /** [c] mixed with [with] by [t] (0 keeps [c]), opaque. */
    fun mix(c: Int, with: Int, t: Float): Int {
        fun m(s: Int) = (((c shr s) and 0xFF) * (1 - t) + ((with shr s) and 0xFF) * t).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (m(16) shl 16) or (m(8) shl 8) or m(0)
    }

    /** The folder's back and tab: a little darker than its front. */
    fun tab(c: Int): Int = mix(c, 0xFF000000.toInt(), 0.16f)

    /**
     * The icon and text on a folder of colour [c]: a deep shade of the same colour on light
     * folders, near-white on dark ones, always at least 4.5 : 1 against the folder.
     */
    fun onColor(c: Int): Int {
        // Above this luminance black text reads better than white (both reach 4.5 : 1 there).
        val light = luminance(c) > 0.18
        var t = if (light) 0.62f else 0.88f
        val target = if (light) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        var out = mix(c, target, t)
        while (contrast(out, c) < 4.5 && t < 1f) { t = minOf(1f, t + 0.06f); out = mix(c, target, t) }
        return out
    }
}

/**
 * A folder drawn as one: a tab on the top left, then the body, in the folder's colour (the
 * theme's folder tint when it has none), and its icon, filled, in the middle of the front.
 */
class FolderDrawable(
    private val ctx: Context,
    private val color: Int?,
    iconName: String?,
) : Drawable() {
    private val dp = ctx.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val front = color ?: ctx.getColor(R.color.kahie_folder)
    private val back = color?.let { FolderColors.tab(it) } ?: ctx.getColor(R.color.kahie_folder_tab)
    /** Colour of what is drawn on the folder (icon, count). */
    val onFolder: Int = color?.let { FolderColors.onColor(it) } ?: ctx.getColor(R.color.kahie_accent)
    private val glyph = IconLibrary.glyph(ctx, iconName)
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = IconLibrary.typeface(ctx)
        fontVariationSettings = "'FILL' 1"
        textAlign = Paint.Align.CENTER
        this.color = onFolder
    }
    val hasIcon get() = glyph != null && iconPaint.typeface != null

    override fun draw(c: Canvas) {
        val b = bounds
        val l = b.left.toFloat(); val rt = b.right.toFloat(); val bt = b.bottom.toFloat()
        val r = minOf(10 * dp, b.height() / 6f)
        val top = b.top.toFloat()
        val tabH = minOf(b.height() * 0.16f, 3 * r)
        val tabW = b.width() * 0.40f
        val bodyTop = top + tabH
        // Back: the tab (with a sloped right edge) joined to the body behind the front.
        paint.color = back
        path.reset()
        path.moveTo(l, bodyTop + r)
        path.lineTo(l, top + r)
        path.quadTo(l, top, l + r, top)
        path.lineTo(l + tabW - tabH * 0.9f, top)
        path.lineTo(l + tabW, bodyTop)
        path.lineTo(rt - r, bodyTop)
        path.quadTo(rt, bodyTop, rt, bodyTop + r)
        path.lineTo(rt, bt - r)
        path.lineTo(l, bt - r)
        path.close()
        c.drawPath(path, paint)
        // Front: a little lower, so the back shows as a rim above it.
        val frontTop = bodyTop + tabH * 0.45f
        paint.color = front
        c.drawRoundRect(l, frontTop, rt, bt, r, r, paint)
        paint.color = 0x22FFFFFF
        c.drawRoundRect(l, frontTop, rt, frontTop + r * 0.5f, r, r, paint)
        if (hasIcon) {
            val size = minOf(b.width() * 0.6f, (bt - frontTop) * 0.62f)
            iconPaint.textSize = size
            val cy = (frontTop + bt) / 2f
            // The glyphs sit on a 24-unit em box: centring on the em, not the text bounds.
            val fm = iconPaint.fontMetrics
            c.drawText(glyph!!, b.exactCenterX(), cy - (fm.ascent + fm.descent) / 2f, iconPaint)
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
