package net.antibs.client.engine

import net.antibs.client.data.SettingsBackup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QwdttServiceMigrationTest {
    private val o = QwdttOptions

    @Test fun savedAuthMapsToService() {
        assertEquals(o.SERVICE_MAX, o.serviceOf("max"))      // 2.3.10 «MAX»
        assertEquals(o.SERVICE_VK, o.serviceOf("teams"))     // VK Teams
        assertEquals(o.SERVICE_VK, o.serviceOf("account"))   // VK аккаунт
        assertEquals(o.SERVICE_VK, o.serviceOf(null))
        assertEquals("MAX", o.serviceLabel("max"))
        assertEquals("VK", o.serviceLabel("account"))
    }

    @Test fun switchingServiceKeepsRememberedVkMode() {
        // account → MAX → VK restores account
        assertEquals(o.AUTH_MAX, o.authForService("max", "account"))
        assertEquals(o.AUTH_ACCOUNT, o.authForService("vk", "account"))
        assertEquals(o.AUTH_TEAMS, o.authForService("vk", null))
        assertEquals(o.AUTH_TEAMS, o.authForService("vk", "max"))
        assertEquals(o.AUTH_ACCOUNT, o.vkAuthOf("max", "account"))
        assertEquals(o.AUTH_ACCOUNT, o.vkAuthOf("account", "teams"))
        assertEquals("VK аккаунт", o.vkAuthLabel("max", "account"))
        assertEquals(listOf("VK", "MAX"), o.serviceChoices.map { it.second })
        assertEquals(listOf("VK Teams", "VK аккаунт"), o.vkAuthChoices.map { it.second })
    }

    @Test fun oldBackupWithoutServiceField() {
        // 2.3.10 backup: only qwdttAuth
        val old = """{"schemaVersion":1,"prefs":{"qwdttAuth":"max"}}"""
        val b = SettingsBackupIo.parseFlexible(old).getOrThrow()
        val st = SettingsBackupIo.applyPrefs(AppState(), b.prefs)
        assertEquals("max", st.qwdttAuth)
        assertEquals(o.SERVICE_MAX, o.serviceOf(st.qwdttAuth))

        val oldAcc = SettingsBackupIo.parseFlexible("""{"schemaVersion":1,"prefs":{"qwdttAuth":"account"}}""").getOrThrow()
        val st2 = SettingsBackupIo.applyPrefs(AppState(), oldAcc.prefs)
        assertEquals("account", st2.qwdttAuth)
        assertEquals(o.SERVICE_VK, o.serviceOf(st2.qwdttAuth))
        assertEquals("account", st2.qwdttVkAuth)
    }

    @Test fun newBackupCarriesServiceAndVkMode() {
        val cur = AppState(qwdttAuth = "max", qwdttVkAuth = "account")
        val json = SettingsBackupIo.prefsOf(cur)
        assertEquals("max", json.qwdttService)
        assertEquals("account", json.qwdttVkAuth)
        val backup = SettingsBackupIo.fromAppState(cur, "x", net.antibs.client.data.BackupStyles(), null)
        val text = SettingsBackup.toJson(backup)
        assertTrue(text.contains("\"qwdttService\""))
        val back = SettingsBackupIo.applyPrefs(AppState(), SettingsBackupIo.parseFlexible(text).getOrThrow().prefs)
        assertEquals("max", back.qwdttAuth)
        assertEquals("account", back.qwdttVkAuth)
    }

    @Test fun newBackupServiceWinsOverAuth() {
        // service=vk with a stray auth=max → remembered VK mode, not MAX
        assertEquals("account", o.resolveBackupAuth("max", "vk", "account"))
        assertEquals("teams", o.resolveBackupAuth("max", "vk", null))
        assertEquals("max", o.resolveBackupAuth("teams", "max", null))
        assertEquals("account", o.resolveBackupAuth("account", null, null))
    }

    @Test fun unknownFieldsInOldAppAreIgnored() {
        // New-format export must stay readable: unknown keys are ignored by the parser.
        val text = """{"schemaVersion":1,"prefs":{"qwdttAuth":"teams","qwdttService":"vk","qwdttVkAuth":"teams","futureKey":1}}"""
        assertFalse(SettingsBackupIo.parseFlexible(text).isFailure)
    }
}
