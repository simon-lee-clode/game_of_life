package com.evofield.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private val RadarGrid = Color(0xFF30363D)
private val RadarFill = Color(0x55338CED)
private val RadarLine = Color(0xFF338CED)
private val RadarReference = Color(0xFF9BA4AE)
private const val RadarLabel = 0xFF9BA4AE.toInt()
private const val RadarValue = 0xFFE6EDF3.toInt()

/**
 * Radar chart of ability points. [values] is drawn as a filled shape;
 * [reference], when given, as a thin outline behind it (for example the population average).
 */
@Composable
fun Radar(
    values: FloatArray,
    labels: Array<String>,
    max: Float,
    modifier: Modifier = Modifier,
    reference: FloatArray? = null,
) {
    val paint = remember { Paint().apply { isAntiAlias = true } }
    Canvas(modifier = modifier) {
        val n = min(values.size, labels.size)
        if (n < 3 || max <= 0f) return@Canvas
        val textSize = 11.sp.toPx()
        // Leave room for the labels around the plot.
        val radius = min(size.width / 2f - 52.dp.toPx(), size.height / 2f - 26.dp.toPx())
        if (radius <= 4f) return@Canvas
        val cx = size.width / 2f
        val cy = size.height / 2f

        fun point(i: Int, share: Float): Offset {
            val angle = -Math.PI / 2.0 + 2.0 * Math.PI * i / n
            return Offset(
                cx + (radius * share * cos(angle)).toFloat(),
                cy + (radius * share * sin(angle)).toFloat(),
            )
        }

        fun shape(share: (Int) -> Float): Path {
            val path = Path()
            for (i in 0 until n) {
                val p = point(i, share(i))
                if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            path.close()
            return path
        }

        // Rings at every whole point and one spoke per ability.
        val rings = max.toInt().coerceIn(1, 10)
        for (ring in 1..rings) {
            drawPath(shape { ring.toFloat() / rings }, RadarGrid, style = Stroke(width = 1f))
        }
        for (i in 0 until n) drawLine(RadarGrid, Offset(cx, cy), point(i, 1f), strokeWidth = 1f)

        if (reference != null && reference.size >= n) {
            drawPath(
                shape { i -> (reference[i] / max).coerceIn(0f, 1f) },
                RadarReference,
                style = Stroke(width = 1.5.dp.toPx(), join = StrokeJoin.Round),
            )
        }
        val own = shape { i -> (values[i] / max).coerceIn(0f, 1f) }
        drawPath(own, RadarFill)
        drawPath(own, RadarLine, style = Stroke(width = 2.dp.toPx(), join = StrokeJoin.Round))

        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            paint.textSize = textSize
            for (i in 0 until n) {
                val p = point(i, 1f)
                val dx = p.x - cx
                paint.textAlign = when {
                    dx > radius * 0.2f -> Paint.Align.LEFT
                    dx < -radius * 0.2f -> Paint.Align.RIGHT
                    else -> Paint.Align.CENTER
                }
                val gap = 6.dp.toPx()
                val x = p.x + if (dx > radius * 0.2f) gap else if (dx < -radius * 0.2f) -gap else 0f
                // Labels above the centre sit above their point, the others below it.
                val y = if (p.y < cy - radius * 0.5f) p.y - gap else if (p.y > cy + radius * 0.5f) p.y + gap + textSize else p.y + textSize * 0.35f
                val v = values[i]
                val number = if (v == Math.rint(v.toDouble()).toFloat()) v.toInt().toString() else String.format("%.1f", v)
                paint.color = RadarLabel
                val label = labels[i] + " "
                val labelWidth = paint.measureText(label)
                val numberWidth = paint.measureText(number)
                // Name in the quiet ink, the value in the bright one, laid out as one line.
                val start = when (paint.textAlign) {
                    Paint.Align.LEFT -> x
                    Paint.Align.RIGHT -> x - labelWidth - numberWidth
                    else -> x - (labelWidth + numberWidth) / 2f
                }
                paint.textAlign = Paint.Align.LEFT
                native.drawText(label, start, y, paint)
                paint.color = RadarValue
                native.drawText(number, start + labelWidth, y, paint)
            }
        }
    }
}
