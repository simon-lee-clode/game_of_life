package com.evofield.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.evofield.engine.BotInfo
import com.evofield.engine.Engine
import com.evofield.engine.Frame
import com.evofield.sim.Bot
import com.evofield.sim.Genome

private val HEADINGS = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
private val CELL_NAMES = arrayOf("empty", "food", "poison", "bot", "wall")
private val COLOR_MODE_NAMES = arrayOf("family", "energy", "scent")

@Composable
fun MainScreen(frame: Frame, onNavigate: (Screen) -> Unit) {
    var follow by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val wide = maxWidth > maxHeight
        val hasBot = frame.selection?.bot != null
        if (wide) {
            Row(modifier = Modifier.fillMaxSize()) {
                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    TopBar(frame, onNavigate)
                    FieldView(
                        frame = frame,
                        follow = follow,
                        onFollowOff = { follow = false },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                    Controls(frame)
                }
                InfoPanel(
                    frame = frame,
                    follow = follow,
                    onFollow = { follow = it },
                    modifier = Modifier.width(340.dp).fillMaxHeight(),
                )
            }
        } else {
            val panelHeight = if (hasBot) maxHeight * 0.38f else 72.dp
            Column(modifier = Modifier.fillMaxSize()) {
                TopBar(frame, onNavigate)
                FieldView(
                    frame = frame,
                    follow = follow,
                    onFollowOff = { follow = false },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
                Controls(frame)
                InfoPanel(
                    frame = frame,
                    follow = follow,
                    onFollow = { follow = it },
                    modifier = Modifier.fillMaxWidth().height(panelHeight),
                )
            }
        }
    }
}

private fun compact(v: Float): String = when {
    v >= 1_000_000f -> String.format("%.1fM", v / 1_000_000f)
    v >= 10_000f -> String.format("%.0fk", v / 1000f)
    v >= 1000f -> String.format("%.1fk", v / 1000f)
    else -> String.format("%.0f", v)
}

@Composable
private fun TopBar(frame: Frame, onNavigate: (Screen) -> Unit) {
    val s = frame.settings
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Panel)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Chip(text = "Stats") { onNavigate(Screen.STATS) }
            Chip(text = "Saves") { onNavigate(Screen.SAVES) }
            Chip(text = "New") { onNavigate(Screen.NEW) }
            if (!s.wild) {
                Chip(text = "Release", enabled = frame.hasParents) { onNavigate(Screen.RELEASE) }
            }
            // Scent colouring exists only where bots have a scent.
            val modes = if (s.social) 3 else 2
            val mode = frame.colorMode.coerceIn(0, modes - 1)
            Chip(text = "Colour: " + COLOR_MODE_NAMES[mode]) {
                Sim.engine.setColorMode((mode + 1) % modes)
            }
            if (s.climate) {
                Chip(text = "Climate", selected = frame.showClimate) {
                    Sim.engine.setShowClimate(!frame.showClimate)
                }
            }
            if (s.social && s.marks && !s.climate) {
                Chip(text = "Marks", selected = frame.showMarks) {
                    Sim.engine.setShowMarks(!frame.showMarks)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        val rate = if (frame.running) "  \u00B7  " + compact(frame.ticksPerSecond) + " ticks/s" else ""
        val status = if (s.wild) {
            val life = if (frame.generation > 0) String.format("%.0f", frame.lastAvgLifespan) else "\u2013"
            "Wild  \u00B7  period ${frame.generation}  \u00B7  tick ${frame.tick}  \u00B7  alive ${frame.alive}" +
                "  \u00B7  avg age at death $life$rate"
        } else {
            val life = if (frame.generation > 0) String.format("%.0f", frame.lastAvgLifespan) else "\u2013"
            "Gen ${frame.generation}  \u00B7  tick ${frame.tick}  \u00B7  alive ${frame.alive}/${s.population}" +
                "  \u00B7  last avg life $life$rate"
        }
        Text(text = status, color = Ink, fontSize = 13.sp)
    }
}

@Composable
private fun Controls(frame: Frame) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Panel)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Chip(text = if (frame.running) "Pause" else "Run", selected = frame.running) {
            Sim.engine.toggleRunning()
        }
        Chip(text = "Step") { Sim.engine.stepOnce() }
        Text(text = "Speed", color = Ink2, fontSize = 13.sp, modifier = Modifier.padding(start = 6.dp))
        for (i in Engine.SPEED_LABELS.indices) {
            Chip(text = Engine.SPEED_LABELS[i], selected = frame.speed == i) {
                Sim.engine.setSpeed(i)
            }
        }
    }
}

