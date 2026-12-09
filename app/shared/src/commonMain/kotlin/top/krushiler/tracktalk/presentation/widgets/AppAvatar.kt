package top.krushiler.tracktalk.presentation.widgets

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.ktor.client.HttpClient
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import top.krushiler.tracktalk.data.network.RealtimeClient
import top.krushiler.tracktalk.di.legacyAvatarHttp
import top.krushiler.tracktalk.presentation.theme.LocalAppColors
import tracktalk.app.shared.generated.resources.Res
import tracktalk.app.shared.generated.resources.presence_offline
import tracktalk.app.shared.generated.resources.presence_online

@Composable
fun AppAvatar(
    initials: String,
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    imageUrl: String? = null,
    online: Boolean? = null,
    live: Boolean = false,
    showStatusBadge: Boolean = true,
) {
    val ring = when {
        live -> LocalAppColors.current.live
        online == true -> LocalAppColors.current.online
        else -> LocalAppColors.current.slate300
    }
    Box(modifier.size(size)) {
        Box(
            modifier = Modifier
                .size(size)
                .shadow(if (live || online == true) 0.dp else 2.dp, CircleShape)
                .clip(CircleShape)
                .background(color)
                .then(
                    if (live || online == true) {
                        Modifier.border(3.dp, ring.copy(alpha = 0.45f), CircleShape)
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            val bitmap = rememberRemoteBitmap(imageUrl)
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    modifier = Modifier.size(size),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Text(
                    text = initials,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = (size.value * 0.36f).sp,
                )
            }
        }
        if (showStatusBadge && live) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(1.dp, 1.dp)
                    .size(size * 0.28f)
                    .border(2.dp, LocalAppColors.current.surface, CircleShape)
                    .background(LocalAppColors.current.live, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(4.dp)
                        .background(Color.White, CircleShape),
                )
            }
        }
        if (showStatusBadge && online != null) {
            val colors = LocalAppColors.current
            val label = stringResource(if (online) Res.string.presence_online else Res.string.presence_offline)
            val badgeSize = (size * 0.26f).coerceAtLeast(9.dp)
            Box(
                modifier = Modifier
                    .align(if (live) Alignment.TopEnd else Alignment.BottomEnd)
                    .size(badgeSize)
                    .background(if (online) colors.online else colors.offline, CircleShape)
                    .border((badgeSize * 0.16f).coerceAtMost(2.dp), colors.surface, CircleShape)
                    .semantics { stateDescription = label },
            )
        }
    }
}

@Composable
internal fun friendOnlineStatus(userId: Long): Boolean? {
    val presence = koinInject<RealtimeClient>().presence
    return key(presence, userId) {
        val status = remember { presence.map { it[userId] }.distinctUntilChanged() }
        status.collectAsState(initial = presence.value[userId]).value
    }
}

@Composable
fun rememberRemoteBitmap(url: String?): ImageBitmap? {
    val target = url?.trim().orEmpty()
    val http = when {
        target.startsWith("/users/avatars/") -> koinInject<HttpClient>()
        target.startsWith("https://", ignoreCase = true) ||
            target.startsWith("http://", ignoreCase = true) -> koinInject<HttpClient>(legacyAvatarHttp)
        else -> return null
    }
    var bitmap by remember(target) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(http, target) {
        bitmap = BitmapCache.load(http, target)
    }
    return bitmap
}
