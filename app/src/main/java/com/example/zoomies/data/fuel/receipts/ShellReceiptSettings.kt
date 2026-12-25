package com.example.zoomies.data.fuel.receipts

import android.content.Context

/**
 * The owner's Shell receipts web-app link (which contains the script's secret key).
 *
 * Kept in its own prefs file so `res/xml/backup_rules.xml` and `res/xml/data_extraction_rules.xml`
 * can exclude it: the link is a bearer secret and must not leave the phone in a backup.
 */
class ShellReceiptSettings(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): String? = prefs.getString(KEY_URL, null)?.takeIf { it.isNotBlank() }

    fun save(url: String) {
        val trimmed = url.trim()
        if (trimmed.isNotEmpty()) prefs.edit().putString(KEY_URL, trimmed).apply()
    }

    fun clear() {
        prefs.edit().remove(KEY_URL).apply()
    }

    /**
     * A "Saved" row for the settings screen: host and path shortened, plus the last four
     * characters of the key. Never shows the whole secret.
     */
    fun masked(): String? = load()?.let { maskedLink(it) }

    companion object {
        const val PREFS_NAME = "zoomies_receipts"
        private const val KEY_URL = "script_url"

        private const val STANDARD_PREFIX = "https://script.google.com/macros/s/"
        private const val DOMAIN_PREFIX = "https://script.google.com/a/macros/"

        /** A "Saved" row for [url]: host and path shortened, plus the key's last four characters. */
        fun maskedLink(url: String): String {
            val last4 = url.substringAfter("key=", "").substringBefore('&').takeLast(4)
            return if (last4.isBlank()) {
                "script.google.com/…/exec"
            } else {
                "script.google.com/…/exec · key ••••$last4"
            }
        }

        /** Null when [url] looks like a deployed Apps Script link, otherwise the error to show. */
        fun validate(url: String): String? {
            val trimmed = url.trim()
            if (trimmed.isEmpty()) return "Paste the link from showZoomiesLink."
            if (!trimmed.startsWith(STANDARD_PREFIX) && !trimmed.startsWith(DOMAIN_PREFIX)) {
                return "That doesn't look like the Apps Script link — it starts with " +
                    "https://script.google.com/macros/s/"
            }
            if (!trimmed.contains("key=")) {
                return "The link is missing ?key=… — run showZoomiesLink for the full link."
            }
            return null
        }
    }
}
