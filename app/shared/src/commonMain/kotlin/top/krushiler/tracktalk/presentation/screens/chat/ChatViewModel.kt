package top.krushiler.tracktalk.presentation.screens.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import top.krushiler.tracktalk.data.network.RealtimeClient
import top.krushiler.tracktalk.data.repository.ChatRepository
import top.krushiler.tracktalk.data.repository.FriendsRepository
import top.krushiler.tracktalk.model.ChatAttachment
import top.krushiler.tracktalk.model.ChatMessage
import top.krushiler.tracktalk.model.ChatMessageType
import top.krushiler.tracktalk.platform.ChatLocalFile
import top.krushiler.tracktalk.platform.ChatMediaException
import top.krushiler.tracktalk.platform.ChatMediaLimitBytes
import top.krushiler.tracktalk.platform.ChatMediaLimitCount
import top.krushiler.tracktalk.presentation.LoadState
import top.krushiler.tracktalk.presentation.navigation.PersonRef
import top.krushiler.tracktalk.presentation.userMessage
import top.krushiler.tracktalk.ws.RealtimeEvent

internal data class ChatUiState(
    val person: PersonRef,
    val messages: LoadState<List<ChatMessage>> = LoadState.Loading,
    val hasMore: Boolean = false,
    val isLoadingMore: Boolean = false,
    val isSending: Boolean = false,
    val lastSentMessageId: Long? = null,
    val locationShared: Boolean? = null,
    val isUpdatingShare: Boolean = false,
    val error: String? = null,
    val draft: String = "",
    val attachmentType: ChatMessageType? = null,
    val attachments: List<ChatLocalFile> = emptyList(),
)

internal class ChatViewModel(
    person: PersonRef,
    private val chatRepository: ChatRepository,
    private val realtime: RealtimeClient,
    private val friendsRepository: FriendsRepository,
) : ViewModel() {
    val uiState: StateFlow<ChatUiState>
        field = MutableStateFlow(ChatUiState(person = person))

    private var sharingRequest = 0
    private var clientMessageId: Uuid? = null

    init {
        refresh()
        loadSharing(reportError = false)
        viewModelScope.launch {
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
            uiState.update {
                it.copy(messages = (it.messages as? LoadState.Ready) ?: LoadState.Loading, error = null)
            }
            runCatching { chatRepository.messages(uiState.value.person.userId) }
                .onSuccess { page ->
                    uiState.update { state ->
                        val existing = (state.messages as? LoadState.Ready)?.value.orEmpty()
                        val merged = (page + existing).distinctBy { it.id }.sortedByDescending { it.id }
                        state.copy(messages = LoadState.Ready(merged), hasMore = page.size >= PageSize)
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

    fun updateDraft(text: String) {
        val state = uiState.value
        if (state.isSending || state.attachmentType == ChatMessageType.Audio) return
        val draft = text.take(4000)
        if (draft == state.draft) return
        clientMessageId = null
        uiState.update { it.copy(draft = draft) }
    }

    fun addAttachments(type: ChatMessageType, files: List<ChatLocalFile>) {
        if (files.isEmpty()) return
        val state = uiState.value
        val combined = state.attachments + files
        val countLimit = if (type == ChatMessageType.Image || type == ChatMessageType.Video) ChatMediaLimitCount else 1
        if (state.isSending || (state.attachmentType != null && state.attachmentType != type) ||
            combined.size > countLimit || combined.any { it.size !in 1..ChatMediaLimitBytes } ||
            combined.sumOf { it.size } > ChatMediaLimitBytes ||
            (type == ChatMessageType.Audio && state.draft.isNotBlank())
        ) {
            files.forEach { it.close() }
            throw ChatMediaException()
        }
        clientMessageId = null
        uiState.update { it.copy(attachments = combined, attachmentType = type) }
    }

    fun removeAttachment(file: ChatLocalFile) {
        if (uiState.value.isSending || file !in uiState.value.attachments) return
        file.close()
        clientMessageId = null
        uiState.update { state ->
            val remaining = state.attachments - file
            state.copy(attachments = remaining, attachmentType = state.attachmentType.takeIf { remaining.isNotEmpty() })
        }
    }

    fun send(onMediaError: String) {
        val state = uiState.value
        val type = state.attachmentType
        val text = if (type == ChatMessageType.Audio) "" else state.draft.trim()
        if (state.isSending || (text.isEmpty() && state.attachments.isEmpty())) return
        val requestId = if (type == null) null else clientMessageId ?: Uuid.random().also { clientMessageId = it }
        uiState.update { it.copy(isSending = true, error = null) }
        viewModelScope.launch {
            try {
                val message = if (type == null || requestId == null) {
                    chatRepository.send(state.person.userId, text)
                } else {
                    chatRepository.sendAttachments(state.person.userId, type, text, state.attachments, requestId)
                }
                prepend(message)
                state.attachments.forEach { it.close() }
                clientMessageId = null
                uiState.update {
                    it.copy(
                        isSending = false,
                        lastSentMessageId = message.id,
                        draft = "",
                        attachments = emptyList(),
                        attachmentType = null,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                reportError(if (type == null) error.userMessage() else onMediaError)
                uiState.update { it.copy(isSending = false) }
            }
        }
    }

    suspend fun loadAttachment(messageId: Long, attachment: ChatAttachment): ByteArray =
        chatRepository.attachment(messageId, attachment)

    fun reportError(message: String) {
        uiState.update { it.copy(error = message) }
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
            else state.copy(messages = LoadState.Ready((existing + message).sortedByDescending { it.id }))
        }
    }

    override fun onCleared() {
        uiState.value.attachments.forEach { it.close() }
        super.onCleared()
    }

    private companion object {
        const val PageSize = 50
    }
}
