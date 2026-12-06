package com.nihal.lockfeed

import android.app.Service
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.flutter.embedding.android.FlutterTextureView
import io.flutter.embedding.android.FlutterView
import io.flutter.embedding.engine.renderer.FlutterUiDisplayListener
import java.lang.ref.WeakReference

/**
 * The LockFeed buddy: our own padlock character. Mood 0 happy, 1 unsure, 2 sleepy, 3 dizzy, 4 proud (took a
 * break), 5 alarmed (a lot of reels), 6 burned out (hundreds of reels in a day).
 */
object Buddy {
    fun mood(count: Int, proud: Boolean, minutes: Boolean = false): Int = if (minutes) when {
        proud -> 4
        count <= 10 -> 0
        count <= 20 -> 1
        count <= 45 -> 2
        count <= 60 -> 3
        count <= 120 -> 5
        else -> 6
    } else when {
        proud -> 4
        count <= 15 -> 0
        count <= 40 -> 1
        count <= 80 -> 2
        count <= 150 -> 3
        count <= 400 -> 5
        else -> 6
    }

    /** Short text for the counter pill: the pill has a fixed size, so this must stay brief. */
    fun pillLine(count: Int, mood: Int): String =
        if (mood == 4) "Nice break! $count" else if (count == 1) "1 reel" else "$count reels"

    fun line(count: Int, mood: Int): String = when (mood) {
        4 -> "Nice break! $count today"
        0 -> "$count reels today"
        1 -> "$count reels · still fun?"
        2 -> "$count reels · eyes tired?"
        else -> "$count reels · time for a break"
    }

    private val INK = Color.parseColor("#1D1B17")
    private val YELLOW = Color.parseColor("#F6C834")
    private val YELLOW_DARK = Color.parseColor("#E2A818")
    private val YELLOW_LIGHT = Color.parseColor("#FFE682")
    private val CHEEK = Color.parseColor("#F08060")

    private fun paint(color: Int, stroke: Float = 0f, round: Boolean = true) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        if (stroke > 0f) {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            if (round) { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        }
    }

    private fun polyline(pts: List<Pair<Float, Float>>): Path = Path().apply {
        moveTo(pts[0].first, pts[0].second)
        for (i in 1 until pts.size) lineTo(pts[i].first, pts[i].second)
    }

    /** Polygon with rounded corners (quadratic curves through each vertex). */
    private fun roundedPoly(pts: List<Pair<Float, Float>>, rr: Float): Path {
        val path = Path()
        val n = pts.size
        for (i in 0 until n) {
            val p0 = pts[(i + n - 1) % n]
            val p1 = pts[i]
            val p2 = pts[(i + 1) % n]
            val v1x = p0.first - p1.first
            val v1y = p0.second - p1.second
            val v2x = p2.first - p1.first
            val v2y = p2.second - p1.second
            val l1 = Math.hypot(v1x.toDouble(), v1y.toDouble()).toFloat()
            val l2 = Math.hypot(v2x.toDouble(), v2y.toDouble()).toFloat()
            val k = minOf(rr, l1 / 2, l2 / 2)
            val ax = p1.first + v1x / l1 * k
            val ay = p1.second + v1y / l1 * k
            val bx = p1.first + v2x / l2 * k
            val by = p1.second + v2y / l2 * k
            if (i == 0) path.moveTo(ax, ay) else path.lineTo(ax, ay)
            path.quadTo(p1.first, p1.second, bx, by)
        }
        path.close()
        return path
    }

