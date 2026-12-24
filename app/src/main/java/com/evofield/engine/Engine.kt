package com.evofield.engine

import com.evofield.sim.Bot
import com.evofield.sim.Genome
import com.evofield.sim.GenomeSet
import com.evofield.sim.SimSettings
import com.evofield.sim.Stats
import com.evofield.sim.World
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Everything the panel shows about one bot; an immutable copy. */
class BotInfo(
    val id: Int,
    val x: Int,
    val y: Int,
    val dir: Int,
    val energy: Int,
    val age: Int,
    val state: Int,
    val family: Int,
    val origin: Int,
    val foodEaten: Int,
    val poisonEaten: Int,
    val alive: Boolean,
    /** What the bot sees right now. */
    val percept: Int,
    val lastRule: Int,
    val states: Int,
    val actions: ByteArray,
    val next: ByteArray,
    val usage: IntArray,
    /** Social layout: more views and actions, abilities and a scent. */
    val social: Boolean,
    /** Rows of the rule table (views). */
    val percepts: Int,
    /** States the bot may use; fewer than [states] when its mind ability is low. */
    val usableStates: Int,
    val traits: ByteArray,
    val scent: Int,
    val vision: Int,
    val energyCap: Int,
    /** Age of death from old age, or 0 when bots do not age. */
    val maxAge: Int,
    val depth: Int,
    val children: Int,
    val marks: Int,
    val warmSaved: Int,
    /** Climate: temperature where the bot stands (-100 cold .. +100 hot) and how badly it suits it (0..100). */
    val temperature: Int,
    val discomfort: Int,
    /** What the last tick cost, in hundredths of energy. */
    val tickCost: Int,
    /** Own neighbours on the last tick. */
    val ownNeighbours: Int,
)

class Selection(val x: Int, val y: Int, val cell: Int, val bot: BotInfo?)

/** Visible part of the field in cells, and whether per-bot details are wanted. */
class Viewport(val x0: Int, val y0: Int, val x1: Int, val y1: Int, val detail: Boolean)

/** Immutable snapshot published after every batch of ticks. */
class Frame(
    val seq: Long,
    /** Changes whenever the world is replaced (new or loaded). */
    val worldId: Int,
    val settings: SimSettings,
    val generation: Int,
    val tick: Int,
    val totalTicks: Long,
    val alive: Int,
    val running: Boolean,
    val speed: Int,
    val colorMode: Int,
    val ticksPerSecond: Float,
    val lastAvgLifespan: Float,
    val hasParents: Boolean,
    val showMarks: Boolean,
    val showClimate: Boolean,
    /** Mean ability points of the living bots (social layout), else empty. */
    val avgTraits: FloatArray,
    /** Climate: the same per zone (hot, mild, cold), and how many bots live in each. */
    val zoneTraits: Array<FloatArray>,
    val zonePop: IntArray,
    val selection: Selection?,
    /**
     * Bots inside the viewport when details are on, [BOT_STRIDE] numbers each:
     * x, y, energy, packed (dir, scent shl 4, fur shl 8), energy capacity.
     */
    val botData: IntArray,
)

/**
 * Owns the world and runs it on its own thread. The UI talks to it only through
 * commands and reads only published frames and the pixel buffer.
 */
class Engine(initial: World) {

    private var world: World = initial

    @Volatile
    var stats: Stats = initial.stats
        private set

    @Volatile
    var frame: Frame? = null
        private set

    /** Called on the engine thread after each published frame. */
    @Volatile
    var onFrame: ((Frame) -> Unit)? = null

    @Volatile
    private var viewport = Viewport(0, 0, 0, 0, false)

    private val commands = LinkedBlockingQueue<() -> Unit>()
    private val thread = Thread({ loop() }, "evofield-sim")

    @Volatile
    private var quit = false

    private var running = false
    private var speed = SPEED_X1
    private var colorMode = COLOR_FAMILY
    private var showMarks = false
    private var showClimate = true
    private var pendingSteps = 0
    private var selectedBotId = -1
    private var selectedIndex = -1
    private var selX = -1
    private var selY = -1
    private var worldId = 1
    private var seq = 0L
    private var dirty = true
    private var tps = 0f
    private var lastSlowTick = 0L

    // Pixel buffers: the engine draws into back, then swaps under the lock.
    private val pixelLock = Any()
    private var front = IntArray(initial.w * initial.h)
    private var back = IntArray(initial.w * initial.h)
    private var frontW = initial.w
    private var frontH = initial.h

