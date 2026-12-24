package com.evofield.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.evofield.engine.Frame
import com.evofield.sim.JsonObj
import com.evofield.sim.SimSettings

// Which modes a parameter belongs to.
private const val CLASSIC = 1
private const val SOCIAL = 2
private const val WILD = 4
private const val ARENA = CLASSIC or SOCIAL
private const val ALL = CLASSIC or SOCIAL or WILD

private const val MODE_CLASSIC = 0
private const val MODE_SOCIAL = 1
private const val MODE_WILD = 2
private val MODE_MASKS = intArrayOf(CLASSIC, SOCIAL, WILD)
private val MODE_NAMES = arrayOf("Classic arena", "Social arena", "Wild")
private val MODE_NOTES = arrayOf(
    "Generations: N bots start, the last K become parents. Plain bots: no abilities, no scent.",
    "The same generations, but bots have ability genes, a scent and a herd; a climate is optional.",
    "No generations. Bots reproduce on their own, die of hunger or old age, and the food " +
        "supply limits their number.",
)

private class Param(val key: String, val label: String, val modes: Int = ALL, val decimal: Boolean = false)
private class Toggle(val key: String, val label: String, val modes: Int = ALL)
private class Group(val title: String, val toggles: List<Toggle>, val params: List<Param>)

private val GROUPS: List<Group> = listOf(
    Group(
        "Field", emptyList(),
        listOf(
            Param("width", "Width, cells (20\u20132000)"),
            Param("height", "Height, cells (20\u20132000)"),
            Param("wallPct", "Walls, % of cells", decimal = true),
        ),
    ),
    Group(
        "Population", emptyList(),
        listOf(
            Param("population", "Bots in each generation", ARENA),
            Param("survivors", "Generation ends when this many are left", ARENA),
            Param("population", "Bots at the start", WILD),
            Param("minPopulation", "Newcomers are added below this many", WILD),
            Param("maxPopulation", "No births above this many", WILD),
        ),
    ),
    Group(
        "Genome", emptyList(),
        listOf(
            Param("states", "Internal states (1\u201316)"),
            Param("vision", "Vision, cells ahead (1\u20133)", CLASSIC),
        ),
    ),
    Group(
        "Energy", emptyList(),
        listOf(
            Param("startEnergy", "Energy at the start"),
            Param("maxEnergy", "Maximum energy"),
            Param("foodEnergy", "Energy from one food"),
            Param("poisonDamage", "Energy lost to one poison"),
        ),
    ),
    Group(
        "Food and poison", emptyList(),
        listOf(
            Param("initialFoodPct", "Food at start, % of cells", decimal = true),
            Param("initialPoisonPct", "Poison at start, % of cells", decimal = true),
            Param("foodPerTick", "Food appearing per tick", decimal = true),
            Param("foodHalfLife", "Ticks until that rate halves (0 = never)", ARENA),
            Param("poisonRatio", "Poison per food appearing", decimal = true),
            Param("foodCapPct", "No new food above this % of cells", WILD, decimal = true),
            Param("poisonCapPct", "No new poison above this % of cells", WILD, decimal = true),
        ),
    ),
    Group(
        "Patches",
        listOf(Toggle("patches", "Food and poison appear in patches")),
        listOf(
            Param("patchCount", "Number of patches"),
            Param("patchRadius", "Patch radius, cells"),
            Param("oasisMoveTicks", "Patches drift one cell every N ticks (0 = stay)"),
            Param("oasisLifeTicks", "A patch dries out after about N ticks (0 = never)"),
        ),
    ),
    Group(
        "Breeding", emptyList(),
        listOf(
            Param("clonePct", "Exact copies of parents, %", ARENA),
            Param("crossPct", "Crossed from two parents, %", ARENA),
            Param("mutationMax", "Rules changed by one mutation, up to"),
        ),
    ),
    Group(
        "Reproduction",
        listOf(Toggle("mateOwnOnly", "Cross only with bots of the same scent", WILD)),
        listOf(
            Param("reproducePct", "Energy needed to reproduce, % of capacity", WILD),
            Param("childEnergyPct", "Share of energy given to children, %", WILD),
            Param("litterMax", "Most children from one crossing (1\u20134)", WILD),
            Param("birthMutationPct", "Chance a child is born mutated, %", WILD),
            Param("maxAge", "Typical age of death, ticks", WILD),
            Param("ageSpreadPct", "Spread of that age, \u00B1 %", WILD),
        ),
    ),
    Group(
        "Climate",
        listOf(Toggle("climate", "Hot at the top, mild band, cold at the bottom", SOCIAL or WILD)),
        listOf(
            Param("mildBandPct", "Mild band, % of the field height", SOCIAL or WILD),
            Param("seasonTicks", "Length of a year, ticks (0 = no seasons)", SOCIAL or WILD),
            Param("seasonShiftPct", "Seasons move the band by \u00B1 % of the height", SOCIAL or WILD),
            Param("climateCostPct", "Extra cost of a tick at full discomfort, hundredths of energy", SOCIAL or WILD),
            Param("rotTicks", "Food in full heat rots after about N ticks (0 = never)", SOCIAL or WILD),
            Param("foodClimatePct", "Portions are this much bigger in full cold, %", SOCIAL or WILD),
            Param("herdPct", "Herd: % off tick cost and poison per own neighbour and point", SOCIAL or WILD),
        ),
    ),
    Group(
        "Abilities and social life",
        listOf(
            Toggle("familySpawn", "Children of one parent start side by side", SOCIAL or WILD),
            Toggle("marks", "Scent marks (only without a climate)", SOCIAL or WILD),
        ),
        listOf(
            Param("traitBudget", "Ability points per bot (7 abilities, 5 each at most)", SOCIAL or WILD),
            Param("speedCostPct", "Second action from speed costs, hundredths of energy", SOCIAL or WILD),
            Param("warmthPct", "Without a climate: % chance of a free tick per own neighbour and point", SOCIAL or WILD),
            Param("warmthCapPct", "Without a climate: highest such chance, %", SOCIAL or WILD),
            Param("scents", "Number of different scents (1\u201316)", SOCIAL or WILD),
            Param("markTicks", "A scent mark lasts N ticks", SOCIAL or WILD),
            Param("traitMutationPct", "Chance a mutation moves an ability point, %", SOCIAL or WILD),
            Param("scentMutationPct", "Chance a mutation changes the scent, %", SOCIAL or WILD),
            Param("familyRadius", "How tightly a family starts, cells", SOCIAL or WILD),
        ),
    ),
    Group(
        "Other", emptyList(),
        listOf(
            Param("maxGenTicks", "Longest generation, ticks", ARENA),
            Param("epochTicks", "Statistics period, ticks", WILD),
            Param("seed", "Random seed"),
        ),
    ),
)

