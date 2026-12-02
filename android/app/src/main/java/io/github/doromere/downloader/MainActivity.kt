package io.github.doromere.downloader

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.lifecycleScope
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import io.github.doromere.downloader.data.DownloadRepository
import io.github.doromere.downloader.data.DownloadTask
import io.github.doromere.downloader.data.TrackProgress
import io.github.doromere.downloader.domain.DownloadKind
import io.github.doromere.downloader.domain.ParsedPlaylist
import io.github.doromere.downloader.domain.PlaylistDumpParser
import io.github.doromere.downloader.domain.ServiceMatch
import io.github.doromere.downloader.domain.SplitSpec
import io.github.doromere.downloader.domain.UrlRouter
import io.github.doromere.downloader.domain.VideoQuality
import io.github.doromere.downloader.domain.VideoSplitter
import io.github.doromere.downloader.service.DownloadService
import io.github.doromere.downloader.ui.DownloaderScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class VideoSplitOffer(
    val match: ServiceMatch,
    val quality: VideoQuality,
    val title: String,
    val durationSeconds: Long,
    val estimatedSizeBytes: Long
)

class MainActivity : ComponentActivity() {
    private var inputUrl by mutableStateOf("")
    private var splitRequested by mutableStateOf(false)
    private var isProbingVideo by mutableStateOf(false)
    private var statusBanner by mutableStateOf<String?>(null)
    private var isUpdatingYtDlp by mutableStateOf(false)
    private var pendingMassConfirmation by mutableStateOf<Pair<List<ServiceMatch>, VideoQuality>?>(null)
    private var pendingPlaylistConfirmation by mutableStateOf<ParsedPlaylist?>(null)
    private var pendingSplitOffer by mutableStateOf<VideoSplitOffer?>(null)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    private val openPlaylistLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            importPlaylistUri(uri)
        }
    }

    private val openCookiesLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            importCookiesUri(uri)
        }
    }

    private val openFolderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            applyCustomFolderUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNeededPermissions()
        handleIncomingIntent(intent)
        maybeAutoUpdateYtDlp()

        val app = application as DownloaderApplication
        setContent {
            val dark = isSystemInDarkTheme()
            val ctx = LocalContext.current
            val scheme = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
                }
                dark -> darkColorScheme()
                else -> lightColorScheme()
            }

            MaterialTheme(colorScheme = scheme) {
                DownloaderScreen(
                    inputUrl = inputUrl,
                    onInputUrlChange = {
                        inputUrl = it
                        statusBanner = null
                    },
                    splitRequested = splitRequested,
                    onSplitRequestedChange = { splitRequested = it },
                    isProbingVideo = isProbingVideo,
                    initError = app.initError,
                    statusBanner = statusBanner,
                    isUpdatingYtDlp = isUpdatingYtDlp,
                    onStartDownload = { raw, quality -> submitInput(raw, quality) },
                    onImportPlaylist = {
                        openPlaylistLauncher.launch(
                            arrayOf("text/plain", "text/csv", "text/comma-separated-values", "application/csv")
                        )
                    },
                    onImportCookies = {
                        openCookiesLauncher.launch(arrayOf("text/plain", "text/*"))
                    },
                    onClearCookies = {
                        DownloadRepository.clearCookies()
                        statusBanner = "Cookies удалены"
                    },
                    onPickSaveFolder = {
                        openFolderLauncher.launch(null)
                    },
                    onResetSaveFolder = {
                        val cur = DownloadRepository.settings.value
                        DownloadRepository.updateSettings(
                            cur.copy(customFolderUri = null, customFolderLabel = null)
                        )
                        statusBanner = "Папка сохранения сброшена на стандартную"
                    },
                    onOpenTask = { task -> openSavedTask(task) },
                    onCancelTask = { id -> DownloadService.cancel(this, id) },
                    onRetryTask = { task ->
                        if (task.kind == DownloadKind.PLAYLIST_DUMP) {
                            val loaded = DownloadRepository.loadPlaylistTracks(task.id)
                            if (loaded != null) {
                                enqueuePlaylist(ParsedPlaylist(loaded.folderName ?: "Playlist", "DUMP", loaded.tracks))
                            } else {
                                statusBanner = "Исходный список треков не найден — импортируйте файл снова."
                            }
                        } else {
                            enqueueMatch(
                                ServiceMatch(task.url, task.service, task.kind, false),
                                task.quality,
                                task.splitSpec
                            )
                        }
                    },
                    onRetryFailedTracks = { id -> DownloadService.retryFailed(this, id) },
                    onSkipFailedTracks = { id -> DownloadRepository.skipFailedTracks(id) },
                    onRemoveTask = { id -> DownloadRepository.removeTask(id) },
                    onClearFinished = { DownloadRepository.clearFinished() },
                    onUpdateSettings = { DownloadRepository.updateSettings(it) },
                    onUpdateYtDlp = { updateYtDlp() }
                )

                pendingMassConfirmation?.let { (matches, quality) ->
                    AlertDialog(
                        onDismissRequest = { pendingMassConfirmation = null },
                        title = { Text("Массовая загрузка") },
                        text = {
                            Text("Ссылка ведёт на канал, альбом или плейлист (${matches.first().service}). Скачать всё?")
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                pendingMassConfirmation = null
                                matches.forEach { enqueueMatch(it, quality) }
                                inputUrl = ""
                            }) {
                                Text("Скачать")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { pendingMassConfirmation = null }) {
                                Text("Отмена")
                            }
                        }
                    )
                }

                pendingPlaylistConfirmation?.let { parsed ->
                    AlertDialog(
                        onDismissRequest = { pendingPlaylistConfirmation = null },
                        title = { Text("Импорт плейлиста (${parsed.kind})") },
                        text = {
                            Text("«${parsed.name}» — найдено треков: ${parsed.tracks.size}. Скачать аудио с YouTube?")
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                pendingPlaylistConfirmation = null
                                enqueuePlaylist(parsed)
                            }) {
                                Text("Скачать")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { pendingPlaylistConfirmation = null }) {
                                Text("Отмена")
                            }
                        }
                    )
                }

                pendingSplitOffer?.let { offer ->
                    SplitVideoDialog(
                        offer = offer,
                        onDismiss = { pendingSplitOffer = null },
                        onConfirm = { spec ->
                            pendingSplitOffer = null
                            splitRequested = false
                            enqueueMatch(offer.match, offer.quality, spec)
                            inputUrl = ""
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    @Suppress("DEPRECATION")
    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val streamUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        if (streamUri != null) {
            importPlaylistUri(streamUri)
            return
        }
        if (intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            val urls = UrlRouter.extractUrls(shared)
            if (urls.isNotEmpty()) {
                inputUrl = urls.joinToString(" ")
                val defaultQ = DownloadRepository.settings.value.defaultQuality
                submitInput(inputUrl, defaultQ)
            } else if (shared.isNotBlank()) {
                inputUrl = shared.trim()
            }
        }
    }

    private fun importPlaylistUri(uri: Uri) {
        runCatching {
            val name = queryDisplayName(uri) ?: "playlist.csv"
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("Не удалось прочитать файл")
            val parsed = PlaylistDumpParser.parse(bytes, name)
            if (parsed.tracks.isEmpty()) {
                statusBanner = "В файле не найдено треков: $name"
            } else {
                pendingPlaylistConfirmation = parsed
            }
        }.onFailure {
            statusBanner = "Ошибка чтения файла: ${it.message}"
        }
    }

    private fun importCookiesUri(uri: Uri) {
        runCatching {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("Не удалось прочитать файл")
            val text = PlaylistDumpParser.decodeBytes(bytes)
            val hasNetscape = text.lineSequence().any { line ->
                val t = line.trim()
                t.startsWith("# Netscape") || t.startsWith("# HTTP Cookie") || t.count { it == '\t' } >= 5
            }
            if (!hasNetscape) {
                statusBanner = "Файл не похож на Netscape cookies.txt"
                return
            }
            DownloadRepository.saveCookies(text)
            statusBanner = "Cookies импортированы (${bytes.size / 1024} КБ)"
        }.onFailure {
            statusBanner = "Ошибка импорта cookies: ${it.message}"
        }
    }

    private fun applyCustomFolderUri(uri: Uri) {
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            contentResolver.takePersistableUriPermission(uri, flags)
            val label = DocumentFile.fromTreeUri(this, uri)?.name ?: uri.lastPathSegment ?: "Выбранная папка"
            val cur = DownloadRepository.settings.value
            DownloadRepository.updateSettings(
                cur.copy(customFolderUri = uri.toString(), customFolderLabel = label)
            )
            statusBanner = "Папка сохранения: $label"
        }.onFailure {
            statusBanner = "Не удалось закрепить доступ к папке: ${it.message}"
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return c.getString(idx)
            }
        }
        return uri.lastPathSegment
    }

    private fun openSavedTask(task: DownloadTask) {
        val uriStr = task.savedUri ?: return
        val uri = Uri.parse(uriStr)
        val mime = contentResolver.getType(uri) ?: "*/*"
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            startActivity(Intent.createChooser(viewIntent, "Открыть файл"))
        }.onFailure {
            statusBanner = "Нет приложения для открытия файла (${task.savedPath ?: uriStr})"
        }
    }

    private fun submitInput(raw: String, quality: VideoQuality) {
        statusBanner = null
        val extracted = UrlRouter.extractUrls(raw)
        val candidates = if (extracted.isNotEmpty()) extracted else listOf(raw.trim())
        val matches = candidates.mapNotNull { UrlRouter.classify(it) }
        if (matches.isEmpty()) {
            statusBanner = "Не удалось распознать корректную http(s)-ссылку."
            return
        }
        if (matches.any { it.isMass }) {
            pendingMassConfirmation = matches to quality
            return
        }

        val single = matches.singleOrNull()
        val thresholdMin = DownloadRepository.settings.value.autoOfferSplitMinutes
        val canOfferSplit = single != null &&
            (single.kind == DownloadKind.VIDEO || single.kind == DownloadKind.GENERIC) &&
            quality != VideoQuality.AUDIO_ONLY &&
            (splitRequested || thresholdMin > 0)

        if (canOfferSplit && single != null) {
            probeAndSubmitVideo(single, quality, thresholdMin, forceOffer = splitRequested)
            return
        }

        matches.forEach { enqueueMatch(it, quality) }
        inputUrl = ""
    }

    private fun probeAndSubmitVideo(
        match: ServiceMatch,
        quality: VideoQuality,
        thresholdMin: Int,
        forceOffer: Boolean
    ) {
        if (isProbingVideo) return
        isProbingVideo = true
        lifecycleScope.launch {
            val probe = withContext(Dispatchers.IO) {
                runCatching {
                    val sort = when (quality) {
                        VideoQuality.Q1080 -> "res:1080,ext:mp4:m4a"
                        VideoQuality.Q720 -> "res:720,ext:mp4:m4a"
                        else -> "res,ext:mp4:m4a"
                    }
                    val req = YoutubeDLRequest(match.url).apply {
                        addOption("--no-playlist")
                        addOption("-S", sort)
                        addOption("--dump-single-json")
                        DownloadRepository.cookiesFile()?.let { addOption("--cookies", it.absolutePath) }
                    }
                    val out = YoutubeDL.getInstance().execute(req, "probe_${System.currentTimeMillis()}") { _, _, _ -> }.out
                    val obj = JSONObject(out)
                    val title = obj.optString("title").ifBlank { match.service }
                    val durSec = obj.optDouble("duration", 0.0).toLong()
                    var size = maxOf(obj.optLong("filesize", 0L), obj.optLong("filesize_approx", 0L))
                    if (size <= 0L) {
                        val reqFmts = obj.optJSONArray("requested_formats")
                        if (reqFmts != null) {
                            var sum = 0L
                            for (i in 0 until reqFmts.length()) {
                                val f = reqFmts.optJSONObject(i) ?: continue
                                sum += maxOf(f.optLong("filesize", 0L), f.optLong("filesize_approx", 0L))
                            }
                            size = sum
                        }
                    }
                    VideoSplitOffer(match, quality, title, durSec, size)
                }.getOrNull()
            }
            isProbingVideo = false

            val shouldOffer = forceOffer || (
                probe != null && (
                    (thresholdMin > 0 && probe.durationSeconds >= thresholdMin * 60L) ||
                        probe.estimatedSizeBytes >= 300L * 1024L * 1024L
                    )
                )

            if (shouldOffer) {
                pendingSplitOffer = probe ?: VideoSplitOffer(match, quality, match.service, 0L, 0L)
            } else {
                enqueueMatch(match, quality)
                inputUrl = ""
            }
        }
    }

    private fun enqueueMatch(
        match: ServiceMatch,
        quality: VideoQuality,
        splitSpec: SplitSpec = SplitSpec.None
    ) {
        val audioFmt = DownloadRepository.settings.value.audioFormat
        val task = DownloadTask(
            url = match.url,
            service = match.service,
            kind = match.kind,
            quality = quality,
            audioFormat = audioFmt,
            splitSpec = splitSpec
        )
        DownloadRepository.enqueue(task)
        DownloadService.enqueue(this, task.id)
    }

    private fun enqueuePlaylist(parsed: ParsedPlaylist) {
        val audioFmt = DownloadRepository.settings.value.audioFormat
        val task = DownloadTask(
            url = "playlist://${parsed.name} (${parsed.tracks.size})",
            service = "Playlists",
            kind = DownloadKind.PLAYLIST_DUMP,
            quality = VideoQuality.AUDIO_ONLY,
            audioFormat = audioFmt,
            title = parsed.name,
            detail = "Треков: ${parsed.tracks.size}",
            tracks = parsed.tracks.mapIndexed { idx, t ->
                TrackProgress(index = idx, title = t.title, artist = t.artist)
            }
        )
        DownloadRepository.savePlaylistTracks(task.id, parsed.name, parsed.tracks)
        DownloadRepository.enqueue(task)
        DownloadService.enqueue(this, task.id)
    }

    private fun maybeAutoUpdateYtDlp() {
        val prefs = getSharedPreferences("downloader_prefs", MODE_PRIVATE)
        val lastCheck = prefs.getLong("last_ytdlp_update_ms", 0L)
        val now = System.currentTimeMillis()
        if (now - lastCheck < 24L * 60L * 60L * 1000L) return
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                YoutubeDL.getInstance().updateYoutubeDL(applicationContext, YoutubeDL.UpdateChannel.STABLE)
                prefs.edit().putLong("last_ytdlp_update_ms", System.currentTimeMillis()).apply()
            }
        }
    }

    private fun updateYtDlp() {
        if (isUpdatingYtDlp) return
        isUpdatingYtDlp = true
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val status = YoutubeDL.getInstance().updateYoutubeDL(
                        applicationContext,
                        YoutubeDL.UpdateChannel.STABLE
                    )
                    when (status) {
                        YoutubeDL.UpdateStatus.DONE -> "yt-dlp обновлён до последней версии"
                        YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "yt-dlp уже актуален"
                        else -> "Статус обновления: $status"
                    }
                }.getOrElse { "Ошибка обновления yt-dlp: ${it.message}" }
            }
            statusBanner = result
            isUpdatingYtDlp = false
        }
    }

    private fun requestNeededPermissions() {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            perms.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        if (perms.isNotEmpty()) {
            permissionLauncher.launch(perms.toTypedArray())
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SplitVideoDialog(
    offer: VideoSplitOffer,
    onDismiss: () -> Unit,
    onConfirm: (SplitSpec) -> Unit
) {
    var byPartsMode by remember { mutableStateOf(true) }
    var selectedParts by remember { mutableIntStateOf(3) }
    var selectedMinutes by remember { mutableIntStateOf(15) }

    val spec = if (byPartsMode) SplitSpec.ByParts(selectedParts) else SplitSpec.ByDurationMinutes(selectedMinutes)
    val estCount = VideoSplitter.estimatePartCount(offer.durationSeconds, spec)
    val durText = if (offer.durationSeconds > 0L) VideoSplitter.formatDuration(offer.durationSeconds) else null
    val sizeText = if (offer.estimatedSizeBytes > 0L) VideoSplitter.formatSize(offer.estimatedSizeBytes) else null
    val metaLine = listOfNotNull(durText, sizeText).joinToString(" • ")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Разделить видео на части?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(offer.title, style = MaterialTheme.typography.titleSmall)
                if (metaLine.isNotBlank()) {
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = byPartsMode,
                        onClick = { byPartsMode = true },
                        label = { Text("По числу частей") }
                    )
                    FilterChip(
                        selected = !byPartsMode,
                        onClick = { byPartsMode = false },
                        label = { Text("По длительности") }
                    )
                }
                if (byPartsMode) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(2, 3, 4, 5, 6, 8, 10).forEach { count ->
                            FilterChip(
                                selected = selectedParts == count,
                                onClick = { selectedParts = count },
                                label = { Text("$count") }
                            )
                        }
                    }
                    if (offer.durationSeconds > 0L) {
                        val perPart = VideoSplitter.formatDuration((offer.durationSeconds / selectedParts).coerceAtLeast(1L))
                        Text("Итог: $selectedParts част. (по ~$perPart)", style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(5, 10, 15, 20, 30, 60).forEach { mins ->
                            FilterChip(
                                selected = selectedMinutes == mins,
                                onClick = { selectedMinutes = mins },
                                label = { Text("$mins мин") }
                            )
                        }
                    }
                    if (offer.durationSeconds > 0L) {
                        Text("Итог: ~$estCount част. (по $selectedMinutes мин)", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(spec) }) {
                Text("Разделить")
            }
        },
        dismissButton = {
            RowForSplitActions(
                onWhole = { onConfirm(SplitSpec.None) },
                onCancel = onDismiss
            )
        }
    )
}

@Composable
private fun RowForSplitActions(
    onWhole: () -> Unit,
    onCancel: () -> Unit
) {
    androidx.compose.foundation.layout.Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        TextButton(onClick = onWhole) {
            Text("Целиком")
        }
        TextButton(onClick = onCancel) {
            Text("Отмена")
        }
    }
}
