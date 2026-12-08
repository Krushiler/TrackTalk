package top.krushiler.tracktalk.presentation.widgets

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun MapHeader(
    viewportInsets: PaddingValues,
    logo: @Composable () -> Unit,
    attribution: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth()
            .padding(viewportInsets)
            .consumeWindowInsets(viewportInsets)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            logo()
            Box(
                Modifier.weight(1f).padding(start = 8.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                attribution()
            }
        }
        Box(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            content()
        }
    }
}
