package top.krushiler.tracktalk.presentation.screens.friends

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import tracktalk.app.shared.generated.resources.Res
import tracktalk.app.shared.generated.resources.can_see_your_location
import tracktalk.app.shared.generated.resources.friends
import tracktalk.app.shared.generated.resources.location_hidden_from_them
import tracktalk.app.shared.generated.resources.no_friends_found
import tracktalk.app.shared.generated.resources.no_friends_yet
import tracktalk.app.shared.generated.resources.search_friends
import top.krushiler.tracktalk.model.Friend
import top.krushiler.tracktalk.presentation.LoadState
import top.krushiler.tracktalk.presentation.navigation.PersonRef
import top.krushiler.tracktalk.presentation.navigation.toPerson
import top.krushiler.tracktalk.presentation.theme.AppIcons
import top.krushiler.tracktalk.presentation.theme.LocalAppColors
import top.krushiler.tracktalk.presentation.theme.appTextFieldColors
import top.krushiler.tracktalk.presentation.util.avatarColor
import top.krushiler.tracktalk.presentation.util.displayName
import top.krushiler.tracktalk.presentation.util.initialsOf
import top.krushiler.tracktalk.presentation.widgets.AppAvatar
import top.krushiler.tracktalk.presentation.widgets.friendOnlineStatus
import top.krushiler.tracktalk.presentation.widgets.roundedClickable

@Composable
fun FriendsRoute(
    onOpenChat: (PersonRef) -> Unit,
    onAddFriend: () -> Unit,
    viewModel: FriendsViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    LaunchedEffect(Unit) { viewModel.onShown() }
    FriendsScreen(
        state = state,
        onRefresh = { viewModel.refresh(userInitiated = true) },
        onOpenChat = onOpenChat,
        onAddFriend = onAddFriend,
    )
}

@Composable
fun FriendsScreen(
    state: FriendsUiState,
    onRefresh: () -> Unit,
    onOpenChat: (PersonRef) -> Unit,
    onAddFriend: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val friends = state.friends
    val filtered = (friends as? LoadState.Ready)?.value?.filter { friend ->
        val text = query.trim().lowercase()
        if (text.isEmpty()) true
        else {
            val name = friend.username.lowercase()
            name.contains(text) || friend.login.lowercase().contains(text)
        }
    }
    Box(Modifier.fillMaxSize().background(LocalAppColors.current.canvas)) {
        Column(Modifier.fillMaxSize()) {
            FriendsHeader(
                query = query,
                count = filtered?.size,
                onQuery = { query = it },
                onAdd = onAddFriend,
            )
            PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(top = 12.dp, bottom = 32.dp),
                ) {
                    FriendPeopleSection(
                        title = null,
                        state = friends,
                        empty = if (query.isBlank()) {
                            stringResource(Res.string.no_friends_yet)
                        } else {
                            stringResource(Res.string.no_friends_found, query)
                        },
                        people = filtered,
                    ) { friend ->
                        FriendRow(friend = friend, onClick = { onOpenChat(friend.toPerson()) })
                    }
                }
            }
        }
    }
}

@Composable
private fun FriendsHeader(query: String, count: Int?, onQuery: (String) -> Unit, onAdd: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(LocalAppColors.current.surface)
            .statusBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.friends),
                style = androidx.compose.material3.MaterialTheme.typography.displaySmall,
            )
            if (count != null) {
                Text(
                    text = count.toString(),
                    modifier = Modifier
                        .padding(start = 10.dp)
                        .background(LocalAppColors.current.hairline, RoundedCornerShape(10.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    color = LocalAppColors.current.muted,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                )
            }
            Box(Modifier.weight(1f))
            AddFriendButton(onClick = onAdd)
        }
        TextField(
            value = query,
            onValueChange = onQuery,
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            placeholder = { Text(stringResource(Res.string.search_friends)) },
            leadingIcon = { Icon(AppIcons.search, contentDescription = null, tint = LocalAppColors.current.slate400) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = appTextFieldColors(),
        )
    }
}

@Composable
private fun FriendRow(friend: Friend, onClick: () -> Unit) {
    val name = displayName(friend.username, friend.login, friend.id)
    val shared = friend.locationShared
    val statusColor = if (shared) LocalAppColors.current.primary else LocalAppColors.current.muted
    Row(
        Modifier
            .fillMaxWidth()
            .roundedClickable(shape = RoundedCornerShape(0.dp), onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppAvatar(
            initials = initialsOf(name),
            color = avatarColor(friend.id),
            imageUrl = friend.avatarUrl,
            size = 48.dp,
            online = friendOnlineStatus(friend.id),
        )
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(
                name,
                color = LocalAppColors.current.text,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                Modifier.padding(top = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    AppIcons.locationOnOutlined,
                    contentDescription = null,
                    tint = statusColor,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = stringResource(
                        if (shared) Res.string.can_see_your_location else Res.string.location_hidden_from_them,
                    ),
                    modifier = Modifier.padding(start = 4.dp),
                    color = statusColor,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            AppIcons.chevronRight,
            contentDescription = null,
            tint = LocalAppColors.current.slate300,
            modifier = Modifier.size(20.dp),
        )
    }
}