@Composable
private fun InfoPanel(
    frame: Frame,
    follow: Boolean,
    onFollow: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sel = frame.selection
    Column(
        modifier = modifier
            .background(Panel)
            .verticalScroll(rememberScrollState())
            .padding(10.dp)
    ) {
        if (sel == null) {
            Text(
                text = "Tap a cell to inspect it. Pinch to zoom, drag to move. " +
                    "Zoom in to see each bot's energy.",
                color = Ink2,
                fontSize = 13.sp,
            )
        } else {
            val bot = sel.bot
            if (bot == null) {
                val name = CELL_NAMES[sel.cell.coerceIn(0, CELL_NAMES.size - 1)]
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Cell ${sel.x}, ${sel.y}: $name",
                        color = Ink,
                        fontSize = 15.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Chip(text = "Deselect") { Sim.engine.clearSelection() }
                }
            } else {
                BotDetails(frame, bot, follow, onFollow)
            }
        }
    }
}

@Composable
private fun Swatch(color: Int) {
    Box(
        modifier = Modifier
            .size(16.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(Color(color))
    )
}

@Composable
private fun BotDetails(frame: Frame, bot: BotInfo, follow: Boolean, onFollow: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Swatch(Engine.familyColor(bot.family))
        Spacer(Modifier.width(8.dp))
        val origin = Bot.ORIGIN_NAMES[bot.origin.coerceIn(0, Bot.ORIGIN_NAMES.size - 1)]
        val family = if (bot.family >= 0) "family ${bot.family + 1}" else "no family"
        Text(
            text = "Bot #${bot.id}  \u00B7  $origin  \u00B7  $family" + if (bot.alive) "" else "  \u00B7  dead",
            color = Ink,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
    if (bot.social) {
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Swatch(Engine.scentColor(bot.scent))
            Spacer(Modifier.width(8.dp))
            Text(text = "Scent ${bot.scent + 1}", color = Ink, fontSize = 13.sp)
        }
    }
    Spacer(Modifier.height(4.dp))
    val age = if (bot.maxAge > 0) "${bot.age} of ${bot.maxAge}" else bot.age.toString()
    Text(
        text = "Energy ${bot.energy} of ${bot.energyCap}  \u00B7  age $age  \u00B7  food ${bot.foodEaten}" +
            "  \u00B7  poison ${bot.poisonEaten}",
        color = Ink,
        fontSize = 13.sp,
    )
    if (frame.settings.wild) {
        Text(
            text = "Children ${bot.children}  \u00B7  ${bot.depth} ancestors back to a founder",
            color = Ink,
            fontSize = 13.sp,
        )
    }
    val rule = bot.state * bot.percepts + bot.percept
    val nextText = if (bot.alive && rule >= 0 && rule < bot.actions.size) {
        val a = bot.actions[rule].toInt().coerceIn(0, Genome.ACTION_NAMES.size - 1)
        "sees ${Genome.perceptName(bot.social, bot.percept, frame.settings.climate)} \u2192 ${Genome.ACTION_NAMES[a]}"
    } else {
        "\u2013"
    }
    Text(
        text = "At ${bot.x}, ${bot.y} facing ${HEADINGS[bot.dir and 7]}  \u00B7  state S${bot.state}  \u00B7  $nextText",
        color = Ink2,
        fontSize = 13.sp,
    )
    Spacer(Modifier.height(8.dp))
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Chip(text = "Follow", selected = follow) { onFollow(!follow) }
        Chip(text = "Save genome") {
            Sim.saveSelectedToLibrary("bot ${bot.id} gen ${frame.generation}")
        }
        Chip(text = "Deselect") {
            onFollow(false)
            Sim.engine.clearSelection()
        }
    }

    if (bot.social && bot.traits.size >= Genome.TRAITS) {
        Spacer(Modifier.height(10.dp))
        Text(
            text = "Abilities (points). Blue: this bot. Grey outline: average of all living bots. " +
                "On the field: pale rim = fur, bar = energy of capacity, lines = own neighbours.",
            color = Ink2,
            fontSize = 12.sp,
        )
        val own = FloatArray(Genome.TRAITS) { bot.traits[it].toFloat() }
        Radar(
            values = own,
            labels = Genome.TRAIT_SHORT,
            max = Genome.TRAIT_MAX.toFloat(),
            reference = if (frame.avgTraits.size >= Genome.TRAITS) frame.avgTraits else null,
            modifier = Modifier.fillMaxWidth().height(210.dp),
        )
        Text(
            text = "Sees ${bot.vision} cells ahead  \u00B7  uses ${bot.usableStates} of ${bot.states} states" +
                "  \u00B7  own neighbours ${bot.ownNeighbours}  \u00B7  ticks helped by the herd ${bot.warmSaved}",
            color = Ink2,
            fontSize = 12.sp,
        )
        if (frame.settings.climate) {
            val t = bot.temperature
            val place = if (t > 15) "hot" else if (t < -15) "cold" else "mild"
            Text(
                text = "Temperature $t ($place)  \u00B7  discomfort ${bot.discomfort} of 100  \u00B7  " +
                    "last tick cost ${String.format("%.2f", bot.tickCost / 100f)} energy",
                color = Ink2,
                fontSize = 12.sp,
            )
        }
    }

    Spacer(Modifier.height(8.dp))
    val letters = if (bot.social) {
        "M move, L/R turn, E eat, S careful step (only onto an empty cell), B reproduce."
    } else {
        "M move, L/R turn, E eat."
    }
    Text(
        text = "Genome: rows are what the bot sees, columns are its states. " +
            "Each cell is the action and the next state. $letters " +
            "Filled: rule used last. Outlined: rule that fires next. Dim: never used.",
        color = Ink2,
        fontSize = 12.sp,
    )
    Spacer(Modifier.height(6.dp))
    Box(modifier = Modifier.horizontalScroll(rememberScrollState())) {
        GenomeTable(bot, frame.settings.climate)
    }
}