    /**
     * Draws the buddy inside [box]: a chunky yellow padlock with a face, in the same hand-drawn family as
     * the app icon. Moods: 0 happy, 1 unsure, 2 sleepy, 3 overwhelmed (swirly eyes), 4 proud, 5 alarmed, 6 burned out.
     * [outline] lightens the dark outline for dark backgrounds. Same geometry as lib/ui/buddy.dart.
     */
    fun draw(c: Canvas, box: RectF, mood: Int, outline: Int? = null) {
        val rim = outline ?: INK
        c.save()
        c.translate(box.left, box.top)
        c.scale(box.width(), box.width())
        c.rotate(-4f, 0.5f, 0.5f)

        // ground shadow
        c.drawOval(RectF(0.16f, 0.93f, 0.84f, 0.99f), paint(Color.argb(46, 29, 27, 23)))

        // shackle: thick dark U with a soft shine
        val shackle = Path().apply {
            moveTo(0.30f, 0.48f); lineTo(0.30f, 0.25f)
            arcTo(RectF(0.30f, 0.05f, 0.70f, 0.45f), 180f, 180f, false)
            lineTo(0.70f, 0.48f)
        }
        c.drawPath(shackle, paint(rim, 0.125f))
        c.drawArc(RectF(0.30f, 0.05f, 0.70f, 0.45f), 200f, 50f, false, paint(Color.parseColor("#5C564C"), 0.028f))

        // body
        val body = roundedPoly(listOf(0.14f to 0.37f, 0.86f to 0.37f, 0.87f to 0.955f, 0.13f to 0.955f), 0.12f)
        c.drawPath(body, paint(YELLOW))
        c.save()
        c.clipPath(body)
        c.drawPath(polyline(listOf(0.30f to 0.975f, 0.88f to 0.62f, 0.88f to 0.975f)).apply { close() }, paint(YELLOW_DARK))
        c.drawOval(RectF(0.15f, 0.43f, 0.46f, 0.50f), paint(YELLOW_LIGHT))
        c.restore()
        c.drawPath(body, paint(rim, 0.06f))

        // cheeks
        val cheek = paint(CHEEK).apply { alpha = if (mood == 4) 200 else 150 }
        c.drawOval(RectF(0.227f, 0.708f, 0.323f, 0.772f), cheek)
        c.drawOval(RectF(0.677f, 0.708f, 0.773f, 0.772f), cheek)

        val ey = 0.655f
        val exl = 0.37f
        val exr = 0.63f
        val my = 0.78f
        val ink = paint(INK)

        fun openEye(x: Float, dx: Float = 0f, dy: Float = 0f) {
            c.drawOval(RectF(x + dx - 0.052f, ey + dy - 0.078f, x + dx + 0.052f, ey + dy + 0.078f), ink)
            c.drawCircle(x + dx - 0.014f, ey + dy - 0.03f, 0.014f, paint(Color.WHITE))
        }
        fun spiral(x: Float, y: Float, r: Float): Path {
            val pts = (0..40).map { i ->
                val t = i / 40f
                val a = 2.2f * 2f * Math.PI.toFloat() * t
                (x + r * t * Math.cos(a.toDouble()).toFloat()) to (y + r * t * Math.sin(a.toDouble()).toFloat())
            }
            return polyline(pts)
        }

        when (mood) {
            0 -> { // happy
                openEye(exl); openEye(exr)
                c.drawArc(RectF(0.415f, 0.68f, 0.585f, 0.82f), 20f, 140f, false, paint(INK, 0.032f))
            }
            1 -> { // unsure
                openEye(exl, 0.008f, -0.004f); openEye(exr, 0.008f, -0.004f)
                c.drawPath(polyline(listOf((exl - 0.045f) to (ey - 0.12f), (exl + 0.045f) to (ey - 0.125f))), paint(INK, 0.026f))
                c.drawPath(polyline(listOf((exr - 0.045f) to (ey - 0.135f), (exr + 0.045f) to (ey - 0.11f))), paint(INK, 0.026f))
                c.drawPath(polyline(listOf(0.43f to my, 0.5f to (my + 0.008f), 0.57f to (my - 0.01f))), paint(INK, 0.03f))
            }
            2 -> { // sleepy
                for (x in listOf(exl, exr)) {
                    c.drawOval(RectF(x - 0.052f, ey - 0.078f, x + 0.052f, ey + 0.078f), ink)
                    c.drawArc(RectF(x - 0.055f, ey - 0.081f, x + 0.055f, ey + 0.081f), 180f, 180f, true, paint(YELLOW_DARK))
                    c.drawPath(polyline(listOf((x - 0.064f) to (ey - 0.002f), (x + 0.064f) to (ey - 0.002f))), paint(INK, 0.03f))
                }
                c.drawOval(RectF(0.455f, 0.755f, 0.545f, 0.825f), paint(INK, 0.026f))
                for ((zx, zy, zs) in listOf(Triple(0.80f, 0.30f, 0.07f), Triple(0.88f, 0.20f, 0.05f))) {
                    c.drawPath(polyline(listOf((zx - zs) to (zy - zs), (zx + zs) to (zy - zs), (zx - zs) to (zy + zs), (zx + zs) to (zy + zs))), paint(rim, 0.022f))
                }
            }
            3 -> { // overwhelmed
                c.drawPath(spiral(exl, ey, 0.062f), paint(INK, 0.024f))
                c.drawPath(spiral(exr, ey, 0.062f), paint(INK, 0.024f))
                c.drawPath(polyline(listOf(0.42f to my, 0.46f to (my - 0.018f), 0.5f to my, 0.54f to (my - 0.018f), 0.58f to my)), paint(INK, 0.028f))
                val drop = paint(Color.rgb(120, 200, 255))
                c.drawPath(polyline(listOf(0.83f to 0.42f, 0.785f to 0.52f, 0.875f to 0.52f)).apply { close() }, drop)
                c.drawCircle(0.83f, 0.52f, 0.045f, drop)
                c.drawCircle(0.818f, 0.512f, 0.012f, paint(Color.WHITE))
            }
            5 -> { // alarmed: wide eyes, worried brows, open mouth, sweat
                for (x in listOf(exl, exr)) {
                    c.drawOval(RectF(x - 0.062f, ey - 0.09f, x + 0.062f, ey + 0.09f), ink)
                    c.drawCircle(x - 0.016f, ey - 0.036f, 0.016f, paint(Color.WHITE))
                }
                c.drawPath(polyline(listOf((exl - 0.055f) to (ey - 0.12f), (exl + 0.045f) to (ey - 0.175f))), paint(INK, 0.026f))
                c.drawPath(polyline(listOf((exr - 0.045f) to (ey - 0.175f), (exr + 0.055f) to (ey - 0.12f))), paint(INK, 0.026f))
                c.drawOval(RectF(0.465f, 0.76f, 0.535f, 0.835f), ink)
                val drop = paint(Color.rgb(120, 200, 255))
                c.drawPath(polyline(listOf(0.83f to 0.42f, 0.785f to 0.52f, 0.875f to 0.52f)).apply { close() }, drop)
                c.drawCircle(0.83f, 0.52f, 0.045f, drop)
                c.drawCircle(0.818f, 0.512f, 0.012f, paint(Color.WHITE))
            }
            6 -> { // burned out: X eyes, flat mouth, tongue
                for (x in listOf(exl, exr)) {
                    c.drawPath(polyline(listOf((x - 0.05f) to (ey - 0.05f), (x + 0.05f) to (ey + 0.05f))), paint(INK, 0.032f))
                    c.drawPath(polyline(listOf((x + 0.05f) to (ey - 0.05f), (x - 0.05f) to (ey + 0.05f))), paint(INK, 0.032f))
                }
                c.drawOval(RectF(0.47f, 0.795f, 0.55f, 0.875f), paint(Color.rgb(238, 120, 110)))
                c.drawPath(polyline(listOf(0.41f to my, 0.59f to my)), paint(INK, 0.032f))
                for ((zx, zy, zs) in listOf(Triple(0.80f, 0.30f, 0.07f), Triple(0.88f, 0.20f, 0.05f))) {
                    c.drawPath(polyline(listOf((zx - zs) to (zy - zs), (zx + zs) to (zy - zs), (zx - zs) to (zy + zs), (zx + zs) to (zy + zs))), paint(rim, 0.022f))
                }
            }
            else -> { // proud
                for (x in listOf(exl, exr)) c.drawArc(RectF(x - 0.05f, ey - 0.03f, x + 0.05f, ey + 0.09f), 200f, 140f, false, paint(INK, 0.03f))
                val smile = Path().apply { arcTo(RectF(0.405f, 0.64f, 0.595f, 0.83f), 10f, 160f, true); close() }
                c.drawPath(smile, ink)
                c.drawOval(RectF(0.46f, 0.788f, 0.54f, 0.836f), paint(Color.rgb(238, 120, 110)))
                for ((sx, sy, sz) in listOf(Triple(0.14f, 0.30f, 0.06f), Triple(0.88f, 0.34f, 0.045f))) {
                    c.drawPath(polyline(listOf(sx to (sy - sz), sx to (sy + sz))), paint(rim, 0.024f))
                    c.drawPath(polyline(listOf((sx - sz) to sy, (sx + sz) to sy)), paint(rim, 0.024f))
                }
            }
        }
        c.restore()
    }
}

