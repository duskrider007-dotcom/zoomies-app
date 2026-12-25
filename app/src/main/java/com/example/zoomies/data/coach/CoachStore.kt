package com.example.zoomies.data.coach

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Remembers the learned coach sums and which trip files they came from, in `files/coach/`.
 *
 * Writes go to a temp file that is renamed into place (the pattern used for trip files), so a
 * crash mid-write leaves the previous stats intact. Reading is deliberately forgiving: a
 * missing, corrupt or old-version file loads as empty and never throws.
 */
class CoachStore(private val filesDir: File) {

    data class Loaded(val stats: CoachStats, val learnedTripIds: Set<String>)

    private val dir: File get() = File(filesDir, DIR_NAME)
    private val file: File get() = File(dir, FILE_NAME)

    /** The saved stats and learned trip ids, or empty when nothing readable has been saved. */
    fun load(): Loaded = try {
        if (!file.isFile) {
            Loaded(CoachStats(), emptySet())
        } else {
            val root = JSONObject(file.readText())
            if (root.optInt("version", -1) != VERSION) {
                Loaded(CoachStats(), emptySet())
            } else {
                val stats = CoachStats.fromJson(root.getJSONObject("stats"))
                if (stats == null) {
                    Loaded(CoachStats(), emptySet())
                } else {
                    val ids = mutableSetOf<String>()
                    val array = root.optJSONArray("learnedTripIds") ?: JSONArray()
                    for (i in 0 until array.length()) {
                        val id = array.optString(i, "")
                        if (id.isNotBlank()) ids += id
                    }
                    Loaded(stats, ids)
                }
            }
        }
    } catch (_: Exception) {
        Loaded(CoachStats(), emptySet())
    }

    /** Atomically replaces the saved stats. Throws [IOException] on failure. */
    fun save(stats: CoachStats, learnedTripIds: Set<String>) {
        val targetDir = dir
        if (!targetDir.exists()) targetDir.mkdirs()
        val root = JSONObject().apply {
            put("version", VERSION)
            put("learnedTripIds", JSONArray(learnedTripIds.sorted()))
            put("stats", stats.toJson())
        }
        val target = file
        val temp = File(targetDir, FILE_NAME + TEMP_SUFFIX)
        temp.writeText(root.toString())
        if (!temp.renameTo(target)) {
            // Some Android filesystems refuse to rename over an existing file.
            target.delete()
            if (!temp.renameTo(target)) {
                temp.delete()
                throw IOException("Could not replace ${target.path}")
            }
        }
    }

    /** Drops the saved stats and learned ids. Absence is fine; never throws. */
    fun clear() {
        dir.deleteRecursively()
    }

    companion object {
        const val DIR_NAME = "coach"
        const val FILE_NAME = "stats.json"
        private const val VERSION = 1
        private const val TEMP_SUFFIX = ".tmp"
    }
}