    fun start() {
        thread.isDaemon = true
        thread.start()
    }

    fun shutdown() {
        quit = true
        commands.offer {}
    }

    // ---------------------------------------------------------------- commands (any thread)

    private fun post(c: () -> Unit) {
        commands.offer(c)
    }

    fun setRunning(value: Boolean) = post {
        running = value
        dirty = true
    }

    fun toggleRunning() = post {
        running = !running
        dirty = true
    }

    fun setSpeed(index: Int) = post {
        speed = index.coerceIn(0, SPEED_LABELS.size - 1)
        dirty = true
    }

    /** Runs exactly one tick; meant for the paused state. */
    fun stepOnce() = post {
        running = false
        pendingSteps++
    }

    fun setColorMode(mode: Int) = post {
        colorMode = mode
        dirty = true
    }

    fun setShowMarks(value: Boolean) = post {
        showMarks = value
        dirty = true
    }

    fun setShowClimate(value: Boolean) = post {
        showClimate = value
        dirty = true
    }

    fun select(x: Int, y: Int) = post {
        val w = world
        if (x < 0 || y < 0 || x >= w.w || y >= w.h) {
            clearSelectionNow()
        } else {
            val b = w.botAtCell(x, y)
            selX = x
            selY = y
            selectedBotId = b?.id ?: -1
            selectedIndex = -1
        }
        dirty = true
    }

    fun clearSelection() = post {
        clearSelectionNow()
        dirty = true
    }

    private fun clearSelectionNow() {
        selectedBotId = -1
        selectedIndex = -1
        selX = -1
        selY = -1
    }

    fun setViewport(v: Viewport) {
        val old = viewport
        viewport = v
        if (v.detail || old.detail) post { dirty = true }
    }

    fun newWorld(settings: SimSettings, seed: List<Genome>?) = post {
        replaceWorld(World.create(settings, seed))
    }

    /**
     * Starts a new world populated by the best bots of the current one:
     * the way from the arena into the wild.
     */
    fun release(settings: SimSettings) = post {
        val w = world
        val best = w.bestGenomes(maxOf(1, w.settings.survivors))
        replaceWorld(World.create(settings, if (best.isEmpty()) null else best))
    }

    /** Loads a saved world; [done] gets null on success or an error text. Called on the engine thread. */
    fun loadWorld(json: String, done: (String?) -> Unit) = post {
        try {
            replaceWorld(World.fromJson(json))
            done(null)
        } catch (e: Exception) {
            done(e.message ?: "Cannot read the file")
        } catch (e: OutOfMemoryError) {
            done("Not enough memory for this world")
        }
    }

    private fun replaceWorld(w: World) {
        world = w
        stats = w.stats
        worldId++
        running = false
        pendingSteps = 0
        clearSelectionNow()
        dirty = true
    }

    /** Serialises the world; [done] is called on the engine thread. */
    fun requestSave(done: (String) -> Unit) = post { done(world.toJson()) }

    fun requestStatsCsv(done: (String) -> Unit) = post { done(world.statsCsv()) }

    /** Parents of the current generation as a library entry, or null if there are none. */
    fun requestParents(name: String, done: (GenomeSet?) -> Unit) = post {
        val w = world
        val best = w.bestGenomes(maxOf(1, w.settings.survivors))
        if (best.isEmpty()) {
            done(null)
        } else {
            val life = if (w.wild) w.stats.avgLifespan.last() else w.parentsAvgLifespan
            done(GenomeSet(name, w.settings.states, best, w.generation, life))
        }
    }

    /** Genome of the selected bot as a library entry, or null if no bot is selected. */
    fun requestSelectedGenome(name: String, done: (GenomeSet?) -> Unit) = post {
        val w = world
        val b = if (selectedBotId >= 0) w.findBot(selectedBotId) else null
        if (b == null) {
            done(null)
        } else {
            done(GenomeSet(name, w.settings.states, listOf(b.genome), w.generation, b.age.toFloat()))
        }
    }

    /** Gives [block] the latest picture of the field: ARGB pixels, width, height. */
    fun <T> readPixels(block: (IntArray, Int, Int) -> T): T =
        synchronized(pixelLock) { block(front, frontW, frontH) }

    // ---------------------------------------------------------------- engine thread

