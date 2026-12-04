package cn.pylin.xykcb.ui.components

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.pylin.xykcb.ui.theme.AppIcons
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

enum class AppToastTone {
    INFO,
    SUCCESS,
    ERROR,
}

enum class AppToastPlacement {
    TOP,
    BOTTOM,
}

data class AppToastMessage(
    val id: Long,
    val text: String,
    val tone: AppToastTone = AppToastTone.INFO,
    val durationMs: Long = 2_200L,
)

class AppToastController {
    private val nextId = AtomicLong(1L)
    private val _message = MutableStateFlow<AppToastMessage?>(null)
    val message: StateFlow<AppToastMessage?> = _message.asStateFlow()

    fun show(
        text: String,
        tone: AppToastTone = AppToastTone.INFO,
        long: Boolean = false,
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        _message.value = AppToastMessage(
            id = nextId.getAndIncrement(),
            text = clean,
            tone = tone,
            durationMs = if (long) 3_200L else 2_200L,
        )
    }

    fun dismiss(id: Long) {
        if (_message.value?.id == id) {
            _message.value = null
        }
    }
}

private val ToastEnterEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val ToastExitEasing = CubicBezierEasing(0.4f, 0f, 1f, 1f)

@Composable
fun AppToastHost(
    controller: AppToastController,
    modifier: Modifier = Modifier,
    placement: AppToastPlacement = AppToastPlacement.BOTTOM,
) {
    val msg by controller.message.collectAsStateWithLifecycle()
    var rendered by remember { mutableStateOf<AppToastMessage?>(null) }
    if (msg != null) rendered = msg

    LaunchedEffect(msg?.id) {
        val current = msg ?: return@LaunchedEffect
        delay(current.durationMs)
        controller.dismiss(current.id)
    }

    val transition = updateTransition(targetState = msg != null, label = "app_toast")
    val isVisible = transition.currentState || transition.targetState
    val active = rendered
    if (!isVisible || active == null) return

    val isExiting = transition.currentState && !transition.targetState
    val animAlpha by transition.animateFloat(
        transitionSpec = {
            if (targetState) tween(220, easing = ToastEnterEasing)
            else tween(200, easing = ToastExitEasing)
        },
        label = "toast_alpha",
    ) { visible -> if (visible) 1f else 0f }

    val animScale by transition.animateFloat(
        transitionSpec = {
            if (targetState) tween(220, easing = ToastEnterEasing)
            else tween(200, easing = ToastExitEasing)
        },
        label = "toast_scale",
    ) { visible ->
        if (visible) 1f else if (isExiting) 0.93f else 0.95f
    }

    val animOffsetDp by transition.animateDp(
        transitionSpec = {
            if (targetState) tween(220, easing = ToastEnterEasing)
            else tween(200, easing = ToastExitEasing)
        },
        label = "toast_offset",
    ) { visible ->
        val sign = if (placement == AppToastPlacement.TOP) -1 else 1
        when {
            visible -> 0.dp
            isExiting -> (14 * sign).dp
            else -> (10 * sign).dp
        }
    }

    val containerModifier = if (placement == AppToastPlacement.TOP) {
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 52.dp)
    } else {
        modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .imePadding()
            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
    }
    val alignment = if (placement == AppToastPlacement.TOP) {
        Alignment.TopCenter
    } else {
        Alignment.BottomCenter
    }

    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val pillBackground = if (isDark) Color(0xE014171F) else Color(0xEBFFFFFF)
    val pillBorder = if (isDark) Color(0x33FFFFFF) else Color(0x240F172A)
    val shadowBaseColor = if (isDark) Color(0xFF000000) else Color(0xFF0F172A)
    val shadowPeakAlpha = if (isDark) 0.065f else 0.026f

    val icon = when (active.tone) {
        AppToastTone.INFO -> AppIcons.InfoLine
        AppToastTone.SUCCESS -> AppIcons.CheckCircleLine
        AppToastTone.ERROR -> AppIcons.WarningLine
    }
    val iconTint = when (active.tone) {
        AppToastTone.INFO -> MaterialTheme.colorScheme.onPrimaryContainer
        AppToastTone.SUCCESS -> if (isDark) Color(0xFF4ADE80) else Color(0xFF16A34A)
        AppToastTone.ERROR -> MaterialTheme.colorScheme.error
    }

    val density = LocalDensity.current
    val animOffsetPx = with(density) { animOffsetDp.toPx() }
    val pillShape = RoundedCornerShape(999.dp)

    Box(
        modifier = containerModifier,
        contentAlignment = alignment,
    ) {
        Box(
            modifier = Modifier
                .graphicsLayer {
                    alpha = animAlpha
                    scaleX = animScale
                    scaleY = animScale
                    translationY = animOffsetPx
                    clip = false
                    transformOrigin = TransformOrigin(
                        pivotFractionX = 0.5f,
                        pivotFractionY = if (placement == AppToastPlacement.TOP) 0f else 1f,
                    )
                }
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier
                    .widthIn(max = 360.dp)
                    .drawBehind {
                        val layers = 4
                        val maxSpreadPx = 6.dp.toPx()
                        val maxOffsetYPx = 2.dp.toPx()
                        val baseCorner = size.height / 2f
                        for (i in layers downTo 1) {
                            val ratio = i.toFloat() / layers
                            val spread = maxSpreadPx * ratio
                            val offsetY = maxOffsetYPx * ratio
                            val falloff = 1f - ratio * 0.85f
                            val layerAlpha = shadowPeakAlpha * falloff * falloff
                            val radius = baseCorner + spread
                            drawRoundRect(
                                color = shadowBaseColor.copy(alpha = layerAlpha.coerceIn(0f, 1f)),
                                topLeft = Offset(-spread, offsetY - spread * 0.5f),
                                size = Size(size.width + spread * 2f, size.height + spread * 1.5f),
                                cornerRadius = CornerRadius(radius, radius),
                            )
                        }
                    }
                    .background(color = pillBackground, shape = pillShape)
                    .border(width = 1.dp, color = pillBorder, shape = pillShape)
                    .padding(horizontal = 15.dp, vertical = 8.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = active.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
