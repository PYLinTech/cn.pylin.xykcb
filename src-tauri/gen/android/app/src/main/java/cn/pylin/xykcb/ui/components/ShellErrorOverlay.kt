package cn.pylin.xykcb.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.net.toUri
import androidx.compose.ui.unit.dp
import cn.pylin.xykcb.R
import cn.pylin.xykcb.ShellErrorKind
import cn.pylin.xykcb.ShellErrorState
import cn.pylin.xykcb.ui.theme.AppIcons
import cn.pylin.xykcb.ui.theme.XiaoyuBrandMark
import cn.pylin.xykcb.ui.theme.XiaoyuTeal

@Composable
fun ShellErrorOverlay(
    state: ShellErrorState,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val transition = rememberInfiniteTransition(label = "error_pulse")
    val pulseScale by transition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse_scale",
    )
    val pulseAlpha by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse_alpha",
    )

    val accent = if (state.retrying) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.error
    }

    val (title, hint) = if (state.retrying) {
        context.getString(R.string.load_retrying_title) to
            context.getString(R.string.load_retrying_hint)
    } else {
        when (state.kind) {
            ShellErrorKind.OFFLINE ->
                context.getString(R.string.load_failed_offline_title) to
                    context.getString(R.string.load_failed_offline_hint)
            ShellErrorKind.TIMEOUT ->
                context.getString(R.string.load_failed_timeout_title) to
                    context.getString(R.string.load_failed_timeout_hint)
            ShellErrorKind.HTTP ->
                context.getString(R.string.load_failed_http_title) to
                    context.getString(R.string.load_failed_http_hint)
            ShellErrorKind.SSL ->
                context.getString(R.string.load_failed_ssl_title) to
                    context.getString(R.string.load_failed_ssl_hint)
            ShellErrorKind.RENDERER_CRASH ->
                context.getString(R.string.load_failed_crash_title) to
                    context.getString(R.string.load_failed_crash_hint)
            ShellErrorKind.NETWORK ->
                context.getString(R.string.load_failed_title) to
                    context.getString(R.string.load_failed_hint)
        }
    }

    val errorIcon = when (state.kind) {
        ShellErrorKind.OFFLINE -> AppIcons.WifiOff
        ShellErrorKind.TIMEOUT -> AppIcons.Timer
        ShellErrorKind.SSL -> AppIcons.SslWarning
        ShellErrorKind.RENDERER_CRASH -> AppIcons.WarningLine
        ShellErrorKind.HTTP, ShellErrorKind.NETWORK -> AppIcons.CloudOff
    }

    val diagnosticText = remember(state.failedUrl, state.detail, state.statusCode) {
        val host = runCatching { state.failedUrl.toUri().host }.getOrNull()
            ?.takeIf { it.isNotBlank() }
        val detail = state.detail?.takeIf { it.isNotBlank() }
            ?: state.statusCode?.let { "HTTP $it" }
        listOfNotNull(detail, host).joinToString(" · ")
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(XiaoyuTeal),
                        contentAlignment = Alignment.Center,
                    ) {
                        XiaoyuBrandMark(modifier = Modifier.size(20.dp))
                    }
                    Text(
                        text = context.getString(R.string.app_name),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }

                OutlinedButton(
                    onClick = onOpenSettings,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(
                        imageVector = AppIcons.Settings,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = context.getString(R.string.action_app_settings),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .widthIn(max = 400.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    modifier = Modifier.size(112.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(112.dp)
                            .scale(pulseScale)
                            .alpha(pulseAlpha)
                            .background(
                                color = accent.copy(alpha = 0.14f),
                                shape = CircleShape,
                            ),
                    )
                    Box(
                        modifier = Modifier
                            .size(76.dp)
                            .background(
                                color = MaterialTheme.colorScheme.surface,
                                shape = CircleShape,
                            )
                            .border(
                                width = 1.dp,
                                color = accent.copy(alpha = 0.28f),
                                shape = CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (state.retrying) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(30.dp),
                                strokeWidth = 2.8.dp,
                                color = accent,
                            )
                        } else {
                            Icon(
                                imageVector = errorIcon,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(34.dp),
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(22.dp))

                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center,
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )

                if (diagnosticText.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant,
                            shape = RoundedCornerShape(999.dp),
                        ),
                    ) {
                        Text(
                            text = diagnosticText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(28.dp))

                Button(
                    onClick = onRetry,
                    enabled = !state.retrying,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 260.dp)
                        .height(48.dp),
                ) {
                    if (state.retrying) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(context.getString(R.string.action_reloading))
                    } else {
                        Icon(
                            imageVector = AppIcons.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(context.getString(R.string.action_reload))
                    }
                }
            }
        }
    }
}