    private fun loop() {
        while (!quit) {
            val t0 = System.nanoTime()
            while (true) {
                val c = commands.poll() ?: break
                c()
            }
            if (quit) break

            var ticks = 0
            try {
                if (running) {
                    ticks = runBatch(t0)
                } else if (pendingSteps > 0) {
                    world.tick()
                    pendingSteps--
                    ticks = 1
                    tps = 0f
                }
            } catch (e: Throwable) {
                // A broken world must not kill the thread; stop and keep showing the last state.
                running = false
                pendingSteps = 0
                dirty = true
            }

            if (ticks > 0 || dirty) {
                dirty = false
                publish()
            }

            if (running || pendingSteps > 0) {
                val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
                val wait = FRAME_MS - elapsedMs
                if (wait > 0) {
                    val c = commands.poll(wait, TimeUnit.MILLISECONDS)
                    if (c != null) c()
                }
            } else {
                // Paused: sleep until a command arrives.
                val c = commands.poll(500, TimeUnit.MILLISECONDS)
                if (c != null) c()
            }
        }
    }

    private fun runBatch(t0: Long): Int {
        val w = world
        var done = 0
        when (speed) {
            SPEED_SLOW -> {
                if (t0 - lastSlowTick >= SLOW_INTERVAL_NS) {
                    lastSlowTick = t0
                    w.tick()
                    done = 1
                }
                tps = 1e9f / SLOW_INTERVAL_NS
                return done
            }
            SPEED_MAX -> {
                while (true) {
                    for (i in 0 until 16) w.tick()
                    done += 16
                    if (System.nanoTime() - t0 > MAX_BATCH_NS) break
                }
            }
            else -> {
                val target = SPEED_TICKS[speed]
                while (done < target) {
                    w.tick()
                    done++
                    // Never let one batch freeze the picture for long.
                    if ((done and 15) == 0 && System.nanoTime() - t0 > LONG_BATCH_NS) break
                }
            }
        }
        val dt = maxOf(System.nanoTime() - t0, FRAME_MS * 1_000_000L)
        val instant = done * 1e9f / dt
        tps = if (tps <= 0f) instant else tps * 0.8f + instant * 0.2f
        return done
    }

    private fun publish() {
        val w = world
        render(w)

        var selection: Selection? = null
        if (selectedBotId >= 0) {
            val b = findSelected(w)
            if (b != null) {
                selX = b.x
                selY = b.y
                selection = Selection(b.x, b.y, World.CELL_BOT, botInfo(w, b))
            } else {
                // The bot belonged to a generation that is gone.
                clearSelectionNow()
            }
        } else if (selX >= 0 && selX < w.w && selY < w.h) {
            val b = w.botAtCell(selX, selY)
            selection = Selection(selX, selY, w.cellAt(selX, selY), if (b != null) botInfo(w, b) else null)
        }

        val zonePop = IntArray(3)
        val zones = averageTraits(w, zonePop)
        val f = Frame(
            seq = ++seq,
            worldId = worldId,
            settings = w.settings,
            generation = w.generation,
            tick = w.tick,
            totalTicks = w.totalTicks,
            alive = w.aliveCount,
            running = running,
            speed = speed,
            colorMode = colorMode,
            ticksPerSecond = if (running) tps else 0f,
            lastAvgLifespan = w.stats.avgLifespan.last(),
            hasParents = w.parents.isNotEmpty() || (w.wild && w.aliveCount > 0),
            showMarks = showMarks,
            showClimate = showClimate,
            avgTraits = zones[3],
            zoneTraits = arrayOf(zones[0], zones[1], zones[2]),
            zonePop = zonePop,
            selection = selection,
            botData = collectBots(w),
        )
        frame = f
        onFrame?.invoke(f)
    }

    private fun findSelected(w: World): Bot? {
        val list = w.bots
        val i = selectedIndex
        if (i >= 0 && i < list.size && list[i].id == selectedBotId) return list[i]
        for (k in list.indices) {
            if (list[k].id == selectedBotId) {
                selectedIndex = k
                return list[k]
            }
        }
        return null
    }

    /**
     * Mean ability points of the living bots: per climate zone in [0..2] and overall in [3].
     * Fills [zonePop] with the number of bots per zone.
     */
    private fun averageTraits(w: World, zonePop: IntArray): Array<FloatArray> {
        if (!w.social) return NO_TRAITS
        val sums = Array(4) { FloatArray(Genome.TRAITS) }
        var n = 0
        for (b in w.bots) {
            if (!b.alive) continue
            n++
            val z = w.zoneOf(b.y)
            zonePop[z]++
            val traits = b.genome.traits
            for (t in 0 until Genome.TRAITS) {
                sums[z][t] += traits[t]
                sums[3][t] += traits[t]
            }
        }
        for (t in 0 until Genome.TRAITS) {
            if (n > 0) sums[3][t] /= n
            for (z in 0 until 3) if (zonePop[z] > 0) sums[z][t] /= zonePop[z]
        }
        return sums
    }

