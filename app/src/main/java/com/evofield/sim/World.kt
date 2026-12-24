package com.evofield.sim

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater

class Bot(val id: Int, val genome: Genome, val family: Int, val origin: Int) {
    var x = 0
    var y = 0
    /** 0 = up, then clockwise in 45 degree steps. */
    var dir = 0
    var energy = 0
    /** Current state of the automaton. */
    var state = 0
    var age = 0
    var foodEaten = 0
    var poisonEaten = 0
    var alive = true
    /** Index of the rule used on the last tick, -1 before the first one. */
    var lastRule = -1
    /** How many times each rule fired during this life. */
    val usage = IntArray(genome.size)

    // Social layout only.
    /** Collects speed points; every 5 give a second action in the tick. */
    var speedAcc = 0
    /** Energy owed in hundredths; whole units are taken from the energy each tick. */
    var costAcc = 0
    /** What the last tick cost in hundredths of energy, and how many own neighbours the bot had. */
    var lastCost = 100
    var lastOwn = 0
    /** Scent marks left during this life. */
    var marks = 0
    /** Ticks whose energy cost was saved by standing next to own bots. */
    var warmSaved = 0
    /** Ticks spent with at least one own bot in a neighbouring cell. */
    var nearOwn = 0

    // Wild mode only.
    /** Age at which this bot dies of old age. */
    var maxAge = Int.MAX_VALUE
    /** Number of ancestors back to a founder. */
    var depth = 0
    var children = 0

    companion object {
        const val ORIGIN_RANDOM = 0
        const val ORIGIN_CLONE = 1
        const val ORIGIN_CROSS = 2
        const val ORIGIN_MUTANT = 3
        val ORIGIN_NAMES = arrayOf("random", "clone", "cross", "mutant")
    }
}

/** Append-only series that one thread writes and another may read. */
class Series {
    @Volatile
    private var data = FloatArray(256)

    @Volatile
    var size = 0
        private set

    fun add(v: Float) {
        var d = data
        val n = size
        if (n == d.size) {
            d = d.copyOf(n * 2)
            data = d
        }
        d[n] = v
        size = n + 1
    }

    fun get(i: Int): Float {
        val d = data
        return if (i >= 0 && i < d.size) d[i] else 0f
    }

    fun last(): Float = if (size > 0) get(size - 1) else 0f

    fun toArray(): FloatArray = data.copyOf(size)

    fun setAll(values: FloatArray) {
        data = if (values.size >= 256) values.copyOf() else values.copyOf(256)
        size = values.size
    }
}

class Stats {
    /** One value per finished generation. */
    val avgLifespan = Series()
    val genLength = Series()
    val avgFood = Series()
    val avgPoison = Series()
    val diversity = Series()

    // Social layout only; empty otherwise.
    /** Mean points of each ability over the population. */
    val traitAvg = Array(Genome.TRAITS) { Series() }
    val marksPerBot = Series()
    /** Share of a bot's life spent next to at least one own bot, 0..1. */
    val nearOwnShare = Series()
    /** Number of different scents in the population. */
    val scentKinds = Series()
    /** Share of the population carrying the most common scent, 0..1. */
    val topScentShare = Series()

    // Wild mode only; one value per statistics period.
    val population = Series()
    val births = Series()
    /** Share of births that came from crossing two bots, 0..1. */
    val crossShare = Series()
    /** Share of births the bot chose itself, as opposed to forced division at full energy, 0..1. */
    val chosenShare = Series()
    val avgDepth = Series()
    /** Founder lineages that still have living descendants. */
    val lineages = Series()
    /** How much more often a neighbour shares the bot's scent than chance would give; 1 = no grouping. */
    val scentGrouping = Series()

    /** Climate only: bots in the hot, mild and cold zones. */
    val zonePop = Array(3) { Series() }

    val generations: Int get() = diversity.size

    fun climateSeries(): List<Pair<String, Series>> = listOf(
        Pair("popHot", zonePop[0]),
        Pair("popMild", zonePop[1]),
        Pair("popCold", zonePop[2]),
    )

    fun wildSeries(): List<Pair<String, Series>> = listOf(
        Pair("population", population),
        Pair("births", births),
        Pair("crossShare", crossShare),
        Pair("chosenShare", chosenShare),
        Pair("avgDepth", avgDepth),
        Pair("lineages", lineages),
        Pair("scentGrouping", scentGrouping),
    )

    fun socialSeries(): List<Pair<String, Series>> {
        val list = ArrayList<Pair<String, Series>>()
        for (t in 0 until Genome.TRAITS) list.add(Pair("trait" + t, traitAvg[t]))
        list.add(Pair("marksPerBot", marksPerBot))
        list.add(Pair("nearOwnShare", nearOwnShare))
        list.add(Pair("scentKinds", scentKinds))
        list.add(Pair("topScentShare", topScentShare))
        return list
    }
}

/**
 * The whole simulation state and its rules. Not thread safe: one thread owns a world.
 */
class World private constructor(val settings: SimSettings) {

    val w = settings.width
    val h = settings.height
    val social = settings.social
    val wild = settings.wild
    val climate = settings.climate
    /** Scent marks are in use (never together with a climate, which needs the same two views). */
    val marksOn = settings.social && settings.marks && !settings.climate
    /** Temperature of every row, -100 (coldest) .. 0 (mild) .. +100 (hottest); empty without a climate. */
    val tempRow = IntArray(if (climate) h else 0)
    val cells = ByteArray(w * h)
    private val botAt = IntArray(w * h)

    /** Scent marks (social layout): tag + 1 per cell, and the tick until which it lasts. */
    val markScent = ByteArray(if (marksOn) w * h else 0)
    val markUntil = IntArray(if (marksOn) w * h else 0)

    /** All bots of the current generation, dead ones included. */
    var bots = ArrayList<Bot>()
        private set

    /** Indices into [bots] of the living, in processing order. */
    private var alive = IntArray(0)
    var aliveCount = 0
        private set
    private var deathOrder = IntArray(0)
    private var deathCount = 0

    var generation = 0
        private set
    /** Ticks since the current generation started. */
    var tick = 0
        private set
    var totalTicks = 0L
        private set

    val rng = Rng(settings.seed)
    private var foodAcc = 0f
    private var poisonAcc = 0f
    private var patchX = IntArray(0)
    private var patchY = IntArray(0)
    // Moving oases: heading of each patch and the tick at which it dries out.
    private var patchDir = IntArray(0)
    private var patchUntil = IntArray(0)
    private val oasesMove = settings.patches && (settings.oasisMoveTicks > 0 || settings.oasisLifeTicks > 0)
    private var nextBotId = 1

    /** Genomes the current generation was bred from; empty for a random start. */
    var parents: List<Genome> = emptyList()
        private set
    var parentsAvgLifespan = 0f
        private set

    val stats = Stats()

    /** Food and poison cells currently on the field. */
    var foodCells = 0
        private set
    var poisonCells = 0
        private set

    // Wild mode bookkeeping: reusable bot slots, bots born during the current tick,
    // and sums collected over the current statistics period.
    private var freeSlots = IntArray(0)
    private var freeCount = 0
    private var newborn = IntArray(0)
    private var newbornCount = 0
    private var epDeaths = 0
    private var epAgeSum = 0L
    private var epFood = 0L
    private var epPoison = 0L
    private var epBirths = 0
    private var epCross = 0
    private var epChosen = 0
    private var epMarks = 0L
    private var epNear = 0L
    private var epBotTicks = 0L

    // ---------------------------------------------------------------- geometry

    private fun wrapX(x: Int): Int = if (x < 0) x + w else if (x >= w) x - w else x
    private fun wrapY(y: Int): Int = if (y < 0) y + h else if (y >= h) y - h else y

    fun cellAt(x: Int, y: Int): Int = cells[y * w + x].toInt()

