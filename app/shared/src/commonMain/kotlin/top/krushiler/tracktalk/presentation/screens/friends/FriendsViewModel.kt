package top.krushiler.tracktalk.presentation.screens.friends

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import top.krushiler.tracktalk.data.repository.FriendsRepository
import top.krushiler.tracktalk.model.Friend
import top.krushiler.tracktalk.presentation.LoadState
import top.krushiler.tracktalk.presentation.userMessage

data class FriendsUiState(
    val friends: LoadState<List<Friend>> = LoadState.Loading,
    val isRefreshing: Boolean = false,
)

class FriendsViewModel(
    private val friendsRepository: FriendsRepository,
) : ViewModel() {
    val uiState: StateFlow<FriendsUiState>
        field = MutableStateFlow(FriendsUiState())

    private var hasBeenShown = false

    init {
        refresh()
    }

    fun onShown() {
        if (hasBeenShown) refresh()
        hasBeenShown = true
    }

    fun refresh(userInitiated: Boolean = false) {
        viewModelScope.launch {
            if (userInitiated) uiState.update { it.copy(isRefreshing = true) }
            runCatching { friendsRepository.friends() }
                .onSuccess { friends ->
                    uiState.update {
                        it.copy(isRefreshing = if (userInitiated) false else it.isRefreshing, friends = LoadState.Ready(friends))
                    }
                }
                .onFailure { error ->
                    uiState.update {
                        it.copy(
                            isRefreshing = if (userInitiated) false else it.isRefreshing,
                            friends = if (it.friends is LoadState.Ready) it.friends else LoadState.Failed(error.userMessage()),
                        )
                    }
                }
        }
    }
}