    private fun botInfo(w: World, b: Bot): BotInfo = BotInfo(
        id = b.id,
        x = b.x,
        y = b.y,
        dir = b.dir,
        energy = b.energy,
        age = b.age,
        state = b.state,
        family = b.family,
        origin = b.origin,
        foodEaten = b.foodEaten,
        poisonEaten = b.poisonEaten,
        alive = b.alive,
        percept = if (b.alive) w.perceptOf(b) else 0,
        lastRule = b.lastRule,
        states = b.genome.states,
        actions = b.genome.action,
        next = b.genome.next,
        usage = b.usage.copyOf(),
        social = b.genome.social,
        percepts = b.genome.percepts,
        usableStates = b.genome.usableStates,
        traits = b.genome.traits,
        scent = b.genome.scent,
        vision = w.visionOf(b),
        energyCap = w.energyCap(b),
        maxAge = if (b.maxAge == Int.MAX_VALUE) 0 else b.maxAge,
        depth = b.depth,
        children = b.children,
        marks = b.marks,
        warmSaved = b.warmSaved,
        temperature = if (w.climate) w.tempRow[b.y.coerceIn(0, w.h - 1)] else 0,
        discomfort = w.discomfort(b, b.y),
        tickCost = b.lastCost,
        ownNeighbours = b.lastOwn,
    )

    private fun collectBots(w: World): IntArray {
        val v = viewport
        if (!v.detail) return EMPTY_INTS
        var count = 0
        for (b in w.bots) {
            if (b.alive && b.x >= v.x0 && b.x <= v.x1 && b.y >= v.y0 && b.y <= v.y1) count++
        }
        if (count == 0 || count > MAX_DETAIL_BOTS) return EMPTY_INTS
        val out = IntArray(count * BOT_STRIDE)
        var i = 0
        for (b in w.bots) {
            if (b.alive && b.x >= v.x0 && b.x <= v.x1 && b.y >= v.y0 && b.y <= v.y1) {
                out[i++] = b.x
                out[i++] = b.y
                out[i++] = b.energy
                val fur = if (w.social) b.genome.traits[Genome.T_FUR].toInt() else 0
                out[i++] = b.dir or (b.genome.scent shl 4) or (fur shl 8)
                out[i++] = w.energyCap(b)
            }
        }
        return out
    }

    private fun render(w: World) {
        val n = w.w * w.h
        if (back.size != n) back = IntArray(n)
        val px = back
        val cells = w.cells
        if (showClimate && w.climate) {
            // Empty ground is tinted by the temperature of its row.
            var i = 0
            for (y in 0 until w.h) {
                val ground = climateColor(w.tempRow[y])
                for (x in 0 until w.w) {
                    val c = cells[i].toInt()
                    px[i] = if (c == World.CELL_EMPTY) ground else CELL_COLORS[c]
                    i++
                }
            }
        } else {
            for (i in 0 until n) {
                px[i] = CELL_COLORS[cells[i].toInt()]
            }
        }
        if (showMarks && w.marksOn) {
            // Live scent marks tint the empty cells they lie on.
            val until = w.markUntil
            val scent = w.markScent
            val now = w.tick
            for (i in 0 until n) {
                if (until[i] > now && cells[i].toInt() == World.CELL_EMPTY) {
                    px[i] = MARK_COLORS[(scent[i].toInt() - 1) and 15]
                }
            }
        }
        val maxE = w.settings.maxEnergy
        val mode = if (colorMode == COLOR_SCENT && !w.social) COLOR_FAMILY else colorMode
        for (b in w.bots) {
            if (!b.alive) continue
            px[b.y * w.w + b.x] = when (mode) {
                COLOR_ENERGY -> energyColor(b.energy, maxE)
                COLOR_SCENT -> scentColor(b.genome.scent)
                else -> familyColor(b.family)
            }
        }
        synchronized(pixelLock) {
            val t = front
            front = back
            back = t
            frontW = w.w
            frontH = w.h
        }
    }

