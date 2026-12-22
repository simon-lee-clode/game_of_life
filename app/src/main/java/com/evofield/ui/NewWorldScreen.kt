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

private class Param(val key: String, val label: String, val decimal: Boolean = false)

private val PARAM_GROUPS: List<Pair<String, List<Param>>> = listOf(
    "Field" to listOf(
        Param("width", "Width, cells (20\u20132000)"),
        Param("height", "Height, cells (20\u20132000)"),
        Param("wallPct", "Walls, % of cells", decimal = true),
    ),
    "Population" to listOf(
        Param("population", "Bots in each generation"),
        Param("survivors", "Generation ends when this many are left"),
    ),
    "Genome" to listOf(
        Param("states", "Internal states (1\u201316)"),
        Param("vision", "Vision, cells ahead (1\u20133)"),
    ),
    "Energy" to listOf(
        Param("startEnergy", "Energy at birth"),
        Param("maxEnergy", "Maximum energy"),
        Param("foodEnergy", "Energy from one food"),
        Param("poisonDamage", "Energy lost to one poison"),
    ),
    "Food and poison" to listOf(
        Param("initialFoodPct", "Food at start, % of cells", decimal = true),
        Param("initialPoisonPct", "Poison at start, % of cells", decimal = true),
        Param("foodPerTick", "Food appearing per tick at start", decimal = true),
        Param("foodHalfLife", "Ticks until that rate halves (0 = never)"),
        Param("poisonRatio", "Poison per food appearing", decimal = true),
    ),
    "Patches" to listOf(
        Param("patchCount", "Number of patches"),
        Param("patchRadius", "Patch radius, cells"),
    ),
    "Breeding" to listOf(
        Param("clonePct", "Exact copies of parents, %"),
        Param("crossPct", "Crossed from two parents, %"),
        Param("mutationMax", "Rules changed in a mutant, up to"),
    ),
    "Other" to listOf(
        Param("maxGenTicks", "Longest generation, ticks"),
        Param("seed", "Random seed"),
    ),
)

private fun fillFrom(settings: SimSettings, into: MutableMap<String, String>) {
    for ((key, value) in settings.toMap()) {
        if (value is Boolean) continue
        val text = if (value is Float) {
            // 6.0 reads better as 6.
            if (value == Math.rint(value.toDouble()).toFloat()) value.toInt().toString() else value.toString()
        } else {
            value.toString()
        }
        into[key] = text
    }
}

@Composable
fun NewWorldScreen(frame: Frame, onBack: () -> Unit) {
    val values = remember { mutableStateMapOf<String, String>().also { fillFrom(frame.settings, it) } }
    var patches by remember { mutableStateOf(frame.settings.patches) }
    // -1 starts from random genomes, otherwise an index into the library.
    var seedIndex by remember { mutableStateOf(-1) }
    val library = Sim.library.value

    fun build(): SimSettings {
        val map = HashMap<String, Any?>()
        for ((key, raw) in values) {
            val text = raw.trim().replace(',', '.')
            // Anything unreadable is left out, which falls back to the default value.
            map[key] = text.toLongOrNull() ?: text.toDoubleOrNull()
        }
        map["patches"] = patches
        return SimSettings.fromJson(JsonObj(map))
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        ScreenHeader(title = "New simulation", onBack = onBack)
        Column(modifier = Modifier.padding(horizontal = 12.dp)) {
            Text(
                text = "Starting replaces the current world. Save it first if you want to return to it. " +
                    "Values out of range are corrected automatically.",
                color = Ink2,
                fontSize = 13.sp,
            )

            SectionTitle("First generation")
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Chip(text = "Random genomes", selected = seedIndex < 0) { seedIndex = -1 }
                for (i in library.indices) {
                    Chip(text = library[i].name, selected = seedIndex == i) { seedIndex = i }
                }
            }
            if (seedIndex >= 0 && seedIndex < library.size) {
                val set = library[seedIndex]
                Text(
                    text = "Bred from ${set.genomes.size} saved genome(s) with ${set.states} states; " +
                        "the number of states below is taken from them.",
                    color = Ink2,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            for ((title, params) in PARAM_GROUPS) {
                SectionTitle(title)
                if (title == "Patches") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Food and poison appear in patches",
                            color = Ink,
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(checked = patches, onCheckedChange = { patches = it })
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
                if (title == "Breeding") {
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
                Chip(text = "Start new simulation", selected = true) {
                    val settings = build()
                    val seed = if (seedIndex >= 0 && seedIndex < library.size) library[seedIndex].genomes else null
                    Sim.engine.newWorld(settings, seed)
                    Sim.message.value = "New world ${settings.width}\u00D7${settings.height}, " +
                        "${settings.population} bots"
                    onBack()
                }
                Spacer(Modifier.width(8.dp))
                Chip(text = "Defaults") {
                    fillFrom(SimSettings(), values)
                    patches = false
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
