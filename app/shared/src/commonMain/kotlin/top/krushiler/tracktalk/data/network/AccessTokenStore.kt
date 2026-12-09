package top.krushiler.tracktalk.data.network

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import top.krushiler.tracktalk.data.storage.AuthTokens
import top.krushiler.tracktalk.data.storage.MemoryTokenStorage
import top.krushiler.tracktalk.data.storage.TokenStorage

class AccessTokenStore(
    private val storage: TokenStorage = MemoryTokenStorage(),
) {
    private val mutex = Mutex()
    private val tokens = MutableStateFlow(AuthTokens())
    private var loaded = false

    val token: String? get() = tokens.value.accessToken
    val refreshToken: String? get() = tokens.value.refreshToken
    internal val hasAccessToken = tokens.map { it.accessToken != null }.distinctUntilChanged()

    fun hasSession(): Boolean = tokens.value.let { it.accessToken != null || it.refreshToken != null }

    suspend fun load() {
        mutex.withLock {
            if (loaded) return
            val stored = storage.read()
            tokens.value = normalizedTokens(stored.accessToken, stored.refreshToken)
            loaded = true
        }
    }

    suspend fun update(access: String?, refresh: String?) {
        mutex.withLock {
            save(normalizedTokens(access, refresh))
        }
    }

    internal suspend fun updateAfterRefresh(
        expectedRefresh: String,
        access: String,
        refresh: String,
    ): Boolean = mutex.withLock {
        if (refreshToken != expectedRefresh) return@withLock false
        save(normalizedTokens(access, refresh))
        true
    }

    private suspend fun save(next: AuthTokens) {
        storage.write(next)
        tokens.value = next
        loaded = true
    }

    private fun normalizedTokens(access: String?, refresh: String?): AuthTokens = AuthTokens(
        accessToken = access?.takeIf { it.isNotBlank() },
        refreshToken = refresh?.takeIf { it.isNotBlank() },
    )
}
