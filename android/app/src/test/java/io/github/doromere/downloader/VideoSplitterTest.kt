package io.github.doromere.downloader

import io.github.doromere.downloader.domain.SplitSpec
import io.github.doromere.downloader.domain.VideoSplitter
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoSplitterTest {
    @Test
    fun computesEqualPartsCuts() {
        val durationUs = 60L * 60L * 1_000_000L // 60 minutes
        val cuts = VideoSplitter.computeTargetCutsUs(durationUs, SplitSpec.ByParts(4))
        assertEquals(5, cuts.size)
        assertEquals(0L, cuts[0])
        assertEquals(15L * 60L * 1_000_000L, cuts[1])
        assertEquals(30L * 60L * 1_000_000L, cuts[2])
        assertEquals(45L * 60L * 1_000_000L, cuts[3])
        assertEquals(durationUs, cuts[4])
    }

    @Test
    fun computesDurationCutsAndSkipsTinyTail() {
        val durationUs = (30L * 60L + 3L) * 1_000_000L // 30m 03s
        val cuts = VideoSplitter.computeTargetCutsUs(durationUs, SplitSpec.ByDurationMinutes(15))
        assertEquals(3, cuts.size)
        assertEquals(0L, cuts[0])
        assertEquals(15L * 60L * 1_000_000L, cuts[1])
        assertEquals(durationUs, cuts[2])
    }

    @Test
    fun serializesAndDeserializesSplitSpec() {
        assertEquals(SplitSpec.ByParts(5), SplitSpec.deserialize(SplitSpec.ByParts(5).serialize()))
        assertEquals(
            SplitSpec.ByDurationMinutes(20),
            SplitSpec.deserialize(SplitSpec.ByDurationMinutes(20).serialize())
        )
        assertEquals(SplitSpec.None, SplitSpec.deserialize("NONE"))
        assertEquals(SplitSpec.None, SplitSpec.deserialize("PARTS:1"))
    }

    @Test
    fun formatsDurationAndEstimatesParts() {
        assertEquals("1 ч 15 мин", VideoSplitter.formatDuration(4500))
        assertEquals("24 мин", VideoSplitter.formatDuration(1440))
        assertEquals(4, VideoSplitter.estimatePartCount(3600, SplitSpec.ByDurationMinutes(15)))
        assertEquals(3, VideoSplitter.estimatePartCount(3600, SplitSpec.ByParts(3)))
    }
}