private val ActionColors = intArrayOf(
    0xFFE6EDF3.toInt(), // move
    0xFF7CC4FF.toInt(), // turn left
    0xFF7CC4FF.toInt(), // turn right
    0xFFF2CC60.toInt(), // eat
    0xFFD2A8FF.toInt(), // careful step
    0xFF7EE787.toInt(), // reproduce
)
private const val DimText = 0xFF4B5560.toInt()
private const val LabelText = 0xFF9BA4AE.toInt()
private const val BrightText = 0xFFE6EDF3.toInt()

/** The whole rule table drawn on one canvas, so it stays cheap to refresh every frame. */
@Composable
private fun GenomeTable(bot: BotInfo, climate: Boolean) {
    val cellW = 36.dp
    val cellH = 22.dp
    val labelW = if (bot.social) 96.dp else 68.dp
    val rows = bot.percepts
    val paint = remember { Paint().apply { isAntiAlias = true } }

    Canvas(modifier = Modifier.size(width = labelW + cellW * bot.states, height = cellH * (rows + 1))) {
        val cw = cellW.toPx()
        val ch = cellH.toPx()
        val lw = labelW.toPx()
        val textSize = 12.sp.toPx()
        val baseline = ch / 2f + textSize * 0.36f
        paint.textSize = textSize

        // Highlights first, text on top.
        if (bot.lastRule >= 0 && rows > 0) {
            val st = bot.lastRule / rows
            val p = bot.lastRule % rows
            drawRect(
                color = Accent.copy(alpha = 0.55f),
                topLeft = Offset(lw + st * cw, (p + 1) * ch),
                size = Size(cw, ch),
            )
        }
        if (bot.alive) {
            drawRect(
                color = Ink,
                topLeft = Offset(lw + bot.state * cw + 1f, (bot.percept + 1) * ch + 1f),
                size = Size(cw - 2f, ch - 2f),
                style = Stroke(width = 1.5.dp.toPx()),
            )
        }

        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            paint.textAlign = Paint.Align.CENTER
            for (st in 0 until bot.states) {
                // States beyond what the bot's mind allows are never entered.
                val usable = st < bot.usableStates
                paint.color = if (!usable) DimText else if (st == bot.state) BrightText else LabelText
                paint.isFakeBoldText = st == bot.state
                native.drawText("S$st", lw + st * cw + cw / 2f, baseline, paint)
            }
            for (p in 0 until rows) {
                val y = (p + 1) * ch + baseline
                paint.textAlign = Paint.Align.LEFT
                paint.color = if (p == bot.percept && bot.alive) BrightText else LabelText
                paint.isFakeBoldText = p == bot.percept && bot.alive
                native.drawText(Genome.perceptName(bot.social, p, climate), 0f, y, paint)
                paint.textAlign = Paint.Align.CENTER
                paint.isFakeBoldText = false
                for (st in 0 until bot.states) {
                    val rule = st * rows + p
                    if (rule >= bot.actions.size) continue
                    val a = bot.actions[rule].toInt().coerceIn(0, Genome.ACTION_SYMBOLS.size - 1)
                    val used = rule < bot.usage.size && bot.usage[rule] > 0
                    paint.color = if (used) ActionColors[a] else DimText
                    native.drawText(
                        Genome.ACTION_SYMBOLS[a] + bot.next[rule],
                        lw + st * cw + cw / 2f,
                        y,
                        paint,
                    )
                }
            }
        }
    }
}
