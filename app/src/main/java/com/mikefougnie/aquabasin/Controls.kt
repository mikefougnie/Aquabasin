package com.mikefougnie.aquabasin

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

/**
 * PSP-style sliding nub. A light push steps, holding repeats, pushing further is faster.
 * Near the middle the thumb's landing spot is the origin, and the origin trails the thumb.
 */
@SuppressLint("ViewConstructor")
class StickView(context: Context, private val onStep: (dx: Int, dy: Int) -> Unit) : View(context) {
    private var nubX = 0f
    private var nubY = 0f
    private var originX = 0f
    private var originY = 0f
    private var push = 0f
    private var direction: Pair<Int, Int>? = null
    private val density = resources.displayMetrics.density

    private val repeat = object : Runnable {
        override fun run() {
            val d = direction ?: return
            onStep(d.first, d.second)
            postDelayed(this, if (push > .8f) 55L else 95L)
        }
    }

    init {
        contentDescription = "Slide to move the piece"
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                val inner = hypot(e.x - width / 2f, e.y - height / 2f) < width * .22f
                originX = if (inner) e.x else width / 2f
                originY = if (inner) e.y else height / 2f
                slide(e.x, e.y)
            }
            MotionEvent.ACTION_MOVE -> slide(e.x, e.y)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release()
        }
        return true
    }

    private fun slide(px: Float, py: Float) {
        val max = width * .2f
        var x = px - originX
        var y = py - originY
        val len = hypot(x, y)
        if (len > max) {
            val cut = 1 - max / len
            originX += x * cut
            originY += y * cut
            x *= max / len
            y *= max / len
        }
        nubX = x
        nubY = y
        push = hypot(x, y) / max
        invalidate()
        val ax = abs(x)
        val ay = abs(y)
        val current = direction
        val sideways = when {
            current == null -> ax > ay
            current.first != 0 -> ax * 1.25f > ay
            else -> ax > ay * 1.25f
        }
        val next = when {
            hypot(x, y) < 9 * density -> null
            sideways -> (if (x < 0) -1 else 1) to 0
            else -> 0 to (if (y < 0) -1 else 1)
        }
        if (next == current) return
        removeCallbacks(repeat)
        direction = next
        if (next != null) {
            onStep(next.first, next.second)
            postDelayed(repeat, 170L)
        }
    }

    fun release() {
        removeCallbacks(repeat)
        direction = null
        nubX = 0f
        nubY = 0f
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = width / 2f
        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(cx, cy, r,
            intArrayOf(0xff0b0d18.toInt(), 0xff0b0d18.toInt(), 0xff1d2030.toInt(), 0xff2b2f43.toInt()),
            floatArrayOf(0f, .58f, .72f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r, paint)
        val x = cx + nubX
        val y = cy + nubY
        val k = r * .58f
        paint.shader = RadialGradient(x - k * .2f, y - k * .35f, k * 1.4f,
            0xff60667e.toInt(), 0xff343a50.toInt(), Shader.TileMode.CLAMP)
        canvas.drawCircle(x, y, k, paint)
        paint.shader = null
        paint.color = 0xff8b91a8.toInt()
        val gap = 9 * density * .9f
        for (i in -6..6) for (j in -6..6) {
            if (hypot(i * gap, j * gap) < k - gap * .7f) canvas.drawCircle(x + i * gap, y + j * gap, 1.5f * density, paint)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3 * density
        paint.color = 0xff6c728a.toInt()
        canvas.drawCircle(x, y, k, paint)
        paint.style = Paint.Style.FILL
    }
}

/** Round action button with an icon: a drop arrow or a rotate arrow. */
@SuppressLint("ViewConstructor")
class RoundButton(
    context: Context,
    private val fill: Int,
    private val rim: Int,
    private val shade: Int,
    private val isDrop: Boolean,
    private val onPress: (down: Boolean) -> Unit
) : View(context) {
    private var down = false
    private val path = Path()

    init {
        contentDescription = if (isDrop) "Hold to drop" else "Rotate"
        isFocusable = true
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> set(true)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> set(false)
        }
        return true
    }

    private fun set(value: Boolean) {
        if (down == value) return
        down = value
        invalidate()
        onPress(value)
    }

    fun release() = set(false)

    override fun onDraw(canvas: Canvas) {
        val density = resources.displayMetrics.density
        val lift = 4 * density
        val r = width / 2f - density
        val cx = width / 2f
        val cy = width / 2f + if (down) lift * .75f else 0f
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = shade
        canvas.drawCircle(cx, width / 2f + lift, r, paint)
        paint.color = fill
        canvas.drawCircle(cx, cy, r, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2 * density
        paint.color = rim
        canvas.drawCircle(cx, cy, r, paint)

        val s = width * .52f / 24f
        paint.color = Color.WHITE
        paint.strokeWidth = 2.8f * s
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        canvas.save()
        canvas.translate(cx - 12 * s, cy - 12 * s)
        canvas.scale(s, s)
        paint.strokeWidth = 2.8f
        path.reset()
        if (isDrop) {
            path.moveTo(12f, 3f); path.lineTo(12f, 15f)
            path.moveTo(6.5f, 10f); path.lineTo(12f, 15.5f); path.lineTo(17.5f, 10f)
            path.moveTo(5f, 21f); path.lineTo(19f, 21f)
        } else {
            path.addArc(RectF(4f, 4f, 20f, 20f), 0f, 313f)
            path.moveTo(18.5f, 2.5f); path.lineTo(18.5f, 7.1f); path.lineTo(13.9f, 7.1f)
        }
        canvas.drawPath(path, paint)
        canvas.restore()
        paint.style = Paint.Style.FILL
    }
}

/** Holds the two buttons on a slant inside a recessed oval, like a handheld. */
@SuppressLint("ViewConstructor")
class ButtonDeck(context: Context, private val size: Int, val rotate: View, val drop: View) : ViewGroup(context) {
    private val density = resources.displayMetrics.density
    private val gap = (18 * density).toInt()
    private val lift = (4 * density).toInt()

    init {
        setWillNotDraw(false)
        clipChildren = false
        addView(rotate)
        addView(drop)
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val child = MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY)
        val tall = MeasureSpec.makeMeasureSpec(size + lift, MeasureSpec.EXACTLY)
        rotate.measure(child, tall)
        drop.measure(child, tall)
        setMeasuredDimension(size * 2 + gap, (size * 1.45f).toInt() + lift)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val low = (size * .45f).toInt()
        rotate.layout(0, low, size, low + size + lift)
        drop.layout(size + gap, 0, size * 2 + gap, size + lift)
    }

    override fun onDraw(canvas: Canvas) {
        val w = size * 2 + 32 * density
        val h = size + 12 * density
        canvas.save()
        canvas.translate(width / 2f, (height - lift) / 2f)
        canvas.rotate(-20f)
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = 0x61080a1a
        canvas.drawRoundRect(-w / 2, -h / 2, w / 2, h / 2, h / 2, h / 2, paint)
        canvas.restore()
    }
}