    fun botAtCell(x: Int, y: Int): Bot? {
        if (x < 0 || y < 0 || x >= w || y >= h) return null
        val i = botAt[y * w + x]
        return if (i >= 0) bots[i] else null
    }

    fun findBot(id: Int): Bot? {
        for (b in bots) if (b.id == id) return b
        return null
    }

    /** Scent tag of a live mark on the cell, or -1. */
    fun markAt(x: Int, y: Int): Int {
        if (!marksOn || x < 0 || y < 0 || x >= w || y >= h) return -1
        val i = y * w + x
        return if (markUntil[i] > tick) markScent[i].toInt() - 1 else -1
    }

    /** Most energy the bot can hold. */
    fun energyCap(b: Bot): Int =
        if (social) settings.maxEnergy * (50 + 10 * b.genome.traits[Genome.T_RESERVE]) / 100
        else settings.maxEnergy

    // ---------------------------------------------------------------- climate

    /** Recomputes the temperature of every row for the current moment of the year. */
    private fun updateClimate() {
        val half = h / 2.0
        val band = h * settings.mildBandPct / 200.0
        val span = maxOf(1.0, half - band)
        var shift = 0.0
        if (settings.seasonTicks > 0) {
            shift = h * settings.seasonShiftPct / 100.0 *
                StrictMath.sin(2.0 * Math.PI * tick / settings.seasonTicks)
        }
        val centre = half + shift
        for (y in 0 until h) {
            val d = y + 0.5 - centre
            val t = if (d < -band) 100.0 * (-band - d) / span else if (d > band) -100.0 * (d - band) / span else 0.0
            tempRow[y] = t.toInt().coerceIn(-100, 100)
        }
    }

    /** 0 hot, 1 mild, 2 cold; always 1 without a climate. */
    fun zoneOf(y: Int): Int {
        if (!climate) return 1
        val t = tempRow[y.coerceIn(0, h - 1)]
        return if (t > 15) 0 else if (t < -15) 2 else 1
    }

    /** % that own neighbours take off the cost of a tick and off poison damage. */
    private fun herdShield(b: Bot, own: Int): Int =
        if (climate) minOf(70, own * b.genome.traits[Genome.T_SOCIAL] * settings.herdPct) else 0

    /** Extra cells of sight from own neighbours. */
    private fun herdSight(b: Bot, own: Int): Int =
        if (climate) minOf(2, own * b.genome.traits[Genome.T_SOCIAL] / 5) else 0

    /**
     * How badly the temperature of row [y] suits the bot, 0..100.
     * Fur and a little fat protect from cold; in heat a bare bot is at ease
     * and every point of fur makes it worse.
     */
    fun discomfort(b: Bot, y: Int): Int {
        if (!climate) return 0
        val t = tempRow[y.coerceIn(0, h - 1)]
        val traits = b.genome.traits
        if (t < 0) return maxOf(0, -t - traits[Genome.T_FUR] * 18 - traits[Genome.T_RESERVE] * 4)
        return t * traits[Genome.T_FUR] * 20 / 100
    }

    private fun foodEnergyAt(y: Int): Int {
        if (!climate) return settings.foodEnergy
        // Portions grow towards the cold; in the heat they stay normal (there is more food, but it rots).
        val t = tempRow[y.coerceIn(0, h - 1)]
        if (t >= 0) return settings.foodEnergy
        return settings.foodEnergy * (100 - t * settings.foodClimatePct / 100) / 100
    }

    /** Food in the heat rots, partly into poison; poison itself disappears with time everywhere. */
    private fun rotStep() {
        val n = w * h
        val samples = maxOf(1, n / settings.rotTicks)
        for (i in 0 until samples) {
            val c = rng.nextInt(n)
            val kind = cells[c].toInt()
            if (kind == CELL_FOOD) {
                val t = tempRow[c / w]
                if (t > 0 && rng.nextInt(100) < t) {
                    // Half of what rots turns into poison, the rest is simply gone.
                    foodCells--
                    if (rng.nextInt(2) == 0) {
                        cells[c] = CELL_POISON.toByte()
                        poisonCells++
                    } else {
                        cells[c] = CELL_EMPTY.toByte()
                    }
                }
            } else if (kind == CELL_POISON) {
                cells[c] = CELL_EMPTY.toByte()
                poisonCells--
            }
        }
    }

    // ---------------------------------------------------------------- senses

    /** How far the bot sees, in cells, including what own neighbours add. */
    fun visionOf(b: Bot): Int =
        if (social) 1 + b.genome.traits[Genome.T_VISION] + herdSight(b, ownNeighbours(b)) else settings.vision

    /** What the bot sees along its heading: 0 or kind/distance of the first object. */
    fun perceptOf(b: Bot): Int {
        if (social) return socialPerceptOf(b, herdSight(b, ownNeighbours(b)))
        val dx = DX[b.dir]
        val dy = DY[b.dir]
        var x = b.x
        var y = b.y
        for (dist in 1..settings.vision) {
            x = wrapX(x + dx)
            y = wrapY(y + dy)
            val c = cells[y * w + x].toInt()
            if (c != CELL_EMPTY) return Genome.percept(c - 1, dist)
        }
        return 0
    }

    private fun socialPerceptOf(b: Bot, extraSight: Int): Int {
        val dx = DX[b.dir]
        val dy = DY[b.dir]
        val scent = b.genome.scent
        val range = 1 + b.genome.traits[Genome.T_VISION] + extraSight
        var x = b.x
        var y = b.y
        for (dist in 1..range) {
            x = wrapX(x + dx)
            y = wrapY(y + dy)
            val i = y * w + x
            val c = cells[i].toInt()
            if (c != CELL_EMPTY) {
                val kind = when (c) {
                    CELL_FOOD -> Genome.S_FOOD
                    CELL_POISON -> Genome.S_POISON
                    CELL_WALL -> Genome.S_WALL
                    else -> {
                        val other = botAt[i]
                        if (other >= 0 && bots[other].genome.scent == scent) Genome.S_OWN_BOT
                        else Genome.S_FOREIGN_BOT
                    }
                }
                return Genome.socialPercept(kind, dist)
            }
        }
        if (climate) {
            // Nothing in sight: feel whether the cell ahead suits the bot better or worse.
            if (dy != 0) {
                val here = discomfort(b, b.y)
                val ahead = discomfort(b, b.y + dy)
                if (ahead < here) return Genome.VIEW_MILDER
                if (ahead > here) return Genome.VIEW_HARSHER
            }
            return 0
        }
        if (marksOn) {
            // Nothing in sight: smell the cell right ahead for a scent mark.
            val a = wrapY(b.y + dy) * w + wrapX(b.x + dx)
            if (markUntil[a] > tick) {
                return if (markScent[a].toInt() - 1 == scent) Genome.VIEW_OWN_SCENT
                else Genome.VIEW_FOREIGN_SCENT
            }
        }
        return 0
    }

    /** Living bots with the same scent in the eight cells around the bot. */
    fun ownNeighbours(b: Bot): Int {
        val scent = b.genome.scent
        var n = 0
        for (d in 0 until 8) {
            val i = wrapY(b.y + DY[d]) * w + wrapX(b.x + DX[d])
            val other = botAt[i]
            if (other >= 0 && bots[other].genome.scent == scent) n++
        }
        return n
    }

    // ---------------------------------------------------------------- generation setup

