package com.avoenix.app.account

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileAccountStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun sample(): AccountManager {
        val m = AccountManager(FileAccountStore(File(tmp.root, "account/account.json")))
        m.signIn(ProviderIdentity(Provider.GOOGLE, "g-1", "Ada"))
        return m
    }

    @Test fun roundTripKeepsEverything() {
        val before = sample().state.value.active!!
        val after = AccountManager(FileAccountStore(File(tmp.root, "account/account.json"))).state.value.active!!
        assertEquals(before, after)
    }

    @Test fun missingFileMeansNoAccounts() {
        assertEquals(AccountData(), FileAccountStore(File(tmp.root, "nothing.json")).load())
    }

    @Test fun damagedFileIsKeptAsideAndNotOverwrittenSilently() {
        val f = File(tmp.root, "account.json"); f.writeText("{ not json")
        assertEquals(AccountData(), FileAccountStore(f).load())
        assertFalse(f.exists())
        assertTrue(File(tmp.root, "account.json.unreadable").exists())
    }

    @Test fun aNewerFormatIsNotMisreadAndNotDestroyed() {
        val f = File(tmp.root, "account.json"); f.writeText("""{"version":99,"active":null,"accounts":[]}""")
        assertEquals(AccountData(), FileAccountStore(f).load())
        assertTrue(File(tmp.root, "account.json.unreadable").exists())
    }

    @Test fun savingLeavesNoTemporaryFileBehind() {
        sample()
        assertEquals(listOf("account.json"), File(tmp.root, "account").list()!!.toList())
    }

    @Test fun fileContainsNoTokensOrEmails() {
        sample()
        val text = File(tmp.root, "account/account.json").readText().lowercase()
        assertFalse("token" in text); assertFalse("@" in text)
    }

    @Test fun version1FileLoadsWithoutLosingProfilesOrProviders() {
        val f = File(tmp.root, "account.json")
        f.writeText("""{"version":1,"active":"00000000-0000-0000-0000-000000000001","accounts":[{"userId":"00000000-0000-0000-0000-000000000001","displayName":"Ada","avatar":"builtin:avo","createdAt":1,"updatedAt":2,"providers":[{"provider":"GOOGLE","providerUserId":"g-1","linkedAt":3}]}]}""")
        val a = FileAccountStore(f).load().accounts.single()
        assertEquals("Ada", a.displayName)
        assertEquals("g-1", a.link(Provider.GOOGLE)!!.providerUserId)
        assertNull(a.email); assertNull(a.pictureUrl)
    }

    @Test fun emailAndPictureSurviveRestart() {
        val f = File(tmp.root, "account/account.json")
        AccountManager(FileAccountStore(f)).signIn(ProviderIdentity(Provider.GOOGLE, "g-1", "Ada", "ada@example.com", true, "https://lh3.googleusercontent.com/a=s96-c"))
        val a = AccountManager(FileAccountStore(f)).state.value.active!!
        assertEquals("ada@example.com", a.email); assertTrue(a.emailVerified)
        assertEquals("https://lh3.googleusercontent.com/a=s96-c", a.pictureUrl)
    }

    @Test fun sameEmailDoesNotMergeAccounts() {
        val m = AccountManager(FileAccountStore(File(tmp.root, "account.json")))
        m.signIn(ProviderIdentity(Provider.GOOGLE, "g-1", "Ada", "ada@example.com", true))
        m.signOut()
        m.signIn(ProviderIdentity(Provider.GOOGLE, "g-2", "Ada", "ada@example.com"))
        assertEquals(2, m.state.value.localAccountCount)
    }

    @Test fun signInRefreshesOldAccountButKeepsChosenName() {
        val m = AccountManager(FileAccountStore(File(tmp.root, "account.json")))
        m.signIn(ProviderIdentity(Provider.GOOGLE, "g-1", "Ada"))
        m.updateDisplayName("Custom"); m.signOut()
        m.signIn(ProviderIdentity(Provider.GOOGLE, "g-1", "Ada L", "ada@example.com", true, "http://insecure/x"))
        val a = m.state.value.active!!
        assertEquals("Custom", a.displayName); assertEquals("ada@example.com", a.email); assertNull(a.pictureUrl)
    }

    @Test fun legacyFacebookLinkIsDroppedButTheAccountAndItsGoogleLinkSurvive() {
        val f = File(tmp.root, "account/account.json"); f.parentFile.mkdirs()
        f.writeText("""{"version":1,"active":"11111111-1111-4111-8111-111111111111","accounts":[
          {"userId":"11111111-1111-4111-8111-111111111111","displayName":"Ada","avatar":"builtin:avo","createdAt":1,"updatedAt":2,"providers":[
            {"provider":"GOOGLE","providerUserId":"g-1","linkedAt":1},
            {"provider":"FACEBOOK","providerUserId":"f-1","linkedAt":2}]}]}""")
        val a = AccountManager(FileAccountStore(f)).state.value.active!!
        assertEquals("Ada", a.displayName)
        assertEquals(listOf(Provider.GOOGLE), a.linkedProviders.map { it.provider })
    }
}
