package com.evofield.sim

/**
 * A bot's genome.
 *
 * The main part is the rule table of a finite-state automaton: for every pair
 * (internal state, what the bot sees) it holds the action to perform and the
 * state to switch to. Rule index = state * percepts + percept.
 *
 * There are two layouts:
 *  - classic: 13 views, 4 actions. Exactly the first version of the app.
 *  - social: 18 views (scent marks, own and foreign bots), 6 actions (adds "mark" and "reproduce"),
 *    plus ability genes with a fixed point budget and a scent gene.
 *
 * This class is the only place that knows how a decision is made, so another
 * kind of brain (for example a small neural network) can replace it later
 * behind the same "percept in, action out" boundary.
 */
class Genome(
    val states: Int,
    val social: Boolean,
    val action: ByteArray,
    val next: ByteArray,
    /** Ability points, [TRAITS] values of 0..[TRAIT_MAX]; all zero in the classic layout. */
    val traits: ByteArray = ByteArray(TRAITS),
    /** Scent tag: bots with the same tag treat each other as their own. */
    var scent: Int = 0,
) {
    val percepts: Int get() = if (social) SOCIAL_PERCEPTS else CLASSIC_PERCEPTS
    val actions: Int get() = if (social) SOCIAL_ACTIONS else CLASSIC_ACTIONS
    val size: Int get() = states * percepts

    /** States the automaton may actually use; in the social layout the mind ability limits them. */
    val usableStates: Int
        get() = if (social) minOf(states, 2 + 2 * traits[T_MIND]) else states

    fun copy(): Genome = Genome(states, social, action.copyOf(), next.copyOf(), traits.copyOf(), scent)

    /** Rewrites one random rule. */
    fun mutateOne(rng: Rng) {
        val i = rng.nextInt(size)
        val oldA = action[i]
        val oldN = next[i]
        val actionCount = actions
        // Retry a few times so that a mutation really changes something.
        for (attempt in 0 until 4) {
            action[i] = rng.nextInt(actionCount).toByte()
            next[i] = rng.nextInt(states).toByte()
            if (action[i] != oldA || next[i] != oldN) break
        }
    }

    /** Moves one ability point from one ability to another; the total stays the same. */
    fun mutateTraits(rng: Rng) {
        var from = -1
        var to = -1
        for (attempt in 0 until 16) {
            val a = rng.nextInt(TRAITS)
            if (traits[a] > 0) {
                from = a
                break
            }
        }
        if (from < 0) return
        for (attempt in 0 until 16) {
            val b = rng.nextInt(TRAITS)
            if (b != from && traits[b] < TRAIT_MAX) {
                to = b
                break
            }
        }
        if (to < 0) return
        traits[from]--
        traits[to]++
    }

    /** Hands out ability points at random until they add up to [budget]. */
    fun spendPoints(budget: Int, rng: Rng) {
        var left = minOf(budget, TRAITS * TRAIT_MAX)
        for (i in 0 until TRAITS) left -= traits[i]
        while (left > 0) {
            val t = rng.nextInt(TRAITS)
            if (traits[t] < TRAIT_MAX) {
                traits[t]++
                left--
            }
        }
    }

    /** Makes the ability points add up to [budget], removing or adding as needed. */
    fun fitBudget(budget: Int, rng: Rng) {
        val target = minOf(budget, TRAITS * TRAIT_MAX)
        var sum = 0
        for (i in 0 until TRAITS) sum += traits[i]
        while (sum > target) {
            val t = rng.nextInt(TRAITS)
            if (traits[t] > 0) {
                traits[t]--
                sum--
            }
        }
        if (sum < target) spendPoints(target, rng)
    }

    /** Number of rules that differ from [other]. */
    fun distance(other: Genome): Int {
        if (other.states != states || other.social != social) return size
        var d = 0
        for (i in 0 until size) {
            if (action[i] != other.action[i] || next[i] != other.next[i]) d++
        }
        return d
    }

    /**
     * Two hex digits per rule: action, next state. The social layout adds
     * ":" followed by the ability points and the scent, one hex digit each.
     */
    fun encode(): String {
        val sb = StringBuilder(size * 2 + 8)
        for (i in 0 until size) {
            sb.append(HEX[action[i].toInt() and 15])
            sb.append(HEX[next[i].toInt() and 15])
        }
        if (social) {
            sb.append(':')
            for (t in 0 until TRAITS) sb.append(HEX[traits[t].toInt() and 15])
            sb.append(HEX[scent and 15])
        }
        return sb.toString()
    }

    /** The same behaviour in the other layout, as far as it can be expressed there. */
    fun converted(toSocial: Boolean): Genome {
        if (toSocial == social) return this
        val p = if (toSocial) SOCIAL_PERCEPTS else CLASSIC_PERCEPTS
        val maxAction = if (toSocial) SOCIAL_ACTIONS else CLASSIC_ACTIONS
        val a = ByteArray(states * p)
        val n = ByteArray(states * p)
        for (st in 0 until states) {
            for (view in 0 until p) {
                // Which view of this genome answers for [view] of the new layout.
                val source = if (toSocial) socialToClassicView(view) else classicToSocialView(view)
                val from = st * percepts + source
                val to = st * p + view
                var act = action[from]
                if (act >= maxAction) act = ACT_LEFT.toByte()
                a[to] = act
                n[to] = next[from]
            }
        }
        val t = ByteArray(TRAITS)
        if (toSocial) for (i in 0 until TRAITS) t[i] = 2
        return Genome(states, toSocial, a, n, t, 0)
    }

    companion object {
        const val MAX_STATES = 16

        /** Longest sight in the classic layout, and the number of distance classes in both. */
        const val MAX_VISION = 3

        // ---- classic views: 0 = nothing, then kind * 3 + (distance - 1) + 1
        const val SEE_FOOD = 0
        const val SEE_POISON = 1
        const val SEE_BOT = 2
        const val SEE_WALL = 3
        const val CLASSIC_PERCEPTS = 13

        // ---- social views: 0 nothing, 1 own scent ahead, 2 foreign scent ahead,
        //      then 3 + kind * 3 + distance class (0 next to the bot, 1 near, 2 far)
        const val VIEW_OWN_SCENT = 1
        const val VIEW_FOREIGN_SCENT = 2
        /** With a climate the same two rows mean: the cell ahead is more / less comfortable. */
        const val VIEW_MILDER = 1
        const val VIEW_HARSHER = 2
        const val S_FOOD = 0
        const val S_POISON = 1
        const val S_WALL = 2
        const val S_OWN_BOT = 3
        const val S_FOREIGN_BOT = 4
        const val SOCIAL_PERCEPTS = 18

        const val ACT_MOVE = 0
        const val ACT_LEFT = 1
        const val ACT_RIGHT = 2
        const val ACT_EAT = 3
        /**
         * Step forward only if the cell ahead is empty (social layout only).
         * Leaves a scent mark behind when marks are switched on.
         */
        const val ACT_MARK = 4
        /** Divide, or cross with the bot ahead (social layout; has an effect only in the wild mode). */
        const val ACT_REPRODUCE = 5
        const val CLASSIC_ACTIONS = 4
        const val SOCIAL_ACTIONS = 6

        // ---- abilities
        /** Sight reaches 1 + points cells. */
        const val T_VISION = 0
        /** Each point removes 16 % of poison damage. */
        const val T_RESIST = 1
        /** Protects from cold, a burden in heat. */
        const val T_FUR = 2
        /** Points out of 5 are the chance of a second action in a tick; it costs extra, most in the cold. */
        const val T_SPEED = 3
        /** What the bot gets from own neighbours: warmth, less poison damage, longer sight. */
        const val T_SOCIAL = 4
        /** Usable internal states: 2 + 2 * points. */
        const val T_MIND = 5
        /** Fat: energy the bot can store (50 % of the maximum plus 10 % per point) and a little insulation. */
        const val T_RESERVE = 6
        const val TRAITS = 7
        const val TRAIT_MAX = 5
        val TRAIT_NAMES = arrayOf(
            "vision", "poison resistance", "fur", "speed", "herd", "mind", "fat",
        )
        val TRAIT_SHORT = arrayOf("Vision", "Resist", "Fur", "Speed", "Herd", "Mind", "Fat")

        private const val HEX = "0123456789abcdef"

        val ACTION_SYMBOLS = arrayOf("M", "L", "R", "E", "S", "B")
        val ACTION_NAMES = arrayOf("move", "turn left", "turn right", "eat", "careful step", "reproduce")
        private val CLASSIC_KINDS = arrayOf("food", "poison", "bot", "wall")
        private val SOCIAL_KINDS = arrayOf("food", "poison", "wall", "own", "foreign")
        private val DISTANCE_CLASSES = arrayOf("next", "near", "far")

        fun percept(kind: Int, distance: Int): Int = 1 + kind * MAX_VISION + (distance - 1)

        fun socialPercept(kind: Int, distance: Int): Int {
            val cls = if (distance <= 1) 0 else if (distance <= 3) 1 else 2
            return 3 + kind * 3 + cls
        }

        fun perceptName(social: Boolean, p: Int, climate: Boolean = false): String {
            if (p == 0) return "empty"
            if (social && climate && p == VIEW_MILDER) return "milder ahead"
            if (social && climate && p == VIEW_HARSHER) return "harsher ahead"
            if (!social) {
                val k = (p - 1) / MAX_VISION
                val d = (p - 1) % MAX_VISION + 1
                return CLASSIC_KINDS[k] + " " + d
            }
            if (p == VIEW_OWN_SCENT) return "own scent"
            if (p == VIEW_FOREIGN_SCENT) return "foreign scent"
            return SOCIAL_KINDS[(p - 3) / 3] + " " + DISTANCE_CLASSES[(p - 3) % 3]
        }

        /** For a social view, the classic view whose rule is the closest match. */
        private fun socialToClassicView(view: Int): Int {
            if (view < 3) return 0
            val kind = (view - 3) / 3
            val cls = (view - 3) % 3
            val classicKind = when (kind) {
                S_FOOD -> SEE_FOOD
                S_POISON -> SEE_POISON
                S_WALL -> SEE_WALL
                else -> SEE_BOT
            }
            return 1 + classicKind * MAX_VISION + cls
        }

        /** For a classic view, the social view whose rule is the closest match. */
        private fun classicToSocialView(view: Int): Int {
            if (view == 0) return 0
            val kind = (view - 1) / MAX_VISION
            val cls = (view - 1) % MAX_VISION
            val socialKind = when (kind) {
                SEE_FOOD -> S_FOOD
                SEE_POISON -> S_POISON
                SEE_WALL -> S_WALL
                else -> S_OWN_BOT
            }
            return 3 + socialKind * 3 + cls
        }

        fun random(states: Int, rng: Rng): Genome {
            val n = states * CLASSIC_PERCEPTS
            val a = ByteArray(n)
            val s = ByteArray(n)
            for (i in 0 until n) {
                a[i] = rng.nextInt(CLASSIC_ACTIONS).toByte()
                s[i] = rng.nextInt(states).toByte()
            }
            return Genome(states, false, a, s)
        }

        fun randomSocial(states: Int, budget: Int, scents: Int, rng: Rng): Genome {
            val n = states * SOCIAL_PERCEPTS
            val a = ByteArray(n)
            val s = ByteArray(n)
            for (i in 0 until n) {
                a[i] = rng.nextInt(SOCIAL_ACTIONS).toByte()
                s[i] = rng.nextInt(states).toByte()
            }
            val g = Genome(states, true, a, s, ByteArray(TRAITS), rng.nextInt(scents))
            g.spendPoints(budget, rng)
            return g
        }

        /** Child takes every state (a whole block of rules) from one of the two parents. */
        fun cross(a: Genome, b: Genome, rng: Rng): Genome {
            val child = a.copy()
            if (b.states != a.states || b.social != a.social) return child
            val p = a.percepts
            for (st in 0 until a.states) {
                if (rng.nextInt(2) == 1) {
                    val from = st * p
                    System.arraycopy(b.action, from, child.action, from, p)
                    System.arraycopy(b.next, from, child.next, from, p)
                }
            }
            if (a.social) {
                // Abilities come as a whole set from one parent, so the budget is kept.
                if (rng.nextInt(2) == 1) System.arraycopy(b.traits, 0, child.traits, 0, TRAITS)
                if (rng.nextInt(2) == 1) child.scent = b.scent
            }
            return child
        }

        fun decode(states: Int, text: String): Genome? {
            if (states < 1 || states > MAX_STATES) return null
            val colon = text.indexOf(':')
            val social = colon >= 0
            val rules = if (social) text.substring(0, colon) else text
            val percepts = if (social) SOCIAL_PERCEPTS else CLASSIC_PERCEPTS
            val actionCount = if (social) SOCIAL_ACTIONS else CLASSIC_ACTIONS
            val n = states * percepts
            if (rules.length != n * 2) return null
            val a = ByteArray(n)
            val s = ByteArray(n)
            for (i in 0 until n) {
                val x = Character.digit(rules[i * 2], 16)
                val y = Character.digit(rules[i * 2 + 1], 16)
                if (x < 0 || y < 0 || x >= actionCount || y >= states) return null
                a[i] = x.toByte()
                s[i] = y.toByte()
            }
            if (!social) return Genome(states, false, a, s)
            val tail = text.substring(colon + 1)
            if (tail.length != TRAITS + 1) return null
            val t = ByteArray(TRAITS)
            for (i in 0 until TRAITS) {
                val v = Character.digit(tail[i], 16)
                if (v < 0 || v > TRAIT_MAX) return null
                t[i] = v.toByte()
            }
            val scent = Character.digit(tail[TRAITS], 16)
            if (scent < 0) return null
            return Genome(states, true, a, s, t, scent)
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
    val social: Boolean get() = genomes.isNotEmpty() && genomes[0].social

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