    private fun startGeneration(genomes: List<Genome>, families: IntArray, origins: IntArray) {
        cells.fill(CELL_EMPTY.toByte())
        botAt.fill(-1)
        if (marksOn) {
            markScent.fill(0)
            markUntil.fill(0)
        }
        tick = 0
        foodAcc = 0f
        poisonAcc = 0f
        foodCells = 0
        poisonCells = 0

        if (climate) {
            // The hot and the cold edge do not meet: walls close the field at the top and bottom.
            for (x in 0 until w) {
                cells[x] = CELL_WALL.toByte()
                cells[(h - 1) * w + x] = CELL_WALL.toByte()
            }
            updateClimate()
        }

        // Walls: the same layout in every generation of this world.
        val wallCount = (w.toLong() * h * settings.wallPct / 100f).toInt()
        if (wallCount > 0) {
            val wr = Rng(settings.seed * 31L + 7L)
            for (i in 0 until wallCount) {
                val c = wr.nextInt(w * h)
                cells[c] = CELL_WALL.toByte()
            }
        }

        if (settings.patches) {
            patchX = IntArray(settings.patchCount) { rng.nextInt(w) }
            patchY = IntArray(settings.patchCount) { rng.nextInt(h) }
        } else {
            patchX = IntArray(0)
            patchY = IntArray(0)
        }
        if (oasesMove && patchX.isNotEmpty()) {
            patchDir = IntArray(patchX.size) { rng.nextInt(8) }
            patchUntil = IntArray(patchX.size) { drawOasisLife(0) }
        } else {
            patchDir = IntArray(0)
            patchUntil = IntArray(0)
        }

        val foodCount = (w.toLong() * h * settings.initialFoodPct / 100f).toInt()
        val poisonCount = (w.toLong() * h * settings.initialPoisonPct / 100f).toInt()
        for (i in 0 until foodCount) spawn(CELL_FOOD, 4)
        for (i in 0 until poisonCount) spawn(CELL_POISON, 4)

        // With family spawn every parent's children share a starting point.
        var homeX = IntArray(0)
        var homeY = IntArray(0)
        if (settings.familySpawn) {
            var maxFamily = -1
            for (f in families) if (f > maxFamily) maxFamily = f
            homeX = IntArray(maxFamily + 1) { rng.nextInt(w) }
            homeY = IntArray(maxFamily + 1) { rng.nextInt(h) }
        }

        val list = ArrayList<Bot>(genomes.size)
        for (i in genomes.indices) {
            val b = Bot(nextBotId++, genomes[i], families[i], origins[i])
            b.energy = settings.startEnergy
            b.dir = rng.nextInt(8)
            if (wild) b.maxAge = drawMaxAge()
            var c = -1
            val f = families[i]
            if (f >= 0 && f < homeX.size) {
                for (attempt in 0 until 24) {
                    val r = settings.familyRadius * (1f + attempt / 8)
                    val x = Math.floorMod(homeX[f] + Math.round(rng.nextGaussian() * r), w)
                    val y = Math.floorMod(homeY[f] + Math.round(rng.nextGaussian() * r), h)
                    if (cells[y * w + x].toInt() == CELL_EMPTY) {
                        c = y * w + x
                        break
                    }
                }
            }
            if (c < 0) c = findFreeCell()
            if (c < 0) {
                // No room at all; the bot is never placed and counts as dead.
                b.alive = false
            } else {
                b.x = c % w
                b.y = c / w
                cells[c] = CELL_BOT.toByte()
                botAt[c] = i
            }
            list.add(b)
        }
        bots = list
        alive = IntArray(if (wild) settings.maxPopulation + list.size + 16 else list.size)
        freeSlots = IntArray(if (wild) alive.size else 0)
        freeCount = 0
        newborn = IntArray(if (wild) alive.size else 0)
        newbornCount = 0
        deathOrder = IntArray(list.size)
        deathCount = 0
        aliveCount = 0
        for (i in list.indices) {
            if (list[i].alive) alive[aliveCount++] = i else deathOrder[deathCount++] = i
        }
    }

    private fun findFreeCell(): Int {
        val n = w * h
        for (attempt in 0 until 64) {
            val c = rng.nextInt(n)
            if (cells[c].toInt() == CELL_EMPTY) return c
        }
        val start = rng.nextInt(n)
        for (i in 0 until n) {
            val c = (start + i) % n
            if (cells[c].toInt() == CELL_EMPTY) return c
        }
        return -1
    }

    private fun spawn(kind: Int, attempts: Int) {
        // With a climate some places are refused, so allow a few more tries.
        val tries = if (climate) attempts + 2 else attempts
        for (attempt in 0 until tries) {
            val x: Int
            val y: Int
            if (patchX.isNotEmpty()) {
                val p = rng.nextInt(patchX.size)
                val r = settings.patchRadius * 0.5f
                x = Math.floorMod(patchX[p] + Math.round(rng.nextGaussian() * r), w)
                y = Math.floorMod(patchY[p] + Math.round(rng.nextGaussian() * r), h)
            } else {
                x = rng.nextInt(w)
                y = rng.nextInt(h)
            }
            if (climate) {
                val t = tempRow[y]
                if (kind == CELL_FOOD) {
                    // Twice as much food in full heat, half as much in full cold.
                    val weight = if (t >= 0) 100 + t else 100 + t / 2
                    if (rng.nextInt(200) >= weight) continue
                } else {
                    // Poison belongs to the heat.
                    if (rng.nextInt(200) >= 100 + t) continue
                }
            }
            val c = y * w + x
            if (cells[c].toInt() == CELL_EMPTY) {
                cells[c] = kind.toByte()
                if (kind == CELL_FOOD) foodCells++ else poisonCells++
                return
            }
        }
    }

    // ---------------------------------------------------------------- one tick

    /** Advances the world by one tick. Returns true if a generation ended on this tick. */
    fun tick(): Boolean {
        if (wild) return tickWild()
        if (oasesMove) updateOases()
        if (climate) {
            if (settings.seasonTicks > 0) updateClimate()
            if (settings.rotTicks > 0) rotStep()
        }
        // Food and poison appear at a rate that decays during the generation.
        var rate = settings.foodPerTick
        if (settings.foodHalfLife > 0) {
            rate *= Math.pow(0.5, tick.toDouble() / settings.foodHalfLife).toFloat()
        }
        foodAcc += rate
        while (foodAcc >= 1f) {
            foodAcc -= 1f
            spawn(CELL_FOOD, 1)
        }
        poisonAcc += rate * settings.poisonRatio
        while (poisonAcc >= 1f) {
            poisonAcc -= 1f
            spawn(CELL_POISON, 1)
        }

        // Start from a random bot each tick so nobody always moves first.
        val n = aliveCount
        if (n > 0) {
            val start = rng.nextInt(n)
            for (k in 0 until n) {
                var j = start + k
                if (j >= n) j -= n
                if (social) stepSocialBot(alive[j]) else stepBot(alive[j])
            }
            // Drop the dead from the processing list, keeping the order.
            var m = 0
            for (k in 0 until n) {
                val i = alive[k]
                if (bots[i].alive) alive[m++] = i
            }
            aliveCount = m
        }

        tick++
        totalTicks++

        if (aliveCount <= settings.survivors || tick >= settings.maxGenTicks) {
            endGeneration()
            return true
        }
        return false
    }

    /** One tick of a bot under the classic rules. */
    private fun stepBot(index: Int) {
        val b = bots[index]
        act(index, b, settings.poisonDamage, settings.maxEnergy, 0)
        b.energy -= 1
        b.age++
        if (b.energy <= 0) kill(index, b)
    }

