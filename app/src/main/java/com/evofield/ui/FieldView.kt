package com.evofield.ui

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.evofield.engine.Engine
import com.evofield.engine.Frame
import com.evofield.engine.Viewport
import com.evofield.sim.World
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Keeps one Android bitmap in step with the engine's pixel buffer. */
private class FieldBitmap {
    private var bitmap: Bitmap? = null
    private var image: ImageBitmap? = null
    private var lastSeq = -1L

    fun update(seq: Long): ImageBitmap? {
        if (seq != lastSeq) {
            lastSeq = seq
            Sim.engine.readPixels { pixels, w, h ->
                var b = bitmap
                if (b == null || b.width != w || b.height != h) {
                    b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bitmap = b
                    image = b.asImageBitmap()
                }
                if (pixels.size >= w * h) b.setPixels(pixels, 0, w, 0, 0, w, h)
            }
        }
        return image
    }
}

private val GridColor = Color(0x22FFFFFF)
private val SelectionColor = Color(0xFFFFFFFF)
private val RayColor = Color(0x26FFFFFF)
private val MarkColor = Color(0xFF0D1117)
private val FurColor = Color(0xE6FFFFFF)
private val BarTrack = Color(0x400D1117)
private val LinkColor = Color(0xFFFFFFFF)

/**
 * The field: one pixel per cell, scaled without smoothing. Pinch to zoom, drag to pan,
 * tap to select. When zoomed in, a grid, each bot's heading and its energy are drawn.
 */
