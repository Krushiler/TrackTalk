package top.krushiler.tracktalk.presentation.screens.location

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import tracktalk.app.shared.generated.resources.Res
import tracktalk.app.shared.generated.resources.back
import tracktalk.app.shared.generated.resources.cancel
import tracktalk.app.shared.generated.resources.location_history
import tracktalk.app.shared.generated.resources.location_history_apply
import tracktalk.app.shared.generated.resources.location_history_clear_to
import tracktalk.app.shared.generated.resources.location_history_from
import tracktalk.app.shared.generated.resources.location_history_invalid_range
import tracktalk.app.shared.generated.resources.location_history_last_hour
import tracktalk.app.shared.generated.resources.location_history_range_label
import tracktalk.app.shared.generated.resources.location_history_range_title
import tracktalk.app.shared.generated.resources.location_history_to
import tracktalk.app.shared.generated.resources.location_history_to_now
import tracktalk.app.shared.generated.resources.location_history_until_now
import tracktalk.app.shared.generated.resources.no_location_history
import tracktalk.app.shared.generated.resources.retry
import top.krushiler.tracktalk.geo.GeoPoint
import top.krushiler.tracktalk.platform.formatLocalDateTime
import top.krushiler.tracktalk.presentation.navigation.PersonRef
import top.krushiler.tracktalk.presentation.theme.LocalAppColors
import top.krushiler.tracktalk.presentation.theme.LocalDarkTheme
import top.krushiler.tracktalk.presentation.theme.AppIcons
import top.krushiler.tracktalk.presentation.theme.GradientButton
import top.krushiler.tracktalk.presentation.util.displayName
import top.krushiler.tracktalk.presentation.widgets.circleClickable
import top.krushiler.tracktalk.presentation.widgets.roundedClickable
import top.krushiler.tracktalk.presentation.widgets.FriendPin
import top.krushiler.tracktalk.presentation.widgets.MapCamera
import top.krushiler.tracktalk.presentation.widgets.MapMarker
import top.krushiler.tracktalk.presentation.widgets.MapOverlay
import top.krushiler.tracktalk.presentation.widgets.TrackMap
import top.krushiler.tracktalk.presentation.widgets.fitCamera

@Composable
fun LocationHistoryRoute(
    person: PersonRef,
    onBack: () -> Unit,
    viewModel: LocationHistoryViewModel = koinViewModel { parametersOf(person) },
) {
    val state by viewModel.uiState.collectAsState()
    LocationHistoryScreen(
        state = state,
        onBack = onBack,
        onRange = viewModel::changeRange,
        onSelect = viewModel::select,
        onRetry = viewModel::load,
    )
}

