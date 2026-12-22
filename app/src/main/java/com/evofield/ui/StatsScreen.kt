package com.evofield.ui

import android.graphics.Paint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.evofield.engine.Frame
import com.evofield.sim.Series
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

private val ChartSurface = Color(0xFF191919)
private val ChartLine = Color(0xFF338CED)
private val ChartGrid = Color(0xFF303030)
private val ChartAxis = Color(0xFF474747)
private const val ChartInk2 = 0xFF9C9C9C.toInt()
private const val ChartInk = 0xFFEFEFEF.toInt()

@Composable
fun StatsScreen(frame: Frame, onBack: () -> Unit) {
    val context = LocalContext.current
    val stats = Sim.engine.stats
    // The frame changes after every batch of ticks, which keeps this count fresh.
    val count = stats.generations
    var pendingCsv by remember { mutableStateOf("") }
    val exporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) {
            val ok = Sim.writeUri(context, uri, pendingCsv)
            Sim.message.value = if (ok) "Statistics exported" else "Export failed"
        }
        pendingCsv = ""
    }

    LaunchedEffect(pendingCsv) {
        if (pendingCsv.isNotEmpty()) exporter.launch("evofield-stats.csv")
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        ScreenHeader(title = "Statistics", onBack = onBack)
        Column(modifier = Modifier.padding(horizontal = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Generation ${frame.generation}, $count finished. One point per generation; " +
                        "tap a chart to read a value.",
                    color = Ink2,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Chip(text = "Export CSV", enabled = count > 0) {
                    // The text arrives on the engine thread; the picker is opened below on the UI thread.
                    Sim.engine.requestStatsCsv { csv -> pendingCsv = csv }
                }
            }
            Spacer(Modifier.height(8.dp))
            ChartCard("Average lifespan", "ticks lived, mean over all bots of a generation", stats.avgLifespan, count, 1)
            ChartCard("Generation length", "ticks until only the survivors were left", stats.genLength, count, 0)
            ChartCard("Food eaten", "per bot", stats.avgFood, count, 1)
            ChartCard("Poison hits", "per bot, eaten or stepped on", stats.avgPoison, count, 2)
            ChartCard("Genome diversity", "share of rules that differ between two random bots", stats.diversity, count, 3)
            Spacer(Modifier.height(16.dp))
        }
    }
}

private fun formatValue(v: Float, decimals: Int): String = String.format("%." + decimals + "f", v)

/** Rounds up to 1, 2 or 5 times a power of ten so the axis ends on a readable number. */
private fun niceCeil(v: Float): Float {
    if (v <= 0f) return 1f
    val exp = floor(log10(v.toDouble()))
    val base = 10.0.pow(exp)
    val f = v / base
    val nice = when {
        f <= 1.0 -> 1.0
        f <= 2.0 -> 2.0
        f <= 5.0 -> 5.0
        else -> 10.0
    }
    return (nice * base).toFloat()
}

