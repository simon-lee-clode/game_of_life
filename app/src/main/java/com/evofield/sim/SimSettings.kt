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
    /**
     * Social layout: ability genes, scent marks, own/foreign recognition, herd warmth.
     * Off keeps the classic rules of the first version.
     */
    val social: Boolean = false,
    /** Ability points every bot has to distribute. */
    val traitBudget: Int = 14,
    /** Number of different scent tags. */
    val scents: Int = 8,
    /** How long a scent mark lasts, in ticks per point of the pheromone ability. */
    val markTicks: Int = 40,
    /** Chance in % to skip the energy cost of a tick, per own neighbour and per point of sociality. */
    val warmthPct: Int = 10,
    /** Upper limit of that chance, %. */
    val warmthCapPct: Int = 70,
    /** Chance in % that a mutant also moves one ability point. */
    val traitMutationPct: Int = 30,
    /** Chance in % that a mutant also gets a new random scent. */
    val scentMutationPct: Int = 5,
    /** Children of one parent start next to each other instead of scattered over the field. */
    val familySpawn: Boolean = false,
    val familyRadius: Int = 3,
    /** The mark action also steps forward, leaving the mark on the cell just left. */
    val trailMark: Boolean = true,
    /**
     * Wild mode: no generations. Bots reproduce on their own, die of hunger or old age,
     * and the food supply limits their number. Always uses the social layout.
     */
    val wild: Boolean = false,
    /**
     * Energy needed to reproduce by choice, as % of what the bot can hold.
     * Filling up completely forces a division.
     */
    val reproducePct: Int = 60,
    /** Share of the parent's energy passed to the child, %. */
    val childEnergyPct: Int = 50,
    /** Chance that a child is born with mutations, %. */
    val birthMutationPct: Int = 25,
    /** Typical age at which a bot dies, ticks; each bot gets its own value within the spread. */
    val maxAge: Int = 400,
    val ageSpreadPct: Int = 30,
    /** New bots are added while fewer than this are alive. */
    val minPopulation: Int = 20,
    val maxPopulation: Int = 3000,
    /** Crossing is allowed only with a bot of the same scent. */
    val mateOwnOnly: Boolean = false,
    /** Food and poison stop appearing above these shares of the field, % (wild mode). */
    val foodCapPct: Float = 12f,
    val poisonCapPct: Float = 4f,
    /** Length of one statistics period in the wild mode, ticks. */
    val epochTicks: Int = 500,
    /** Most children one crossing can give; the actual number is random from 1 to this. */
    val litterMax: Int = 3,
    /** Scent marks: the careful step leaves a mark others can smell. Not used together with a climate. */
    val marks: Boolean = false,
    /** Energy a second action from the speed ability costs, in hundredths, before the cold surcharge. */
    val speedCostPct: Int = 60,
    /**
     * Climate: hot at the top, a mild band in the middle, cold at the bottom; the top and
     * bottom edges become walls. Uses the social layout.
     */
    val climate: Boolean = false,
    /** Height of the band with a constant mild temperature, % of the field height. */
    val mildBandPct: Int = 30,
    /** Length of a year in ticks; the whole temperature picture swings up and down. 0 = no seasons. */
    val seasonTicks: Int = 500,
    /** How far the seasons move the mild band, % of the field height each way. */
    val seasonShiftPct: Int = 15,
    /** Extra energy per tick at full discomfort, in hundredths. */
    val climateCostPct: Int = 200,
    /**
     * Herd strength with a climate: % taken off the cost of a tick and off poison damage
     * per own neighbour and per point of the herd ability (up to 70 %).
     */
    val herdPct: Int = 6,
    /** Food in full heat rots into poison after about this many ticks; 0 = never. */
    val rotTicks: Int = 300,
    /** How much bigger a portion of food is in full cold, %. (Food is rarer there and more plentiful in the heat.) */
    val foodClimatePct: Int = 50,
    /** Patches drift one cell every this many ticks; 0 keeps them in place. */
    val oasisMoveTicks: Int = 0,
    /** A patch dries out after about this many ticks and a new one appears elsewhere; 0 = never. */
    val oasisLifeTicks: Int = 0,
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
            traitBudget = traitBudget.coerceIn(0, Genome.TRAITS * Genome.TRAIT_MAX),
            scents = scents.coerceIn(1, 16),
            markTicks = markTicks.coerceIn(0, 100000),
            warmthPct = warmthPct.coerceIn(0, 100),
            warmthCapPct = warmthCapPct.coerceIn(0, 95),
            traitMutationPct = traitMutationPct.coerceIn(0, 100),
            scentMutationPct = scentMutationPct.coerceIn(0, 100),
            familyRadius = familyRadius.coerceIn(1, 100),
            reproducePct = reproducePct.coerceIn(5, 100),
            childEnergyPct = childEnergyPct.coerceIn(5, 95),
            birthMutationPct = birthMutationPct.coerceIn(0, 100),
            maxAge = maxAge.coerceIn(10, 10000000),
            ageSpreadPct = ageSpreadPct.coerceIn(0, 90),
            minPopulation = minPopulation.coerceIn(0, 10000),
            maxPopulation = maxPopulation.coerceIn(maxOf(pop, 10), maxOf(pop, cells / 4)),
            foodCapPct = foodCapPct.coerceIn(0.1f, 60f),
            poisonCapPct = poisonCapPct.coerceIn(0f, 40f),
            epochTicks = epochTicks.coerceIn(50, 1000000),
            litterMax = litterMax.coerceIn(1, 4),
            social = social || wild || climate,
            speedCostPct = speedCostPct.coerceIn(0, 1000),
            mildBandPct = mildBandPct.coerceIn(0, 90),
            seasonTicks = seasonTicks.coerceIn(0, 10000000),
            seasonShiftPct = seasonShiftPct.coerceIn(0, 45),
            climateCostPct = climateCostPct.coerceIn(0, 2000),
            rotTicks = rotTicks.coerceIn(0, 10000000),
            foodClimatePct = foodClimatePct.coerceIn(0, 90),
            herdPct = herdPct.coerceIn(0, 50),
            oasisMoveTicks = oasisMoveTicks.coerceIn(0, 1000000),
            oasisLifeTicks = oasisLifeTicks.coerceIn(0, 100000000),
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
        "social" to social,
        "traitBudget" to traitBudget,
        "scents" to scents,
        "markTicks" to markTicks,
        "warmthPct" to warmthPct,
        "warmthCapPct" to warmthCapPct,
        "traitMutationPct" to traitMutationPct,
        "scentMutationPct" to scentMutationPct,
        "familySpawn" to familySpawn,
        "familyRadius" to familyRadius,
        "trailMark" to trailMark,
        "wild" to wild,
        "reproducePct" to reproducePct,
        "childEnergyPct" to childEnergyPct,
        "birthMutationPct" to birthMutationPct,
        "maxAge" to maxAge,
        "ageSpreadPct" to ageSpreadPct,
        "minPopulation" to minPopulation,
        "maxPopulation" to maxPopulation,
        "mateOwnOnly" to mateOwnOnly,
        "foodCapPct" to foodCapPct,
        "poisonCapPct" to poisonCapPct,
        "epochTicks" to epochTicks,
        "litterMax" to litterMax,
        "marks" to marks,
        "speedCostPct" to speedCostPct,
        "climate" to climate,
        "mildBandPct" to mildBandPct,
        "seasonTicks" to seasonTicks,
        "seasonShiftPct" to seasonShiftPct,
        "climateCostPct" to climateCostPct,
        "rotTicks" to rotTicks,
        "foodClimatePct" to foodClimatePct,
        "herdPct" to herdPct,
        "oasisMoveTicks" to oasisMoveTicks,
        "oasisLifeTicks" to oasisLifeTicks,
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
                social = o.bool("social", d.social),
                traitBudget = o.int("traitBudget", d.traitBudget),
                scents = o.int("scents", d.scents),
                markTicks = o.int("markTicks", d.markTicks),
                warmthPct = o.int("warmthPct", d.warmthPct),
                warmthCapPct = o.int("warmthCapPct", d.warmthCapPct),
                traitMutationPct = o.int("traitMutationPct", d.traitMutationPct),
                scentMutationPct = o.int("scentMutationPct", d.scentMutationPct),
                familySpawn = o.bool("familySpawn", d.familySpawn),
                familyRadius = o.int("familyRadius", d.familyRadius),
                trailMark = o.bool("trailMark", d.trailMark),
                wild = o.bool("wild", d.wild),
                reproducePct = o.int("reproducePct", d.reproducePct),
                childEnergyPct = o.int("childEnergyPct", d.childEnergyPct),
                birthMutationPct = o.int("birthMutationPct", d.birthMutationPct),
                maxAge = o.int("maxAge", d.maxAge),
                ageSpreadPct = o.int("ageSpreadPct", d.ageSpreadPct),
                minPopulation = o.int("minPopulation", d.minPopulation),
                maxPopulation = o.int("maxPopulation", d.maxPopulation),
                mateOwnOnly = o.bool("mateOwnOnly", d.mateOwnOnly),
                foodCapPct = o.float("foodCapPct", d.foodCapPct),
                poisonCapPct = o.float("poisonCapPct", d.poisonCapPct),
                epochTicks = o.int("epochTicks", d.epochTicks),
                litterMax = o.int("litterMax", d.litterMax),
                marks = o.bool("marks", d.marks),
                speedCostPct = o.int("speedCostPct", d.speedCostPct),
                climate = o.bool("climate", d.climate),
                mildBandPct = o.int("mildBandPct", d.mildBandPct),
                seasonTicks = o.int("seasonTicks", d.seasonTicks),
                seasonShiftPct = o.int("seasonShiftPct", d.seasonShiftPct),
                climateCostPct = o.int("climateCostPct", d.climateCostPct),
                rotTicks = o.int("rotTicks", d.rotTicks),
                foodClimatePct = o.int("foodClimatePct", d.foodClimatePct),
                herdPct = o.int("herdPct", d.herdPct),
                oasisMoveTicks = o.int("oasisMoveTicks", d.oasisMoveTicks),
                oasisLifeTicks = o.int("oasisLifeTicks", d.oasisLifeTicks),
            ).sanitized()
        }
    }
}
