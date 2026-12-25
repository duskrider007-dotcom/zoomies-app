package com.example.zoomies.data.fuel.receipts

import android.content.Context

/**
 * Process-wide [ShellReceiptStore] and [ShellReceiptSettings] singletons, mirroring
 * [com.example.zoomies.data.fuel.FuelServices].
 *
 * The sync worker, the repository trigger and the settings/Trips UI must all observe the same
 * store: it owns the pending and status StateFlows, so a receipt resolved in the UI immediately
 * disappears from the list the next sync would otherwise re-add.
 */
object ShellReceiptServices {

    @Volatile private var storeInstance: ShellReceiptStore? = null
    @Volatile private var settingsInstance: ShellReceiptSettings? = null

    fun store(context: Context): ShellReceiptStore {
        storeInstance?.let { return it }
        return synchronized(this) {
            storeInstance ?: ShellReceiptStore(context.applicationContext.filesDir)
                .also { storeInstance = it }
        }
    }

    fun settings(context: Context): ShellReceiptSettings {
        settingsInstance?.let { return it }
        return synchronized(this) {
            settingsInstance ?: ShellReceiptSettings(context.applicationContext)
                .also { settingsInstance = it }
        }
    }

    /** Test hook: forget the singletons so a test can point at a temporary folder. */
    fun resetForTests() {
        synchronized(this) {
            storeInstance = null
            settingsInstance = null
        }
    }
}
