package com.example.zoomies.data.mode22

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** One saved scan: enough to rebuild the result list and resume the remaining DIDs. */
data class Mode22ScanDocument(
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val preset: Mode22Preset,
    val results: List<ExplorerResult>
)

/** A watch log's two CSV files. */
data class Mode22WatchFiles(val samples: File, val pids: File)

/**
 * Persistence for the Mode 22 explorer under `filesDir/mode22/`.
 *
 * - `scan-<yyyyMMdd-HHmmss>.json` is rewritten atomically after every chunk, so a crash or a
 *   killed app loses at most the chunk in flight and the scan can resume.
 * - `watch-<ts>.csv` and `watch-<ts>-pids.csv` are append-only.
 *
 * Only [org.json] and plain [File] are used, so the store is unit-testable on the JVM.
 */
class Mode22ScanStore(filesDir: File) {

    val mode22Dir: File = File(filesDir, "mode22")

    private val stampFormat = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)

    fun stamp(nowMs: Long): String = stampFormat.format(Date(nowMs))

    /** Creates `mode22/` if needed. */
    fun ensureDir(): File {
        if (!mode22Dir.exists()) mode22Dir.mkdirs()
        return mode22Dir
    }

    /** A fresh scan file; a `-2`, `-3` suffix avoids clobbering a same-second scan. */
    fun newScanFile(nowMs: Long): File {
        ensureDir()
        val base = "scan-${stamp(nowMs)}"
        var candidate = File(mode22Dir, "$base.json")
        var suffix = 2
        while (candidate.exists()) {
            candidate = File(mode22Dir, "$base-$suffix.json")
            suffix++
        }
        return candidate
    }

    /** A fresh pair of watch CSVs (headers written immediately). */
    fun createWatchFiles(nowMs: Long): Mode22WatchFiles {
        ensureDir()
        val base = "watch-${stamp(nowMs)}"
        var stem = base
        var suffix = 2
        while (File(mode22Dir, "$stem.csv").exists() || File(mode22Dir, "$stem-pids.csv").exists()) {
            stem = "$base-$suffix"
            suffix++
        }
        val samples = File(mode22Dir, "$stem.csv")
        val pids = File(mode22Dir, "$stem-pids.csv")
        samples.writeText(Mode22Csv.WATCH_HEADER + "\n")
        pids.writeText(Mode22Csv.PIDS_HEADER + "\n")
        return Mode22WatchFiles(samples, pids)
    }

    /** Most recently modified scan JSON, if any. */
    fun latestScanFile(): File? =
        mode22Dir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("scan-") && it.name.endsWith(".json") }
            ?.maxByOrNull { it.lastModified() }

    /** Most recently modified watch-log pair, if any (PIDs file may be absent). */
    fun latestWatchFiles(): Mode22WatchFiles? {
        val samples = mode22Dir.listFiles()
            ?.filter {
                it.isFile && it.name.startsWith("watch-") &&
                    it.name.endsWith(".csv") && !it.name.endsWith("-pids.csv")
            }
            ?.maxByOrNull { it.lastModified() }
            ?: return null
        val pids = File(mode22Dir, samples.name.removeSuffix(".csv") + "-pids.csv")
        return Mode22WatchFiles(samples, pids)
    }

    /**
     * Writes [document] atomically: the JSON goes to `<name>.tmp`, then is renamed over the
     * target. Re-reading a half-written file after a crash is therefore impossible.
     */
    fun saveScan(file: File, document: Mode22ScanDocument) {
        file.parentFile?.mkdirs()
        val text = toJson(document).toString(2)
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            // Filesystem refused the rename-over-existing: fall back to a direct write.
            file.writeText(text)
            tmp.delete()
        }
    }

    /** Reads a scan back; null when the file is missing or unreadable. */
    fun loadScan(file: File): Mode22ScanDocument? {
        if (!file.isFile) return null
        return try {
            fromJson(JSONObject(file.readText()))
        } catch (_: Exception) {
            null
        }
    }

    fun appendRows(file: File, rows: List<String>) {
        if (rows.isEmpty()) return
        try {
            file.appendText(rows.joinToString("\n", postfix = "\n"))
        } catch (_: Exception) {
            // A full disk must not kill the scan/watch loop; the rows already written stay.
        }
    }

    /**
     * Zips the given files (flat names) into `destDir/<name>`. Used for share; the source
     * files stay in `filesDir/mode22/` for `adb run-as` pulls.
     */
    fun createZip(destDir: File, files: List<File>, name: String): File {
        destDir.mkdirs()
        val zip = File(destDir, name)
        ZipOutputStream(BufferedOutputStream(FileOutputStream(zip))).use { out ->
            for (file in files) {
                if (!file.isFile) continue
                out.putNextEntry(ZipEntry(file.name))
                file.inputStream().use { it.copyTo(out) }
                out.closeEntry()
            }
        }
        return zip
    }

    private fun toJson(document: Mode22ScanDocument): JSONObject {
        val root = JSONObject()
        root.put("version", 1)
        root.put("created_at_ms", document.createdAtMs)
        root.put("updated_at_ms", document.updatedAtMs)
        root.put("preset", document.preset.name)
        root.put("header", Mode22Protocol.PCM_HEADER)
        root.put("vehicle", "2012 Mazda 3 GS-Sky (SkyActiv-G 2.0)")
        val ranges = JSONArray()
        for (range in Mode22Protocol.ranges(document.preset)) {
            ranges.put(JSONArray().put(range.first).put(range.last))
        }
        root.put("ranges", ranges)
        val results = JSONArray()
        for (result in document.results) {
            val item = JSONObject()
            item.put("did_hex", result.didHex)
            item.put("status", result.status.name)
            if (result.dataHex != null) item.put("data_hex", result.dataHex)
            if (result.nrc != null) item.put("nrc", result.nrc)
            item.put("attempts", result.attempts)
            item.put("updated_ms", result.updatedAtMs)
            results.put(item)
        }
        root.put("results", results)
        return root
    }

    private fun fromJson(root: JSONObject): Mode22ScanDocument {
        val preset = runCatching { Mode22Preset.valueOf(root.optString("preset", "QUICK")) }
            .getOrDefault(Mode22Preset.QUICK)
        val results = mutableListOf<ExplorerResult>()
        val array = root.optJSONArray("results") ?: JSONArray()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val did = item.optString("did_hex").toIntOrNull(16) ?: continue
            val status = runCatching { DidStatus.valueOf(item.optString("status")) }
                .getOrDefault(DidStatus.ERROR)
            results.add(
                ExplorerResult(
                    did = did,
                    status = if (status == DidStatus.PENDING) DidStatus.TIMEOUT else status,
                    dataHex = item.optString("data_hex").takeIf { it.isNotEmpty() },
                    nrc = if (item.has("nrc")) item.optInt("nrc") else null,
                    attempts = item.optInt("attempts", 1),
                    updatedAtMs = item.optLong("updated_ms", 0L)
                )
            )
        }
        return Mode22ScanDocument(
            createdAtMs = root.optLong("created_at_ms", 0L),
            updatedAtMs = root.optLong("updated_at_ms", 0L),
            preset = preset,
            results = results
        )
    }
}
