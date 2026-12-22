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

    val generations: Int get() = diversity.size
}

/**
 * The whole simulation state and its rules. Not thread safe: one thread owns a world.
 */
class World private constructor(val settings: SimSettings) {

    val w = settings.width
    val h = settings.height
    val cells = ByteArray(w * h)
    private val botAt = IntArray(w * h)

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
    private var nextBotId = 1

    /** Genomes the current generation was bred from; empty for a random start. */
    var parents: List<Genome> = emptyList()
        private set
    var parentsAvgLifespan = 0f
        private set

    val stats = Stats()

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

    /** What the bot sees along its heading: 0 or kind/distance of the first object. */
    fun perceptOf(b: Bot): Int {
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

    // ---------------------------------------------------------------- generation setup

    private fun startGeneration(genomes: List<Genome>, families: IntArray, origins: IntArray) {
        cells.fill(CELL_EMPTY.toByte())
        botAt.fill(-1)
        tick = 0
        foodAcc = 0f
        poisonAcc = 0f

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

        val foodCount = (w.toLong() * h * settings.initialFoodPct / 100f).toInt()
        val poisonCount = (w.toLong() * h * settings.initialPoisonPct / 100f).toInt()
        for (i in 0 until foodCount) spawn(CELL_FOOD, 4)
        for (i in 0 until poisonCount) spawn(CELL_POISON, 4)

        val list = ArrayList<Bot>(genomes.size)
        for (i in genomes.indices) {
            val b = Bot(nextBotId++, genomes[i], families[i], origins[i])
            b.energy = settings.startEnergy
            b.dir = rng.nextInt(8)
            val c = findFreeCell()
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
        alive = IntArray(list.size)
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
        for (attempt in 0 until attempts) {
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
            val c = y * w + x
            if (cells[c].toInt() == CELL_EMPTY) {
                cells[c] = kind.toByte()
                return
            }
        }
    }

    // ---------------------------------------------------------------- one tick

    /** Advances the world by one tick. Returns true if a generation ended on this tick. */
    fun tick(): Boolean {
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
                stepBot(alive[j])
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

    private fun stepBot(index: Int) {
        val b = bots[index]
        val g = b.genome
        val percept = perceptOf(b)
        val rule = b.state * Genome.PERCEPTS + percept
        b.lastRule = rule
        if (b.usage[rule] < Int.MAX_VALUE) b.usage[rule]++
        b.state = g.next[rule].toInt()

        when (g.action[rule].toInt()) {
            Genome.ACT_MOVE -> {
                val tx = wrapX(b.x + DX[b.dir])
                val ty = wrapY(b.y + DY[b.dir])
                val t = ty * w + tx
                val c = cells[t].toInt()
                if (c == CELL_EMPTY || c == CELL_FOOD || c == CELL_POISON) {
                    // Stepping on food tramples it; stepping on poison hurts.
                    if (c == CELL_POISON) {
                        b.energy -= settings.poisonDamage
                        b.poisonEaten++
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
                    b.energy = minOf(settings.maxEnergy, b.energy + settings.foodEnergy)
                    b.foodEaten++
                } else if (c == CELL_POISON) {
                    cells[t] = CELL_EMPTY.toByte()
                    b.energy -= settings.poisonDamage
                    b.poisonEaten++
                }
            }
        }

        b.energy -= 1
        b.age++
        if (b.energy <= 0) {
            b.energy = 0
            b.alive = false
            val c = b.y * w + b.x
            cells[c] = CELL_EMPTY.toByte()
            botAt[c] = -1
            deathOrder[deathCount++] = index
        }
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
        // Added last: its size is what readers use as the number of finished generations.
        stats.diversity.add(measureDiversity())

        parents = newParents
        parentsAvgLifespan = avgLife
        generation++
        breed(newParents)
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
                genomes.add(Genome.random(settings.states, rng))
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
            botList.add(
                listOf(
                    b.id, indexOf(b.genome), b.family, b.origin, b.x, b.y, b.dir, b.energy,
                    b.state, b.age, b.foodEaten, b.poisonEaten, if (b.alive) 1 else 0,
                )
            )
        }
        val parentIdx = parents.map { indexOf(it) }

        return linkedMapOf(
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
            "stats" to linkedMapOf(
                "avgLifespan" to stats.avgLifespan.toArray(),
                "genLength" to stats.genLength.toArray(),
                "avgFood" to stats.avgFood.toArray(),
                "avgPoison" to stats.avgPoison.toArray(),
                "diversity" to stats.diversity.toArray(),
            ),
        )
    }

    fun toJson(): String = Json.write(toMap())

    /** CSV with one line per finished generation. */
    fun statsCsv(): String {
        val sb = StringBuilder("generation,avg_lifespan,length_ticks,avg_food,avg_poison,diversity\n")
        for (i in 0 until stats.generations) {
            sb.append(i).append(',')
                .append(stats.avgLifespan.get(i)).append(',')
                .append(stats.genLength.get(i).toInt()).append(',')
                .append(stats.avgFood.get(i)).append(',')
                .append(stats.avgPoison.get(i)).append(',')
                .append(stats.diversity.get(i)).append('\n')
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
            val seeds = seedGenomes?.filter { it.states == seedGenomes[0].states } ?: emptyList()
            if (seeds.isNotEmpty()) s = s.copy(states = seeds[0].states)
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
            System.arraycopy(cells, 0, world.cells, 0, n)
            world.botAt.fill(-1)

            val pool = o.list("genomes").map {
                Genome.decode(settings.states, it as? String ?: "")
                    ?: throw Json.ParseException("Bad genome")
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
            world.alive = IntArray(list.size)
            System.arraycopy(aliveSaved, 0, world.alive, 0, minOf(aliveSaved.size, list.size))
            world.aliveCount = minOf(aliveSaved.size, list.size)
            val deaths = indexList("deaths")
            world.deathOrder = IntArray(list.size)
            System.arraycopy(deaths, 0, world.deathOrder, 0, minOf(deaths.size, list.size))
            world.deathCount = minOf(deaths.size, list.size)

            world.generation = o.int("generation", 0)
            world.tick = o.int("tick", 0)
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
                world.stats.diversity.setAll(div)
            }
            return world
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
                if (pos != expected) return null
                // Bots are restored from the bot list; anything unknown becomes empty.
                for (i in 0 until expected) {
                    val c = out[i].toInt()
                    if (c == CELL_BOT || c < 0 || c > CELL_WALL) out[i] = CELL_EMPTY.toByte()
                }
                out
            } catch (e: Exception) {
                null
            }
        }
    }
}