/** Speaker slots in the lower corner. */
class GrilleView(context: Context) : View(context) {
    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = 0x73080a1a
        for (i in 0 until 5) {
            canvas.save()
            canvas.translate(width - (16 + i * 12) * d, height / 2f)
            canvas.rotate(-28f)
            canvas.drawRoundRect(-2.5f * d, -8 * d, 2.5f * d, 8 * d, 3 * d, 3 * d, paint)
            canvas.restore()
        }
    }
}

/** Light rain over the whole screen. Off when the phone has animations turned off. */
class RainView(context: Context) : View(context) {
    private class Drop(var x: Float, var y: Float, val z: Float)
    private val drops = List(90) { Drop(Random.nextFloat() * 1.2f, Random.nextFloat(), .4f + Random.nextFloat() * .6f) }
    private var last = 0L
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    override fun onDraw(canvas: Canvas) {
        if (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) return
        val now = System.nanoTime()
        val dt = if (last == 0L) .016f else minOf(.05f, (now - last) / 1e9f)
        last = now
        val d = resources.displayMetrics.density
        for (drop in drops) {
            drop.y += dt * (.7f + drop.z * .7f)
            drop.x -= dt * .12f * drop.z
            if (drop.y > 1.05f) {
                drop.y = -.05f
                drop.x = Random.nextFloat() * 1.2f
            }
            val x = drop.x * width
            val y = drop.y * height
            val len = (8 + drop.z * 14) * d
            line.color = Color.argb(((.12f + drop.z * .22f) * 255).toInt(), 200, 225, 255)
            line.strokeWidth = drop.z * 1.3f * d
            canvas.drawLine(x, y, x - len * .16f, y + len, line)
        }
        postInvalidateOnAnimation()
    }
}
