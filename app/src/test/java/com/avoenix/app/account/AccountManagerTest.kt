package com.avoenix.app.account

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class MemoryStore(var data: AccountData = AccountData(), var failWrites: Boolean = false) : AccountStore {
    var saves = 0
    override fun load() = data
    override fun save(data: AccountData): Boolean { if (failWrites) return false; this.data = data; saves++; return true }
}

class AccountManagerTest {
    private var t = 1_000L
    private fun manager(store: AccountStore = MemoryStore()) = AccountManager(store, clock = { t++ })
    private fun google(id: String = "g-1", name: String? = "Ada Lovelace") = ProviderIdentity(Provider.GOOGLE, id, name)

    @Suppress("UNCHECKED_CAST")
    private fun <T> ok(r: AccountResult<T>): T { assertTrue("expected Ok but was $r", r is AccountResult.Ok); return (r as AccountResult.Ok<T>).value }
    private fun err(r: AccountResult<*>): AccountError { assertTrue("expected Err but was $r", r is AccountResult.Err); return (r as AccountResult.Err).error }

    @Test fun firstSignInCreatesLocalAccountWithV4Uuid() {
        val m = manager()
        val out = ok(m.signIn(google()))
        assertTrue(out.created)
        assertEquals(4, out.account.userId.version())
        assertEquals("Ada Lovelace", out.account.displayName)
        assertEquals(listOf(Provider.GOOGLE), out.account.linkedProviders.map { it.provider })
        assertEquals(out.account, m.state.value.active)
        assertEquals(1, m.state.value.localAccountCount)
    }

    @Test fun missingProviderNameFallsBackToDefault() {
        assertEquals(AccountManager.DEFAULT_NAME, ok(manager().signIn(google(name = null))).account.displayName)
        assertEquals(AccountManager.DEFAULT_NAME, ok(manager().signIn(google(name = "   "))).account.displayName)
    }

    @Test fun signingInAgainWithLinkedIdentityReusesTheAccount() {
        val m = manager()
        val first = ok(m.signIn(google())).account
        ok(m.signOut())
        val again = ok(m.signIn(google()))
        assertFalse(again.created)
        assertEquals(first.userId, again.account.userId)
        assertEquals(1, m.state.value.localAccountCount)
    }

    @Test fun signInIsRefusedWhileSignedIn() {
        val m = manager(); ok(m.signIn(google()))
        assertEquals(AccountError.ALREADY_SIGNED_IN, err(m.signIn(google("g-2"))))
        assertEquals(1, m.state.value.localAccountCount)
    }

    @Test fun blankProviderIdIsRejected() {
        assertEquals(AccountError.INVALID_IDENTITY, err(manager().signIn(google(id = " "))))
    }

    @Test fun linkingNeedsASignedInAccount() {
        assertEquals(AccountError.NOT_SIGNED_IN, err(manager().link(google())))
    }

    @Test fun aProviderCanOnlyBeLinkedOncePerAccount() {
        val m = manager(); ok(m.signIn(google()))
        assertEquals(AccountError.PROVIDER_ALREADY_LINKED, err(m.link(google())))
        assertEquals(AccountError.PROVIDER_ALREADY_LINKED, err(m.link(google(id = "g-other"))))
    }

    @Test fun matchingNamesNeverMergeAccounts() {
        val m = manager()
        val a = ok(m.signIn(google("g-1", "Same Name"))).account
        ok(m.signOut())
        val b = ok(m.signIn(google("g-9", "Same Name"))).account
        assertNotEquals(a.userId, b.userId)
        assertEquals(2, m.state.value.localAccountCount)
    }

    @Test fun theLastSignInMethodCanNeverBeUnlinked() {
        val m = manager(); ok(m.signIn(google()))
        assertEquals(AccountError.LAST_SIGN_IN_METHOD, err(m.unlink(Provider.GOOGLE)))
        assertEquals(1, m.state.value.active!!.linkedProviders.size)
    }

    @Test fun unlinkingAProviderThatIsNotLinkedIsAnError() {
        assertEquals(AccountError.NOT_SIGNED_IN, err(manager().unlink(Provider.GOOGLE)))
    }