    /** One tick of a bot under the social rules: abilities, herd, climate. */
    private fun stepSocialBot(index: Int) {
        val b = bots[index]
        val traits = b.genome.traits
        val own = ownNeighbours(b)
        val herd = herdShield(b, own)
        val sight = herdSight(b, own)

        // Each point of resistance removes 16 % of poison damage; own neighbours take off more.
        val damage = settings.poisonDamage * (100 - 16 * traits[Genome.T_RESIST]) / 100 * (100 - herd) / 100
        val cap = energyCap(b)
        act(index, b, damage, cap, sight)

        // Speed: a second action on some ticks. It is paid for, and costs more in the cold.
        b.speedAcc += traits[Genome.T_SPEED]
        if (b.speedAcc >= Genome.TRAIT_MAX) {
            b.speedAcc -= Genome.TRAIT_MAX
            if (b.energy > 0) {
                val t = if (climate) tempRow[b.y] else 0
                val cold = if (t < 0) discomfort(b, b.y) else 0
                b.costAcc += settings.speedCostPct + cold * 120 / 100
                act(index, b, damage, cap, sight)
            }
        }

        if (wild) {
            epBotTicks++
            // Full energy forces a division, so a population can never stall for lack of the action.
            if (b.energy >= cap) reproduce(index, b, false)
        }

        var cost = 100
        if (own > 0) {
            b.nearOwn++
            if (wild) epNear++
        }
        if (climate) {
            cost += discomfort(b, b.y) * settings.climateCostPct / 100
            // Own neighbours make every tick cheaper, which matters most where ticks are dear.
            if (herd > 0) {
                cost = cost * (100 - herd) / 100
                b.warmSaved++
            }
        } else if (own > 0) {
            // Without a climate: standing next to own bots can make the tick free.
            val chance = minOf(settings.warmthCapPct, own * traits[Genome.T_SOCIAL] * settings.warmthPct)
            if (chance > 0 && rng.nextInt(100) < chance) {
                cost = 0
                b.warmSaved++
            }
        }
        b.lastCost = cost
        b.lastOwn = own
        b.costAcc += cost
        b.energy -= b.costAcc / 100
        b.costAcc %= 100
        b.age++
        if (b.energy <= 0 || b.age >= b.maxAge) kill(index, b)
    }

    private fun kill(index: Int, b: Bot) {
        b.energy = 0
        b.alive = false
        val c = b.y * w + b.x
        cells[c] = CELL_EMPTY.toByte()
        botAt[c] = -1
        if (wild) {
            epDeaths++
            epAgeSum += b.age
            epFood += b.foodEaten
            epPoison += b.poisonEaten
        } else {
            deathOrder[deathCount++] = index
        }
    }

    /** Looks, picks the rule for the current state and view, and performs its action. */
    private fun act(index: Int, b: Bot, poisonDamage: Int, energyCap: Int, extraSight: Int) {
        val g = b.genome
        val percept = if (social) socialPerceptOf(b, extraSight) else perceptOf(b)
        val rule = b.state * g.percepts + percept
        b.lastRule = rule
        if (b.usage[rule] < Int.MAX_VALUE) b.usage[rule]++
        val nextState = g.next[rule].toInt()
        b.state = if (social) nextState % g.usableStates else nextState

        when (g.action[rule].toInt()) {
            Genome.ACT_MOVE -> {
                val tx = wrapX(b.x + DX[b.dir])
                val ty = wrapY(b.y + DY[b.dir])
                val t = ty * w + tx
                val c = cells[t].toInt()
                if (c == CELL_EMPTY || c == CELL_FOOD || c == CELL_POISON) {
                    // Stepping on food tramples it; stepping on poison hurts.
                    if (c == CELL_POISON) {
                        b.energy -= poisonDamage
                        b.poisonEaten++
                        poisonCells--
                    } else if (c == CELL_FOOD) {
                        foodCells--
                    }
                    val from = b.y * w + b.x
                    cells[from] = CELL_EMPTY.toByte()
                    botAt[from] = -1
                    cells[t] = CELL_BOT.toByte()
                    botAt[t] = index
                    b.x = tx
                    b.y = ty
                }
            }
            Genome.ACT_LEFT -> b.dir = (b.dir + 7) and 7
            Genome.ACT_RIGHT -> b.dir = (b.dir + 1) and 7
            Genome.ACT_EAT -> {
                val tx = wrapX(b.x + DX[b.dir])
                val ty = wrapY(b.y + DY[b.dir])
                val t = ty * w + tx
                val c = cells[t].toInt()
                if (c == CELL_FOOD) {
                    cells[t] = CELL_EMPTY.toByte()
                    b.energy = minOf(energyCap, b.energy + foodEnergyAt(ty))
                    b.foodEaten++
                    foodCells--
                } else if (c == CELL_POISON) {
                    cells[t] = CELL_EMPTY.toByte()
                    b.energy -= poisonDamage
                    b.poisonEaten++
                    poisonCells--
                }
            }
            Genome.ACT_MARK -> {
                // Only reachable in the social layout.
                if (marksOn && settings.markTicks > 0) {
                    val c = b.y * w + b.x
                    markScent[c] = (g.scent + 1).toByte()
                    markUntil[c] = tick + settings.markTicks
                    b.marks++
                    if (wild) epMarks++
                }
                if (settings.trailMark) {
                    // Step forward if the way is clear, so a trail costs no extra turns.
                    val tx = wrapX(b.x + DX[b.dir])
                    val ty = wrapY(b.y + DY[b.dir])
                    val t = ty * w + tx
                    if (cells[t].toInt() == CELL_EMPTY) {
                        val from = b.y * w + b.x
                        cells[from] = CELL_EMPTY.toByte()
                        botAt[from] = -1
                        cells[t] = CELL_BOT.toByte()
                        botAt[t] = index
                        b.x = tx
                        b.y = ty
                    }
                }
            }
            Genome.ACT_REPRODUCE -> {
                // In the arena this is a wasted turn; in the wild it makes a child.
                if (wild && b.energy >= energyCap * settings.reproducePct / 100) reproduce(index, b, true)
            }
        }
    }

    // ---------------------------------------------------------------- wild mode

    private fun drawMaxAge(): Int {
        val spread = settings.maxAge * settings.ageSpreadPct / 100
        return maxOf(1, settings.maxAge - spread + rng.nextInt(2 * spread + 1))
    }

    private fun freeNeighbour(b: Bot): Int {
        val start = rng.nextInt(8)
        for (k in 0 until 8) {
            val d = (start + k) and 7
            val c = wrapY(b.y + DY[d]) * w + wrapX(b.x + DX[d])
            if (cells[c].toInt() == CELL_EMPTY) return c
        }
        return -1
    }

    /**
     * Makes children of [b].
     *  - By choice, empty cell ahead: one copy of the bot goes there.
     *  - By choice, bot ahead: children crossed with it, on free cells around the two.
     *    If the partner has enough energy to reproduce too, both pay and a litter is born.
     *  - Forced (full energy): one copy on any free neighbouring cell.
     */
    private fun reproduce(index: Int, b: Bot, chosen: Boolean) {
        val room = settings.maxPopulation - aliveCount - newbornCount
        if (room <= 0) return
        var partner: Bot? = null
        var target = -1
        if (chosen) {
            val ahead = wrapY(b.y + DY[b.dir]) * w + wrapX(b.x + DX[b.dir])
            val c = cells[ahead].toInt()
            if (c == CELL_EMPTY) {
                target = ahead
            } else if (c == CELL_BOT) {
                val other = bots[botAt[ahead]]
                if (!settings.mateOwnOnly || other.genome.scent == b.genome.scent) partner = other
            }
        } else {
            target = freeNeighbour(b)
        }

        if (partner == null) {
            if (target < 0) return
            val share = b.energy * settings.childEnergyPct / 100
            b.energy -= share
            birth(b, null, target, share)
            if (chosen) epChosen++
            return
        }

        // Crossing. A partner that is itself ready to reproduce pays its share and allows a litter.
        val partnerPays = partner.energy >= energyCap(partner) * settings.reproducePct / 100
        var litter = if (partnerPays) 1 + rng.nextInt(settings.litterMax) else 1
        if (litter > room) litter = room
        var placed = 0
        val spots = IntArray(litter)
        for (k in 0 until litter) {
            var c = freeNeighbour(b)
            if (c < 0) c = freeNeighbour(partner)
            if (c < 0) break
            // Reserve the cell so the next child does not get the same one.
            cells[c] = CELL_BOT.toByte()
            spots[placed++] = c
        }
        if (placed == 0) return
        var pool = b.energy * settings.childEnergyPct / 100
        b.energy -= pool
        if (partnerPays) {
            val fromPartner = partner.energy * settings.childEnergyPct / 100
            partner.energy -= fromPartner
            pool += fromPartner
        }
        for (k in 0 until placed) birth(b, partner, spots[k], pool / placed)
        epCross += placed
        epChosen += placed
    }

