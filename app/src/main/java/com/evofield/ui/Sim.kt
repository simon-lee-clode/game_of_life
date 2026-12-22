package com.evofield.ui

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.mutableStateOf
import com.evofield.engine.Engine
import com.evofield.engine.Frame
import com.evofield.sim.GenomeSet
import com.evofield.sim.Json
import com.evofield.sim.JsonObj
import com.evofield.sim.SimSettings
import com.evofield.sim.World
import java.io.File

/**
 * Process-wide holder of the running simulation and of everything stored on disk.
 * It outlives the activity, so rotating the screen never restarts the world.
 */
object Sim {
    lateinit var engine: Engine
        private set

    /** Latest snapshot from the engine; written on the engine thread. */
    val frame = mutableStateOf<Frame?>(null)

    /** Short status line shown at the bottom of the screen. */
    val message = mutableStateOf("")

    val saves = mutableStateOf<List<String>>(emptyList())
    val library = mutableStateOf<List<GenomeSet>>(emptyList())

    private var started = false
    private lateinit var dir: File

    private val savesDir: File get() = File(dir, "saves")
    private val autosaveFile: File get() = File(dir, "autosave.json")
    private val libraryFile: File get() = File(dir, "library.json")

    fun init(context: Context) {
        if (started) return
        started = true
        dir = context.applicationContext.filesDir
        val world = loadAutosave() ?: World.create(SimSettings())
        engine = Engine(world)
        engine.onFrame = { frame.value = it }
        engine.start()
        refreshSaves()
        library.value = readLibrary()
    }

    private fun loadAutosave(): World? {
        return try {
            val f = autosaveFile
            if (f.exists()) World.fromJson(f.readText()) else null
        } catch (e: Throwable) {
            null
        }
    }

    /** Pauses and stores the current world so it survives the app being closed. */
    fun autosave() {
        if (!started) return
        engine.setRunning(false)
        engine.requestSave { json ->
            try {
                writeAtomically(autosaveFile, json)
            } catch (e: Throwable) {
                // Nothing useful can be done here; the next autosave will try again.
            }
        }
    }

    private fun writeAtomically(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            target.writeText(text)
            tmp.delete()
        }
    }

    fun safeName(raw: String, fallback: String): String {
        val cleaned = raw.trim().map { c ->
            if (c.isLetterOrDigit() || c == ' ' || c == '_' || c == '-' || c == '.') c else '_'
        }.joinToString("").trim().take(60)
        return if (cleaned.isEmpty()) fallback else cleaned
    }

    // ---------------------------------------------------------------- world saves

    private fun refreshSaves() {
        val names = savesDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".json") }
            ?.sortedByDescending { it.lastModified() }
            ?.map { it.name.removeSuffix(".json") }
            ?: emptyList()
        saves.value = names
    }

    fun saveWorld(rawName: String) {
        val name = safeName(rawName, "world")
        engine.requestSave { json ->
            try {
                savesDir.mkdirs()
                writeAtomically(File(savesDir, "$name.json"), json)
                refreshSaves()
                message.value = "Saved \"$name\""
            } catch (e: Throwable) {
                message.value = "Save failed: ${e.message}"
            }
        }
    }

    fun readSave(name: String): String? {
        return try {
            File(savesDir, "$name.json").readText()
        } catch (e: Throwable) {
            null
        }
    }

    fun loadSave(name: String) {
        val json = readSave(name)
        if (json == null) {
            message.value = "Cannot read \"$name\""
            return
        }
        loadWorldJson(json, name)
    }

    fun loadWorldJson(json: String, label: String) {
        engine.loadWorld(json) { error ->
            message.value = if (error == null) "Loaded \"$label\"" else "Load failed: $error"
        }
    }

    fun deleteSave(name: String) {
        File(savesDir, "$name.json").delete()
        refreshSaves()
    }

    // ---------------------------------------------------------------- genome library

    private fun readLibrary(): List<GenomeSet> {
        return try {
            val f = libraryFile
            if (!f.exists()) return emptyList()
            parseGenomeSets(f.readText())
        } catch (e: Throwable) {
            emptyList()
        }
    }

    /** Accepts a whole library file or a single exported set. */
    fun parseGenomeSets(text: String): List<GenomeSet> {
        val o = JsonObj.parse(text)
        return if (o.has("sets")) {
            o.objList("sets").mapNotNull { GenomeSet.fromJson(it) }
        } else {
            listOfNotNull(GenomeSet.fromJson(o))
        }
    }

    private fun storeLibrary(list: List<GenomeSet>) {
        library.value = list
        try {
            writeAtomically(libraryFile, Json.write(mapOf("sets" to list.map { it.toMap() })))
        } catch (e: Throwable) {
            message.value = "Library not saved: ${e.message}"
        }
    }

    fun addToLibrary(sets: List<GenomeSet>) {
        if (sets.isEmpty()) return
        storeLibrary(sets + library.value)
    }

    fun deleteFromLibrary(index: Int) {
        val list = library.value
        if (index < 0 || index >= list.size) return
        storeLibrary(list.filterIndexed { i, _ -> i != index })
    }

    fun saveParentsToLibrary(rawName: String) {
        val name = safeName(rawName, "parents")
        engine.requestParents(name) { set ->
            if (set == null) {
                message.value = "No parents yet: wait for the first generation to end"
            } else {
                addToLibrary(listOf(set))
                message.value = "Saved ${set.genomes.size} genomes as \"$name\""
            }
        }
    }

    fun saveSelectedToLibrary(rawName: String) {
        val name = safeName(rawName, "bot")
        engine.requestSelectedGenome(name) { set ->
            if (set == null) {
                message.value = "Select a bot first"
            } else {
                addToLibrary(listOf(set))
                message.value = "Saved genome as \"$name\""
            }
        }
    }

    // ---------------------------------------------------------------- files chosen by the user

    fun readUri(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
        } catch (e: Throwable) {
            null
        }
    }

    fun writeUri(context: Context, uri: Uri, text: String): Boolean {
        return try {
            val stream = context.contentResolver.openOutputStream(uri) ?: return false
            stream.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            true
        } catch (e: Throwable) {
            false
        }
    }
}