private fun fillFrom(
    settings: SimSettings,
    values: MutableMap<String, String>,
    flags: MutableMap<String, Boolean>,
) {
    for ((key, value) in settings.toMap()) {
        if (value is Boolean) {
            flags[key] = value
        } else if (value is Float) {
            // 6.0 reads better as 6.
            values[key] = if (value == Math.rint(value.toDouble()).toFloat()) value.toInt().toString() else value.toString()
        } else {
            values[key] = value.toString()
        }
    }
}

/** Values that make sense to change together with the mode. */
private fun applyModeDefaults(
    target: Int,
    values: MutableMap<String, String>,
    flags: MutableMap<String, Boolean>,
) {
    if (target != MODE_CLASSIC) {
        // More states than the classic default, so the mind ability has room to matter.
        if ((values["states"] ?: "") == "8") values["states"] = "12"
    }
    if (target == MODE_WILD) {
        flags["patches"] = true
        flags["familySpawn"] = true
        flags["climate"] = true
        // Three climate zones need room: a taller field with more patches and food,
        // unless these values were already changed by hand.
        if ((values["height"] ?: "") == "150") values["height"] = "300"
        if ((values["patchCount"] ?: "") == "8") values["patchCount"] = "16"
        if ((values["foodPerTick"] ?: "") == "8") values["foodPerTick"] = "16"
    }
}

/**
 * Parameters of a new world. With [release] the screen opens set up for letting
 * the best bots of the current world out into the wild.
 */
