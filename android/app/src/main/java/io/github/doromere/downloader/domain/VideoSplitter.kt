package io.github.doromere.downloader.domain

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

sealed class SplitSpec {
    data object None : SplitSpec()
    data class ByParts(val count: Int) : SplitSpec()
    data class ByDurationMinutes(val minutes: Int) : SplitSpec()

    fun serialize(): String = when (this) {
        None -> "NONE"
        is ByParts -> "PARTS:$count"
        is ByDurationMinutes -> "MINUTES:$minutes"
    }

    fun summaryLabel(): String = when (this) {
        None -> ""
        is ByParts -> "$count част."
        is ByDurationMinutes -> "по $minutes мин"
    }

    companion object {
        fun deserialize(raw: String?): SplitSpec {
            if (raw.isNullOrBlank() || raw == "NONE") return None
            val parts = raw.split(':', limit = 2)
            val num = parts.getOrNull(1)?.toIntOrNull() ?: return None
            return when (parts[0]) {
                "PARTS" -> if (num >= 2) ByParts(num) else None
                "MINUTES" -> if (num >= 1) ByDurationMinutes(num) else None
                else -> None
            }
        }
    }
}

data class VideoSegment(
    val index: Int,
    val startUs: Long,
    val endUs: Long
)

object VideoSplitter {

