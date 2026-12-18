package net.antibs.client.data

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class SubscriptionExportTest {
    private val sub = Subscription("a", "https://example.test/secret-url", title = "Тест", exportAllowed = true)
    private val profile = XrayProfile("Example", "custom", "example.test", 443,
        customJson = """{"outbounds":[{"tag":"out","protocol":"vless"}],"routing":{"rules":[]}}""")
    private val entry = ServerEntry("entry", EngineKind.XRAY, "Example", "a", xray = profile)

    @Test fun providerMustExplicitlyAllowExportAndDenyWins() {
        assertTrue(SubscriptionExport.providerAllows("FALSE", ""))
        assertTrue(SubscriptionExport.providerAllows(null, "#hide-settings: 0"))
        assertFalse(SubscriptionExport.providerAllows(null, ""))
        assertFalse(SubscriptionExport.providerAllows("0", "#hide-settings: 1"))
        assertFalse(SubscriptionExport.providerAllows("true", "#hide-settings: 0"))
        val encoded = Base64.getEncoder().encodeToString("#hide-settings: 1\nvless://example".toByteArray())
        assertFalse(SubscriptionExport.providerAllows("0", encoded))
    }

    @Test fun rejectsUnknownEncryptedAndFailedSubscriptions() {
        assertNull(SubscriptionExport.build(sub.copy(exportAllowed = false), listOf(entry)))
        assertNull(SubscriptionExport.build(sub.copy(url = "happ://crypto/example"), listOf(entry)))
        assertNull(SubscriptionExport.build(sub.copy(lastError = "403"), listOf(entry)))
        assertNull(SubscriptionExport.build(sub, listOf(entry.copy(subscriptionId = "other"))))
    }

    @Test fun exportsOneSubscriptionAndKeepsRawRoutingAsJson() {
        val payload = SubscriptionExport.build(sub, listOf(entry, entry.copy(subscriptionId = "other")))!!
        assertFalse(payload.contains("secret-url"))
        val profiles = Json.parseToJsonElement(payload).jsonObject.getValue("profiles").jsonArray
        assertEquals(1, profiles.size)
        assertEquals(Json.parseToJsonElement(profile.customJson!!), profiles.single().jsonObject["config"])
    }

    @Test fun localProfilesAreExportableAndFileNameIsSafe() {
        val manual = Subscription(ProtocolSupport.MANUAL_SUB_ID, "", kind = "manual")
        assertNotNull(SubscriptionExport.build(manual, listOf(entry.copy(subscriptionId = manual.id))))
        assertTrue(SubscriptionExport.fileName("../Тест").endsWith(".json"))
        assertFalse(SubscriptionExport.fileName("../Тест").contains('/'))
    }
}