    private fun birth(parent: Bot, partner: Bot?, cell: Int, energy: Int) {
        var origin = Bot.ORIGIN_CLONE
        var genome = parent.genome
        if (partner != null) {
            genome = Genome.cross(parent.genome, partner.genome, rng)
            origin = Bot.ORIGIN_CROSS
        }
        if (rng.nextInt(100) < settings.birthMutationPct) {
            if (genome === parent.genome) genome = genome.copy()
            mutate(genome)
            if (origin == Bot.ORIGIN_CLONE) origin = Bot.ORIGIN_MUTANT
        }
        val child = Bot(nextBotId++, genome, parent.family, origin)
        child.energy = maxOf(1, energy)
        child.dir = rng.nextInt(8)
        child.maxAge = drawMaxAge()
        child.depth = parent.depth + 1
        parent.children++
        if (partner != null) partner.children++
        placeNewborn(child, cell)
        epBirths++
    }

    // ---------------------------------------------------------------- moving oases

    private fun drawOasisLife(now: Int): Int {
        val life = settings.oasisLifeTicks
        if (life <= 0) return Int.MAX_VALUE
        val spread = life * 3 / 10
        return now + maxOf(1, life - spread + rng.nextInt(2 * spread + 1))
    }

    /** Patches drift in a mostly steady direction and are replaced elsewhere when they dry out. */
    private fun updateOases() {
        val move = settings.oasisMoveTicks
        val step = move > 0 && tick % move == 0
        for (i in patchX.indices) {
            if (tick >= patchUntil[i]) {
                patchX[i] = rng.nextInt(w)
                patchY[i] = rng.nextInt(h)
                patchDir[i] = rng.nextInt(8)
                patchUntil[i] = drawOasisLife(tick)
            } else if (step) {
                if (rng.nextInt(10) == 0) patchDir[i] = rng.nextInt(8)
                patchX[i] = wrapX(patchX[i] + DX[patchDir[i]])
                patchY[i] = wrapY(patchY[i] + DY[patchDir[i]])
            }
        }
    }

    fun patchCount(): Int = patchX.size
    fun patchXAt(i: Int): Int = patchX[i]
    fun patchYAt(i: Int): Int = patchY[i]

    private fun mutate(g: Genome) {
        val count = 1 + rng.nextInt(settings.mutationMax)
        for (m in 0 until count) g.mutateOne(rng)
        if (rng.nextInt(100) < settings.traitMutationPct) g.mutateTraits(rng)
        if (rng.nextInt(100) < settings.scentMutationPct) g.scent = rng.nextInt(settings.scents)
    }

    private fun placeNewborn(child: Bot, cell: Int) {
        val slot: Int
        if (freeCount > 0) {
            slot = freeSlots[--freeCount]
            bots[slot] = child
        } else {
            slot = bots.size
            bots.add(child)
        }
        child.x = cell % w
        child.y = cell / w
        cells[cell] = CELL_BOT.toByte()
        botAt[cell] = slot
        newborn[newbornCount++] = slot
    }

    private fun tickWild(): Boolean {
        if (oasesMove) updateOases()
        if (climate) {
            if (settings.seasonTicks > 0) updateClimate()
            if (settings.rotTicks > 0) rotStep()
        }
        // A steady supply, switched off while the field already holds enough.
        val cellCount = w.toLong() * h
        foodAcc += settings.foodPerTick
        while (foodAcc >= 1f) {
            foodAcc -= 1f
            if (foodCells < cellCount * settings.foodCapPct / 100f) spawn(CELL_FOOD, 1)
        }
        poisonAcc += settings.foodPerTick * settings.poisonRatio
        while (poisonAcc >= 1f) {
            poisonAcc -= 1f
            if (poisonCells < cellCount * settings.poisonCapPct / 100f) spawn(CELL_POISON, 1)
        }

        val n = aliveCount
        if (n > 0) {
            val start = rng.nextInt(n)
            for (k in 0 until n) {
                var j = start + k
                if (j >= n) j -= n
                stepSocialBot(alive[j])
            }
            // Drop the dead, release their slots, then let the newborn join.
            var m = 0
            for (k in 0 until n) {
                val i = alive[k]
                if (bots[i].alive) alive[m++] = i else freeSlots[freeCount++] = i
            }
            aliveCount = m
        }
        for (k in 0 until newbornCount) alive[aliveCount++] = newborn[k]
        newbornCount = 0

        // Keep a minimum population going: one newcomer per tick while it is too small.
        if (aliveCount < settings.minPopulation) addNewcomer()

        tick++
        totalTicks++
        if (tick % settings.epochTicks == 0) {
            endEpoch()
            return true
        }
        return false
    }

    private fun addNewcomer() {
        val cell = findFreeCell()
        if (cell < 0) return
        val genome: Genome
        val family: Int
        if (parents.isNotEmpty()) {
            family = rng.nextInt(parents.size)
            genome = parents[family].copy()
            mutate(genome)
        } else {
            family = -1
            genome = Genome.randomSocial(settings.states, settings.traitBudget, settings.scents, rng)
        }
        val b = Bot(nextBotId++, genome, family, if (family < 0) Bot.ORIGIN_RANDOM else Bot.ORIGIN_MUTANT)
        b.energy = settings.startEnergy
        b.dir = rng.nextInt(8)
        b.maxAge = drawMaxAge()
        placeNewborn(b, cell)
        alive[aliveCount++] = newborn[--newbornCount]
    }

    /** Closes a statistics period of the wild mode. */
    private fun endEpoch() {
        val n = aliveCount
        stats.avgLifespan.add(if (epDeaths > 0) epAgeSum.toFloat() / epDeaths else 0f)
        stats.genLength.add(settings.epochTicks.toFloat())
        stats.avgFood.add(if (epDeaths > 0) epFood.toFloat() / epDeaths else 0f)
        stats.avgPoison.add(if (epDeaths > 0) epPoison.toFloat() / epDeaths else 0f)

        val traitSum = LongArray(Genome.TRAITS)
        val scentCount = IntArray(16)
        val familySeen = BooleanArray(maxOf(1, parents.size))
        var depthSum = 0L
        for (k in 0 until n) {
            val b = bots[alive[k]]
            for (t in 0 until Genome.TRAITS) traitSum[t] += b.genome.traits[t]
            scentCount[b.genome.scent and 15]++
            depthSum += b.depth
            if (b.family >= 0 && b.family < familySeen.size) familySeen[b.family] = true
        }
        for (t in 0 until Genome.TRAITS) stats.traitAvg[t].add(if (n > 0) traitSum[t].toFloat() / n else 0f)
        stats.marksPerBot.add(if (epBotTicks > 0) epMarks.toFloat() * settings.epochTicks / epBotTicks else 0f)
        stats.nearOwnShare.add(if (epBotTicks > 0) epNear.toFloat() / epBotTicks else 0f)
        var kinds = 0
        var top = 0
        var chance = 0f
        for (c in scentCount) {
            if (c > 0) kinds++
            if (c > top) top = c
            if (n > 0) chance += (c.toFloat() / n) * (c.toFloat() / n)
        }
        stats.scentKinds.add(kinds.toFloat())
        stats.topScentShare.add(if (n > 0) top.toFloat() / n else 0f)

        stats.population.add(n.toFloat())
        stats.births.add(epBirths.toFloat())
        stats.crossShare.add(if (epBirths > 0) epCross.toFloat() / epBirths else 0f)
        stats.chosenShare.add(if (epBirths > 0) epChosen.toFloat() / epBirths else 0f)
        stats.avgDepth.add(if (n > 0) depthSum.toFloat() / n else 0f)
        var lines = 0
        for (seen in familySeen) if (seen) lines++
        stats.lineages.add(lines.toFloat())
        stats.scentGrouping.add(measureGrouping(chance))
        if (climate) addZoneStats(true)
        stats.diversity.add(measureWildDiversity())

        epDeaths = 0
        epAgeSum = 0L
        epFood = 0L
        epPoison = 0L
        epBirths = 0
        epCross = 0
        epChosen = 0
        epMarks = 0L
        epNear = 0L
        epBotTicks = 0L
        generation++
    }