@Composable
fun LocationHistoryScreen(
    state: LocationHistoryUiState,
    onBack: () -> Unit,
    onRange: (Instant, Instant?) -> Unit,
    onSelect: (top.krushiler.tracktalk.model.LocationLogEntry?) -> Unit,
    onRetry: () -> Unit,
) {
    val name = displayName(state.person.username, state.person.login, state.person.userId)
    var showRange by remember { mutableStateOf(false) }
    var camera by remember { mutableStateOf(MapCamera(37.7749, -122.4194, 13.0)) }
    var move by remember { mutableIntStateOf(0) }
    val points = state.entries.map { GeoPoint(it.latitude, it.longitude) }
    val livePoint = state.live?.let { GeoPoint(it.latitude, it.longitude) }
    val fitPoints = points + listOfNotNull(livePoint)
    val fitKey = state.entries.map { it.id } to livePoint
    val colors = LocalAppColors.current
    Box(Modifier.fillMaxSize()) {
        TrackMap(
            camera = camera,
            onCameraChange = { camera = it },
            dark = LocalDarkTheme.current,
            markers = listOfNotNull(livePoint?.let { MapMarker(state.person.userId, it) }),
            overlay = MapOverlay(
                polyline = points + listOfNotNull(livePoint),
                dots = points,
                selected = state.selected?.let { GeoPoint(it.latitude, it.longitude) },
            ),
            move = move,
            onMapClick = { tap ->
                val nearest = state.entries.minByOrNull { entry ->
                    val dx = entry.longitude - tap.longitude
                    val dy = entry.latitude - tap.latitude
                    dx * dx + dy * dy
                }
                onSelect(nearest)
            },
            markerContent = {
                state.live?.let { live -> FriendPin(friend = live, selected = true) }
            },
        )
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .shadow(12.dp, RoundedCornerShape(20.dp))
                .clip(RoundedCornerShape(20.dp))
                .background(colors.surface.copy(alpha = 0.96f))
                .padding(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(colors.canvas)
                        .circleClickable(onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        AppIcons.chevronLeft,
                        contentDescription = stringResource(Res.string.back),
                        tint = colors.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    Text(name, color = colors.text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(stringResource(Res.string.location_history), color = colors.muted, fontSize = 12.sp)
                }
            }
            Row(
                Modifier
                    .padding(top = 12.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.canvas)
                    .clickable { showRange = true }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(AppIcons.schedule, contentDescription = null, tint = colors.primary, modifier = Modifier.size(16.dp))
                Text(
                    text = rangeLabel(state.from, state.to),
                    modifier = Modifier.padding(start = 8.dp).weight(1f),
                    color = colors.text,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                )
                Icon(AppIcons.chevronRight, contentDescription = null, tint = colors.slate400, modifier = Modifier.size(18.dp))
            }
        }
        when {
            state.isLoading -> Box(
                Modifier
                    .align(Alignment.Center)
                    .shadow(8.dp, CircleShape)
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(colors.surface),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(Modifier.size(24.dp), color = colors.primary, strokeWidth = 2.4.dp)
            }
            state.error == "invalid-range" -> MapNotice(
                text = stringResource(Res.string.location_history_invalid_range),
                modifier = Modifier.align(Alignment.Center),
                color = colors.danger,
            )
            state.error != null -> Column(
                Modifier.align(Alignment.Center).padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                MapNotice(text = state.error, color = colors.danger)
                Text(
                    stringResource(Res.string.retry),
                    modifier = Modifier
                        .padding(top = 10.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.primary)
                        .clickable(onClick = onRetry)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                )
            }
            state.entries.isEmpty() && livePoint == null -> MapNotice(
                text = stringResource(Res.string.no_location_history),
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            )
        }
        state.selected?.let { entry ->
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                    .fillMaxWidth()
                    .shadow(12.dp, RoundedCornerShape(16.dp))
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.surface)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text(
                    formatLocalDateTime(entry.recordedAt.toEpochMilliseconds()),
                    color = colors.text,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                )
                Text(
                    "${entry.latitude.toString().take(8)}, ${entry.longitude.toString().take(8)}",
                    modifier = Modifier.padding(top = 2.dp),
                    color = colors.muted,
                    fontSize = 12.sp,
                )
            }
        }
    }
    LaunchedEffect(fitKey) {
        if (fitPoints.isNotEmpty()) {
            camera = fitCamera(fitPoints, 800f, 800f)
            move += 1
        }
    }
    if (showRange) {
        RangeDialog(
            from = state.from,
            to = state.to,
            onDismiss = { showRange = false },
            onApply = { from, to ->
                showRange = false
                onRange(from, to)
            },
        )
    }
}