@Composable
fun FieldView(
    frame: Frame,
    follow: Boolean,
    onFollowOff: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val worldW = frame.settings.width
    val worldH = frame.settings.height
    val density = LocalDensity.current
    val maxCellPx = with(density) { 48.dp.toPx() }
    val gridFromPx = with(density) { 7.dp.toPx() }
    val detailFromPx = with(density) { 13.dp.toPx() }

    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    // Size of one cell on screen in pixels; 0 until the canvas has been measured.
    var cellPx by remember(frame.worldId) { mutableStateOf(0f) }
    // Cell coordinate shown at the top-left corner of the canvas.
    var originX by remember(frame.worldId) { mutableStateOf(0f) }
    var originY by remember(frame.worldId) { mutableStateOf(0f) }

    val holder = remember { FieldBitmap() }
    val textPaint = remember {
        Paint().apply {
            isAntiAlias = true
            textAlign = Paint.Align.CENTER
            color = 0xFF0D1117.toInt()
            isFakeBoldText = true
        }
    }
    // Last origin actually drawn, so a drag can take over smoothly from follow mode.
    val shown = remember { FloatArray(2) }

    fun fitPx(size: IntSize): Float =
        if (size.width <= 0 || size.height <= 0) 0f
        else min(size.width / worldW.toFloat(), size.height / worldH.toFloat())

    fun clampX(x: Float, px: Float, size: IntSize): Float {
        val view = size.width / px
        return if (view >= worldW) (worldW - view) / 2f else x.coerceIn(0f, worldW - view)
    }

    fun clampY(y: Float, px: Float, size: IntSize): Float {
        val view = size.height / px
        return if (view >= worldH) (worldH - view) / 2f else y.coerceIn(0f, worldH - view)
    }

    LaunchedEffect(canvasSize, frame.worldId) {
        val fit = fitPx(canvasSize)
        if (fit > 0f) {
            val px = if (cellPx <= 0f) fit else cellPx.coerceIn(fit, max(fit, maxCellPx))
            cellPx = px
            originX = clampX(originX, px, canvasSize)
            originY = clampY(originY, px, canvasSize)
        }
    }

    // Origin used for this frame: centred on the selected bot in follow mode.
    val px = cellPx
    val followed = if (follow && px > 0f) frame.selection?.bot else null
    val ox: Float = if (followed != null) {
        clampX(followed.x + 0.5f - canvasSize.width / px / 2f, px, canvasSize)
    } else {
        originX
    }
    val oy: Float = if (followed != null) {
        clampY(followed.y + 0.5f - canvasSize.height / px / 2f, px, canvasSize)
    } else {
        originY
    }
    shown[0] = ox
    shown[1] = oy

    val detail = px >= detailFromPx
    val vx0 = floor(ox).toInt()
    val vy0 = floor(oy).toInt()
    val vx1 = if (px > 0f) floor(ox + canvasSize.width / px).toInt() else 0
    val vy1 = if (px > 0f) floor(oy + canvasSize.height / px).toInt() else 0
    LaunchedEffect(vx0, vy0, vx1, vy1, detail, frame.worldId) {
        Sim.engine.setViewport(Viewport(vx0, vy0, vx1, vy1, detail))
    }

    Canvas(
        modifier = modifier
            .clipToBounds()
            .onSizeChanged { canvasSize = it }
            .pointerInput(frame.worldId) {
                detectTapGestures(
                    onTap = { pos ->
                        val p = cellPx
                        if (p > 0f) {
                            val cx = floor(shown[0] + pos.x / p).toInt()
                            val cy = floor(shown[1] + pos.y / p).toInt()
                            if (cx >= 0 && cy >= 0 && cx < worldW && cy < worldH) {
                                Sim.engine.select(cx, cy)
                            } else {
                                Sim.engine.clearSelection()
                            }
                        }
                    }
                )
            }
            .pointerInput(frame.worldId) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val p0 = cellPx
                    if (p0 > 0f) {
                        val fit = fitPx(canvasSize)
                        val p1 = (p0 * zoom).coerceIn(fit, max(fit, maxCellPx))
                        // Keep the cell under the fingers in place while zooming.
                        val nx = shown[0] + centroid.x / p0 - centroid.x / p1 - pan.x / p1
                        val ny = shown[1] + centroid.y / p0 - centroid.y / p1 - pan.y / p1
                        cellPx = p1
                        originX = clampX(nx, p1, canvasSize)
                        originY = clampY(ny, p1, canvasSize)
                        shown[0] = originX
                        shown[1] = originY
                        if (pan.x != 0f || pan.y != 0f) onFollowOff()
                    }
                }
            }
    ) {
        if (px <= 0f) return@Canvas
        val img = holder.update(frame.seq) ?: return@Canvas

        withTransform({
            translate(left = -ox * px, top = -oy * px)
            scale(scaleX = px, scaleY = px, pivot = Offset.Zero)
        }) {
            drawImage(
                image = img,
                dstSize = IntSize(img.width, img.height),
                filterQuality = FilterQuality.None,
            )
        }

        val firstX = max(0, floor(ox).toInt())
        val firstY = max(0, floor(oy).toInt())
        val lastX = min(worldW, floor(ox + size.width / px).toInt() + 1)
        val lastY = min(worldH, floor(oy + size.height / px).toInt() + 1)
        val left = (firstX - ox) * px
        val top = (firstY - oy) * px
        val right = (lastX - ox) * px
        val bottom = (lastY - oy) * px

        if (px >= gridFromPx) {
            for (x in firstX..lastX) {
                val sx = (x - ox) * px
                drawLine(GridColor, Offset(sx, top), Offset(sx, bottom), strokeWidth = 1f)
            }
            for (y in firstY..lastY) {
                val sy = (y - oy) * px
                drawLine(GridColor, Offset(left, sy), Offset(right, sy), strokeWidth = 1f)
            }
        }

        val sel = frame.selection
        if (sel != null) {
            val bot = sel.bot
            if (bot != null && bot.alive) {
                // Cells the bot is looking at.
                var rx = bot.x
                var ry = bot.y
                for (d in 1..bot.vision) {
                    rx = Math.floorMod(rx + World.DX[bot.dir], worldW)
                    ry = Math.floorMod(ry + World.DY[bot.dir], worldH)
                    drawRect(
                        color = RayColor,
                        topLeft = Offset((rx - ox) * px, (ry - oy) * px),
                        size = Size(px, px),
                    )
                }
            }
            if (bot != null && bot.alive && bot.social && detail) {
                // Lines to the own neighbours the bot is drawing on.
                val data = frame.botData
                val stride = Engine.BOT_STRIDE
                val from = Offset((bot.x + 0.5f - ox) * px, (bot.y + 0.5f - oy) * px)
                var i = 0
                while (i + stride <= data.size) {
                    val dx = data[i] - bot.x
                    val dy = data[i + 1] - bot.y
                    val near = dx >= -1 && dx <= 1 && dy >= -1 && dy <= 1 && (dx != 0 || dy != 0)
                    if (near && ((data[i + 3] shr 4) and 15) == bot.scent) {
                        drawLine(
                            color = LinkColor,
                            start = from,
                            end = Offset((data[i] + 0.5f - ox) * px, (data[i + 1] + 0.5f - oy) * px),
                            strokeWidth = max(2f, px * 0.09f),
                        )
                    }
                    i += stride
                }
            }
            val pad = max(1.5f, px * 0.08f)
            drawRect(
                color = SelectionColor,
                topLeft = Offset((sel.x - ox) * px - pad, (sel.y - oy) * px - pad),
                size = Size(px + pad * 2f, px + pad * 2f),
                style = Stroke(width = max(2f, px * 0.08f)),
            )
        }

        if (detail) {
            val data = frame.botData
            textPaint.textSize = px * 0.46f
            val baseline = px * 0.16f
            val stride = Engine.BOT_STRIDE
            drawIntoCanvas { canvas ->
                val native = canvas.nativeCanvas
                var i = 0
                while (i + stride <= data.size) {
                    val left = (data[i] - ox) * px
                    val top = (data[i + 1] - oy) * px
                    val cx = left + px / 2f
                    val cy = top + px / 2f
                    val packed = data[i + 3]
                    val dir = packed and 7
                    val fur = (packed shr 8) and 15
                    val cap = data[i + 4]
                    // Fur: a pale rim, thicker with every point.
                    if (fur > 0) {
                        val rim = px * 0.03f * fur
                        drawRect(
                            color = FurColor,
                            topLeft = Offset(left + rim / 2f, top + rim / 2f),
                            size = Size(px - rim, px - rim),
                            style = Stroke(width = rim),
                        )
                    }
                    // A dot on the side the bot is facing.
                    drawCircle(
                        color = MarkColor,
                        radius = px * 0.07f,
                        center = Offset(cx + World.DX[dir] * px * 0.38f, cy + World.DY[dir] * px * 0.38f),
                    )
                    // Energy as a share of what the bot can hold.
                    if (cap > 0) {
                        val share = (data[i + 2].toFloat() / cap).coerceIn(0f, 1f)
                        val barLeft = left + px * 0.16f
                        val barTop = top + px * 0.74f
                        drawRect(BarTrack, Offset(barLeft, barTop), Size(px * 0.68f, px * 0.07f))
                        drawRect(MarkColor, Offset(barLeft, barTop), Size(px * 0.68f * share, px * 0.07f))
                    }
                    native.drawText(data[i + 2].toString(), cx, cy + baseline, textPaint)
                    i += stride
                }
                val picked = frame.selection?.bot
                if (picked != null && picked.alive && picked.social) {
                    // What the last tick cost the selected bot, above its cell.
                    textPaint.color = 0xFFFFFFFF.toInt()
                    native.drawText(
                        String.format("-%.2f", picked.tickCost / 100f),
                        (picked.x + 0.5f - ox) * px,
                        (picked.y - oy) * px - px * 0.12f,
                        textPaint,
                    )
                    textPaint.color = 0xFF0D1117.toInt()
                }
            }
        }
    }
}
