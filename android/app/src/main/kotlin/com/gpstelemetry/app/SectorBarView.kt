package com.gpstelemetry.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.gpstelemetry.core.Sectors

/**
 * Barra dei settori del giro: un segmento per settore (l'intera barra se il
 * tracciato non ha parziali). Ogni settore concluso si colora secondo il
 * confronto con lo storico:
 *  - viola  = miglior tempo di sempre;
 *  - verde  = meglio della media;
 *  - rosso  = peggio della media.
 * Il settore in corso mostra l'avanzamento rispetto al suo tempo medio.
 * Con [split] (riferimento "entrambi") ogni settore concluso è diviso:
 * sopra il colore rispetto ai tempi personali, sotto rispetto alla community.
 * Sotto ogni segmento: nome e tempo del settore.
 *
 * Le NEUTRALIZZAZIONI sono segmenti larghi un quarto di un settore normale:
 * grigi finché non si attraversano, gialli una volta attraversate (pieni)
 * o mentre ci si è dentro (bordo giallo). Il loro tempo non è mostrato.
 */
class SectorBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    data class Sector(
        val label: String,
        val timeMs: Long? = null,
        val rating: Sectors.Rating? = null,
        /** Neutralizzazione: segmento ridotto, giallo quando attraversato. */
        val neutral: Boolean = false,
        /** Neutralizzazione già attraversata (colorata in giallo). */
        val done: Boolean = false,
        /** Valutazione rispetto alla community (metà inferiore, con [split]). */
        val communityRating: Sectors.Rating? = null,
    )

    companion object {
        /** Larghezza di una neutralizzazione rispetto a un settore normale. */
        const val NEUTRAL_WEIGHT = 0.25f
    }

    private val density = resources.displayMetrics.density
    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private val pendingColor = ContextCompat.getColor(context, R.color.sector_pending)
    private val textPrimary = ContextCompat.getColor(context, R.color.text_primary)
    private val textSecondary = ContextCompat.getColor(context, R.color.text_secondary)
    private val neutralColor = ContextCompat.getColor(context, R.color.neutral)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        letterSpacing = 0.1f
    }
    private val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        fontFeatureSettings = "tnum"
    }

    private var sectors: List<Sector> = listOf(Sector("S1"))
    private var current = -1
    private var progress = 0f
    private val rect = RectF()

    /** Altezza della barra (dp); il resto è per le etichette. */
    var barHeightDp = 14f
        set(value) { field = value; requestLayout(); invalidate() }

    /**
     * Riferimento "entrambi": ogni settore è diviso in due metà sovrapposte,
     * sopra il colore rispetto ai tempi personali e sotto quello rispetto
     * alla community. La barra è un po' più alta per far leggere le due metà.
     */
    var split = false
        set(value) { field = value; requestLayout(); invalidate() }

    private fun barHeight() = barHeightDp * density * (if (split) 1.6f else 1f)

    /** Dimensione del testo del tempo di settore (sp). */
    var timeTextSp = 15f
        set(value) { field = value; requestLayout(); invalidate() }

    fun setSectors(list: List<Sector>) {
        sectors = list.ifEmpty { listOf(Sector("S1")) }
        invalidate()
    }

    /** Settore in corso e avanzamento 0..1 (stima rispetto al tempo medio). */
    fun setCurrent(index: Int, progress: Float) {
        current = index
        this.progress = progress.coerceIn(0f, 1f)
        invalidate()
    }

    private fun labelSize() = sp(10f)
    private fun timeSize() = sp(timeTextSp)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = (barHeight() + 6 * density + labelSize() * 1.3f + timeSize() * 1.25f).toInt() +
            paddingTop + paddingBottom
        setMeasuredDimension(
            resolveSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(h, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        val n = sectors.size
        val gap = 5 * density
        val left = paddingLeft.toFloat()
        val total = width - paddingLeft - paddingRight - gap * (n - 1)
        val weights = sectors.map { if (it.neutral) NEUTRAL_WEIGHT else 1f }
        val unit = total / weights.sum()
        val top = paddingTop.toFloat()
        val barH = barHeight()
        val radius = minOf(barH / 2, barHeightDp * density / 2)

        labelPaint.textSize = labelSize()
        timePaint.textSize = timeSize()

        var x0 = left
        for (i in 0 until n) {
            val s = sectors[i]
            val segW = unit * weights[i]
            rect.set(x0, top, x0 + segW, top + barH)
            x0 += segW + gap

            fill.color = pendingColor
            canvas.drawRoundRect(rect, radius, radius, fill)

            if (s.neutral) {
                // Neutralizzazione: gialla se attraversata, bordo giallo se in corso.
                if (s.done) {
                    fill.color = neutralColor
                    canvas.drawRoundRect(rect, radius, radius, fill)
                } else if (i == current) {
                    fill.color = ColorUtils.setAlphaComponent(neutralColor, 110)
                    canvas.drawRoundRect(rect, radius, radius, fill)
                    stroke.color = neutralColor
                    canvas.drawRoundRect(rect, radius, radius, stroke)
                }
                val cx = rect.centerX()
                val labelY = top + barH + 6 * density + labelSize()
                labelPaint.color = if (s.done || i == current) neutralColor else textSecondary
                labelPaint.textAlign = Paint.Align.CENTER
                // Etichetta solo se c'è spazio (niente tempo: non conta).
                if (labelPaint.measureText(s.label) <= segW + gap) canvas.drawText(s.label, cx, labelY, labelPaint)
                continue
            }

            if (split && (s.rating != null || s.timeMs != null)) {
                // Sopra: tempi personali. Sotto: community (grigio se non c'è un suo tempo).
                val mid = rect.centerY()
                val g = 1.5f * density
                canvas.save()
                canvas.clipRect(rect.left, rect.top, rect.right, mid - g / 2)
                fill.color = TrackShape.ratingColor(context, s.rating)
                canvas.drawRoundRect(rect, radius, radius, fill)
                canvas.restore()
                canvas.save()
                canvas.clipRect(rect.left, mid + g / 2, rect.right, rect.bottom)
                fill.color = s.communityRating?.let { TrackShape.ratingColor(context, it) } ?: pendingColor
                canvas.drawRoundRect(rect, radius, radius, fill)
                canvas.restore()
            } else if (s.rating != null || s.timeMs != null) {
                fill.color = TrackShape.ratingColor(context, s.rating)
                canvas.drawRoundRect(rect, radius, radius, fill)
            } else if (i == current) {
                // Settore in corso: riempimento proporzionale + bordo.
                if (progress > 0f) {
                    fill.color = ColorUtils.setAlphaComponent(textPrimary, 90)
                    val r2 = RectF(rect.left, rect.top, rect.left + segW * progress, rect.bottom)
                    canvas.drawRoundRect(r2, radius, radius, fill)
                }
                stroke.color = textPrimary
                canvas.drawRoundRect(rect, radius, radius, stroke)
            }

            // Etichette.
            val cx = rect.centerX()
            val labelY = top + barH + 6 * density + labelSize()
            labelPaint.color = if (i == current) textPrimary else textSecondary
            labelPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(ellipsize(s.label, labelPaint, segW), cx, labelY, labelPaint)

            val timeY = labelY + timeSize() * 1.15f
            timePaint.textAlign = Paint.Align.CENTER
            timePaint.color = if (s.rating != null) TrackShape.ratingColor(context, s.rating) else textSecondary
            val txt = s.timeMs?.let { Fmt.time(it) } ?: "—"
            canvas.drawText(ellipsize(txt, timePaint, segW), cx, timeY, timePaint)
        }
    }

    private fun ellipsize(text: String, p: Paint, maxW: Float): String {
        if (p.measureText(text) <= maxW) return text
        var t = text
        while (t.length > 1 && p.measureText("$t…") > maxW) t = t.dropLast(1)
        return "$t…"
    }
}
