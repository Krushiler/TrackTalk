package top.krushiler.tracktalk.presentation.screens.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import top.krushiler.tracktalk.data.network.RealtimeClient
import top.krushiler.tracktalk.data.repository.ChatRepository
import top.krushiler.tracktalk.data.repository.FriendsRepository
import top.krushiler.tracktalk.model.ChatMessage
import top.krushiler.tracktalk.presentation.LoadState
import top.krushiler.tracktalk.presentation.navigation.PersonRef
import top.krushiler.tracktalk.presentation.userMessage
import top.krushiler.tracktalk.ws.RealtimeEvent

data class ChatUiState(
    val person: PersonRef,
    val messages: LoadState<List<ChatMessage>> = LoadState.Loading,
    val hasMore: Boolean = false,
    val isLoadingMore: Boolean = false,
    val isSending: Boolean = false,
    val locationShared: Boolean? = null,
    val isUpdatingShare: Boolean = false,
    val error: String? = null,
)

class ChatViewModel(
    person: PersonRef,
    private val chatRepository: ChatRepository,
    private val realtime: RealtimeClient,
    private val friendsRepository: FriendsRepository,
) : ViewModel() {
    val uiState: StateFlow<ChatUiState>
        field = MutableStateFlow(ChatUiState(person = person))

    private var sharingRequest = 0

    init {
        refresh()
        loadSharing(reportError = false)
        viewModelScope.launch {
            realtime.ensureStarted()
            realtime.events.collect { event ->
                val incoming = event as? RealtimeEvent.ChatMessage ?: return@collect
                if (incoming.data.userId != person.userId) return@collect
                runCatching { chatRepository.message(incoming.data.messageId) }
                    .onSuccess { message -> prepend(message) }
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            uiState.update { it.copy(messages = LoadState.Loading, error = null) }
            runCatching { chatRepository.messages(uiState.value.person.userId) }
                .onSuccess { page ->
                    uiState.update {
                        it.copy(messages = LoadState.Ready(page), hasMore = page.size >= PageSize)
                    }
                }
                .onFailure { error ->
                    uiState.update { it.copy(messages = LoadState.Failed(error.userMessage())) }
                }
        }
    }

    fun loadMore() {
        val state = uiState.value
        val current = state.messages as? LoadState.Ready ?: return
        if (!state.hasMore || state.isLoadingMore || current.value.isEmpty()) return
        viewModelScope.launch {
            uiState.update { it.copy(isLoadingMore = true) }
            val oldestId = current.value.last().id
            runCatching { chatRepository.messages(state.person.userId, beforeId = oldestId) }
                .onSuccess { page ->
                    uiState.update { latest ->
                        val existing = (latest.messages as? LoadState.Ready)?.value.orEmpty()
                        val known = existing.map { it.id }.toSet()
                        latest.copy(
                            isLoadingMore = false,
                            hasMore = page.size >= PageSize,
                            messages = LoadState.Ready(existing + page.filter { it.id !in known }),
                        )
                    }
                }
                .onFailure { error ->
                    uiState.update { it.copy(isLoadingMore = false, error = error.userMessage()) }
                }
        }
    }

    fun send(body: String) {
        val text = body.trim()
        if (text.isEmpty() || uiState.value.isSending) return
        viewModelScope.launch {
            uiState.update { it.copy(isSending = true, error = null) }
            runCatching { chatRepository.send(uiState.value.person.userId, text) }
                .onSuccess { message ->
                    prepend(message)
                    uiState.update { it.copy(isSending = false) }
                }
                .onFailure { error ->
                    uiState.update { it.copy(isSending = false, error = error.userMessage()) }
                }
        }
    }

    fun clearError() {
        uiState.update { it.copy(error = null) }
    }

    fun ensureSharing() {
        if (uiState.value.locationShared != null || uiState.value.isUpdatingShare) return
        loadSharing(reportError = true)
    }

    fun toggleShare(share: Boolean) {
        if (uiState.value.isUpdatingShare) return
        sharingRequest += 1
        viewModelScope.launch {
            uiState.update { it.copy(isUpdatingShare = true, error = null) }
            runCatching {
                if (share) friendsRepository.shareLocation(uiState.value.person.userId)
                else friendsRepository.unshareLocation(uiState.value.person.userId)
            }.onSuccess {
                uiState.update { it.copy(isUpdatingShare = false, locationShared = share) }
            }.onFailure { error ->
                uiState.update { it.copy(isUpdatingShare = false, error = error.userMessage()) }
            }
        }
    }

    private fun loadSharing(reportError: Boolean) {
        val request = ++sharingRequest
        viewModelScope.launch {
            runCatching { friendsRepository.friends() }
                .onSuccess { friends ->
                    if (request != sharingRequest) return@onSuccess
                    val shared = friends.find { it.id == uiState.value.person.userId }?.locationShared == true
                    uiState.update { it.copy(locationShared = shared) }
                }
                .onFailure { error ->
                    if (reportError) uiState.update { it.copy(error = error.userMessage()) }
                }
        }
    }

    private fun prepend(message: ChatMessage) {
        uiState.update { state ->
            val existing = (state.messages as? LoadState.Ready)?.value.orEmpty()
            if (existing.any { it.id == message.id }) state
            else state.copy(messages = LoadState.Ready(listOf(message) + existing))
        }
    }

    private companion object {
        const val PageSize = 50
    }
}
