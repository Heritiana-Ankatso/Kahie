package app.kahie

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView

/**
 * Kahie's look, in one place (design pass 2026-12-14): type, surfaces, buttons and motion shared by
 * the toolbar, the full-screen panels and the page panel. Colours come from the design tokens in
 * res/values(-night)/colors.xml, so everything follows light and dark.
 *
 * - Type: system sans; titles and labels in its medium weight (never bold), body regular.
 * - Shape: 12 dp controls, 16 dp cards, 24 dp dialogs and sheets, pills for floating bars.
 * - Touch: every control at least 48 dp (`kahie_touch`).
 * - Motion: 120–220 ms, decelerating in, accelerating out; skipped when the system turns
 *   animations off.
 */
object Ui {
    /** Medium weight of the system sans (Roboto Medium on most tablets). */
    val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    fun dp(ctx: Context) = ctx.resources.displayMetrics.density
    fun px(ctx: Context, v: Float) = (v * dp(ctx)).toInt()
    fun color(ctx: Context, id: Int) = ctx.getColor(id)

    /** `c` with alpha `a` (0–255). */
    fun alpha(c: Int, a: Int) = (c and 0xFFFFFF) or (a.coerceIn(0, 255) shl 24)

    /** A rounded rectangle; `stroke` is a colour token or 0 for none. */
    fun rounded(ctx: Context, radiusDp: Float, fill: Int, strokeColor: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = radiusDp * dp(ctx)
            setColor(fill)
            if (strokeColor != 0) setStroke(maxOf(1, dp(ctx).toInt()), strokeColor)
        }

    /** A press ripple clipped to a rounded rectangle, over `content` (may be null). */
    fun ripple(ctx: Context, radiusDp: Float, content: Drawable? = null): RippleDrawable {
        val on = color(ctx, R.color.kahie_on_surface)
        val mask = GradientDrawable().apply { cornerRadius = radiusDp * dp(ctx); setColor(Color.BLACK) }
        return RippleDrawable(ColorStateList.valueOf(alpha(on, 0x22)), content, mask)
    }

    /** A floating surface: raised colour, hairline border, soft shadow. */
    fun floating(ctx: Context, radiusDp: Float): GradientDrawable =
        rounded(ctx, radiusDp, color(ctx, R.color.kahie_surface_raised), alpha(color(ctx, R.color.kahie_on_surface), 0x18))

    /** Text in the label style: medium weight. */
    fun TextView.medium(sizeSp: Float) {
        textSize = sizeSp
        typeface = MEDIUM
    }

    /**
     * A pill button: `primary` is filled with the accent (one per screen, the main action); the
     * others are tonal (soft accent tint). At least 48 dp high.
     */
    fun pill(ctx: Context, label: String, primary: Boolean = false, icon: Int = 0, onClick: (View) -> Unit): TextView =
        TextView(ctx).apply {
            text = label
            medium(15f)
            gravity = Gravity.CENTER
            val p = px(ctx, 18f)
            setPadding(if (icon != 0) px(ctx, 14f) else p, 0, p, 0)
            minHeight = ctx.resources.getDimensionPixelSize(R.dimen.kahie_touch)
            minWidth = minHeight
            val fg = color(ctx, if (primary) R.color.kahie_on_accent else R.color.kahie_accent)
            setTextColor(fg)
            val bg = color(ctx, if (primary) R.color.kahie_accent else R.color.kahie_accent_soft)
            // The pill itself is 40 dp high, centred in the 48 dp touch target.
            val inset = px(ctx, 4f)
            background = android.graphics.drawable.InsetDrawable(ripple(ctx, 20f, rounded(ctx, 20f, bg)), 0, inset, 0, inset)
            if (icon != 0) {
                val d = ctx.getDrawable(icon)?.mutate()
                d?.setTint(fg)
                d?.setBounds(0, 0, px(ctx, 20f), px(ctx, 20f))
                setCompoundDrawablesRelative(d, null, null, null)
                compoundDrawablePadding = px(ctx, 8f)
            }
            isClickable = true
            isFocusable = true
            contentDescription = label
            setOnClickListener(onClick)
        }

    /** A 48 dp icon button with its spoken label and tooltip. */
    fun iconButton(ctx: Context, icon: Int, label: String, tint: Int = color(ctx, R.color.kahie_on_surface), onClick: (View) -> Unit): ImageButton =
        ImageButton(ctx).apply {
            setImageResource(icon)
            contentDescription = label
            tooltipText = label
            scaleType = ImageView.ScaleType.CENTER
            imageTintList = ColorStateList.valueOf(tint)
            background = ripple(ctx, 24f)
            val t = ctx.resources.getDimensionPixelSize(R.dimen.kahie_touch)
            minimumWidth = t
            minimumHeight = t
            setOnClickListener(onClick)
        }

    /** A small bounce when a control becomes selected (scale 0.9 → 1). */
    fun pop(v: View) {
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return
        v.animate().cancel()
        v.scaleX = 0.88f
        v.scaleY = 0.88f
        v.animate().scaleX(1f).scaleY(1f).setDuration(180)
            .setInterpolator(android.view.animation.OvershootInterpolator(2.2f)).start()
    }
}
