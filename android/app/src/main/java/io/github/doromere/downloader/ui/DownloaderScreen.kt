package io.github.doromere.downloader.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.doromere.downloader.data.AppSettings
import io.github.doromere.downloader.data.DownloadRepository
import io.github.doromere.downloader.data.DownloadStatus
import io.github.doromere.downloader.data.DownloadTask
import io.github.doromere.downloader.data.TrackProgress
import io.github.doromere.downloader.data.TrackStatus
import io.github.doromere.downloader.domain.AudioFormat
import io.github.doromere.downloader.domain.VideoQuality

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DownloaderScreen(
    inputUrl: String,
    onInputUrlChange: (String) -> Unit,
    splitRequested: Boolean,
    onSplitRequestedChange: (Boolean) -> Unit,
    isProbingVideo: Boolean,
    initError: String?,
    statusBanner: String?,
    isUpdatingYtDlp: Boolean,
    onStartDownload: (String, VideoQuality) -> Unit,
    onImportPlaylist: () -> Unit,
    onImportCookies: () -> Unit,
    onClearCookies: () -> Unit,
    onPickSaveFolder: () -> Unit,
    onResetSaveFolder: () -> Unit,
    onOpenTask: (DownloadTask) -> Unit,
    onCancelTask: (String) -> Unit,
    onRetryTask: (DownloadTask) -> Unit,
    onRetryFailedTracks: (String) -> Unit,
    onSkipFailedTracks: (String) -> Unit,
    onRemoveTask: (String) -> Unit,
    onClearFinished: () -> Unit,
    onUpdateSettings: (AppSettings) -> Unit,
    onUpdateYtDlp: () -> Unit
) {
    val tasks by DownloadRepository.tasks.collectAsState()
    val settings by DownloadRepository.settings.collectAsState()
    val cookiesSize by DownloadRepository.cookiesSizeBytes.collectAsState()
    var selectedQuality by remember(settings.defaultQuality) { mutableStateOf(settings.defaultQuality) }
    var showSettings by remember { mutableStateOf(false) }
    var errorDialogTask by remember { mutableStateOf<DownloadTask?>(null) }
    val collapsedGroups = remember { mutableStateMapOf<String, Boolean>() }
    val expandedAlbums = remember { mutableStateMapOf<String, Boolean>() }
    val clipboard = LocalClipboardManager.current

    val groupedTasks = remember(tasks) {
        tasks.groupBy { it.service }.entries.sortedByDescending { (_, list) ->
            list.any { it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.QUEUED }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Media Downloader") },
                actions = {
                    if (tasks.any { it.status != DownloadStatus.RUNNING && it.status != DownloadStatus.QUEUED }) {
                        IconButton(onClick = onClearFinished) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "Очистить завершённые")
                        }
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "Настройки")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 12.dp)
        ) {
            if (initError != null) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
                ) {
                    Text(
                        text = "Ошибка инициализации движка: $initError",
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(10.dp),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            if (statusBanner != null) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
                ) {
                    Text(
                        text = statusBanner,
                        modifier = Modifier.padding(10.dp),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            OutlinedTextField(
                value = inputUrl,
                onValueChange = onInputUrlChange,
                label = { Text("Ссылка или текст со ссылкой") },
                singleLine = true,
                trailingIcon = {
                    IconButton(onClick = {
                        clipboard.getText()?.text?.let { onInputUrlChange(it) }
                    }) {
                        Icon(Icons.Default.ContentPaste, contentDescription = "Вставить")
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(6.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                VideoQuality.entries.forEach { q ->
                    FilterChip(
                        selected = selectedQuality == q,
                        onClick = {
                            selectedQuality = q
                            if (q == VideoQuality.AUDIO_ONLY) onSplitRequestedChange(false)
                        },
                        label = { Text(q.label) }
                    )
                }
                FilterChip(
                    selected = splitRequested && selectedQuality != VideoQuality.AUDIO_ONLY,
                    enabled = selectedQuality != VideoQuality.AUDIO_ONLY,
                    onClick = { onSplitRequestedChange(!splitRequested) },
                    leadingIcon = {
                        Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    label = { Text("На части") }
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = { onStartDownload(inputUrl, selectedQuality) },
                    enabled = inputUrl.isNotBlank() && !isProbingVideo,
                    modifier = Modifier.weight(1f)
                ) {
                    if (isProbingVideo) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Анализ видео…")
                    } else {
                        Icon(Icons.Default.Download, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Скачать")
                    }
                }
                OutlinedButton(onClick = onImportPlaylist) {
                    Icon(Icons.Default.PlaylistAdd, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("CSV/TXT")
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (tasks.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "Поделитесь ссылкой из любого приложения\nили вставьте её выше",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    groupedTasks.forEach { (service, groupTasks) ->
                        val isCollapsed = collapsedGroups[service] == true
                        val activeCount = groupTasks.count {
                            it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.QUEUED
                        }

                        item(key = "hdr_$service") {
                            SourceGroupHeader(
                                service = service,
                                totalCount = groupTasks.size,
                                activeCount = activeCount,
                                collapsed = isCollapsed,
                                onToggle = { collapsedGroups[service] = !isCollapsed }
                            )
                        }

                        if (!isCollapsed) {
                            items(groupTasks, key = { it.id }) { task ->
                                val isAlbumExpanded = expandedAlbums[task.id]
                                    ?: (task.tracks.isNotEmpty() && task.status == DownloadStatus.RUNNING)
                                CompactTaskCard(
                                    task = task,
                                    tracksExpanded = isAlbumExpanded,
                                    onToggleTracks = { expandedAlbums[task.id] = !isAlbumExpanded },
                                    onShowError = { errorDialogTask = task },
                                    onOpen = { onOpenTask(task) },
                                    onCancel = { onCancelTask(task.id) },
                                    onRetry = { onRetryTask(task) },
                                    onRetryFailed = { onRetryFailedTracks(task.id) },
                                    onSkipFailed = { onSkipFailedTracks(task.id) },
                                    onRemove = { onRemoveTask(task.id) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSettings) {
        SettingsDialog(
            settings = settings,
            cookiesSizeBytes = cookiesSize,
            isUpdating = isUpdatingYtDlp,
            onDismiss = { showSettings = false },
            onSave = {
                onUpdateSettings(it)
                showSettings = false
            },
            onImportCookies = onImportCookies,
            onClearCookies = onClearCookies,
            onPickSaveFolder = onPickSaveFolder,
            onResetSaveFolder = onResetSaveFolder,
            onUpdateYtDlp = onUpdateYtDlp
        )
    }

    errorDialogTask?.let { failedTask ->
        val fullLog = failedTask.errorLog ?: failedTask.detail
        AlertDialog(
            onDismissRequest = { errorDialogTask = null },
            title = { Text("${failedTask.service}: подробности ошибки") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    SelectionContainer {
                        Text(
                            text = fullLog,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString("${failedTask.url}\n\n$fullLog"))
                    errorDialogTask = null
                }) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Копировать")
                }
            },
            dismissButton = {
                TextButton(onClick = { errorDialogTask = null }) {
                    Text("Закрыть")
                }
            }
        )
    }

    val failedPromptTask = tasks.firstOrNull { it.needsFailedPrompt }
    failedPromptTask?.let { promptTask ->
        val failedTracks = promptTask.tracks.filter { it.status == TrackStatus.FAILED }
        val doneCount = promptTask.tracks.count { it.status == TrackStatus.COMPLETED }
        AlertDialog(
            onDismissRequest = { onSkipFailedTracks(promptTask.id) },
            title = { Text("Часть треков не скачалась") },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = "«${promptTask.title ?: promptTask.service}» — скачано $doneCount из ${promptTask.tracks.size}. Ошибок: ${failedTracks.size}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    HorizontalDivider()
                    failedTracks.forEach { tr ->
                        Column {
                            Text(
                                text = "${tr.index + 1}. ${tr.displayTitle}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium
                            )
                            if (!tr.errorMessage.isNullOrBlank()) {
                                Text(
                                    text = tr.errorMessage,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { onRetryFailedTracks(promptTask.id) }) {
                    Text("Скачать снова (${failedTracks.size})")
                }
            },
            dismissButton = {
                TextButton(onClick = { onSkipFailedTracks(promptTask.id) }) {
                    Text("Пропустить")
                }
            }
        )
    }
}

@Composable
private fun SourceGroupHeader(
    service: String,
    totalCount: Int,
    activeCount: Int,
    collapsed: Boolean,
    onToggle: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = service,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (activeCount > 0) "($activeCount активн. / $totalCount)" else "($totalCount)",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (activeCount > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = if (collapsed) Icons.Default.ExpandMore else Icons.Default.ExpandLess,
                contentDescription = if (collapsed) "Развернуть" else "Свернуть",
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun CompactTaskCard(
    task: DownloadTask,
    tracksExpanded: Boolean,
    onToggleTracks: () -> Unit,
    onShowError: () -> Unit,
    onOpen: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onRetryFailed: () -> Unit,
    onSkipFailed: () -> Unit,
    onRemove: () -> Unit
) {
    val cardModifier = if (task.status == DownloadStatus.FAILED) {
        Modifier.fillMaxWidth().clickable(onClick = onShowError)
    } else {
        Modifier.fillMaxWidth()
    }
    Card(
        modifier = cardModifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = task.title?.takeIf { it.isNotBlank() } ?: task.url,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "${task.quality.label} • ${task.detail}",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (task.status == DownloadStatus.FAILED) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }

                if (task.tracks.isNotEmpty()) {
                    IconButton(onClick = onToggleTracks, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = if (tracksExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = "Треки (${task.tracks.size})",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                if (task.status == DownloadStatus.RUNNING || task.status == DownloadStatus.QUEUED) {
                    IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Отменить", modifier = Modifier.size(18.dp))
                    }
                } else {
                    if (task.status == DownloadStatus.FAILED) {
                        IconButton(onClick = onShowError, modifier = Modifier.size(32.dp)) {
                            Icon(
                                Icons.Default.Info,
                                contentDescription = "Лог ошибки",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    if (task.status == DownloadStatus.COMPLETED && task.savedUri != null) {
                        IconButton(onClick = onOpen, modifier = Modifier.size(32.dp)) {
                            Icon(
                                Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = "Открыть",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    val hasRetryableTracks = task.tracks.any {
                        it.status == TrackStatus.FAILED ||
                            it.status == TrackStatus.SKIPPED ||
                            it.status == TrackStatus.CANCELLED
                    } && (task.status == DownloadStatus.COMPLETED || task.tracks.any { it.status == TrackStatus.COMPLETED })
                    if (task.status == DownloadStatus.FAILED || task.status == DownloadStatus.CANCELLED || hasRetryableTracks) {
                        IconButton(
                            onClick = { if (hasRetryableTracks) onRetryFailed() else onRetry() },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "Повторить", modifier = Modifier.size(18.dp))
                        }
                    }
                    IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "Удалить", modifier = Modifier.size(18.dp))
                    }
                }
            }

            if (task.status == DownloadStatus.RUNNING) {
                Spacer(modifier = Modifier.height(4.dp))
                if (task.progress > 0f) {
                    LinearProgressIndicator(
                        progress = { (task.progress / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(3.dp)
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(3.dp))
                }
            }

            if (task.tracks.isNotEmpty()) {
                AnimatedVisibility(visible = tracksExpanded) {
                    Column(modifier = Modifier.padding(top = 6.dp)) {
                        HorizontalDivider(modifier = Modifier.padding(bottom = 4.dp))
                        val doneTracks = task.tracks.count { it.status == TrackStatus.COMPLETED }
                        val failedCount = task.tracks.count { it.status == TrackStatus.FAILED }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)
                        ) {
                            Text(
                                text = "Треки: $doneTracks / ${task.tracks.size}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            if (failedCount > 0 && task.status != DownloadStatus.RUNNING) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = "Скачать снова ($failedCount)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.clickable(onClick = onRetryFailed)
                                    )
                                    Text(
                                        text = "Пропустить",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.clickable(onClick = onSkipFailed)
                                    )
                                }
                            }
                        }
                        task.tracks.forEach { track ->
                            TrackProgressRow(track)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackProgressRow(track: TrackProgress) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "${track.index + 1}. ${track.displayTitle}",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = if (track.status == TrackStatus.FAILED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(6.dp))
            when (track.status) {
                TrackStatus.COMPLETED -> Icon(
                    Icons.Default.CheckCircle,
                    contentDescription = "Готово",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp)
                )
                TrackStatus.FAILED -> Icon(
                    Icons.Default.ErrorOutline,
                    contentDescription = "Ошибка",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(14.dp)
                )
                TrackStatus.RUNNING -> Text(
                    text = "${track.progress.toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                TrackStatus.SKIPPED -> Text(
                    text = "проп.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TrackStatus.CANCELLED -> Text(
                    text = "отм.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TrackStatus.QUEUED -> Text(
                    text = "…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (track.status == TrackStatus.FAILED && !track.errorMessage.isNullOrBlank()) {
            Text(
                text = track.errorMessage,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        if (track.status == TrackStatus.RUNNING) {
            LinearProgressIndicator(
                progress = { (track.progress / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(2.dp).padding(top = 1.dp)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsDialog(
    settings: AppSettings,
    cookiesSizeBytes: Long,
    isUpdating: Boolean,
    onDismiss: () -> Unit,
    onSave: (AppSettings) -> Unit,
    onImportCookies: () -> Unit,
    onClearCookies: () -> Unit,
    onPickSaveFolder: () -> Unit,
    onResetSaveFolder: () -> Unit,
    onUpdateYtDlp: () -> Unit
) {
    var quality by remember { mutableStateOf(settings.defaultQuality) }
    var audioFmt by remember { mutableStateOf(settings.audioFormat) }
    var useAria2c by remember { mutableStateOf(settings.useAria2c) }
    var autoSplitMin by remember { mutableStateOf(settings.autoOfferSplitMinutes) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Настройки") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text("Качество по умолчанию", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    VideoQuality.entries.forEach { q ->
                        FilterChip(
                            selected = quality == q,
                            onClick = { quality = q },
                            label = { Text(q.label) }
                        )
                    }
                }
                Text("Формат аудио", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AudioFormat.entries.forEach { f ->
                        FilterChip(
                            selected = audioFmt == f,
                            onClick = { audioFmt = f },
                            label = { Text(f.ext.uppercase()) }
                        )
                    }
                }

                Text("Предлагать нарезку видео от", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0 to "Выкл", 10 to "10 мин", 20 to "20 мин", 30 to "30 мин", 60 to "60 мин").forEach { (mins, label) ->
                        FilterChip(
                            selected = autoSplitMin == mins,
                            onClick = { autoSplitMin = mins },
                            label = { Text(label) }
                        )
                    }
                }

                HorizontalDivider()

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Ускоритель aria2c", style = MaterialTheme.typography.labelLarge)
                        Text(
                            "Многопоточная загрузка через libaria2c",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = useAria2c, onCheckedChange = { useAria2c = it })
                }

                HorizontalDivider()

                Text("Папка сохранения", style = MaterialTheme.typography.labelLarge)
                Text(
                    text = settings.customFolderLabel ?: "Download/Termux Downloads (по умолчанию)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onPickSaveFolder, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Выбрать")
                    }
                    if (settings.customFolderUri != null) {
                        TextButton(onClick = onResetSaveFolder) {
                            Text("Сбросить")
                        }
                    }
                }

                HorizontalDivider()

                Text("Cookies (X, Instagram, 18+)", style = MaterialTheme.typography.labelLarge)
                Text(
                    text = if (cookiesSizeBytes > 0L) {
                        "Загружен cookies.txt (${(cookiesSizeBytes / 1024.0).coerceAtLeast(0.1).let { "%.1f".format(it) }} КБ)"
                    } else {
                        "Файл cookies.txt не загружен"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onImportCookies, modifier = Modifier.weight(1f)) {
                        Text("Импорт cookies.txt")
                    }
                    if (cookiesSizeBytes > 0L) {
                        TextButton(onClick = onClearCookies) {
                            Text("Удалить")
                        }
                    }
                }

                HorizontalDivider()

                OutlinedButton(
                    onClick = onUpdateYtDlp,
                    enabled = !isUpdating,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (isUpdating) "Обновление yt-dlp…" else "Обновить движок yt-dlp")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    settings.copy(
                        defaultQuality = quality,
                        audioFormat = audioFmt,
                        useAria2c = useAria2c,
                        autoOfferSplitMinutes = autoSplitMin
                    )
                )
            }) {
                Text("Сохранить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Закрыть")
            }
        }
    )
}