    fun formatDuration(seconds: Long): String {
        if (seconds <= 0L) return "неизвестно"
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return when {
            h > 0 && m > 0 -> "$h ч $m мин"
            h > 0 -> "$h ч"
            m > 0 -> "$m мин"
            else -> "$s сек"
        }
    }

    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return ""
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) {
            "~%.1f ГБ".format(mb / 1024.0)
        } else {
            "~%.0f МБ".format(mb)
        }
    }

    fun estimatePartCount(durationSeconds: Long, spec: SplitSpec): Int {
        if (durationSeconds <= 0L) {
            return when (spec) {
                is SplitSpec.ByParts -> spec.count
                else -> 1
            }
        }
        return when (spec) {
            SplitSpec.None -> 1
            is SplitSpec.ByParts -> max(1, min(spec.count, durationSeconds.toInt()))
            is SplitSpec.ByDurationMinutes -> {
                val chunkSec = spec.minutes * 60L
                max(1, ceil(durationSeconds.toDouble() / chunkSec.toDouble()).toInt())
            }
        }
    }

    /**
     * Computes target boundary timestamps in microseconds: [0, cut1, ..., durationUs].
     */
    fun computeTargetCutsUs(durationUs: Long, spec: SplitSpec): List<Long> {
        if (durationUs <= 0L || spec is SplitSpec.None) return listOf(0L, max(0L, durationUs))
        val targets = mutableListOf(0L)
        when (spec) {
            is SplitSpec.ByParts -> {
                val n = spec.count.coerceIn(2, 50)
                val step = durationUs / n
                if (step <= 0L) return listOf(0L, durationUs)
                for (i in 1 until n) {
                    targets.add(step * i)
                }
            }
            is SplitSpec.ByDurationMinutes -> {
                val step = spec.minutes.coerceAtLeast(1) * 60L * 1_000_000L
                var cur = step
                while (cur < durationUs - 5_000_000L) { // avoid tiny <5s tail part
                    targets.add(cur)
                    cur += step
                }
            }
            SplitSpec.None -> Unit
        }
        targets.add(durationUs)
        return targets
    }

    fun readDurationUs(file: File): Long {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(file.absolutePath)
            val ms = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            ms * 1000L
        } finally {
            runCatching { mmr.release() }
        }
    }

    fun readRotationDegrees(file: File): Int {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(file.absolutePath)
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        } catch (_: Exception) {
            0
        } finally {
            runCatching { mmr.release() }
        }
    }

    /**
     * Splits an MP4 file along video keyframes without re-encoding.
     * Returns the list of created part files.
     */
    fun splitMp4(
        inputFile: File,
        outputDir: File,
        baseName: String,
        spec: SplitSpec,
        isCancelled: () -> Boolean,
        onSegmentProgress: (index: Int, total: Int, partFileName: String) -> Unit
    ): List<File> {
        val durationUs = readDurationUs(inputFile)
        val rawTargets = computeTargetCutsUs(durationUs, spec)
        if (rawTargets.size <= 2) return emptyList()

        val rotation = readRotationDegrees(inputFile)
        val cuts = resolveKeyframeCuts(inputFile, rawTargets, durationUs)
        if (cuts.size <= 2) return emptyList()

        val segments = (0 until cuts.size - 1).map { i ->
            VideoSegment(index = i, startUs = cuts[i], endUs = cuts[i + 1])
        }

        val total = segments.size
        val width = total.toString().length.coerceAtLeast(2)
        val cleanBase = baseName.replace(Regex("""[\\/:*?"<>|]+"""), "_").trim(' ', '.').ifBlank { "video" }
        val outFiles = mutableListOf<File>()

        for (seg in segments) {
            if (isCancelled()) throw InterruptedException("Cancelled")
            val num = (seg.index + 1).toString().padStart(width, '0')
            val outName = "Часть $num - $cleanBase.mp4"
            val outFile = File(outputDir, outName)
            onSegmentProgress(seg.index, total, outName)
            val isLast = seg.index == segments.lastIndex
            copySegment(inputFile, outFile, seg.startUs, if (isLast) Long.MAX_VALUE else seg.endUs, rotation, isCancelled)
            if (outFile.isFile && outFile.length() > 0L) {
                outFiles.add(outFile)
            }
        }
        return outFiles
    }

    private fun resolveKeyframeCuts(inputFile: File, targets: List<Long>, durationUs: Long): List<Long> {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(inputFile.absolutePath)
            val videoIdx = findTrackIndex(extractor, "video/")
            if (videoIdx < 0) return targets
            extractor.selectTrack(videoIdx)

            val resolved = mutableListOf(0L)
            for (i in 1 until targets.size - 1) {
                extractor.seekTo(targets[i], MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                val kf = extractor.sampleTime
                if (kf > resolved.last() && kf < durationUs - 2_000_000L) {
                    resolved.add(kf)
                }
            }
            resolved.add(durationUs)
            resolved
        } finally {
            extractor.release()
        }
    }

    private fun copySegment(
        inputFile: File,
        outFile: File,
        startUs: Long,
        endUs: Long,
        rotation: Int,
        isCancelled: () -> Boolean
    ) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(inputFile.absolutePath)
            val videoIdx = findTrackIndex(extractor, "video/")
            val audioIdx = findTrackIndex(extractor, "audio/")
            if (videoIdx < 0 && audioIdx < 0) {
                throw IllegalStateException("В файле не найдены видео/аудио дорожки")
            }

            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            if (rotation in setOf(0, 90, 180, 270)) {
                muxer.setOrientationHint(rotation)
            }

            var maxInputSize = 2 * 1024 * 1024
            val outVideoIdx = if (videoIdx >= 0) {
                val fmt = extractor.getTrackFormat(videoIdx)
                if (fmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    maxInputSize = max(maxInputSize, fmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                }
                muxer.addTrack(fmt)
            } else -1

            val outAudioIdx = if (audioIdx >= 0) {
                val fmt = extractor.getTrackFormat(audioIdx)
                if (fmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    maxInputSize = max(maxInputSize, fmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                }
                muxer.addTrack(fmt)
            } else -1

            muxer.start()
            val buffer = ByteBuffer.allocateDirect(maxInputSize)
            val bufferInfo = MediaCodec.BufferInfo()

            var actualStartUs = startUs
            if (videoIdx >= 0) {
                extractor.selectTrack(videoIdx)
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                if (extractor.sampleTime >= 0L) {
                    actualStartUs = extractor.sampleTime
                }
                copyTrackSamples(extractor, muxer, outVideoIdx, actualStartUs, endUs, buffer, bufferInfo, isCancelled)
                extractor.unselectTrack(videoIdx)
            }

            if (audioIdx >= 0) {
                extractor.selectTrack(audioIdx)
                extractor.seekTo(actualStartUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                copyTrackSamples(extractor, muxer, outAudioIdx, actualStartUs, endUs, buffer, bufferInfo, isCancelled)
                extractor.unselectTrack(audioIdx)
            }

            muxer.stop()
        } catch (e: Exception) {
            outFile.delete()
            throw e
        } finally {
            runCatching { muxer?.release() }
            extractor.release()
        }
    }

    private fun copyTrackSamples(
        extractor: MediaExtractor,
        muxer: MediaMuxer,
        muxerTrackIdx: Int,
        startUs: Long,
        endUs: Long,
        buffer: ByteBuffer,
        info: MediaCodec.BufferInfo,
        isCancelled: () -> Boolean
    ) {
        while (true) {
            if (isCancelled()) throw InterruptedException("Cancelled")
            val pts = extractor.sampleTime
            if (pts < 0L || pts >= endUs) break
            if (pts >= startUs) {
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = (pts - startUs).coerceAtLeast(0L)
                info.flags = mapSampleFlags(extractor.sampleFlags)
                muxer.writeSampleData(muxerTrackIdx, buffer, info)
            }
            if (!extractor.advance()) break
        }
    }

    private fun mapSampleFlags(extractorFlags: Int): Int {
        var flags = 0
        if ((extractorFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
            flags = flags or MediaCodec.BUFFER_FLAG_KEY_FRAME
        }
        if ((extractorFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) {
            flags = flags or MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
        }
        return flags
    }

    private fun findTrackIndex(extractor: MediaExtractor, mimePrefix: String): Int {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(mimePrefix)) return i
        }
        return -1
    }
}
