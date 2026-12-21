package app.kahie

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

private class Dot(val x: Float, val y: Float, val t: Long)

/**
 * Presenting tools (Kahie Extras, shown in *More → Presenting* only when Extras is on): a laser
 * pointer, a curtain to reveal the page bit by bit, a countdown timer, and a replay of the page
 * (its items shown again one by one, in the order they were made). They float over the page
 * and never write to the notebook. Each is on or off on its own; the activity's page frame holds them.
 * Not tried on a real tablet: written and compiled with the rest of the app, drawn by plain views.
 */
class Presenting(private val a: Activity, private val page: FrameLayout) {
    private val dp = a.resources.displayMetrics.density
    private var laser: View? = null
    private var curtain: View? = null
    private var timer: View? = null
    private var replay: View? = null
    /** The page's ink view, which the replay asks to hide and show items. */
    var ink: InkView? = null

    fun start(kind: String) {
        when (kind) {
            "laser" -> if (laser == null) showLaser()
            "curtain" -> if (curtain == null) showCurtain()
            "timer" -> if (timer == null) showTimer()
            "replay" -> if (replay == null) showReplay()
        }
    }

    fun stopAll() {
        for (v in listOfNotNull(laser, curtain, timer, replay)) page.removeView(v)
        laser = null; curtain = null; timer = null
        if (replay != null) ink?.replayHide(null)
        replay = null
    }

    private fun full() = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

    // ---------- laser pointer ----------

