package net.antibs.client.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HappSubscriptionImportTest {
    @Test fun acceptsPlainAndUriEncodedLinksWithoutChangingInnerQuery() {
        val expected = "https://example.org/sub?a=ab+c%2Fd"
        assertEquals(expected, ImportText.happSubscriptionUrl("happ://add/$expected"))
        assertEquals(expected, ImportText.happSubscriptionUrl("happ://add/https%3A%2F%2Fexample.org%2Fsub%3Fa%3Dab%2Bc%252Fd"))
    }

    @Test fun rejectsEncryptedAndInvalidLinks() {
        listOf("happ://crypt5/token", "happ://add/token", "happ://add/file:///tmp/sub",
            "happ://add/https://user@example.org/sub", "happ://add/https://example.org:90000/sub",
            "happ://add/" + "a".repeat(8192)).forEach { assertNull(ImportText.happSubscriptionUrl(it)) }
    }
}