    companion object {
        const val SPEED_SLOW = 0
        const val SPEED_X1 = 1
        const val SPEED_MAX = 5
        val SPEED_LABELS = arrayOf("slow", "1", "10", "100", "1000", "max")
        private val SPEED_TICKS = intArrayOf(1, 1, 10, 100, 1000, 0)

        const val COLOR_FAMILY = 0
        const val COLOR_ENERGY = 1
        const val COLOR_SCENT = 2

        private const val FRAME_MS = 16L
        private const val SLOW_INTERVAL_NS = 200_000_000L
        private const val MAX_BATCH_NS = 30_000_000L
        private const val LONG_BATCH_NS = 120_000_000L
        private const val MAX_DETAIL_BOTS = 4000
        private val EMPTY_INTS = IntArray(0)
        private val EMPTY_FLOATS = FloatArray(0)
        private val NO_TRAITS = Array(4) { EMPTY_FLOATS }

        /** Numbers per bot in [Frame.botData]. */
        const val BOT_STRIDE = 5

        const val COLOR_BACKGROUND = 0xFF0D1117.toInt()
        const val COLOR_FOOD = 0xFF238636.toInt()
        const val COLOR_POISON = 0xFFB62324.toInt()
        const val COLOR_WALL = 0xFF6E7681.toInt()
        const val COLOR_NO_FAMILY = 0xFFE6EDF3.toInt()

        /** Indexed by cell code; the bot entry is overwritten per bot. */
        private val CELL_COLORS = intArrayOf(
            COLOR_BACKGROUND, COLOR_FOOD, COLOR_POISON, COLOR_NO_FAMILY, COLOR_WALL,
        )

        private val FAMILY_COLORS = IntArray(64) { i ->
            // Golden-angle hues, light and bright so bots stand out from food and poison.
            val hue = (i * 137.508f + 200f) % 360f
            hsv(hue, 0.45f + 0.15f * (i % 3), 1f)
        }

        /** Ground colour for a temperature: towards dark red in heat, towards dark blue in cold. */
        fun climateColor(t: Int): Int {
            val k = (if (t < 0) -t else t).coerceIn(0, 100) / 100f * 0.75f
            // Background 0D1117 blended with 5C1F1B (heat) or 12365E (cold).
            val tr = if (t > 0) 0x5C else 0x12
            val tg = if (t > 0) 0x1F else 0x36
            val tb = if (t > 0) 0x1B else 0x5E
            val r = (0x0D + (tr - 0x0D) * k).toInt()
            val g = (0x11 + (tg - 0x11) * k).toInt()
            val b = (0x17 + (tb - 0x17) * k).toInt()
            return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        /** One clearly different hue per scent tag. */
        private val SCENT_COLORS = IntArray(16) { i -> hsv(i * 360f / 16f * 5f % 360f + 10f, 0.62f, 1f) }

        /** The same hues, darkened towards the background, for marks on the ground. */
        private val MARK_COLORS = IntArray(16) { i -> hsv(i * 360f / 16f * 5f % 360f + 10f, 0.7f, 0.33f) }

        fun scentColor(scent: Int): Int = SCENT_COLORS[scent and 15]

        fun familyColor(family: Int): Int =
            if (family < 0) COLOR_NO_FAMILY else FAMILY_COLORS[family % FAMILY_COLORS.size]

        /** From dim violet (starving) to bright yellow (full). */
        fun energyColor(energy: Int, maxEnergy: Int): Int {
            val t = if (maxEnergy > 0) (energy.toFloat() / maxEnergy).coerceIn(0f, 1f) else 0f
            return hsv(280f - 220f * t, 0.75f - 0.25f * t, 0.55f + 0.45f * t)
        }

        fun hsv(h: Float, s: Float, v: Float): Int {
            val hh = ((h % 360f) + 360f) % 360f / 60f
            val i = hh.toInt()
            val f = hh - i
            val p = v * (1f - s)
            val q = v * (1f - s * f)
            val t = v * (1f - s * (1f - f))
            val r: Float
            val g: Float
            val b: Float
            when (i) {
                0 -> { r = v; g = t; b = p }
                1 -> { r = q; g = v; b = p }
                2 -> { r = p; g = v; b = t }
                3 -> { r = p; g = q; b = v }
                4 -> { r = t; g = p; b = v }
                else -> { r = v; g = p; b = q }
            }
            val ri = (r * 255f + 0.5f).toInt().coerceIn(0, 255)
            val gi = (g * 255f + 0.5f).toInt().coerceIn(0, 255)
            val bi = (b * 255f + 0.5f).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
        }
    }
}