    /**
     * Among bots within 6 cells of each other, how often two share a scent,
     * divided by how often two random bots of the population would.
     */
    private fun measureGrouping(chance: Float): Float {
        if (chance <= 0f || chance >= 0.999f) return 1f
        var pairs = 0L
        var same = 0L
        val r = 6
        for (k in 0 until aliveCount) {
            val b = bots[alive[k]]
            for (dy in -r..r) {
                val y = Math.floorMod(b.y + dy, h)
                for (dx in -r..r) {
                    if (dx == 0 && dy == 0) continue
                    val o = botAt[y * w + Math.floorMod(b.x + dx, w)]
                    if (o >= 0) {
                        pairs++
                        if (bots[o].genome.scent == b.genome.scent) same++
                    }
                }
            }
        }
        return if (pairs > 0) (same.toFloat() / pairs) / chance else 1f
    }

    private fun measureWildDiversity(): Float {
        val n = aliveCount
        if (n < 2) return 0f
        val local = Rng(settings.seed xor (generation.toLong() * 7919L))
        val pairs = minOf(300, n * (n - 1) / 2)
        var sum = 0L
        var size = 1
        for (i in 0 until pairs) {
            val a = local.nextInt(n)
            var b = local.nextInt(n - 1)
            if (b >= a) b++
            val ga = bots[alive[a]].genome
            size = ga.size
            sum += ga.distance(bots[alive[b]].genome)
        }
        return sum.toFloat() / (pairs.toFloat() * size)
    }

    // ---------------------------------------------------------------- selection and breeding

    private fun endGeneration() {
        val n = bots.size
        // Rank: the living by energy, then the dead from last to first.
        val living = ArrayList<Bot>(aliveCount)
        for (k in 0 until aliveCount) living.add(bots[alive[k]])
        living.sortWith(Comparator { a, b ->
            if (a.energy != b.energy) b.energy - a.energy else a.id - b.id
        })
        val ranked = ArrayList<Bot>(n)
        ranked.addAll(living)
        for (k in deathCount - 1 downTo 0) ranked.add(bots[deathOrder[k]])

        val k = minOf(settings.survivors, ranked.size)
        val newParents = ArrayList<Genome>(k)
        for (i in 0 until k) newParents.add(ranked[i].genome)

        var sumAge = 0L
        var sumFood = 0L
        var sumPoison = 0L
        for (b in bots) {
            sumAge += b.age
            sumFood += b.foodEaten
            sumPoison += b.poisonEaten
        }
        val avgLife = if (n > 0) sumAge.toFloat() / n else 0f
        stats.avgLifespan.add(avgLife)
        stats.genLength.add(tick.toFloat())
        stats.avgFood.add(if (n > 0) sumFood.toFloat() / n else 0f)
        stats.avgPoison.add(if (n > 0) sumPoison.toFloat() / n else 0f)
        if (social) addSocialStats(sumAge)
        if (climate) addZoneStats(false)
        // Added last: its size is what readers use as the number of finished generations.
        stats.diversity.add(measureDiversity())

        parents = newParents
        parentsAvgLifespan = avgLife
        generation++
        breed(newParents)
    }

    /** Bots per climate zone: the living only, or everybody at the place where they ended up. */
    private fun addZoneStats(livingOnly: Boolean) {
        val count = IntArray(3)
        if (livingOnly) {
            for (k in 0 until aliveCount) count[zoneOf(bots[alive[k]].y)]++
        } else {
            for (b in bots) count[zoneOf(b.y)]++
        }
        for (z in 0 until 3) stats.zonePop[z].add(count[z].toFloat())
    }

    private fun addSocialStats(sumAge: Long) {
        val n = bots.size
        val traitSum = LongArray(Genome.TRAITS)
        val scentCount = IntArray(16)
        var marks = 0L
        var near = 0L
        for (b in bots) {
            for (t in 0 until Genome.TRAITS) traitSum[t] += b.genome.traits[t]
            scentCount[b.genome.scent and 15]++
            marks += b.marks
            near += b.nearOwn
        }
        for (t in 0 until Genome.TRAITS) {
            stats.traitAvg[t].add(if (n > 0) traitSum[t].toFloat() / n else 0f)
        }
        stats.marksPerBot.add(if (n > 0) marks.toFloat() / n else 0f)
        stats.nearOwnShare.add(if (sumAge > 0) near.toFloat() / sumAge else 0f)
        var kinds = 0
        var top = 0
        for (c in scentCount) {
            if (c > 0) kinds++
            if (c > top) top = c
        }
        stats.scentKinds.add(kinds.toFloat())
        stats.topScentShare.add(if (n > 0) top.toFloat() / n else 0f)
    }

    /** Mean share of differing rules between random pairs of the population, 0..1. */
    private fun measureDiversity(): Float {
        val n = bots.size
        if (n < 2) return 0f
        val local = Rng(settings.seed xor (generation.toLong() * 7919L))
        val pairs = minOf(300, n * (n - 1) / 2)
        var sum = 0L
        var size = 1
        for (i in 0 until pairs) {
            val a = local.nextInt(n)
            var b = local.nextInt(n - 1)
            if (b >= a) b++
            val ga = bots[a].genome
            size = ga.size
            sum += ga.distance(bots[b].genome)
        }
        return sum.toFloat() / (pairs.toFloat() * size)
    }

    private fun breed(parentList: List<Genome>) {
        val n = settings.population
        val k = parentList.size
        val genomes = ArrayList<Genome>(n)
        val families = IntArray(n)
        val origins = IntArray(n)
        if (k == 0) {
            for (i in 0 until n) {
                genomes.add(
                    if (social) Genome.randomSocial(settings.states, settings.traitBudget, settings.scents, rng)
                    else Genome.random(settings.states, rng)
                )
                families[i] = -1
                origins[i] = Bot.ORIGIN_RANDOM
            }
            startGeneration(genomes, families, origins)
            return
        }
        val nCross = if (k >= 2) n * settings.crossPct / 100 else 0
        val nMut = n * settings.mutantPct / 100
        val nClone = n - nCross - nMut
        var p = 0
        for (i in 0 until n) {
            val a = p % k
            p++
            families[i] = a
            if (i < nClone) {
                genomes.add(parentList[a])
                origins[i] = Bot.ORIGIN_CLONE
            } else if (i < nClone + nCross) {
                var b = rng.nextInt(k - 1)
                if (b >= a) b++
                genomes.add(Genome.cross(parentList[a], parentList[b], rng))
                origins[i] = Bot.ORIGIN_CROSS
            } else {
                val g = parentList[a].copy()
                val count = 1 + rng.nextInt(settings.mutationMax)
                for (m in 0 until count) g.mutateOne(rng)
                if (social) {
                    if (rng.nextInt(100) < settings.traitMutationPct) g.mutateTraits(rng)
                    if (rng.nextInt(100) < settings.scentMutationPct) g.scent = rng.nextInt(settings.scents)
                }
                genomes.add(g)
                origins[i] = Bot.ORIGIN_MUTANT
            }
        }
        startGeneration(genomes, families, origins)
    }

    // ---------------------------------------------------------------- save / load