@Composable
private fun rangeLabel(from: Instant, to: Instant?): String {
    val start = formatLocalDateTime(from.toEpochMilliseconds())
    return if (to == null) {
        stringResource(Res.string.location_history_until_now, start)
    } else {
        stringResource(Res.string.location_history_range_label, start, formatLocalDateTime(to.toEpochMilliseconds()))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RangeDialog(
    from: Instant,
    to: Instant?,
    onDismiss: () -> Unit,
    onApply: (Instant, Instant?) -> Unit,
) {
    var draftFrom by remember { mutableStateOf(from) }
    var draftTo by remember { mutableStateOf(to) }
    var picking by remember { mutableStateOf<Boolean?>(null) }
    val colors = LocalAppColors.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            Modifier
                .padding(horizontal = 24.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(colors.surface)
                .padding(20.dp),
        ) {
            Text(
                stringResource(Res.string.location_history_range_title),
                color = colors.text,
                fontWeight = FontWeight.Bold,
                fontSize = 22.sp,
            )
            Row(
                Modifier
                    .padding(top = 16.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(colors.primarySoft)
                    .clickable { onApply(Clock.System.now() - 1.hours, null) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(AppIcons.schedule, contentDescription = null, tint = colors.primary, modifier = Modifier.size(16.dp))
                Text(
                    stringResource(Res.string.location_history_last_hour),
                    modifier = Modifier.padding(start = 6.dp),
                    color = colors.primary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                )
            }
            Spacer(Modifier.height(16.dp))
            DateField(
                label = stringResource(Res.string.location_history_from),
                value = formatLocalDateTime(draftFrom.toEpochMilliseconds()),
                selected = picking == true,
                onClick = { picking = true },
            )
            Spacer(Modifier.height(10.dp))
            DateField(
                label = stringResource(Res.string.location_history_to),
                value = draftTo?.let { formatLocalDateTime(it.toEpochMilliseconds()) } ?: stringResource(Res.string.location_history_to_now),
                selected = picking == false,
                onClick = { picking = false },
            )
            if (draftTo != null) {
                Text(
                    stringResource(Res.string.location_history_clear_to),
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { draftTo = null }
                        .padding(vertical = 4.dp),
                    color = colors.muted,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            val invalid = draftTo != null && draftFrom >= draftTo!!
            if (invalid) {
                Text(
                    stringResource(Res.string.location_history_invalid_range),
                    modifier = Modifier
                        .padding(top = 12.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.dangerSoft)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    color = colors.danger,
                    fontSize = 13.sp,
                )
            }
            Spacer(Modifier.height(16.dp))
            GradientButton(
                label = stringResource(Res.string.location_history_apply),
                onClick = { onApply(draftFrom, draftTo) },
                enabled = !invalid,
            )
        }
    }
    picking?.let { fromDate ->
        key(fromDate) {
            DateChoiceDialog(
                initialMillis = if (fromDate) draftFrom.toEpochMilliseconds() else (draftTo ?: Clock.System.now()).toEpochMilliseconds(),
                onDismiss = { picking = null },
                onConfirm = { millis ->
                    val instant = Instant.fromEpochMilliseconds(millis)
                    if (fromDate) draftFrom = instant else draftTo = instant
                    picking = null
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateChoiceDialog(
    initialMillis: Long,
    onDismiss: () -> Unit,
    onConfirm: (Long) -> Unit,
) {
    val colors = LocalAppColors.current
    val picker = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
    val pickerColors = DatePickerDefaults.colors(
        containerColor = colors.surface,
        titleContentColor = colors.muted,
        headlineContentColor = colors.text,
        weekdayContentColor = colors.muted,
        navigationContentColor = colors.text,
        yearContentColor = colors.text,
        currentYearContentColor = colors.primary,
        selectedYearContentColor = Color.White,
        selectedYearContainerColor = colors.primary,
        dayContentColor = colors.text,
        selectedDayContentColor = Color.White,
        selectedDayContainerColor = colors.primary,
        todayContentColor = colors.primary,
        todayDateBorderColor = colors.primary,
        dividerColor = colors.border,
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    val millis = picker.selectedDateMillis
                    if (millis != null) onConfirm(millis) else onDismiss()
                },
            ) {
                Text(stringResource(Res.string.location_history_apply), color = colors.primary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.cancel), color = colors.muted)
            }
        },
        colors = pickerColors,
        shape = RoundedCornerShape(24.dp),
    ) {
        DatePicker(
            state = picker,
            showModeToggle = false,
            colors = pickerColors,
        )
    }
}

@Composable
private fun DateField(
    label: String,
    value: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalAppColors.current
    Column(Modifier.fillMaxWidth().roundedClickable(shape = RoundedCornerShape(14.dp), onClick = onClick)) {
        Text(
            label,
            color = if (selected) colors.primary else colors.muted,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Row(
            Modifier
                .padding(top = 6.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(if (selected) colors.primarySoft else colors.canvas)
                .border(
                    width = 1.dp,
                    color = if (selected) colors.primaryRing else colors.border,
                    shape = RoundedCornerShape(14.dp),
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(value, modifier = Modifier.weight(1f), color = colors.text, fontWeight = FontWeight.Medium, fontSize = 15.sp)
            Icon(
                if (selected) AppIcons.expandMore else AppIcons.chevronRight,
                contentDescription = null,
                tint = if (selected) colors.primary else colors.slate400,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun MapNotice(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalAppColors.current.muted,
) {
    Text(
        text = text,
        modifier = modifier
            .shadow(8.dp, RoundedCornerShape(16.dp))
            .clip(RoundedCornerShape(16.dp))
            .background(LocalAppColors.current.surface)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        color = color,
        fontSize = 13.sp,
        textAlign = TextAlign.Center,
    )
}
