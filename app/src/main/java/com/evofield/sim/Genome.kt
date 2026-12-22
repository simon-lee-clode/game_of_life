package com.evofield.sim

/**
 * A bot's genome: a rule table of a finite-state automaton.
 *
 * For every pair (internal state, what the bot sees ahead) the table holds
 * one rule: the action to perform and the state to switch to.
 * Rule index = state * PERCEPTS + percept.
 *
 * This class is the only place that knows how a decision is made, so another
 * kind of brain (for example a small neural network) can replace it later
 * behind the same "percept in, action out" boundary.
 */
class Genome(val states: Int, val action: ByteArray, val next: ByteArray) {

    val size: Int get() = states * PERCEPTS

    fun copy(): Genome = Genome(states, action.copyOf(), next.copyOf())

    /** Rewrites one random rule. */
    fun mutateOne(rng: Rng) {
        val i = rng.nextInt(size)
        val oldA = action[i]
        val oldN = next[i]
        // Retry a few times so that a mutation really changes something.
        for (attempt in 0 until 4) {
            action[i] = rng.nextInt(ACTIONS).toByte()
            next[i] = rng.nextInt(states).toByte()
            if (action[i] != oldA || next[i] != oldN) break
        }
    }

    /** Number of rules that differ from [other]. */
    fun distance(other: Genome): Int {
        if (other.states != states) return size
        var d = 0
        for (i in 0 until size) {
            if (action[i] != other.action[i] || next[i] != other.next[i]) d++
        }
        return d
    }

    /** Two hex digits per rule: action, next state. */
    fun encode(): String {
        val sb = StringBuilder(size * 2)
        for (i in 0 until size) {
            sb.append(HEX[action[i].toInt() and 15])
            sb.append(HEX[next[i].toInt() and 15])
        }
        return sb.toString()
    }

    companion object {
        const val MAX_STATES = 16
        const val MAX_VISION = 3

        // What a cell can contain, as seen by a bot.
        const val SEE_FOOD = 0
        const val SEE_POISON = 1
        const val SEE_BOT = 2
        const val SEE_WALL = 3
        const val SEE_KINDS = 4

        /** 0 = nothing within sight, then kind * 3 + (distance - 1) + 1. */
        const val PERCEPTS = 1 + SEE_KINDS * MAX_VISION

        const val ACT_MOVE = 0
        const val ACT_LEFT = 1
        const val ACT_RIGHT = 2
        const val ACT_EAT = 3
        /** Actions available now. Codes 4..15 are reserved for attack, give, divide. */
        const val ACTIONS = 4

        private const val HEX = "0123456789abcdef"

        val ACTION_SYMBOLS = arrayOf("M", "L", "R", "E")
        val ACTION_NAMES = arrayOf("move", "turn left", "turn right", "eat")
        private val KIND_NAMES = arrayOf("food", "poison", "bot", "wall")

        fun percept(kind: Int, distance: Int): Int = 1 + kind * MAX_VISION + (distance - 1)

        fun perceptName(p: Int): String {
            if (p == 0) return "empty"
            val k = (p - 1) / MAX_VISION
            val d = (p - 1) % MAX_VISION + 1
            return KIND_NAMES[k] + " " + d
        }

        fun random(states: Int, rng: Rng): Genome {
            val n = states * PERCEPTS
            val a = ByteArray(n)
            val s = ByteArray(n)
            for (i in 0 until n) {
                a[i] = rng.nextInt(ACTIONS).toByte()
                s[i] = rng.nextInt(states).toByte()
            }
            return Genome(states, a, s)
        }

        /** Child takes every state (a whole block of rules) from one of the two parents. */
        fun cross(a: Genome, b: Genome, rng: Rng): Genome {
            val child = a.copy()
            if (b.states != a.states) return child
            for (st in 0 until a.states) {
                if (rng.nextInt(2) == 1) {
                    val from = st * PERCEPTS
                    System.arraycopy(b.action, from, child.action, from, PERCEPTS)
                    System.arraycopy(b.next, from, child.next, from, PERCEPTS)
                }
            }
            return child
        }

        fun decode(states: Int, text: String): Genome? {
            if (states < 1 || states > MAX_STATES) return null
            val n = states * PERCEPTS
            if (text.length != n * 2) return null
            val a = ByteArray(n)
            val s = ByteArray(n)
            for (i in 0 until n) {
                val x = Character.digit(text[i * 2], 16)
                val y = Character.digit(text[i * 2 + 1], 16)
                if (x < 0 || y < 0 || x >= ACTIONS || y >= states) return null
                a[i] = x.toByte()
                s[i] = y.toByte()
            }
            return Genome(states, a, s)
        }
    }
}

/** A named group of genomes kept in the library and used to seed a new world. */
class GenomeSet(
    val name: String,
    val states: Int,
    val genomes: List<Genome>,
    val generation: Int,
    val avgLifespan: Float,
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "name" to name,
        "states" to states,
        "generation" to generation,
        "avgLifespan" to avgLifespan,
        "genomes" to genomes.map { it.encode() },
    )

    companion object {
        fun fromJson(o: JsonObj): GenomeSet? {
            val states = o.int("states", 0)
            val list = o.list("genomes").mapNotNull { (it as? String)?.let { s -> Genome.decode(states, s) } }
            if (list.isEmpty()) return null
            return GenomeSet(
                name = o.str("name", "genomes"),
                states = states,
                genomes = list,
                generation = o.int("generation", 0),
                avgLifespan = o.float("avgLifespan", 0f),
            )
        }
    }
}