    fun toMap(): Map<String, Any?> {
        // Clones share one genome object; store each genome once.
        val pool = ArrayList<Genome>()
        val poolIndex = java.util.IdentityHashMap<Genome, Int>()
        fun indexOf(g: Genome): Int {
            val existing = poolIndex[g]
            if (existing != null) return existing
            pool.add(g)
            poolIndex[g] = pool.size - 1
            return pool.size - 1
        }

        val botList = ArrayList<Any?>(bots.size)
        for (b in bots) {
            val fields = arrayListOf(
                b.id, indexOf(b.genome), b.family, b.origin, b.x, b.y, b.dir, b.energy,
                b.state, b.age, b.foodEaten, b.poisonEaten, if (b.alive) 1 else 0,
            )
            if (social) {
                fields.add(b.marks)
                fields.add(b.warmSaved)
                fields.add(b.nearOwn)
                fields.add(b.maxAge)
                fields.add(b.depth)
                fields.add(b.children)
                fields.add(b.speedAcc)
                fields.add(b.costAcc)
            }
            botList.add(fields)
        }
        val parentIdx = parents.map { indexOf(it) }

        val statsMap = linkedMapOf<String, Any?>(
            "avgLifespan" to stats.avgLifespan.toArray(),
            "genLength" to stats.genLength.toArray(),
            "avgFood" to stats.avgFood.toArray(),
            "avgPoison" to stats.avgPoison.toArray(),
            "diversity" to stats.diversity.toArray(),
        )
        if (social) {
            for ((name, series) in stats.socialSeries()) statsMap[name] = series.toArray()
        }
        if (wild) {
            for ((name, series) in stats.wildSeries()) statsMap[name] = series.toArray()
        }
        if (climate) {
            for ((name, series) in stats.climateSeries()) statsMap[name] = series.toArray()
        }

        val map = linkedMapOf<String, Any?>(
            "format" to FORMAT,
            "version" to 1,
            "settings" to settings.toMap(),
            "generation" to generation,
            "tick" to tick,
            "totalTicks" to totalTicks,
            "rng" to rng.state,
            "foodAcc" to foodAcc,
            "poisonAcc" to poisonAcc,
            "nextBotId" to nextBotId,
            "patchX" to patchX,
            "patchY" to patchY,
            "cells" to pack(cells),
            "genomes" to pool.map { it.encode() },
            "bots" to botList,
            "alive" to alive.copyOf(aliveCount),
            "deaths" to deathOrder.copyOf(deathCount),
            "parents" to parentIdx,
            "parentsAvgLifespan" to parentsAvgLifespan,
            "stats" to statsMap,
        )
        if (marksOn) {
            map["markScent"] = pack(markScent)
            map["markUntil"] = pack(intsToBytes(markUntil))
        }
        if (oasesMove) {
            map["patchDir"] = patchDir
            map["patchUntil"] = patchUntil
        }
        if (wild) {
            map["freeSlots"] = freeSlots.copyOf(freeCount)
            map["epoch"] = listOf(
                epDeaths.toLong(), epAgeSum, epFood, epPoison, epBirths.toLong(),
                epCross.toLong(), epChosen.toLong(), epMarks, epNear, epBotTicks,
            )
        }
        return map
    }

    fun toJson(): String = Json.write(toMap())

    /**
     * Genomes worth carrying into another world: the parents of this generation,
     * or, when there are none yet, the living bots with the most energy.
     */
    fun bestGenomes(count: Int): List<Genome> {
        if (!wild && parents.isNotEmpty()) return parents.toList()
        val living = ArrayList<Bot>(aliveCount)
        for (k in 0 until aliveCount) living.add(bots[alive[k]])
        // In the wild the most successful are those with the most children.
        living.sortWith(Comparator { a, b ->
            if (a.children != b.children) b.children - a.children
            else if (a.energy != b.energy) b.energy - a.energy
            else a.id - b.id
        })
        val out = ArrayList<Genome>()
        val seen = java.util.IdentityHashMap<Genome, Boolean>()
        for (b in living) {
            if (out.size >= count) break
            if (seen.put(b.genome, true) == null) out.add(b.genome)
        }
        return out
    }

    /** CSV with one line per finished generation. */
    fun statsCsv(): String {
        val sb = StringBuilder("generation,avg_lifespan,length_ticks,avg_food,avg_poison,diversity")
        if (social) {
            for (t in 0 until Genome.TRAITS) sb.append(',').append(Genome.TRAIT_SHORT[t].lowercase())
            sb.append(",marks_per_bot,near_own_share,scent_kinds,top_scent_share")
        }
        if (wild) {
            sb.append(",population,births,cross_share,chosen_share,avg_depth,lineages,scent_grouping")
        }
        if (climate) sb.append(",bots_hot,bots_mild,bots_cold")
        sb.append('\n')
        for (i in 0 until stats.generations) {
            sb.append(i).append(',')
                .append(stats.avgLifespan.get(i)).append(',')
                .append(stats.genLength.get(i).toInt()).append(',')
                .append(stats.avgFood.get(i)).append(',')
                .append(stats.avgPoison.get(i)).append(',')
                .append(stats.diversity.get(i))
            if (social) {
                for ((_, series) in stats.socialSeries()) sb.append(',').append(series.get(i))
            }
            if (wild) {
                for ((_, series) in stats.wildSeries()) sb.append(',').append(series.get(i))
            }
            if (climate) {
                for ((_, series) in stats.climateSeries()) sb.append(',').append(series.get(i))
            }
            sb.append('\n')
        }
        return sb.toString()
    }

