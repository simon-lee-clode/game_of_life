package com.evofield.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.evofield.engine.Frame
import com.evofield.sim.GenomeSet
import com.evofield.sim.Json

/** What to delete once the user confirms. */
private class PendingDelete(val title: String, val action: () -> Unit)

@Composable
fun SavesScreen(frame: Frame, onBack: () -> Unit) {
    val context = LocalContext.current
    val saves = Sim.saves.value
    val library = Sim.library.value

    var worldName by remember { mutableStateOf("world gen ${frame.generation}") }
    var genomeName by remember { mutableStateOf("best gen ${frame.generation}") }
    var pendingDelete by remember { mutableStateOf<PendingDelete?>(null) }
    // Text waiting to be written to the file the user picks.
    var exportText by remember { mutableStateOf("") }

    val exporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            val ok = Sim.writeUri(context, uri, exportText)
            Sim.message.value = if (ok) "Exported" else "Export failed"
        }
        exportText = ""
    }
    val worldImporter = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = Sim.readUri(context, uri)
            if (text == null) {
                Sim.message.value = "Cannot read the file"
            } else {
                Sim.loadWorldJson(text, "imported world")
                onBack()
            }
        }
    }
    val genomeImporter = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = Sim.readUri(context, uri)
            val sets: List<GenomeSet> = try {
                if (text == null) emptyList() else Sim.parseGenomeSets(text)
            } catch (e: Throwable) {
                emptyList()
            }
            if (sets.isEmpty()) {
                Sim.message.value = "No genomes found in the file"
            } else {
                Sim.addToLibrary(sets)
                Sim.message.value = "Imported ${sets.size} genome set(s)"
            }
        }
    }

    val pending = pendingDelete
    if (pending != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete?") },
            text = { Text(pending.title) },
            confirmButton = {
                Chip(text = "Delete", danger = true) {
                    pending.action()
                    pendingDelete = null
                }
            },
            dismissButton = {
                Chip(text = "Cancel") { pendingDelete = null }
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        ScreenHeader(title = "Saves", onBack = onBack)
        Column(modifier = Modifier.padding(horizontal = 12.dp)) {

            SectionTitle("Whole simulation")
            Text(
                text = "Stores the complete state, so a loaded world continues exactly where it stopped. " +
                    "The current world is also kept automatically when you leave the app.",
                color = Ink2,
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = worldName,
                    onValueChange = { worldName = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Chip(text = "Save", selected = true) { Sim.saveWorld(worldName) }
            }
            Spacer(Modifier.height(6.dp))
            Chip(text = "Import world file") { worldImporter.launch(arrayOf("*/*")) }
            Spacer(Modifier.height(6.dp))
            if (saves.isEmpty()) {
                Text(text = "No saved worlds yet.", color = Ink2, fontSize = 13.sp)
            }
            for (name in saves) {
                EntryRow(title = name, subtitle = "") {
                    Chip(text = "Load") {
                        Sim.loadSave(name)
                        onBack()
                    }
                    Chip(text = "Export") {
                        val text = Sim.readSave(name)
                        if (text == null) {
                            Sim.message.value = "Cannot read \"$name\""
                        } else {
                            exportText = text
                            exporter.launch("$name.json")
                        }
                    }
                    Chip(text = "Delete", danger = true) {
                        pendingDelete = PendingDelete("Saved world \"$name\"") { Sim.deleteSave(name) }
                    }
                }
            }

            SectionTitle("Genome library")
            Text(
                text = "Genomes kept separately from any world. Pick one under New to breed the first " +
                    "generation from it instead of starting from random genomes.",
                color = Ink2,
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = genomeName,
                onValueChange = { genomeName = it },
                label = { Text("Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Chip(text = "Save best of last generation", enabled = frame.hasParents) {
                    Sim.saveParentsToLibrary(genomeName)
                }
                Chip(text = "Save selected bot", enabled = frame.selection?.bot != null) {
                    Sim.saveSelectedToLibrary(genomeName)
                }
                Chip(text = "Import") { genomeImporter.launch(arrayOf("*/*")) }
            }
            Spacer(Modifier.height(6.dp))
            if (library.isEmpty()) {
                Text(text = "The library is empty.", color = Ink2, fontSize = 13.sp)
            }
            for (i in library.indices) {
                val set = library[i]
                val detail = "${set.genomes.size} genome(s), ${set.states} states, generation ${set.generation}, " +
                    "avg life ${String.format("%.0f", set.avgLifespan)}"
                EntryRow(title = set.name, subtitle = detail) {
                    Chip(text = "Export") {
                        exportText = Json.write(set.toMap())
                        exporter.launch("${set.name}.json")
                    }
                    Chip(text = "Delete", danger = true) {
                        pendingDelete = PendingDelete("Genome set \"${set.name}\"") { Sim.deleteFromLibrary(i) }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun EntryRow(title: String, subtitle: String, actions: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Panel)
            .padding(10.dp)
    ) {
        Text(text = title, color = Ink, fontSize = 15.sp)
        if (subtitle.isNotEmpty()) {
            Text(text = subtitle, color = Ink2, fontSize = 12.sp)
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            actions()
        }
    }
}
