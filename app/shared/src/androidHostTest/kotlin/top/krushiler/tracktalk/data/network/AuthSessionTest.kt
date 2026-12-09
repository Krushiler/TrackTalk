package top.krushiler.tracktalk.data.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import top.krushiler.tracktalk.data.storage.MemoryTokenStorage

class AuthSessionTest {
    @Test
    fun aLateRefreshCannotRestoreSignedOutCredentials() = runBlocking {
        val storage = MemoryTokenStorage()
        val tokens = AccessTokenStore(storage)
        tokens.update(access = "previous-access", refresh = "previous-refresh")
        tokens.update(access = null, refresh = null)

        assertFalse(tokens.updateAfterRefresh("previous-refresh", "late-access", "late-refresh"))
        assertFalse(tokens.hasSession())

        val restored = AccessTokenStore(storage)
        restored.load()
        assertFalse(restored.hasSession())
    }

    @Test
    fun storedSessionIsRestoredAfterARestartAndClearedOnLogout() = runBlocking {
        val storage = MemoryTokenStorage()
        AccessTokenStore(storage).update(access = "access", refresh = "refresh")

        val restored = AccessTokenStore(storage)
        restored.load()
        assertEquals("access", restored.token)
        assertEquals("refresh", restored.refreshToken)
        assertTrue(restored.hasSession())

        restored.update(access = null, refresh = null)
        val signedOut = AccessTokenStore(storage)
        signedOut.load()
        assertNull(signedOut.token)
        assertNull(signedOut.refreshToken)
        assertFalse(signedOut.hasSession())
    }
}
