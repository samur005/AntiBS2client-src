package net.antibs.client.data

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class AutoReconnectSettingsTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test fun upgradeAndNewInstallDefaultToEnabled() {
        assertTrue(AdvancedSettings().autoReconnect)
        assertTrue(json.decodeFromString<AdvancedSettings>("{}").autoReconnect)
    }

    @Test fun explicitDisableSurvivesPersistence() {
        val disabled = json.decodeFromString<AdvancedSettings>("""{"autoReconnect":false}""")
        assertFalse(disabled.autoReconnect)
        assertFalse(json.decodeFromString<AdvancedSettings>(json.encodeToString(disabled)).autoReconnect)
    }
}
