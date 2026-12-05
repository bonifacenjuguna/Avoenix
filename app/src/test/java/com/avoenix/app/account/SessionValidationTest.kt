package com.avoenix.app.account

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SessionValidationTest {
    private fun link(id: String = "g-1") = LinkedProvider(Provider.GOOGLE, id, 1L)
    private fun acct(id: UUID = UUID.randomUUID(), name: String = "Ada", links: List<LinkedProvider> = listOf(link())) =
        LocalAccount(id, name, AvatarRefs.DEFAULT, links, 1L, 1L)

    private fun manager(d: AccountData, store: MemoryStore = MemoryStore(d), logs: MutableList<String> = mutableListOf()) =
        AccountManager(store, log = { logs += it }) to store

    @Test fun validSessionIsRestoredAndNotTouched() {
        val a = acct(); val store = MemoryStore(AccountData(listOf(a), a.userId))
        val (m, _) = manager(store.data, store)
        assertEquals(SessionRestore.Restored, m.restore)
        assertEquals(a, m.state.value.active)
        assertEquals("a valid session must not be rewritten", 0, store.saves)
    }

    @Test fun noStoredSessionIsReportedAsSuch() {
        val a = acct()
        assertEquals(SessionRestore.NoSession, manager(AccountData(listOf(a), null)).first.restore)
        assertEquals(SessionRestore.NoSession, manager(AccountData()).first.restore)
    }

    @Test fun sessionPointingAtMissingProfileIsRejected() {
        val a = acct()
        val (m, store) = manager(AccountData(listOf(a), UUID.randomUUID()))
        assertTrue(m.restore is SessionRestore.Rejected)
        assertNull(m.state.value.active)
        assertEquals("the profile itself is kept", 1, m.state.value.localAccountCount)
        assertNull(store.data.activeUserId)
    }

    @Test fun sessionWithoutAnyValidSignInMethodIsRejectedButProfileKept() {
        val a = acct(links = listOf(link(" ")))
        val (m, _) = manager(AccountData(listOf(a), a.userId))
        assertTrue(m.restore is SessionRestore.Rejected)
        assertNull(m.state.value.active)
        assertEquals(1, m.state.value.localAccountCount)
    }

    @Test fun duplicateIdentityAcrossAccountsKeepsOnlyTheFirstOwner() {
        val a = acct(name = "First"); val b = acct(name = "Second")
        val (m, store) = manager(AccountData(listOf(a, b), a.userId))
        assertEquals(SessionRestore.Restored, m.restore)
        // b lost its only link; it is still a profile, but cannot sign in through that identity
        assertEquals(2, store.data.accounts.size)
        assertTrue(store.data.accounts[1].linkedProviders.isEmpty())
        assertEquals(a.userId, m.state.value.active?.userId)
    }

    @Test fun duplicateUserIdsAreCollapsed() {
        val id = UUID.randomUUID()
        val (m, _) = manager(AccountData(listOf(acct(id, "One", listOf(link("x"))), acct(id, "Two", listOf(link("y")))), id))
        assertEquals(1, m.state.value.localAccountCount)
        assertEquals("One", m.state.value.active?.displayName)
    }

    @Test fun blankNameFallsBackToDefault() {
        val a = acct(name = "   ")
        val (m, _) = manager(AccountData(listOf(a), a.userId))
        assertEquals(AccountManager.DEFAULT_NAME, m.state.value.active?.displayName)
    }

    @Test fun rejectedSessionAllowsAFreshSignInAndReusesTheProfile() {
        val a = acct(links = listOf(link("g-1")))
        val broken = a.copy(linkedProviders = listOf(link("g-1")))
        val store = MemoryStore(AccountData(listOf(broken), UUID.randomUUID()))
        val m = AccountManager(store)
        assertNull(m.state.value.active)
        val out = (m.signIn(ProviderIdentity(Provider.GOOGLE, "g-1", "Ada")) as AccountResult.Ok).value
        assertFalse("existing profile is reused, not duplicated", out.created)
        assertEquals(1, m.state.value.localAccountCount)
    }

    @Test fun failedSignInWriteLeavesSignedOutState() {
        val store = MemoryStore(failWrites = true)
        val m = AccountManager(store)
        val r = m.signIn(ProviderIdentity(Provider.GOOGLE, "g-1", "Ada"))
        assertEquals(AccountError.STORAGE_FAILED, (r as AccountResult.Err).error)
        assertNull(m.state.value.active)
        assertEquals(0, m.state.value.localAccountCount)
    }

    @Test fun logsNeverContainEmailsOrTokens() {
        val logs = mutableListOf<String>()
        val m = AccountManager(MemoryStore(), log = { logs += it })
        m.signIn(ProviderIdentity(Provider.GOOGLE, "g-1", "Ada", "ada@example.com"))
        m.signOut()
        assertTrue(logs.isNotEmpty())
        logs.forEach { assertFalse(it, it.contains("@") || it.contains("g-1") || it.contains("Ada")) }
    }

    @Test fun earlyCancelHeuristic() {
        assertTrue(GoogleAuth.isSuspiciouslyEarlyCancel(0))
        assertTrue(GoogleAuth.isSuspiciouslyEarlyCancel(GoogleAuth.EARLY_CANCEL_MS - 1))
        assertFalse(GoogleAuth.isSuspiciouslyEarlyCancel(GoogleAuth.EARLY_CANCEL_MS))
        assertFalse(GoogleAuth.isSuspiciouslyEarlyCancel(5_000))
    }
}
