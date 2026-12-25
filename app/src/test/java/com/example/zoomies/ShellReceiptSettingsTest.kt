package com.example.zoomies

import com.example.zoomies.data.fuel.receipts.ShellReceiptSettings
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The link is validated before it is saved; a bad paste should explain itself, not fail later. */
class ShellReceiptSettingsTest {

    @Test
    fun acceptsStandardDeploymentLink() {
        assertNull(
            ShellReceiptSettings.validate(
                "https://script.google.com/macros/s/AKfycbxTEST/exec?key=12345678-abcd"
            )
        )
    }

    @Test
    fun acceptsDomainDeploymentLink() {
        assertNull(
            ShellReceiptSettings.validate(
                "https://script.google.com/a/macros/example.com/s/AKfycbxTEST/exec?key=abcdef12"
            )
        )
    }

    @Test
    fun rejectsBlank() {
        assertNotNull(ShellReceiptSettings.validate("   "))
    }

    @Test
    fun rejectsOtherHost() {
        assertNotNull(ShellReceiptSettings.validate("https://example.com/macros/s/x/exec?key=abc"))
    }

    @Test
    fun rejectsLinkWithoutKey() {
        assertNotNull(
            ShellReceiptSettings.validate("https://script.google.com/macros/s/AKfycbxTEST/exec")
        )
    }
}
