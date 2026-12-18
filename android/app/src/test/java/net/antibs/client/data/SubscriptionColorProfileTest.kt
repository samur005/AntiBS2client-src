package net.antibs.client.data

import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class SubscriptionColorProfileTest {
    private val proxy = "vless://11111111-1111-1111-1111-111111111111@test.example:443?security=tls&type=tcp#Test"
    private val bodyPalette = """{"backgroundColors":["#010203FF","#40201080","red"],"buttonColor":"#33669980","subsHeaderColor":"#123456"}"""

    @Test fun interpretsHappAlphaLastAndSkipsUnsupportedValues() {
        val p = SubscriptionColorProfile.parse(bodyPalette)!!
        assertEquals(listOf(0xFF010203.toInt(), 0x80402010.toInt()), p.background)
        assertEquals(0x80336699.toInt(), p.button)
        assertEquals(0xFF123456.toInt(), p.card)
        assertNull(SubscriptionColorProfile.parse("""{"buttonColor":"#11223300","backgroundImage":"https://example.test/"}"""))
        assertNull(SubscriptionColorProfile.parse("[" + " ".repeat(8193) + "]"))
    }

    @Test fun importsBodyPaletteFromBase64AndHeaderWins() {
        val plain = "#color-profile: $bodyPalette\n$proxy"
        val body = Base64.getEncoder().encodeToString(plain.toByteArray())
        val fromBody = SubscriptionParser.parse(body, "palette")!!
        assertEquals(1, fromBody.servers.size)
        assertEquals(0x80336699.toInt(), fromBody.colorProfile?.button)
        val header = SubscriptionParser.parseHeaders(mapOf("Color-Profile" to """{"buttonColor":"#CC00AAFF"}"""))
        assertEquals(0xFFCC00AA.toInt(), SubscriptionParser.parse(body, "palette", header)?.colorProfile?.button)
    }

    @Test fun subscriptionColorsRequireOptIn() {
        val palette = SubscriptionColorProfile.parse(bodyPalette)
        val sub = Subscription(id = "s", url = "https://example.test", colorProfile = palette)
        assertNull(sub.enabledColorProfile)
        assertEquals(palette, sub.copy(useSubscriptionColors = true).enabledColorProfile)
        assertNull(sub.copy(useSubscriptionColors = true, colorProfile = null).enabledColorProfile)
    }
}