@Composable
fun NewWorldScreen(frame: Frame, release: Boolean, onBack: () -> Unit) {
    val values = remember { mutableStateMapOf<String, String>() }
    val flags = remember { mutableStateMapOf<String, Boolean>() }
    val current = frame.settings
    var mode by remember {
        mutableStateOf(
            if (release || current.wild) MODE_WILD else if (current.social) MODE_SOCIAL else MODE_CLASSIC
        )
    }
    // -1 random genomes, -2 the best bots of the current world, otherwise an index into the library.
    var seedIndex by remember { mutableStateOf(if (release) -2 else -1) }
    val library = Sim.library.value

    // Fill the form once, when the screen opens.
    remember {
        fillFrom(current, values, flags)
        if (release) applyModeDefaults(MODE_WILD, values, flags)
        true
    }

    fun build(): SimSettings {
        val map = HashMap<String, Any?>()
        for ((key, raw) in values) {
            val text = raw.trim().replace(',', '.')
            // Anything unreadable is left out, which falls back to the default value.
            map[key] = text.toLongOrNull() ?: text.toDoubleOrNull()
        }
        for ((key, value) in flags) map[key] = value
        map["social"] = mode != MODE_CLASSIC
        map["wild"] = mode == MODE_WILD
        return SimSettings.fromJson(JsonObj(map))
    }

    val mask = MODE_MASKS[mode]

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        ScreenHeader(title = if (release) "Release into the wild" else "New simulation", onBack = onBack)
        Column(modifier = Modifier.padding(horizontal = 12.dp)) {
            Text(
                text = if (release) {
                    "The best bots of the current world found a new one. The current world is saved " +
                        "first, so you can come back to it. Values out of range are corrected automatically."
                } else {
                    "Starting replaces the current world. Save it first if you want to return to it. " +
                        "Values out of range are corrected automatically."
                },
                color = Ink2,
                fontSize = 13.sp,
            )

            SectionTitle("Mode")
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (i in MODE_NAMES.indices) {
                    Chip(text = MODE_NAMES[i], selected = mode == i) {
                        mode = i
                        applyModeDefaults(i, values, flags)
                    }
                }
            }
            Text(
                text = MODE_NOTES[mode],
                color = Ink2,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 4.dp),
            )

            SectionTitle("First bots")
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Chip(text = "Random genomes", selected = seedIndex == -1) { seedIndex = -1 }
                Chip(text = "Best of current world", selected = seedIndex == -2, enabled = frame.hasParents) {
                    seedIndex = -2
                }
                for (i in library.indices) {
                    Chip(text = library[i].name, selected = seedIndex == i) { seedIndex = i }
                }
            }
            if (seedIndex != -1) {
                Text(
                    text = "The number of states is taken from these genomes. Plain genomes get equal " +
                        "ability points when they enter a social or wild world.",
                    color = Ink2,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            for (group in GROUPS) {
                val toggles = group.toggles.filter { (it.modes and mask) != 0 }
                val params = group.params.filter { (it.modes and mask) != 0 }
                if (toggles.isEmpty() && params.isEmpty()) continue
                SectionTitle(group.title)
                for (toggle in toggles) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = toggle.label,
                            color = Ink,
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = flags[toggle.key] == true,
                            onCheckedChange = { flags[toggle.key] = it },
                        )
                    }
                }
                for (param in params) {
                    OutlinedTextField(
                        value = values[param.key] ?: "",
                        onValueChange = { values[param.key] = it },
                        label = { Text(param.label) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = if (param.decimal) KeyboardType.Decimal else KeyboardType.Number
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp),
                    )
                }
                if (group.title == "Breeding" && mode != MODE_WILD) {
                    val clone = values["clonePct"]?.trim()?.toIntOrNull() ?: 0
                    val cross = values["crossPct"]?.trim()?.toIntOrNull() ?: 0
                    Text(
                        text = "Mutants: the remaining ${(100 - clone - cross).coerceIn(0, 100)} %.",
                        color = Ink2,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Chip(text = if (seedIndex == -2) "Release" else "Start new simulation", selected = true) {
                    val settings = build()
                    if (seedIndex == -2) {
                        // Keep the world the bots come from, then move its best into the new one.
                        Sim.saveWorld("before release gen ${frame.generation}")
                        Sim.engine.release(settings)
                    } else {
                        val seed = if (seedIndex >= 0 && seedIndex < library.size) library[seedIndex].genomes else null
                        Sim.engine.newWorld(settings, seed)
                    }
                    Sim.message.value = MODE_NAMES[mode] + ": ${settings.width}\u00D7${settings.height}, " +
                        "${settings.population} bots"
                    onBack()
                }
                Spacer(Modifier.width(8.dp))
                Chip(text = "Defaults") {
                    fillFrom(SimSettings(), values, flags)
                    applyModeDefaults(mode, values, flags)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