/**
 * The Reels counter: a small bubble (Buddy + number) with a see-through background, so you can still read
 * what's behind it. Touch and hold, then drag, to move it (the spot is remembered). A single tap does
 * nothing, so it can't vanish by accident. At milestones Buddy says something in a small cloud next to it.
 */

/** Window type for our overlays: the "display over other apps" layer. */
@Suppress("UNUSED_PARAMETER")
internal fun overlayType(service: Service): Int = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

internal fun goHome(service: Service) {
    try {
        service.startActivity(
            android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: Exception) {
    }
}

/** How long Buddy's speech cloud stays up. */
private const val CLOUD_MS = 9_000L

class IslandOverlay(private val service: Service) {
    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private val store = LockStore.get(service)
    private var view: IslandView? = null
    private var params: WindowManager.LayoutParams? = null
    private var cloudView: TextView? = null
    private var lastCount = 0
    private var lastMinutes = false
    private var proudUntil = 0L
    private val removeNow = Runnable { removeView() }
    private val cloudOff = Runnable { removeCloud() }
    private val calm = Runnable {
        proudUntil = 0L
        view?.update(lastCount, Buddy.mood(lastCount, false, lastMinutes), lastMinutes)
    }

    /** True while the bubble is on screen (or about to be removed). */
    val visible: Boolean get() = view != null

    /** Shows (or updates) the bubble. Calling with nothing changed does nothing, so it can't flicker. */
    fun show(count: Int, proud: Boolean, minutes: Boolean = false) {
        handler.removeCallbacks(removeNow)
        lastCount = count
        lastMinutes = minutes
        if (proud) {
            proudUntil = System.currentTimeMillis() + 4000
            handler.removeCallbacks(calm)
            handler.postDelayed(calm, 4000)
        }
        val mood = Buddy.mood(count, proud || System.currentTimeMillis() < proudUntil, minutes)
        val existing = view
        if (existing != null) {
            existing.update(count, mood, minutes)
            return
        }
        val iv = IslandView(service) { x, y -> onMoved(x, y) }
        iv.update(count, mood, minutes)
        val d = service.resources.displayMetrics
        val w = (IslandView.WIDTH_DP * d.density).toInt()
        val h = (IslandView.HEIGHT_DP * d.density).toInt()
        val lp = WindowManager.LayoutParams(
            w,
            h,
            overlayType(service),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            // The saved spot may be from another orientation or display size: keep it on screen.
            // Default spot: left edge, a third of the way down, clear of the apps' top bars and buttons
            // (Buddy now stays on screen, so he must not sit on controls people tap).
            x = if (store.pillX >= 0) store.pillX.coerceIn(0, maxOf(0, d.widthPixels - w)) else (8 * d.density).toInt()
            y = if (store.pillY >= 0) store.pillY.coerceIn(0, maxOf(0, d.heightPixels - h)) else (d.heightPixels * 0.36).toInt()
        }
        try {
            wm.addView(iv, lp)
            view = iv
            params = lp
        } catch (_: Exception) {
        }
    }

    /** Buddy says [text] in a small cloud next to the bubble for a few seconds (never takes touches). */
    fun cloud(text: String) {
        val lp = params ?: return
        if (view == null) return
        removeCloud()
        val d = service.resources.displayMetrics
        val dp = d.density
        val tv = TextView(service).apply {
            this.text = text
            setTextColor(Color.parseColor("#1D1B17"))
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
            maxWidth = (d.widthPixels * 0.72f).toInt()
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FFF9E6"))
                cornerRadius = 18 * dp
                setStroke((2 * dp).toInt().coerceAtLeast(2), Color.parseColor("#1D1B17"))
            }
        }
        tv.measure(
            View.MeasureSpec.makeMeasureSpec((d.widthPixels * 0.72f).toInt(), View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val cw = tv.measuredWidth
        val ch = tv.measuredHeight
        val margin = (8 * dp).toInt()
        // Where the bubble is really drawn (the system may offset the window, e.g. for the status bar).
        val loc = IntArray(2)
        view?.getLocationOnScreen(loc)
        val pillX = if (loc[0] != 0 || loc[1] != 0) loc[0] else lp.x
        val pillY = if (loc[0] != 0 || loc[1] != 0) loc[1] else lp.y
        val below = pillY < d.heightPixels / 2
        val wlp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(service),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (pillX + lp.width / 2 - cw / 2).coerceIn(margin, maxOf(margin, d.widthPixels - cw - margin))
            y = (if (below) pillY + lp.height + margin else pillY - ch - margin).coerceAtLeast(0)
        }
        try {
            wm.addView(tv, wlp)
            cloudView = tv
            handler.postDelayed(cloudOff, CLOUD_MS)
        } catch (_: Exception) {
        }
    }

    private fun removeCloud() {
        handler.removeCallbacks(cloudOff)
        val v = cloudView ?: return
        cloudView = null
        quietly("removeView") { wm.removeView(v) }
    }

    private fun onMoved(x: Int, y: Int) {
        val v = view ?: return
        val lp = params ?: return
        val d = service.resources.displayMetrics
        lp.x = x.coerceIn(0, d.widthPixels - lp.width)
        lp.y = y.coerceIn(0, d.heightPixels - lp.height)
        quietly("updateViewLayout") { wm.updateViewLayout(v, lp) }
        store.pillX = lp.x
        store.pillY = lp.y
        removeCloud()
    }

    /** Hides the bubble. Unless [immediate], waits a moment so a quick hide-then-show doesn't flash. */
    fun dismiss(immediate: Boolean = false) {
        handler.removeCallbacks(calm)
        handler.removeCallbacks(removeNow)
        if (immediate) removeView() else handler.postDelayed(removeNow, 600)
    }

    /** Removed at once (no fade): a fade left a second bubble on screen if one was shown meanwhile. */
    private fun removeView() {
        removeCloud()
        val v = view ?: return
        view = null
        params = null
        quietly("removeView") { wm.removeView(v) }
    }
}

private class IslandView(context: Context, private val onMove: (Int, Int) -> Unit) : View(context) {
    companion object {
        const val HEIGHT_DP = 46
        const val WIDTH_DP = 118
        private const val HOLD_MS = 350L
    }

    private val d = context.resources.displayMetrics.density
    private val slop = 8 * d

    // Dark and nearly solid with a yellow rim, so it's easy to notice over any video.
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(238, 21, 19, 16) }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2f * d; color = Color.parseColor("#F6C834")
    }
    private val num = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFF6DC"); textSize = 21f * d; typeface = Typeface.DEFAULT_BOLD
        setShadowLayer(2.5f * d, 0f, 0f, Color.argb(200, 0, 0, 0))
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E2D8BE"); textSize = 10.5f * d; typeface = Typeface.DEFAULT_BOLD
        setShadowLayer(2f * d, 0f, 0f, Color.argb(200, 0, 0, 0))
    }
    private var count = -1
    private var mood = -1
    private var startX = 0f
    private var startY = 0f
    private var startLx = 0
    private var startLy = 0
    private var moving = false
    private val startMove = Runnable {
        moving = true
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        animate().scaleX(1.1f).scaleY(1.1f).setDuration(120).start()
    }

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null) // text shadows need software drawing; the view is tiny
    }

    /** Redraws only if something changed. Never changes the view's size. */
    private var minutes = false

    fun update(c: Int, m: Int, mins: Boolean = false) {
        if (c == count && m == mood && mins == minutes) return
        count = c
        mood = m
        minutes = mins
        var size = 21f * d
        num.textSize = size
        val room = (WIDTH_DP - 52 - 10) * d
        while (num.measureText(count.toString()) > room && size > 13f * d) {
            size -= 0.5f * d
            num.textSize = size
        }
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension((WIDTH_DP * d).toInt(), (HEIGHT_DP * d).toInt())
    }

    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        c.drawRoundRect(RectF(0f, 0f, width.toFloat(), h), h / 2, h / 2, bg)
        val r = rim.strokeWidth / 2
        c.drawRoundRect(RectF(r, r, width - r, h - r), h / 2 - r, h / 2 - r, rim)
        Buddy.draw(c, RectF(7 * d, 3 * d, 47 * d, 43 * d), mood.coerceAtLeast(0), outline = Color.parseColor("#F3ECD8"))
        c.drawText(count.coerceAtLeast(0).toString(), 52 * d, h / 2 + 2 * d, num)
        c.drawText(if (minutes) "min today" else if (count == 1) "reel" else "reels", 52 * d, h / 2 + 14 * d, label)
    }

    /** Drag to move (straight away, or after touching and holding). A short tap does nothing. */
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val lp = layoutParams as? WindowManager.LayoutParams ?: return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = e.rawX; startY = e.rawY; startLx = lp.x; startLy = lp.y; moving = false
                postDelayed(startMove, HOLD_MS)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - startX
                val dy = e.rawY - startY
                if (!moving && Math.hypot(dx.toDouble(), dy.toDouble()) > slop) {
                    // A plain drag moves it too: waiting for a long press felt like it was stuck.
                    removeCallbacks(startMove)
                    moving = true
                }
                if (moving) onMove(startLx + dx.toInt(), startLy + dy.toInt())
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(startMove)
                if (moving) animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                moving = false
            }
        }
        return true
    }
}