@Composable
private fun ChartCard(title: String, subtitle: String, series: Series, count: Int, decimals: Int) {
    // Fraction of the plot width the user tapped; negative means nothing selected.
    var picked by remember { mutableStateOf(-1f) }
    val paint = remember { Paint().apply { isAntiAlias = true } }
    val n = min(count, series.size)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(ChartSurface)
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, color = Color(ChartInk), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(text = subtitle, color = Color(ChartInk2), fontSize = 12.sp)
            }
            if (n > 0) {
                Text(
                    text = formatValue(series.get(n - 1), decimals),
                    color = Color(ChartInk),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        if (n == 0) {
            Text(text = "No finished generations yet.", color = Color(ChartInk2), fontSize = 13.sp)
        } else {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(150.dp)
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { pos ->
                            val leftPad = 40.dp.toPx()
                            val plotW = size.width - leftPad
                            picked = if (plotW > 1f) ((pos.x - leftPad) / plotW).coerceIn(0f, 1f) else -1f
                        })
                    }
            ) {
                val leftPad = 40.dp.toPx()
                val bottomPad = 18.dp.toPx()
                val topPad = 14.dp.toPx()
                val plotW = size.width - leftPad
                val plotH = size.height - bottomPad - topPad
                if (plotW <= 2f || plotH <= 2f) return@Canvas

                // One point per horizontal step: the mean of the generations that fall into it.
                val columns = max(1, min(n, (plotW / 2f).toInt()))
                val values = FloatArray(columns)
                var top = 0f
                for (c in 0 until columns) {
                    val from = (c.toLong() * n / columns).toInt()
                    val to = max(from + 1, ((c + 1).toLong() * n / columns).toInt())
                    var sum = 0f
                    for (i in from until to) sum += series.get(i)
                    values[c] = sum / (to - from)
                    if (values[c] > top) top = values[c]
                }
                val yMax = niceCeil(top)

                fun xOf(c: Int): Float =
                    if (columns == 1) leftPad + plotW / 2f else leftPad + plotW * c / (columns - 1)

                fun yOf(v: Float): Float = topPad + plotH * (1f - v / yMax)

                // Recessive grid: three hairlines and a baseline.
                for (k in 1..2) {
                    val y = yOf(yMax * k / 2f)
                    drawLine(ChartGrid, Offset(leftPad, y), Offset(size.width, y), strokeWidth = 1f)
                }
                drawLine(
                    ChartAxis,
                    Offset(leftPad, topPad + plotH),
                    Offset(size.width, topPad + plotH),
                    strokeWidth = 1f,
                )

                if (columns == 1) {
                    drawCircle(ChartLine, radius = 4.dp.toPx(), center = Offset(xOf(0), yOf(values[0])))
                } else {
                    val path = Path()
                    path.moveTo(xOf(0), yOf(values[0]))
                    for (c in 1 until columns) path.lineTo(xOf(c), yOf(values[c]))
                    drawPath(
                        path = path,
                        color = ChartLine,
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }

                val pick = picked
                var pickedText = ""
                if (pick >= 0f) {
                    val gen = min(n - 1, floor(pick * n).toInt())
                    val x = leftPad + plotW * (if (n > 1) gen.toFloat() / (n - 1) else 0.5f)
                    val v = series.get(gen)
                    drawLine(ChartAxis, Offset(x, topPad), Offset(x, topPad + plotH), strokeWidth = 1.dp.toPx())
                    drawCircle(ChartSurface, radius = 6.dp.toPx(), center = Offset(x, yOf(min(v, yMax))))
                    drawCircle(ChartLine, radius = 4.dp.toPx(), center = Offset(x, yOf(min(v, yMax))))
                    pickedText = "gen " + gen + ": " + formatValue(v, decimals)
                }

                drawIntoCanvas { canvas ->
                    val native = canvas.nativeCanvas
                    paint.textSize = 11.sp.toPx()
                    paint.color = ChartInk2
                    paint.textAlign = Paint.Align.RIGHT
                    val labelDecimals = if (yMax >= 10f) 0 else if (yMax >= 1f) 1 else 2
                    for (k in 0..2) {
                        val v = yMax * k / 2f
                        native.drawText(
                            formatValue(v, labelDecimals),
                            leftPad - 6.dp.toPx(),
                            yOf(v) + paint.textSize * 0.35f,
                            paint,
                        )
                    }
                    paint.textAlign = Paint.Align.LEFT
                    native.drawText("gen 0", leftPad, size.height - 3.dp.toPx(), paint)
                    paint.textAlign = Paint.Align.RIGHT
                    native.drawText((n - 1).toString(), size.width, size.height - 3.dp.toPx(), paint)
                    if (pickedText.isNotEmpty()) {
                        paint.color = ChartInk
                        paint.textAlign = Paint.Align.RIGHT
                        native.drawText(pickedText, size.width, topPad - 3.dp.toPx(), paint)
                    }
                }
            }
        }
    }
}
