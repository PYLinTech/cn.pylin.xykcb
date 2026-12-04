package cn.pylin.xykcb.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.pylin.xykcb.R
import cn.pylin.xykcb.UpdateConfig
import cn.pylin.xykcb.UpdateManager
import cn.pylin.xykcb.UpdateUiState
import cn.pylin.xykcb.ui.theme.AppIcons

@Composable
fun UpdateDialogHost(
    state: UpdateUiState,
    manager: UpdateManager,
) {
    val config: UpdateConfig = when (state) {
        is UpdateUiState.Available -> state.config
        is UpdateUiState.Downloading -> state.config
        is UpdateUiState.Paused -> state.config
        is UpdateUiState.Verifying -> state.config
        is UpdateUiState.ReadyToInstall -> state.config
        is UpdateUiState.Error -> state.config
        UpdateUiState.Idle, UpdateUiState.Checking -> return
    }

    val context = LocalContext.current

    AppDialog(
        onDismissRequest = { manager.dismissDialog() },
        dismissable = !config.force,
        contentSpacing = 14.dp,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AppIcons.CheckUpdate,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = context.getString(R.string.update_dialog_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = config.notes.ifBlank { context.getString(R.string.update_no_notes) },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .heightIn(min = 60.dp, max = 220.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
            )
        }

        if (config.force) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.error.copy(alpha = 0.1f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Icon(
                    imageVector = AppIcons.WarningFill,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = context.getString(R.string.update_force_text),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        when (state) {
            is UpdateUiState.Downloading -> {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = context.getString(R.string.update_downloading),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Medium,
                        )
                        if (!state.indeterminate) {
                            Text(
                                text = context.getString(R.string.update_percent, state.progress),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    UpdateProgressBar(
                        progress = if (state.indeterminate) null else state.progress / 100f,
                    )
                }
            }

            is UpdateUiState.Paused -> {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = context.getString(R.string.update_paused),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = context.getString(R.string.update_percent, state.progress),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    UpdateProgressBar(progress = state.progress / 100f)
                }
            }

            is UpdateUiState.Verifying -> {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = context.getString(R.string.update_verifying),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    UpdateProgressBar()
                }
            }

            is UpdateUiState.ReadyToInstall -> {
                val statusColor = Color(0xFF16A34A)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(statusColor.copy(alpha = 0.1f))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                ) {
                    Icon(
                        imageVector = AppIcons.CheckCircleFill,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = context.getString(R.string.update_install_ready),
                        style = MaterialTheme.typography.bodySmall,
                        color = statusColor,
                    )
                }
            }

            is UpdateUiState.Error -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.1f))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                ) {
                    Icon(
                        imageVector = AppIcons.WarningFill,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = context.getString(state.messageRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            is UpdateUiState.Available, UpdateUiState.Idle, UpdateUiState.Checking -> Unit
        }

        UpdateDialogActions(state = state, config = config, manager = manager)
    }
}

@Composable
private fun UpdateProgressBar(progress: Float? = null) {
    val modifier = Modifier
        .fillMaxWidth()
        .height(6.dp)
        .clip(RoundedCornerShape(999.dp))
    val color = MaterialTheme.colorScheme.primary
    val trackColor = color.copy(alpha = 0.16f)
    if (progress == null) {
        LinearProgressIndicator(
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            gapSize = 0.dp,
        )
    } else {
        LinearProgressIndicator(
            progress = { progress },
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            gapSize = 0.dp,
            drawStopIndicator = {},
        )
    }
}

@Composable
private fun UpdatePrimaryButton(
    text: String,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(46.dp),
    ) {
        Text(text, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun UpdateLaterButton(
    force: Boolean,
    onClick: () -> Unit,
) {
    if (force) return
    val context = LocalContext.current
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        TextButton(onClick = onClick) {
            Text(context.getString(R.string.update_later))
        }
    }
}

@Composable
private fun UpdateDialogActions(
    state: UpdateUiState,
    config: UpdateConfig,
    manager: UpdateManager,
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        when (state) {
            is UpdateUiState.Available -> {
                val primaryLabel = if (state.hasPartial) {
                    R.string.update_continue
                } else {
                    R.string.update_now
                }
                UpdatePrimaryButton(
                    text = context.getString(primaryLabel),
                    onClick = { manager.startOrResumeDownload(config) },
                )
                if (!config.force) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { manager.ignoreVersion(config) }) {
                            Text(context.getString(R.string.update_ignore))
                        }
                        TextButton(onClick = { manager.dismissDialog() }) {
                            Text(context.getString(R.string.update_later))
                        }
                    }
                }
            }

            is UpdateUiState.Downloading -> {
                OutlinedButton(
                    onClick = { manager.pauseDownload() },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                ) {
                    Text(context.getString(R.string.update_pause))
                }
            }

            is UpdateUiState.Paused -> {
                UpdatePrimaryButton(
                    text = context.getString(R.string.update_continue),
                    onClick = { manager.startOrResumeDownload(config) },
                )
                UpdateLaterButton(force = config.force, onClick = { manager.dismissDialog() })
            }

            is UpdateUiState.Verifying -> {
                Spacer(modifier = Modifier.height(2.dp))
            }

            is UpdateUiState.ReadyToInstall -> {
                UpdatePrimaryButton(
                    text = context.getString(R.string.update_now),
                    onClick = { manager.installVerifiedApk(config, state.apkPath) },
                )
                UpdateLaterButton(force = config.force, onClick = { manager.dismissDialog() })
            }

            is UpdateUiState.Error -> {
                val labelRes = if (state.canResume) {
                    R.string.update_continue
                } else {
                    R.string.update_now
                }
                UpdatePrimaryButton(
                    text = context.getString(labelRes),
                    onClick = { manager.startOrResumeDownload(config) },
                )
                UpdateLaterButton(force = config.force, onClick = { manager.dismissDialog() })
            }

            UpdateUiState.Idle, UpdateUiState.Checking -> Unit
        }
    }
}
