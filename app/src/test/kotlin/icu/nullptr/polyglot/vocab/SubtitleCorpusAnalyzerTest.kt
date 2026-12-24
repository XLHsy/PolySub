package icu.nullptr.polyglot.vocab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SubtitleCorpusAnalyzerTest {
    @Test
    fun `parses srt subtitles stripping timestamps html and sdh cues`() {
        val srt = """
            1
            00:00:01,000 --> 00:00:04,000
            <i>[music playing]</i> This represents an unprecedented breakthrough!

            2
            00:00:05,000 --> 00:00:08,500
            They increased production and released two resilient paradigms.
        """.trimIndent()

        val result = SubtitleCorpusAnalyzer.analyzeSubtitleText(srt, "Friends.S01E01.srt")
        assertEquals(1, result.episodeCount)
        assertEquals(1, result.wordCounts["unprecedented"])
        assertEquals(1, result.wordCounts["breakthrough"])
        assertEquals(1, result.wordCounts["increase"])
        assertEquals(1, result.wordCounts["release"])
        assertEquals(1, result.wordCounts["resilient"])
        assertEquals(1, result.wordCounts["paradigm"])
        assertFalse(result.wordCounts.containsKey("music"))
        assertFalse(result.wordCounts.containsKey("this"))
    }

    @Test
    fun `parses ass dialogue stripping override tags`() {
        val ass = """
            [Script Info]
            Title: Test

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:01.00,0:00:04.00,Default,,0,0,0,,{\i1}Mitigate{\i0} the bottleneck,\Nquickly!
        """.trimIndent()

        val result = SubtitleCorpusAnalyzer.analyzeSubtitleText(ass, "Sherlock.S01E01.ass")
        assertEquals(1, result.wordCounts["mitigate"])
        assertEquals(1, result.wordCounts["bottleneck"])
        assertTrue(result.totalTokens >= 2L)
    }

    @Test
    fun `aggregates multi-episode zip archive and infers show title`() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("Friends.S01E01.srt"))
            zos.write("1\n00:00:01,000 --> 00:00:02,000\nResilient breakthrough.\n".toByteArray())
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("Friends.S01E02.vtt"))
            zos.write("WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nAnother breakthrough paradigm.\n".toByteArray())
            zos.closeEntry()
        }

        val result = SubtitleCorpusAnalyzer.analyzeSubtitleZip(ByteArrayInputStream(baos.toByteArray()))
        assertEquals(2, result.episodeCount)
        assertEquals(2, result.wordCounts["breakthrough"])
        assertEquals(1, result.wordCounts["resilient"])
        assertEquals(1, result.wordCounts["paradigm"])
        assertEquals("Friends", SubtitleCorpusAnalyzer.inferShowTitle("Friends.S01.1080p.WEB-DL.eng.zip"))
    }
}
