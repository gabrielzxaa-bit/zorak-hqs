package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.example.data.repository.StorageManager
import com.example.data.update.ApkInstallResult
import com.example.data.update.UpdateAvailability
import com.example.data.update.UpdateDialogState
import com.example.util.AppConstants
import kotlin.math.roundToInt

@Composable
fun AppUpdateDialog(
    state: UpdateDialogState,
    onConfirmUpdate: (UpdateAvailability) -> Unit,
    onDismissLater: () -> Unit,
    onIgnoreVersion: (Int) -> Unit,
    onCancelDownload: () -> Unit,
    onRetryInstall: () -> Unit
) {
    when (state) {
        UpdateDialogState.Hidden -> Unit

        is UpdateDialogState.Available -> {
            val availability = state.availability
            val appInfo = availability.manifest.app
            val sourcesInfo = availability.manifest.sources
            val adblockInfo = availability.manifest.adblock

            AlertDialog(
                onDismissRequest = {
                    if (!availability.isMandatory) onDismissLater()
                },
                properties = DialogProperties(
                    dismissOnBackPress = !availability.isMandatory,
                    dismissOnClickOutside = !availability.isMandatory
                ),
                containerColor = MaterialTheme.colorScheme.surface,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                textContentColor = MaterialTheme.colorScheme.onSurface,
                icon = {
                    Icon(
                        imageVector = Icons.Default.SystemUpdate,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(28.dp)
                    )
                },
                title = {
                    Text(
                        text = if (availability.isMandatory) {
                            "Atualização Obrigatória"
                        } else {
                            "Atualização Disponível"
                        },
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (availability.hasAppUpdate && appInfo != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "${AppConstants.APP_NAME} v${appInfo.versionName.ifBlank { appInfo.versionCode.toString() }}",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.tertiary
                                    )
                                    Text(
                                        text = "Instalada: v${availability.currentAppVersionName} (código ${availability.currentAppVersionCode}) → Nova: código ${appInfo.versionCode}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    if (appInfo.changelog.isNotBlank()) {
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = appInfo.changelog,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                }
                            }
                        }

                        if (availability.hasSourcesUpdate && sourcesInfo != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = "Fontes OTA • v${sourcesInfo.version}",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.tertiary
                                    )
                                    Text(
                                        text = sourcesInfo.changelog.ifBlank {
                                            "Atualiza conectores de sites de mangás instantaneamente preservando sua biblioteca."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        if (availability.hasAdblockUpdate && adblockInfo != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = "Filtro AdBlock • v${adblockInfo.version}",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.tertiary
                                    )
                                    Text(
                                        text = "Atualiza a lista local de bloqueio de anúncios e pop-ups imediatamente.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        Text(
                            text = "Sua biblioteca, capítulos lidos, marcadores e configurações serão preservados.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )

                        if (availability.hasAppUpdate && !availability.isMandatory && appInfo != null) {
                            TextButton(
                                onClick = { onIgnoreVersion(appInfo.versionCode) },
                                modifier = Modifier
                                    .align(Alignment.End)
                                    .testTag("update_dialog_ignore")
                            ) {
                                Text(
                                    text = "Ignorar esta versão",
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { onConfirmUpdate(availability) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = MaterialTheme.colorScheme.onTertiary
                        ),
                        modifier = Modifier.testTag("update_dialog_confirm")
                    ) {
                        Text("Baixar e Atualizar")
                    }
                },
                dismissButton = if (!availability.isMandatory) {
                    {
                        OutlinedButton(
                            onClick = onDismissLater,
                            modifier = Modifier.testTag("update_dialog_later")
                        ) {
                            Text("Agora não")
                        }
                    }
                } else {
                    null
                }
            )
        }

        is UpdateDialogState.ApplyingHotUpdates -> {
            AlertDialog(
                onDismissRequest = {},
                properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
                containerColor = MaterialTheme.colorScheme.surface,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                textContentColor = MaterialTheme.colorScheme.onSurface,
                icon = {
                    Icon(
                        imageVector = Icons.Default.SystemUpdate,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary
                    )
                },
                title = { Text("Aplicando Atualizações") },
                text = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = state.statusMessage,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = MaterialTheme.colorScheme.tertiary,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                    }
                },
                confirmButton = {}
            )
        }

        is UpdateDialogState.DownloadingApk -> {
            val appInfo = state.availability.manifest.app
            val percent = (state.progress * 100f).roundToInt().coerceIn(0, 100)
            val hasKnownTotal = state.totalBytes > 0L

            AlertDialog(
                onDismissRequest = {},
                properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
                containerColor = MaterialTheme.colorScheme.surface,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                textContentColor = MaterialTheme.colorScheme.onSurface,
                icon = {
                    Icon(
                        imageVector = Icons.Default.SystemUpdate,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary
                    )
                },
                title = {
                    Text("Baixando ${AppConstants.APP_NAME} v${appInfo?.versionName.orEmpty()}")
                },
                text = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (hasKnownTotal) {
                            LinearProgressIndicator(
                                progress = { state.progress.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("update_dialog_progress"),
                                color = MaterialTheme.colorScheme.tertiary,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${StorageManager.formatBytes(state.downloadedBytes)} / ${StorageManager.formatBytes(state.totalBytes)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "$percent%",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.tertiary
                                )
                            }
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("update_dialog_progress"),
                                color = MaterialTheme.colorScheme.tertiary,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                            Text(
                                text = if (state.downloadedBytes > 0L) {
                                    "Baixado: ${StorageManager.formatBytes(state.downloadedBytes)}"
                                } else {
                                    "Conectando ao servidor de atualização..."
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = "A integridade SHA-256 será verificada automaticamente antes de abrir o instalador.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                },
                confirmButton = {},
                dismissButton = if (!state.availability.isMandatory) {
                    {
                        TextButton(onClick = onCancelDownload) {
                            Text("Cancelar")
                        }
                    }
                } else {
                    null
                }
            )
        }

        is UpdateDialogState.HotUpdatesApplied -> {
            AlertDialog(
                onDismissRequest = onDismissLater,
                containerColor = MaterialTheme.colorScheme.surface,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                textContentColor = MaterialTheme.colorScheme.onSurface,
                icon = {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary
                    )
                },
                title = { Text("Atualização Aplicada") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "As atualizações OTA foram aplicadas imediatamente sem reiniciar o aplicativo:",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        state.result.newSourcesVersion?.let { ver ->
                            Text(
                                text = "• Fontes OTA v$ver (${state.result.sourcesUpdatedCount} fonte(s) sincronizada(s))",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }
                        state.result.newAdblockVersion?.let { ver ->
                            Text(
                                text = "• Filtro AdBlock v$ver (${state.result.adblockDomainsCount} domínios carregados)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = onDismissLater) {
                        Text("Concluir")
                    }
                }
            )
        }

        is UpdateDialogState.ApkReady -> {
            val appInfo = state.availability.manifest.app
            val isPermissionRequired = state.installResult is ApkInstallResult.PermissionRequired
            val installFailure = (state.installResult as? ApkInstallResult.Failed)?.message

            AlertDialog(
                onDismissRequest = {
                    if (!state.availability.isMandatory) onDismissLater()
                },
                properties = DialogProperties(
                    dismissOnBackPress = !state.availability.isMandatory,
                    dismissOnClickOutside = !state.availability.isMandatory
                ),
                containerColor = MaterialTheme.colorScheme.surface,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                textContentColor = MaterialTheme.colorScheme.onSurface,
                icon = {
                    Icon(
                        imageVector = if (installFailure != null) Icons.Default.ErrorOutline else Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary
                    )
                },
                title = {
                    Text(
                        when {
                            isPermissionRequired -> "Permissão de Instalação Necessária"
                            installFailure != null -> "APK Verificado — Falha ao Abrir Instalador"
                            else -> "APK Pronto para Instalar"
                        }
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = when {
                                isPermissionRequired ->
                                    "O APK v${appInfo?.versionName.orEmpty()} foi baixado e verificado via SHA-256. Ative \"Permitir desta fonte\" para o ${AppConstants.APP_NAME} nas configurações do Android e toque em \"Instalar APK\"."
                                installFailure != null ->
                                    installFailure
                                else ->
                                    "O instalador do Android foi aberto para atualizar o ${AppConstants.APP_NAME} para v${appInfo?.versionName.orEmpty()} preservando todos os seus dados."
                            },
                            style = MaterialTheme.typography.bodyMedium
                        )
                        state.hotResult?.let { hot ->
                            if (hot.anyApplied) {
                                Text(
                                    text = "Fontes/AdBlock OTA também já foram atualizados.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = onRetryInstall,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = MaterialTheme.colorScheme.onTertiary
                        )
                    ) {
                        Text(if (isPermissionRequired) "Instalar APK" else "Abrir Instalador")
                    }
                },
                dismissButton = if (!state.availability.isMandatory) {
                    {
                        OutlinedButton(onClick = onDismissLater) {
                            Text("Fechar")
                        }
                    }
                } else {
                    null
                }
            )
        }

        is UpdateDialogState.Error -> {
            val availability = state.availability
            val isMandatory = availability?.isMandatory == true
            AlertDialog(
                onDismissRequest = {
                    if (!isMandatory) onDismissLater()
                },
                properties = DialogProperties(
                    dismissOnBackPress = !isMandatory,
                    dismissOnClickOutside = !isMandatory
                ),
                containerColor = MaterialTheme.colorScheme.surface,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                textContentColor = MaterialTheme.colorScheme.onSurface,
                icon = {
                    Icon(
                        imageVector = Icons.Default.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                },
                title = { Text("Falha na Atualização") },
                text = {
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                confirmButton = {
                    if (availability != null) {
                        Button(onClick = { onConfirmUpdate(availability) }) {
                            Text("Tentar novamente")
                        }
                    } else {
                        Button(onClick = onDismissLater) {
                            Text("OK")
                        }
                    }
                },
                dismissButton = if (!isMandatory && availability != null) {
                    {
                        TextButton(onClick = onDismissLater) {
                            Spacer(Modifier.width(4.dp))
                            Text("Fechar")
                        }
                    }
                } else {
                    null
                }
            )
        }
    }
}
