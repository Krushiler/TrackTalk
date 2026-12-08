package top.krushiler.tracktalk.presentation.widgets

import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ripple
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

private val CircleRipple = ripple(bounded = false)
private val MenuRippleShape = RoundedCornerShape(12.dp)

fun Modifier.circleClickable(
    enabled: Boolean = true,
    onClick: () -> Unit,
) = clickable(
    interactionSource = null,
    indication = CircleRipple,
    enabled = enabled,
    onClick = onClick,
)

fun Modifier.roundedClickable(
    enabled: Boolean = true,
    shape: Shape = MenuRippleShape,
    onClick: () -> Unit,
) = clip(shape).clickable(enabled = enabled, onClick = onClick)
