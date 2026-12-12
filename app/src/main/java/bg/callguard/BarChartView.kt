package bg.callguard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View

/** Прост стълбовиден график без библиотека: един стълб на ден, надпис под някои от стълбовете. */
class BarChartView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private var values: List<Int> = emptyList()
    private var labels: List<String?> = emptyList()
    private var showValues = false

    private val density = resources.displayMetrics.density
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.danger) }
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.outline) }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.on_surface_variant)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f, resources.displayMetrics)
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()

    /**
     * @param labels надпис под всеки стълб (null = без надпис), същата дължина като [values].
     * @param showValues броят над всеки ненулев стълб; само когато стълбовете са малко и широки.
     */
    fun setData(values: List<Int>, labels: List<String?>, showValues: Boolean) {
        this.values = values
        this.labels = labels
        this.showValues = showValues
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (values.isEmpty()) return
        val left = paddingLeft.toFloat()
        val right = (width - paddingRight).toFloat()
        val textHeight = textPaint.fontSpacing
        val top = paddingTop + if (showValues) textHeight + 4 * density else 0f
        val bottom = height - paddingBottom - textHeight - 4 * density
        val slot = (right - left) / values.size
        val barWidth = slot * if (values.size <= 7) 0.55f else 0.7f
        val radius = minOf(barWidth / 2, 4 * density)
        val max = values.max().coerceAtLeast(1)
        val minBar = 2 * density

        for ((i, v) in values.withIndex()) {
            val cx = left + slot * i + slot / 2
            if (v == 0) {
                rect.set(cx - barWidth / 2, bottom - minBar, cx + barWidth / 2, bottom)
                canvas.drawRoundRect(rect, minBar / 2, minBar / 2, emptyPaint)
            } else {
                val h = ((bottom - top) * v / max).coerceAtLeast(minBar)
                rect.set(cx - barWidth / 2, bottom - h, cx + barWidth / 2, bottom)
                canvas.drawRoundRect(rect, radius, radius, barPaint)
                // Долните ъгли остават прави: стълбът стои на основата.
                if (h > radius) canvas.drawRect(rect.left, bottom - radius, rect.right, bottom, barPaint)
                if (showValues) canvas.drawText(v.toString(), cx, bottom - h - 4 * density, textPaint)
            }
            labels.getOrNull(i)?.let { label ->
                // Надписът под крайния стълб може да е по-широк от него: не го оставяме да излезе от изгледа.
                val half = textPaint.measureText(label) / 2
                val x = if (right - left > 2 * half) cx.coerceIn(left + half, right - half) else cx
                canvas.drawText(label, x, height - paddingBottom - textPaint.descent(), textPaint)
            }
        }
    }
}