    companion object {
        const val FORMAT = "evofield-world"

        const val CELL_EMPTY = 0
        const val CELL_FOOD = 1
        const val CELL_POISON = 2
        const val CELL_BOT = 3
        const val CELL_WALL = 4

        val DX = intArrayOf(0, 1, 1, 1, 0, -1, -1, -1)
        val DY = intArrayOf(-1, -1, 0, 1, 1, 1, 0, -1)

        /** New world. With [seedGenomes] the first generation is bred from them instead of being random. */
        fun create(settings: SimSettings, seedGenomes: List<Genome>? = null): World {
            var s = settings.sanitized()
            var seeds = seedGenomes?.filter { it.states == seedGenomes[0].states } ?: emptyList()
            if (seeds.isNotEmpty()) {
                s = s.copy(states = seeds[0].states)
                // Bring saved genomes into this world's layout, ability budget and scent range.
                val fit = Rng(s.seed + 13L)
                seeds = seeds.map { original ->
                    if (!s.social) {
                        original.converted(false)
                    } else {
                        val g = original.converted(true).copy()
                        g.fitBudget(s.traitBudget, fit)
                        g.scent = g.scent % s.scents
                        g
                    }
                }
            }
            val world = World(s)
            world.parents = seeds
            world.breed(seeds)
            return world
        }

        fun fromJson(text: String): World {
            val o = JsonObj.parse(text)
            if (o.str("format", "") != FORMAT) throw Json.ParseException("Not an EvoField world file")
            val settingsObj = o.obj("settings") ?: throw Json.ParseException("No settings")
            val settings = SimSettings.fromJson(settingsObj)
            val world = World(settings)
            val n = world.w * world.h

            val cells = unpack(o.str("cells", ""), n) ?: throw Json.ParseException("Bad cell data")
            for (i in 0 until n) {
                // Bots are restored from the bot list; anything unknown becomes empty.
                val c = cells[i].toInt()
                world.cells[i] = if (c == CELL_BOT || c < 0 || c > CELL_WALL) CELL_EMPTY.toByte() else cells[i]
            }
            world.botAt.fill(-1)

            if (world.marksOn) {
                val scent = unpack(o.str("markScent", ""), n)
                val until = unpack(o.str("markUntil", ""), n * 4)
                if (scent != null && until != null) {
                    System.arraycopy(scent, 0, world.markScent, 0, n)
                    bytesToInts(until, world.markUntil)
                }
            }

            val pool = o.list("genomes").map {
                val g = Genome.decode(settings.states, it as? String ?: "")
                    ?: throw Json.ParseException("Bad genome")
                if (g.social != settings.social) throw Json.ParseException("Genome layout does not match the world")
                g
            }
            fun genomeAt(i: Int): Genome =
                if (i >= 0 && i < pool.size) pool[i] else throw Json.ParseException("Bad genome index")

            val list = ArrayList<Bot>()
            for (item in o.list("bots")) {
                val f = (item as? List<*>)?.map { (it as? Number)?.toInt() ?: 0 }
                    ?: throw Json.ParseException("Bad bot")
                if (f.size < 13) throw Json.ParseException("Bad bot")
                val b = Bot(f[0], genomeAt(f[1]), f[2], f[3].coerceIn(0, 3))
                b.x = f[4].coerceIn(0, world.w - 1)
                b.y = f[5].coerceIn(0, world.h - 1)
                b.dir = f[6] and 7
                b.energy = f[7]
                b.state = f[8].coerceIn(0, settings.states - 1)
                b.age = f[9]
                b.foodEaten = f[10]
                b.poisonEaten = f[11]
                b.alive = f[12] != 0
                if (f.size >= 19) {
                    b.marks = f[13]
                    b.warmSaved = f[14]
                    b.nearOwn = f[15]
                    b.maxAge = maxOf(1, f[16])
                    b.depth = f[17]
                    b.children = f[18]
                }
                if (f.size >= 21) {
                    b.speedAcc = f[19].coerceIn(0, Genome.TRAIT_MAX)
                    b.costAcc = f[20].coerceIn(0, 99)
                }
                list.add(b)
            }
            world.bots = list
            for (i in list.indices) {
                val b = list[i]
                if (b.alive) {
                    val c = b.y * world.w + b.x
                    world.cells[c] = CELL_BOT.toByte()
                    world.botAt[c] = i
                }
            }

            fun indexList(key: String): IntArray {
                val src = o.list(key)
                val out = IntArray(src.size)
                for (i in src.indices) {
                    val v = (src[i] as? Number)?.toInt() ?: -1
                    if (v < 0 || v >= list.size) throw Json.ParseException("Bad index in $key")
                    out[i] = v
                }
                return out
            }

            val aliveSaved = indexList("alive")
            val capacity = if (settings.wild) settings.maxPopulation + list.size + 16 else list.size
            world.alive = IntArray(capacity)
            System.arraycopy(aliveSaved, 0, world.alive, 0, minOf(aliveSaved.size, list.size))
            world.aliveCount = minOf(aliveSaved.size, list.size)
            if (settings.wild) {
                val free = indexList("freeSlots")
                world.freeSlots = IntArray(capacity)
                System.arraycopy(free, 0, world.freeSlots, 0, minOf(free.size, capacity))
                world.freeCount = minOf(free.size, capacity)
                world.newborn = IntArray(capacity)
                val ep = o.list("epoch").map { (it as? Number)?.toLong() ?: 0L }
                if (ep.size >= 10) {
                    world.epDeaths = ep[0].toInt()
                    world.epAgeSum = ep[1]
                    world.epFood = ep[2]
                    world.epPoison = ep[3]
                    world.epBirths = ep[4].toInt()
                    world.epCross = ep[5].toInt()
                    world.epChosen = ep[6].toInt()
                    world.epMarks = ep[7]
                    world.epNear = ep[8]
                    world.epBotTicks = ep[9]
                }
            }
            val deaths = indexList("deaths")
            world.deathOrder = IntArray(list.size)
            System.arraycopy(deaths, 0, world.deathOrder, 0, minOf(deaths.size, list.size))
            world.deathCount = minOf(deaths.size, list.size)

            world.generation = o.int("generation", 0)
            world.tick = o.int("tick", 0)
            if (world.climate) world.updateClimate()
            world.totalTicks = o.long("totalTicks", 0L)
            world.rng.state = o.long("rng", settings.seed)
            world.foodAcc = o.float("foodAcc", 0f)
            world.poisonAcc = o.float("poisonAcc", 0f)
            world.nextBotId = o.int("nextBotId", 1)
            world.patchX = o.list("patchX").map { (it as? Number)?.toInt() ?: 0 }.toIntArray()
            world.patchY = o.list("patchY").map { (it as? Number)?.toInt() ?: 0 }.toIntArray()
            if (world.patchX.size != world.patchY.size) {
                world.patchX = IntArray(0)
                world.patchY = IntArray(0)
            }
            if (world.oasesMove) {
                val n2 = world.patchX.size
                val dirs = o.list("patchDir").map { ((it as? Number)?.toInt() ?: 0) and 7 }
                val untils = o.list("patchUntil").map { (it as? Number)?.toInt() ?: Int.MAX_VALUE }
                world.patchDir = IntArray(n2) { i -> if (i < dirs.size) dirs[i] else 0 }
                world.patchUntil = IntArray(n2) { i -> if (i < untils.size) untils[i] else Int.MAX_VALUE }
            }
            for (i in 0 until n) {
                val c = world.cells[i].toInt()
                if (c == CELL_FOOD) world.foodCells++ else if (c == CELL_POISON) world.poisonCells++
            }
            world.parents = o.list("parents").map { genomeAt((it as? Number)?.toInt() ?: -1) }
            world.parentsAvgLifespan = o.float("parentsAvgLifespan", 0f)

            val st = o.obj("stats")
            if (st != null) {
                fun series(key: String): FloatArray =
                    st.list(key).map { (it as? Number)?.toFloat() ?: 0f }.toFloatArray()
                val div = series("diversity")
                val count = div.size
                fun fit(a: FloatArray): FloatArray = if (a.size == count) a else a.copyOf(count)
                world.stats.avgLifespan.setAll(fit(series("avgLifespan")))
                world.stats.genLength.setAll(fit(series("genLength")))
                world.stats.avgFood.setAll(fit(series("avgFood")))
                world.stats.avgPoison.setAll(fit(series("avgPoison")))
                if (settings.social) {
                    for ((name, target) in world.stats.socialSeries()) target.setAll(fit(series(name)))
                }
                if (settings.wild) {
                    for ((name, target) in world.stats.wildSeries()) target.setAll(fit(series(name)))
                }
                if (settings.climate) {
                    for ((name, target) in world.stats.climateSeries()) target.setAll(fit(series(name)))
                }
                world.stats.diversity.setAll(div)
            }
            return world
        }

        private fun intsToBytes(values: IntArray): ByteArray {
            val out = ByteArray(values.size * 4)
            for (i in values.indices) {
                val v = values[i]
                out[i * 4] = (v ushr 24).toByte()
                out[i * 4 + 1] = (v ushr 16).toByte()
                out[i * 4 + 2] = (v ushr 8).toByte()
                out[i * 4 + 3] = v.toByte()
            }
            return out
        }

        private fun bytesToInts(bytes: ByteArray, into: IntArray) {
            for (i in into.indices) {
                into[i] = ((bytes[i * 4].toInt() and 255) shl 24) or
                    ((bytes[i * 4 + 1].toInt() and 255) shl 16) or
                    ((bytes[i * 4 + 2].toInt() and 255) shl 8) or
                    (bytes[i * 4 + 3].toInt() and 255)
            }
        }

        private fun pack(data: ByteArray): String {
            val deflater = Deflater(Deflater.BEST_SPEED)
            deflater.setInput(data)
            deflater.finish()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(65536)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                out.write(buf, 0, n)
            }
            deflater.end()
            return Base64.getEncoder().encodeToString(out.toByteArray())
        }

        private fun unpack(text: String, expected: Int): ByteArray? {
            return try {
                val packed = Base64.getDecoder().decode(text)
                val inflater = Inflater()
                inflater.setInput(packed)
                val out = ByteArray(expected)
                var pos = 0
                while (pos < expected && !inflater.finished()) {
                    val n = inflater.inflate(out, pos, expected - pos)
                    if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                    pos += n
                }
                inflater.end()
                if (pos != expected) null else out
            } catch (e: Exception) {
                null
            }
        }
    }
}
