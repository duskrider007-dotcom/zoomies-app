package com.example.zoomies.data.fuel

import android.content.Context
import java.io.File

/**
 * Process-wide [FuelStore] singleton.
 *
 * The repository, the trips UI and any future worker must all use the same instance: the store
 * owns the StateFlows, so a fill-up logged on one screen has to reach the others without a
 * manual reload. Lazy, so constructing it from a worker or a composable is cheap.
 */
object FuelServices {

    @Volatile private var instance: FuelStore? = null

    fun store(context: Context): FuelStore {
        instance?.let { return it }
        return synchronized(this) {
            instance ?: FuelStore(context.applicationContext.filesDir).also { instance = it }
        }
    }

    /** Test hook: forget the singleton so a test can point at a temporary folder. */
    fun resetForTests() {
        synchronized(this) { instance = null }
    }

    /** Convenience for tests that prefer an explicit folder. */
    fun storeForDirectory(filesDir: File): FuelStore = FuelStore(filesDir)
}
