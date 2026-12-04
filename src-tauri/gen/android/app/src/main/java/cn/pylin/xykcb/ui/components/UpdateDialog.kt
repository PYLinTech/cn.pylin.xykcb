package cn.pylin.xykcb.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cn.pylin.xykcb.R
import cn.pylin.xykcb.ShellStatus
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
    val canDismiss = !config.force

    Dialog(
        onDismissRequest = { if (canDismiss) manager.dismissDialog() },
        properties = DialogProperties(
            dismissOnBackPress = canDismiss,
            dismissOnClickOutside = canDismiss,
        ),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                    shape = RoundedCornerShape(24.dp),
                ),
        ) {
            Column(
                modifier = Modifier.padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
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
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = context.getString(R.string.update_dialog_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (config.force) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.14f))
                                        .padding(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        text = context.getString(R.string.update_force_badge),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                        val versionTag = if (config.versionName.isNotBlank()) {
                            context.getString(R.string.update_version_tag, config.versionName, config.versionCode)
                        } else {
                            context.getString(R.string.update_version_code_tag, config.versionCode)
                        }
                        Text(
                            text = versionTag,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                        )
                    }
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
                        val metrics = buildDownloadMetrics(
                            downloadedBytes = state.downloadedBytes,
                            totalBytes = state.totalBytes,
                            speedBytesPerSec = state.speedBytesPerSec,
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (state.indeterminate) {
                                        context.getString(R.string.update_downloading)
                                    } else {
                                        context.getString(R.string.update_downloading_percent, state.progress)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.Medium,
                                )
                                if (metrics.isNotEmpty()) {
                                    Text(
                                        text = metrics,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            val progressMod = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(999.dp))
                            if (state.indeterminate) {
                                LinearProgressIndicator(modifier = progressMod)
                            } else {
                                LinearProgressIndicator(
                                    progress = { state.progress / 100f },
                                    modifier = progressMod,
                                )
                            }
                        }
                    }

                    is UpdateUiState.Paused -> {
                        val metrics = buildDownloadMetrics(
                            downloadedBytes = state.downloadedBytes,
                            totalBytes = state.totalBytes,
                            speedBytesPerSec = 0L,
                        )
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
                                if (metrics.isNotEmpty()) {
                                    Text(
                                        text = metrics,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            LinearProgressIndicator(
                                progress = { state.progress / 100f },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(999.dp)),
                            )
                        }
                    }

                    is UpdateUiState.Verifying -> {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = context.getString(R.string.update_verifying),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(999.dp)),
                            )
                        }
                    }

                    is UpdateUiState.ReadyToInstall -> {
                        val statusColor = if (state.needsInstallPermission) {
                            MaterialTheme.colorScheme.error
                        } else {
                            Color(0xFF16A34A)
                        }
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
                                imageVector = if (state.needsInstallPermission) {
                                    AppIcons.WarningFill
                                } else {
                                    AppIcons.CheckCircleFill
                                },
                                contentDescription = null,
                                tint = statusColor,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = context.getString(
                                    if (state.needsInstallPermission) {
                                        R.string.update_permission_required
                                    } else {
                                        R.string.update_install_ready
                                    },
                                ),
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
                val primaryLabel = when {
                    state.hasVerifiedApk -> R.string.update_install
                    state.hasPartial -> R.string.update_continue
                    else -> R.string.update_now
                }
                Button(
                    onClick = { manager.startOrResumeDownload(config) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                ) {
                    Text(context.getString(primaryLabel), fontWeight = FontWeight.SemiBold)
                }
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
                Button(
                    onClick = { manager.startOrResumeDownload(config) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                ) {
                    Text(context.getString(R.string.update_continue), fontWeight = FontWeight.SemiBold)
                }
                if (!config.force) {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        TextButton(onClick = { manager.dismissDialog() }) {
                            Text(context.getString(R.string.update_later))
                        }
                    }
                }
            }

            is UpdateUiState.Verifying -> {
                Spacer(modifier = Modifier.height(2.dp))
            }

            is UpdateUiState.ReadyToInstall -> {
                Button(
                    onClick = { manager.installVerifiedApk(config, state.apkPath) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                ) {
                    Text(
                        text = context.getString(
                            if (state.needsInstallPermission) {
                                R.string.update_grant_install
                            } else {
                                R.string.update_install
                            },
                        ),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (!config.force) {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        TextButton(onClick = { manager.dismissDialog() }) {
                            Text(context.getString(R.string.update_later))
                        }
                    }
                }
            }

            is UpdateUiState.Error -> {
                Button(
                    onClick = { manager.startOrResumeDownload(config) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                ) {
                    Text(
                        text = context.getString(
                            if (state.canResume) R.string.update_continue else R.string.update_retry,
                        ),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (!config.force) {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        TextButton(onClick = { manager.dismissDialog() }) {
                            Text(context.getString(R.string.update_later))
                        }
                    }
                }
            }

            UpdateUiState.Idle, UpdateUiState.Checking -> Unit
        }
    }
}

private fun buildDownloadMetrics(
    downloadedBytes: Long,
    totalBytes: Long,
    speedBytesPerSec: Long,
): String {
    if (downloadedBytes <= 0L && totalBytes <= 0L) return ""
    val sizePart = if (totalBytes > 0L) {
        "${ShellStatus.formatByteSize(downloadedBytes)} / ${ShellStatus.formatByteSize(totalBytes)}"
    } else {
        ShellStatus.formatByteSize(downloadedBytes)
    }
    return if (speedBytesPerSec > 0L) {
        "$sizePart · ${ShellStatus.formatSpeed(speedBytesPerSec)}"
    } else {
        sizePart
    }
}
