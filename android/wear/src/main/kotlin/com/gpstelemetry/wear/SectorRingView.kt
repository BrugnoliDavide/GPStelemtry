package com.gpstelemetry.wear

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.gpstelemetry.core.WatchLink

/**
 * Anello dei settori lungo il bordo del quadrante rotondo (come la barra dei
 * settori del telefono): un arco per settore, a partire dall'alto in senso
 * orario. Settori conclusi nel colore dell'esito, quello in corso che si
 * riempie rispetto alla sua media, gli altri in grigio.
 */
class SectorRingView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    private val d = resources.displayMetrics.density
    private val stroke = 7 * d
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
        strokeCap = Paint.Cap.ROUND
    }
    private val rect = RectF()

    private var marks: List<WatchLink.Mark?> = emptyList()
    private var current = -1
    private var progress = 0f

    fun set(marks: List<WatchLink.Mark?>, current: Int, progress: Float) {
        if (marks == this.marks && current == this.current && progress == this.progress) return
        this.marks = marks
        this.current = current
        this.progress = progress
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val n = marks.size.takeIf { it > 0 } ?: return
        val inset = stroke / 2 + 3 * d
        rect.set(inset, inset, width - inset, height - inset)
        // Spazio tra gli archi (le estremità arrotondate occupano già un po').
        val gap = if (n == 1) 0f else 7f
        val sweep = 360f / n
        for (i in 0 until n) {
            val start = -90f + i * sweep + gap / 2
            val len = (sweep - gap).coerceAtLeast(1f)
            val m = marks[i]
            paint.color = context.getColor(R.color.ring_pending)
            canvas.drawArc(rect, start, len, false, paint)
            when {
                m != null -> {
                    paint.color = markColor(context, m)
                    canvas.drawArc(rect, start, len, false, paint)
                }
                i == current && progress > 0f -> {
                    val p = progress.coerceAtMost(1f)
                    paint.color = context.getColor(if (progress > 1f) R.color.worse else R.color.ring_progress)
                    canvas.drawArc(rect, start, len * p, false, paint)
                }
            }
        }
    }

    companion object {
        fun markColor(ctx: Context, m: WatchLink.Mark): Int = ctx.getColor(
            when (m) {
                WatchLink.Mark.BEST -> R.color.best
                WatchLink.Mark.BETTER -> R.color.better
                WatchLink.Mark.WORSE -> R.color.worse
                WatchLink.Mark.NEUTRAL -> R.color.neutral
            }
        )
    }
}
