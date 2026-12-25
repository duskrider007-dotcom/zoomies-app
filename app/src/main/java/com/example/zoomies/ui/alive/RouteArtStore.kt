package com.example.zoomies.ui.alive

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import com.example.zoomies.data.hypermiling.TripFiles
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Pictures and films of past drives. A trip file can hold a megabyte of points, so both are worked
 * out once, off the main thread, and kept in the app's private cache.
 */
class RouteArtStore(private val tripsDir: File, private val cacheDir: File) {
    private val ready = ConcurrentHashMap<String, Result>()
    private class Result(val art: RouteArt?, val fileTime: Long)

    // Reading trips is heavy; two at a time keeps scrolling smooth.
    private val worker: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(2)

    fun cached(tripId: String): RouteArt? = ready[tripId]?.art

    suspend fun load(tripId: String): RouteArt? = withContext(worker) {
        val source = TripFiles.tripFile(tripsDir, tripId)
        val time = source.lastModified()
        ready[tripId]?.takeIf { it.fileTime == time }?.let { return@withContext it.art }
        val art = if (time == 0L) null else fromCache(tripId, time) ?: draw(tripId)
        ready[tripId] = Result(art, time)
        art
    }

    /** The film of a drive, for the one page that replays it; not kept in memory here. */
    suspend fun film(tripId: String): DriveFilm? = withContext(worker) {
        val time = TripFiles.tripFile(tripsDir, tripId).lastModified()
        if (time == 0L) return@withContext null
        read(filmFile(tripId), time, DriveFilm::read)
            ?: TripFiles.readFullTrip(tripsDir, tripId)?.points?.let { points ->
                RouteArt.of(points)?.let { DriveFilm.of(points, it) }?.also { keep(filmFile(tripId), it::write) }
            }
    }

    private fun cacheFile(tripId: String) = File(cacheDir, "$tripId.art")
    private fun filmFile(tripId: String) = File(cacheDir, "$tripId.film")

    private fun fromCache(tripId: String, time: Long): RouteArt? = read(cacheFile(tripId), time, RouteArt::read)

    private fun draw(tripId: String): RouteArt? {
        val points = TripFiles.readFullTrip(tripsDir, tripId)?.points ?: return null
        val art = RouteArt.of(points) ?: return null
        keep(cacheFile(tripId), art::write)
        // The film needs the same points: made now, a replay of this drive starts without a wait.
        DriveFilm.of(points, art)?.let { keep(filmFile(tripId), it::write) }
        return art
    }

    private fun <T> read(file: File, time: Long, parse: (DataInputStream) -> T?): T? = try {
        file.takeIf { it.isFile && it.lastModified() >= time }
            ?.let { DataInputStream(it.inputStream().buffered()).use(parse) }
    } catch (e: Exception) {
        null
    }

    private fun keep(file: File, write: (DataOutputStream) -> Unit) = try {
        cacheDir.mkdirs()
        val part = File(cacheDir, "${file.name}.part")
        DataOutputStream(part.outputStream().buffered()).use(write)
        part.renameTo(file)
    } catch (e: Exception) {
        Log.w("RouteArtStore", "Keeping ${file.name} failed", e)
        false
    }
}

val LocalRouteArt = staticCompositionLocalOf<RouteArtStore?> { null }

/** The picture of a trip; null while it loads or when there is nothing to draw. */
@Composable
fun rememberRouteArt(tripId: String?): State<RouteArt?> {
    val store = LocalRouteArt.current
    return produceState(tripId?.let { store?.cached(it) }, tripId, store) {
        value = if (tripId == null || store == null) null else store.load(tripId)
    }
}
