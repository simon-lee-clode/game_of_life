package com.evofield

import com.evofield.sim.GenomeSet
import com.evofield.sim.Json
import com.evofield.sim.JsonObj
import com.evofield.sim.SimSettings
import com.evofield.sim.World
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SimTest {

    private fun runTo(world: World, generation: Int) {
        while (world.generation < generation) world.tick()
    }

    @Test
    fun sameSeedGivesSameWorld() {
        val a = World.create(SimSettings())
        val b = World.create(SimSettings())
        runTo(a, 30)
        runTo(b, 30)
        assertEquals(a.toJson(), b.toJson())
    }

    @Test
    fun loadedWorldContinuesIdentically() {
        val original = World.create(SimSettings())
        runTo(original, 15)
        repeat(37) { original.tick() }
        val json = original.toJson()
        val loaded = World.fromJson(json)
        assertEquals(json, loaded.toJson())
        runTo(original, 30)
        runTo(loaded, 30)
        assertEquals(original.toJson(), loaded.toJson())
    }

    @Test
    fun evolutionImprovesLifespan() {
        val world = World.create(SimSettings())
        runTo(world, 300)
        val s = world.stats.avgLifespan
        var first = 0f
        var last = 0f
        for (i in 0 until 20) {
            first += s.get(i)
            last += s.get(s.size - 1 - i)
        }
        assertTrue("lifespan should at least double: $first -> $last", last > first * 2f)
    }

    @Test
    fun genomeSetSurvivesExport() {
        val world = World.create(SimSettings())
        runTo(world, 5)
        val set = GenomeSet("test", world.settings.states, world.parents, world.generation, world.parentsAvgLifespan)
        val copy = GenomeSet.fromJson(JsonObj.parse(Json.write(set.toMap())))!!
        assertEquals(set.genomes.size, copy.genomes.size)
        for (i in set.genomes.indices) assertEquals(set.genomes[i].encode(), copy.genomes[i].encode())
        val seeded = World.create(SimSettings(seed = 7), copy.genomes)
        runTo(seeded, 2)
        assertEquals(world.settings.states, seeded.settings.states)
    }

    @Test
    fun largeWorldRuns() {
        val world = World.create(
            SimSettings(width = 1000, height = 1000, population = 3000, survivors = 300, foodPerTick = 300f)
        )
        runTo(world, 2)
        assertEquals(2, world.stats.generations)
    }

    @Test
    fun socialArenaSavesAndContinues() {
        val settings = SimSettings(social = true, patches = true, states = 12)
        val original = World.create(settings)
        runTo(original, 10)
        repeat(33) { original.tick() }
        val json = original.toJson()
        val loaded = World.fromJson(json)
        assertEquals(json, loaded.toJson())
        runTo(original, 18)
        runTo(loaded, 18)
        assertEquals(original.toJson(), loaded.toJson())
    }

    @Test
    fun wildWorldSavesAndContinues() {
        val settings = SimSettings(
            wild = true, patches = true, states = 12, familySpawn = true,
            oasisMoveTicks = 60, oasisLifeTicks = 6000,
        )
        val original = World.create(settings)
        runTo(original, 20)
        repeat(137) { original.tick() }
        val json = original.toJson()
        val loaded = World.fromJson(json)
        assertEquals(json, loaded.toJson())
        runTo(original, 30)
        runTo(loaded, 30)
        assertEquals(original.toJson(), loaded.toJson())
        assertTrue("a wild population should keep itself going", original.aliveCount >= settings.minPopulation)
    }

    @Test
    fun arenaBotsCanBeReleasedIntoTheWild() {
        val classic = World.create(SimSettings())
        runTo(classic, 40)
        val wild = World.create(SimSettings(wild = true, patches = true, seed = 3), classic.bestGenomes(10))
        runTo(wild, 10)
        assertTrue(wild.bots[0].genome.social)
        assertEquals(10, wild.stats.population.size)
        assertTrue(wild.bestGenomes(10).isNotEmpty())
    }

    @Test
    fun climateWorldSavesAndContinues() {
        val settings = SimSettings(wild = true, climate = true, patches = true, states = 12, familySpawn = true)
        val original = World.create(settings)
        runTo(original, 20)
        repeat(77) { original.tick() }
        val json = original.toJson()
        val loaded = World.fromJson(json)
        assertEquals(json, loaded.toJson())
        runTo(original, 30)
        runTo(loaded, 30)
        assertEquals(original.toJson(), loaded.toJson())
        // Hot at the top, cold at the bottom, and the edges closed by walls.
        assertTrue(original.tempRow[1] > 0)
        assertTrue(original.tempRow[original.h - 2] < 0)
        assertEquals(World.CELL_WALL, original.cellAt(0, 0))
        assertEquals(World.CELL_WALL, original.cellAt(0, original.h - 1))
        assertEquals(30, original.stats.zonePop[1].size)
    }
}