    @Test fun signOutKeepsTheWholeAccount() {
        val store = MemoryStore(); val m = manager(store)
        val a = ok(m.signIn(google())); ok(m.updateDisplayName("Ada"))
        ok(m.signOut())
        assertNull(m.state.value.active)
        assertEquals(1, m.state.value.localAccountCount)
        val kept = store.data.accounts.single()
        assertEquals(a.account.userId, kept.userId)
        assertEquals("Ada", kept.displayName)
        assertEquals(1, kept.linkedProviders.size)
        assertNull(store.data.activeUserId)
        assertEquals(AccountError.NOT_SIGNED_IN, err(m.signOut()))
        // and signing back in works with the linked method
        assertEquals(a.account.userId, ok(m.signIn(google())).account.userId)
    }

    @Test fun stateSurvivesARestart() {
        val store = MemoryStore()
        val m = manager(store)
        val id = ok(m.signIn(google())).account.userId
        ok(m.updateDisplayName("Ada"))
        val restarted = manager(store)
        assertEquals(id, restarted.state.value.active?.userId)
        assertEquals("Ada", restarted.state.value.active?.displayName)
        ok(restarted.signOut())
        assertNull(manager(store).state.value.active)
        assertEquals(1, manager(store).state.value.localAccountCount)
    }

    @Test fun anActiveIdThatPointsAtNothingIsDropped() {
        val m = manager(MemoryStore(AccountData(emptyList(), UUID.randomUUID())))
        assertNull(m.state.value.active)
    }

    @Test fun aFailedWriteChangesNothing() {
        val store = MemoryStore(); val m = manager(store)
        val a = ok(m.signIn(google())).account
        store.failWrites = true
        assertEquals(AccountError.STORAGE_FAILED, err(m.updateDisplayName("New")))
        assertEquals(AccountError.STORAGE_FAILED, err(m.signOut()))
        assertEquals(a, m.state.value.active)
        assertEquals(a, store.data.accounts.single())
        store.failWrites = false
        assertTrue(m.state.value.isSignedIn)
        ok(m.updateDisplayName("New"))
    }

    @Test fun aFailedFirstWriteCreatesNoAccount() {
        val store = MemoryStore(failWrites = true); val m = manager(store)
        assertEquals(AccountError.STORAGE_FAILED, err(m.signIn(google())))
        assertEquals(0, m.state.value.localAccountCount)
    }

    @Test fun displayNameIsCleanedAndValidated() {
        val m = manager(); val a = ok(m.signIn(google())).account
        assertEquals("Ada Byron", ok(m.updateDisplayName("  Ada \n  Byron ")).displayName)
        assertEquals(AccountError.INVALID_NAME, err(m.updateDisplayName("   ")))
        assertEquals(AccountError.INVALID_NAME, err(m.updateDisplayName("x".repeat(AccountManager.MAX_NAME + 1))))
        assertEquals("Ada Byron", m.state.value.active!!.displayName)
        assertEquals(a.userId, m.state.value.active!!.userId)
        assertEquals(AccountError.NOT_SIGNED_IN, err(manager().updateDisplayName("x")))
    }

    @Test fun avatarIsPartOfTheLocalAccount() {
        val m = manager()
        assertEquals(AvatarRefs.DEFAULT, ok(m.signIn(google())).account.avatar)
        assertEquals(AvatarRefs.DEFAULT, m.state.value.active!!.avatar)
    }

    @Test fun avatarCanBeSetToOwnPhotoAndBackToDefault() {
        val m = manager(); val a = ok(m.signIn(google())).account
        val ref = AvatarRefs.fileRef(a.userId)
        assertTrue(AvatarRefs.isFile(ref))
        assertEquals(ref, ok(m.updateAvatar(ref)).avatar)
        assertEquals(ref, m.state.value.active!!.avatar)
        assertEquals(AvatarRefs.DEFAULT, ok(m.updateAvatar(AvatarRefs.DEFAULT)).avatar)
    }

    @Test fun avatarRefusesAnotherAccountsFileOrArbitraryPaths() {
        val m = manager(); ok(m.signIn(google()))
        assertEquals(AccountError.INVALID_IDENTITY, err(m.updateAvatar(AvatarRefs.fileRef(UUID.randomUUID()))))
        assertEquals(AccountError.INVALID_IDENTITY, err(m.updateAvatar("file:../account.json")))
        assertEquals(AccountError.NOT_SIGNED_IN, err(manager().updateAvatar(AvatarRefs.DEFAULT)))
    }

    @Test fun veryLongProviderNameIsShortenedNotDiscarded() {
        val out = ok(manager().signIn(google(name = "n".repeat(100))))
        assertEquals("n".repeat(AccountManager.MAX_NAME), out.account.displayName)
    }
}
