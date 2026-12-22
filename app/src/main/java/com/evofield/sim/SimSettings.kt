package com.evofield.sim

/** All parameters of a simulation. Immutable; a world is created from one instance. */
data class SimSettings(
    val width: Int = 150,
    val height: Int = 150,
    /** Bots created at the start of every generation. */
    val population: Int = 100,
    /** A generation ends when this many bots are left; they become the parents. */
    val survivors: Int = 10,
    /** Internal states of the rule-table genome. */
    val states: Int = 8,
    /** How many cells ahead a bot sees (1..3). */
    val vision: Int = 3,
    val startEnergy: Int = 30,
    val maxEnergy: Int = 99,
    val foodEnergy: Int = 20,
    val poisonDamage: Int = 15,
    /** Percent of cells filled at the start of a generation. */
    val initialFoodPct: Float = 6f,
    val initialPoisonPct: Float = 2f,
    val wallPct: Float = 0f,
    /** Food cells spawned per tick at the start of a generation. */
    val foodPerTick: Float = 8f,
    /** Ticks after which the spawn rate halves; 0 keeps it constant. */
    val foodHalfLife: Int = 300,
    /** Poison spawn rate as a fraction of the food spawn rate. */
    val poisonRatio: Float = 0.5f,
    /** Spawn food and poison in patches instead of uniformly. */
    val patches: Boolean = false,
    val patchCount: Int = 8,
    val patchRadius: Int = 10,
    /** Share of the new generation that are exact copies of parents. */
    val clonePct: Int = 50,
    /** Share produced by crossing two parents. The rest are mutants. */
    val crossPct: Int = 30,
    /** A mutant gets 1..mutationMax rules rewritten at random. */
    val mutationMax: Int = 3,
    /** Safety limit for one generation; the best by energy are taken when reached. */
    val maxGenTicks: Int = 20000,
    val seed: Long = 1L,
) {
    val mutantPct: Int get() = 100 - clonePct - crossPct

    /** Returns a copy with every value forced into a workable range. */
    fun sanitized(): SimSettings {
        val w = width.coerceIn(20, 2000)
        val h = height.coerceIn(20, 2000)
        val cells = w * h
        val pop = population.coerceIn(2, minOf(20000, cells / 4))
        val clone = clonePct.coerceIn(0, 100)
        val cross = crossPct.coerceIn(0, 100 - clone)
        val maxE = maxEnergy.coerceIn(5, 9999)
        return copy(
            width = w,
            height = h,
            population = pop,
            survivors = survivors.coerceIn(1, pop - 1),
            states = states.coerceIn(1, Genome.MAX_STATES),
            vision = vision.coerceIn(1, Genome.MAX_VISION),
            maxEnergy = maxE,
            startEnergy = startEnergy.coerceIn(1, maxE),
            foodEnergy = foodEnergy.coerceIn(1, maxE),
            poisonDamage = poisonDamage.coerceIn(0, maxE),
            initialFoodPct = initialFoodPct.coerceIn(0f, 40f),
            initialPoisonPct = initialPoisonPct.coerceIn(0f, 40f),
            wallPct = wallPct.coerceIn(0f, 30f),
            foodPerTick = foodPerTick.coerceIn(0f, 10000f),
            foodHalfLife = foodHalfLife.coerceIn(0, 1000000),
            poisonRatio = poisonRatio.coerceIn(0f, 10f),
            patchCount = patchCount.coerceIn(1, 200),
            patchRadius = patchRadius.coerceIn(1, 500),
            clonePct = clone,
            crossPct = cross,
            mutationMax = mutationMax.coerceIn(1, 50),
            maxGenTicks = maxGenTicks.coerceIn(100, 10000000),
        )
    }

    fun toMap(): Map<String, Any?> = linkedMapOf(
        "width" to width,
        "height" to height,
        "population" to population,
        "survivors" to survivors,
        "states" to states,
        "vision" to vision,
        "startEnergy" to startEnergy,
        "maxEnergy" to maxEnergy,
        "foodEnergy" to foodEnergy,
        "poisonDamage" to poisonDamage,
        "initialFoodPct" to initialFoodPct,
        "initialPoisonPct" to initialPoisonPct,
        "wallPct" to wallPct,
        "foodPerTick" to foodPerTick,
        "foodHalfLife" to foodHalfLife,
        "poisonRatio" to poisonRatio,
        "patches" to patches,
        "patchCount" to patchCount,
        "patchRadius" to patchRadius,
        "clonePct" to clonePct,
        "crossPct" to crossPct,
        "mutationMax" to mutationMax,
        "maxGenTicks" to maxGenTicks,
        "seed" to seed,
    )

    companion object {
        fun fromJson(o: JsonObj): SimSettings {
            val d = SimSettings()
            return SimSettings(
                width = o.int("width", d.width),
                height = o.int("height", d.height),
                population = o.int("population", d.population),
                survivors = o.int("survivors", d.survivors),
                states = o.int("states", d.states),
                vision = o.int("vision", d.vision),
                startEnergy = o.int("startEnergy", d.startEnergy),
                maxEnergy = o.int("maxEnergy", d.maxEnergy),
                foodEnergy = o.int("foodEnergy", d.foodEnergy),
                poisonDamage = o.int("poisonDamage", d.poisonDamage),
                initialFoodPct = o.float("initialFoodPct", d.initialFoodPct),
                initialPoisonPct = o.float("initialPoisonPct", d.initialPoisonPct),
                wallPct = o.float("wallPct", d.wallPct),
                foodPerTick = o.float("foodPerTick", d.foodPerTick),
                foodHalfLife = o.int("foodHalfLife", d.foodHalfLife),
                poisonRatio = o.float("poisonRatio", d.poisonRatio),
                patches = o.bool("patches", d.patches),
                patchCount = o.int("patchCount", d.patchCount),
                patchRadius = o.int("patchRadius", d.patchRadius),
                clonePct = o.int("clonePct", d.clonePct),
                crossPct = o.int("crossPct", d.crossPct),
                mutationMax = o.int("mutationMax", d.mutationMax),
                maxGenTicks = o.int("maxGenTicks", d.maxGenTicks),
                seed = o.long("seed", d.seed),
            ).sanitized()
        }
    }
}
