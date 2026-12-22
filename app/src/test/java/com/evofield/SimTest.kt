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
}