    private inner class LaserView(c: Context) : View(c) {
        private val trail = ArrayList<Dot>()
        private var down: Dot? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(230, 30, 40) }
        private val fadeMs = 650L

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val now = e.eventTime
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    for (h in 0 until e.historySize) trail.add(Dot(e.getHistoricalX(h), e.getHistoricalY(h), e.getHistoricalEventTime(h)))
                    val d = Dot(e.x, e.y, now)
                    trail.add(d); down = d
                }
                else -> down = null
            }
            invalidate()
            return true // the pointer never reaches the page below
        }

        override fun onDraw(c: Canvas) {
            val now = android.os.SystemClock.uptimeMillis()
            trail.removeAll { now - it.t > fadeMs }
            for (d in trail) {
                val k = 1f - (now - d.t).toFloat() / fadeMs
                paint.alpha = (150 * k).toInt().coerceIn(0, 255)
                c.drawCircle(d.x, d.y, (4 + 6 * k) * dp, paint)
            }
            down?.let {
                paint.alpha = 255
                c.drawCircle(it.x, it.y, 10 * dp, paint)
                paint.alpha = 90
                c.drawCircle(it.x, it.y, 18 * dp, paint)
            }
            if (trail.isNotEmpty() || down != null) postInvalidateOnAnimation()
        }
    }

    private fun showLaser() {
        val box = FrameLayout(a)
        box.addView(LaserView(a), full())
        box.addView(stopButton { page.removeView(box); laser = null }, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL,
        ).apply { topMargin = (12 * dp).toInt() })
        page.addView(box, full())
        laser = box
        Toast.makeText(a, R.string.present_laser_hint, Toast.LENGTH_SHORT).show()
    }

    private fun stopButton(onStop: () -> Unit) = Button(a).apply {
        text = a.getString(R.string.present_stop)
        isAllCaps = false
        setOnClickListener { onStop() }
    }

    // ---------- curtain ----------

    /** Covers the page from [edge] down; drag the handle (or the curtain) to reveal or cover. */
    private inner class CurtainView(c: Context, private val onClose: () -> Unit) : View(c) {
        private var edge = -1f
        private var dragging = false
        private val fill = Paint().apply { color = Color.rgb(59, 66, 82) }
        private val grip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 255, 255, 255) }
        private val closeBox = RectF()

        override fun onDraw(c: Canvas) {
            if (edge < 0f) edge = height * 0.18f
            c.drawRect(0f, edge, width.toFloat(), height.toFloat(), fill)
            c.drawRoundRect(width / 2f - 28 * dp, edge + 8 * dp, width / 2f + 28 * dp, edge + 12 * dp, 2 * dp, 2 * dp, grip)
            closeBox.set(width - 56 * dp, edge + 6 * dp, width - 12 * dp, edge + 50 * dp)
            val cx = closeBox.centerX(); val cy = closeBox.centerY(); val r = 8 * dp
            grip.strokeWidth = 2 * dp
            c.drawLine(cx - r, cy - r, cx + r, cy + r, grip)
            c.drawLine(cx - r, cy + r, cx + r, cy - r, grip)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // Above the curtain (a little slack for the handle), the page below gets the touch.
                    if (e.y < edge - 16 * dp) return false
                    if (closeBox.contains(e.x, e.y)) { onClose(); return true }
                    dragging = true
                    edge = (e.y - 8 * dp).coerceIn(0f, height - 32 * dp)
                }
                MotionEvent.ACTION_MOVE -> if (dragging) edge = (e.y - 8 * dp).coerceIn(0f, height - 32 * dp)
                else -> dragging = false
            }
            invalidate()
            return true
        }
    }

    private fun showCurtain() {
        lateinit var v: View
        v = CurtainView(a) { page.removeView(v); curtain = null }
        page.addView(v, full())
        curtain = v
        Toast.makeText(a, R.string.present_curtain_hint, Toast.LENGTH_SHORT).show()
    }

    // ---------- timer ----------

    private fun showTimer() {
        val t = PresentTimer(5)
        val handler = Handler(Looper.getMainLooper())
        val clock = TextView(a).apply {
            textSize = 26f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(a.getColor(R.color.kahie_on_surface))
            setPadding((10 * dp).toInt(), 0, (10 * dp).toInt(), 0)
            minWidth = (84 * dp).toInt()
            gravity = Gravity.CENTER
        }
        val start = Button(a).apply { isAllCaps = false }
        fun refresh() {
            clock.text = t.text()
            clock.setTextColor(if (t.done) Color.rgb(200, 30, 40) else a.getColor(R.color.kahie_on_surface))
            start.text = a.getString(if (t.running) R.string.present_timer_pause else R.string.present_timer_start)
            if (t.done) clock.announceForAccessibility(t.text())
        }
        lateinit var tick: Runnable
        tick = Runnable {
            if (t.tick()) beep()
            refresh()
            if (t.running) handler.postDelayed(tick, 1000)
        }
        fun small(label: String, desc: Int, act: () -> Unit) = Button(a).apply {
            text = label
            isAllCaps = false
            contentDescription = a.getString(desc)
            minWidth = (44 * dp).toInt(); minimumWidth = (44 * dp).toInt()
            setOnClickListener { act() }
        }
        val card = object : LinearLayout(a) {
            override fun onDetachedFromWindow() { handler.removeCallbacks(tick); super.onDetachedFromWindow() }
        }.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val pad = (8 * dp).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(a.getColor(R.color.kahie_surface)); cornerRadius = 16 * dp
                setStroke((1 * dp).toInt(), a.getColor(R.color.kahie_divider))
            }
            elevation = 6 * dp
        }
        start.setOnClickListener { t.toggle(); handler.removeCallbacks(tick); if (t.running) handler.postDelayed(tick, 1000); refresh() }
        card.addView(small("−", R.string.present_timer_minus) { t.addMinutes(-1); handler.removeCallbacks(tick); refresh() })
        card.addView(clock)
        card.addView(small("+", R.string.present_timer_plus) { t.addMinutes(1); handler.removeCallbacks(tick); refresh() })
        card.addView(start)
        card.addView(small("×", R.string.present_timer_close) { page.removeView(card); timer = null })
        refresh()
        page.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = (12 * dp).toInt() })
        timer = card
    }

    // ---------- replay ----------

    /** Shows the page's items again one by one, in the order they were made; the page cannot be edited meanwhile. */
    private fun showReplay() {
        val view = ink ?: return
        val keys = view.replayKeys()
        if (keys.isEmpty()) { Toast.makeText(a, R.string.present_replay_empty, Toast.LENGTH_SHORT).show(); return }
        val st = ReplayState(keys.size)
        val handler = Handler(Looper.getMainLooper())
        val count = TextView(a).apply {
            textSize = 16f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(a.getColor(R.color.kahie_on_surface))
            setPadding((8 * dp).toInt(), 0, (8 * dp).toInt(), 0)
            minWidth = (72 * dp).toInt()
            gravity = Gravity.CENTER
        }
        val play = Button(a).apply { isAllCaps = false }
        fun refresh() {
            view.replayHide(st.hiddenKeys(keys))
            count.text = "${st.shown} / ${st.total}"
            play.text = if (st.playing) "❚❚" else "▶"
            play.contentDescription = a.getString(if (st.playing) R.string.present_replay_pause else R.string.present_replay_play)
        }
        lateinit var tick: Runnable
        tick = Runnable {
            st.step()
            refresh()
            if (st.playing) handler.postDelayed(tick, 550)
        }
        fun halt() { st.pause(); handler.removeCallbacks(tick) }
        fun small(label: String, desc: Int, act: () -> Unit) = Button(a).apply {
            text = label
            isAllCaps = false
            contentDescription = a.getString(desc)
            minWidth = (44 * dp).toInt(); minimumWidth = (44 * dp).toInt()
            setOnClickListener { act() }
        }
        val card = object : LinearLayout(a) {
            override fun onDetachedFromWindow() { handler.removeCallbacks(tick); super.onDetachedFromWindow() }
        }.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val pad = (8 * dp).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(a.getColor(R.color.kahie_surface)); cornerRadius = 16 * dp
                setStroke((1 * dp).toInt(), a.getColor(R.color.kahie_divider))
            }
            elevation = 6 * dp
        }
        play.setOnClickListener {
            handler.removeCallbacks(tick)
            st.toggle()
            if (st.playing) handler.postDelayed(tick, 550)
            refresh()
        }
        card.addView(small("⏮", R.string.present_replay_restart) { halt(); st.restart(); refresh() })
        card.addView(small("◀", R.string.present_replay_prev) { halt(); st.back(); refresh() })
        card.addView(play)
        card.addView(small("▶", R.string.present_replay_next) { halt(); st.step(); refresh() })
        card.addView(count)
        card.addView(small("×", R.string.present_timer_close) { halt(); view.replayHide(null); page.removeView(replay); replay = null })
        val box = FrameLayout(a)
        // An empty layer takes every touch, so the page is not edited while it replays.
        box.addView(View(a).apply { isClickable = true }, full())
        box.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = (16 * dp).toInt() })
        page.addView(box, full())
        replay = box
        st.play()
        refresh()
        handler.postDelayed(tick, 550)
    }

    private fun beep() {
        try {
            val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 80)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 600)
            Handler(Looper.getMainLooper()).postDelayed({ tone.release() }, 1200)
        } catch (_: RuntimeException) {
            // No audio: the clock still turns red.
        }
    }
}