/**
 * Backup gate for phones that stop apps opening screens from the background (MIUI, ColorOS, realme and
 * others). If the quiz screen doesn't appear, the same quiz runs right here in an overlay window, using
 * the already-running quiz engine, so the locked app can always be unlocked by answering. Once a phone
 * needed this, it is used straight away next time (no failed attempt first).
 */
class BlockOverlay(
    private val service: Service,
    /** The overlay quiz drew nothing in time (called with the guarded package). */
    private val onBroken: (String) -> Unit = {},
    /** Ownership or a first frame changed. Called after [pkg] and [drawn] are updated. */
    private val onCoverChanged: () -> Unit = {},
) {
    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var view: FlutterView? = null
    private var root: View? = null
    private var loading: View? = null
    private var firstFrame = false
    var pkg: String? = null
        private set

    /** Flutter has drawn into this overlay. A native cover has no frame, so this stays false. */
    val drawn: Boolean get() = firstFrame

    val showing: Boolean get() = root != null

    private val frameListener = object : FlutterUiDisplayListener {
        override fun onFlutterUiDisplayed() {
            if (firstFrame) return
            firstFrame = true
            loading?.visibility = View.GONE
            LockStore.get(service).overlayMisses = 0
            onCoverChanged()
        }

        override fun onFlutterUiNoLongerDisplayed() {}
    }

    /** No Flutter frame yet: this phone can't draw the overlay quiz (it would stay an empty screen). */
    private val frameCheck = Runnable {
        val p = pkg ?: return@Runnable
        if (firstFrame || view == null) return@Runnable
        val store = LockStore.get(service)
        store.overlayMisses = store.overlayMisses + 1
        if (store.overlayMisses >= 2) store.overlayBroken = true
        dismiss()
        onBroken(p)
    }

    private fun night(): Boolean =
        (service.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** (background, text) in the app's paper/ink colours. */
    private fun colors(): Pair<Int, Int> =
        if (night()) Color.parseColor("#151310") to Color.parseColor("#F3ECD8")
        else Color.parseColor("#F6F0E1") to Color.parseColor("#1D1B17")

    private fun params() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        overlayType(service),
        // Windows added by a service aren't hardware accelerated unless asked; Flutter's texture needs it.
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.OPAQUE,
    )

    fun show(pkg: String, label: String) {
        if (root != null && this.pkg == pkg) return
        dismiss()
        // No engine, no overlay quiz. The plain cover needs neither, so the app is still locked (see below).
        val engine = try {
            LockEngine.ensure(service)
        } catch (e: Throwable) {
            lockError("Starting the quiz engine", e)
            null
        }
        if (engine == null) {
            showNative(pkg, label)
            // showNative changed who owns the cover, and dismiss() above said nobody did. Tell the service.
            onCoverChanged()
            return
        }
        LockActivity.target = pkg
        // The quiz may already be on its way for this app; the Dart side ignores a repeat for the same app.
        LockEngine.notifyTarget(pkg, label)
        val (bg, fg) = colors()
        // Behind the quiz: a themed "loading" screen, so a slow first frame is never an empty black window.
        val box = FrameLayout(service).apply { setBackgroundColor(bg) }
        val wait = TextView(service).apply {
            text = "Loading your question…"
            setTextColor(fg)
            textSize = 16f
            gravity = Gravity.CENTER
        }
        box.addView(wait, FrameLayout.LayoutParams(-1, -1))
        val fv = FlutterView(service, FlutterTextureView(service))
        box.addView(fv, FrameLayout.LayoutParams(-1, -1))
        try {
            wm.addView(box, params())
            firstFrame = false
            // Set before attach: a first frame during attach must already name this app.
            this.pkg = pkg
            fv.addOnFirstFrameRenderedListener(frameListener)
            fv.attachToFlutterEngine(engine)
            engine.lifecycleChannel.appIsResumed()
            view = fv
            root = box
            loading = wait
            active = WeakReference(this)
            handler.postDelayed(frameCheck, 5000)
        } catch (e: Throwable) {
            lockError("Showing the overlay quiz", e)
            quietly("removeView") { wm.removeView(box) }
            root = null
            view = null
            firstFrame = false
            this.pkg = null
            // Nothing was drawn: the app underneath is open, so cover it with the plain screen. If that fails
            // too there is no third path, and the used time stays cut as it is now.
            showNative(pkg, label)
            onCoverChanged()
        }
    }

    /**
     * Last resort when neither the quiz screen nor the overlay quiz works on this phone: a plain native
     * cover. "Answer a question" opens the quiz screen from a tap (allowed even where background starts
     * are blocked); "Go home" leaves.
     */
    fun showNative(pkg: String, label: String) {
        if (root != null && this.pkg == pkg) return
        dismiss()
        val (bg, fg) = colors()
        val d = service.resources.displayMetrics.density
        val col = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(bg)
            setPadding((32 * d).toInt(), 0, (32 * d).toInt(), 0)
        }
        fun text(t: String, size: Float, bold: Boolean) = TextView(service).apply {
            text = t
            setTextColor(fg)
            textSize = size
            gravity = Gravity.CENTER
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, (14 * d).toInt())
        }
        fun button(t: String, primary: Boolean, onTap: () -> Unit) = TextView(service).apply {
            text = t
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(if (primary) Color.parseColor("#1D1B17") else fg)
            background = GradientDrawable().apply {
                cornerRadius = 18 * d
                setColor(if (primary) Color.parseColor("#F6C834") else Color.TRANSPARENT)
                setStroke((2 * d).toInt(), if (primary) Color.parseColor("#1D1B17") else fg)
            }
            setPadding(0, (16 * d).toInt(), 0, (16 * d).toInt())
            setOnClickListener { onTap() }
        }
        col.addView(text("$label is locked", 24f, true))
        col.addView(text("Answer one quick question to open it.", 16f, false))
        col.addView(button("Answer a question", true) {
            dismiss()
            quietlyAny("show") { LockActivity.show(service, pkg) }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (12 * d).toInt() })
        col.addView(button("Go home", false) {
            dismiss()
            goHome(service)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (12 * d).toInt() })
        try {
            wm.addView(col, params())
            root = col
            this.pkg = pkg
            active = WeakReference(this)
        } catch (e: Throwable) {
            // The last cover: when this fails the locked app stays open, so it must not fail silently.
            lockError("Showing the plain cover", e)
            root = null
            this.pkg = null
        }
    }

    /** Draw again after another screen borrowed the quiz engine (a late quiz screen we closed). */
    fun reattach() {
        val v = view ?: return
        val engine = try { LockEngine.ensure(service) } catch (_: Throwable) { return }
        try {
            v.detachFromFlutterEngine()
            v.attachToFlutterEngine(engine)
            engine.lifecycleChannel.appIsResumed()
            v.requestLayout()
        } catch (_: Throwable) {
        }
    }

    fun dismiss() {
        handler.removeCallbacks(frameCheck)
        val r = root ?: return
        val v = view
        root = null
        view = null
        loading = null
        pkg = null
        firstFrame = false
        if (v != null) {
            quietlyAny("removeOnFirstFrameRenderedListener") { v.removeOnFirstFrameRenderedListener(frameListener) }
            // Tell the quiz it went away (Home, another app): it pauses the clock and counts the exit.
            quietlyAny("appIsPaused") { v.attachedFlutterEngine?.lifecycleChannel?.appIsPaused() }
            quietlyAny("detachFromFlutterEngine") { v.detachFromFlutterEngine() }
        }
        quietly("removeView") { wm.removeView(r) }
        // At this instant, not on the next poll. A later poll would treat use after dismissal as quiz time.
        onCoverChanged()
    }

    companion object {
        private var active: WeakReference<BlockOverlay>? = null

        /** The overlay quiz is on screen. The plain native cover does not count: it owns no Flutter view. */
        val isShowing: Boolean get() = active?.get()?.let { it.showing && it.view != null } == true

        /** The quiz finished (answered, or "not now"): take the overlay down. */
        fun closeActive() {
            active?.get()?.dismiss()
        }

        fun reattachActive() {
            active?.get()?.reattach()
        }
    }
}
