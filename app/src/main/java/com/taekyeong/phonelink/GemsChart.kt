package com.taekyeong.phonelink

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import kotlin.math.roundToInt

/** 입력 순서대로 그린다. 날짜 사이의 휴장일은 가격을 보간하지 않는다. */
internal class GemsChart(
    context: Context,
    private val values: List<Double>,
    private val ink: Int,
    description: String,
    private val bars: Boolean = false,
    private val onPick: ((Int) -> Unit)? = null,
    private val areaAlpha: Int = 0x4f
) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val low = minOf(values.min(), if (bars) 0.0 else values.min())
    private val high = maxOf(values.max(), if (bars) 0.0 else values.max())
    private val edge = (if (onPick == null) 3 else 8) * d
    private var selected = values.lastIndex
    private var downX = 0f
    private var downY = 0f
    private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop

    init {
        contentDescription = description
        isClickable = onPick != null
        isFocusable = isClickable
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 2 * edge || height <= 2 * edge) return
        val span = width - 2 * edge
        val step = span / (if (bars) values.size else values.lastIndex.coerceAtLeast(1))
        fun x(i: Int) = edge + (if (bars) i + .5f else i.toFloat()) * step
        fun y(v: Double) = if (high == low) height / 2f else
            edge + ((high - v) / (high - low)).toFloat() * (height - 2 * edge)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = d
        paint.color = 0x2694a3b8
        if (onPick != null) {
            for (i in 0..3) {
                val top = edge + (height - edge * 2) * i / 3
                canvas.drawLine(edge, top, width - edge, top, paint)
            }
        }
        if (bars) {
            val zero = y(0.0)
            paint.color = 0xff94a3b8.toInt()
            canvas.drawLine(edge, zero, width - edge, zero, paint)
            paint.style = Paint.Style.FILL
            val r = minOf(12 * d, step * .36f)
            values.forEachIndexed { i, v ->
                paint.color = if (v >= 0) 0xffe04055.toInt() else 0xff2863dc.toInt()
                paint.alpha = if (i == selected) 255 else 165
                canvas.drawRoundRect(x(i) - r, minOf(zero, y(v)), x(i) + r, maxOf(zero, y(v)), d, d, paint)
            }
        } else {
            path.reset()
            path.moveTo(x(0), y(values.first()))
            for (i in 1..values.lastIndex) path.lineTo(x(i), y(values[i]))
            paint.color = ink
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeWidth = (if (onPick == null) 1.6f else 2.3f) * d
            canvas.drawPath(path, paint)
            path.lineTo(x(values.lastIndex), height.toFloat())
            path.lineTo(x(0), height.toFloat())
            path.close()
            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), (ink and 0x00ffffff) or (areaAlpha shl 24), ink and 0x00ffffff, Shader.TileMode.CLAMP)
            canvas.drawPath(path, paint)
            paint.shader = null
            paint.color = ink
            if (onPick != null) {
                paint.alpha = 108
                paint.strokeWidth = d
                canvas.drawLine(x(selected), edge, x(selected), height - edge, paint)
                paint.alpha = 255
                canvas.drawCircle(x(selected), y(values[selected]), 5 * d, paint)
                paint.color = Color.WHITE
            }
            canvas.drawCircle(x(selected), y(values[selected]), 2.5f * d, paint)
        }
    }

    private fun pick(x: Float) {
        val fraction = ((x - edge) / (width - 2 * edge).coerceAtLeast(1f)).coerceIn(0f, 1f)
        selected = (if (bars) (fraction * values.size).toInt() else
            (fraction * values.lastIndex).roundToInt()).coerceIn(values.indices)
        onPick?.invoke(selected)
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (onPick == null) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = kotlin.math.abs(event.x - downX)
                if (dx > slop && dx > kotlin.math.abs(event.y - downY)) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    pick(event.x)
                }
            }
            MotionEvent.ACTION_UP -> {
                pick(event.x)
                super.performClick()
                parent?.requestDisallowInterceptTouchEvent(false)
            }
            MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }

    override fun performClick(): Boolean {
        if (onPick == null) return super.performClick()
        selected = if (selected == values.lastIndex) 0 else selected + 1
        onPick.invoke(selected)
        invalidate()
        super.performClick()
        return true
    }
}
