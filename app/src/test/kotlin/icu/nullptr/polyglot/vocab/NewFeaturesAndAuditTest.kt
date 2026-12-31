package icu.nullptr.polyglot.vocab

import icu.nullptr.polyglot.captions.CaptionSession
import icu.nullptr.polyglot.sync.CloudSyncManager
import icu.nullptr.polyglot.sync.GoogleDriveAuthManager
import icu.nullptr.polyglot.youtube.MediaSessionHook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NewFeaturesAndAuditTest {

    @Test
    fun `vocab entry builds youtube timestamp jump url and formats duration`() {
        val withId = VocabEntry(
            word = "mitigate",
            videoId = "dQw4w9WgXcQ",
            videoTitle = "Sample IELTS Talk",
            videoTimestampMs = 222_000L,
        )
        assertTrue(withId.hasVideoSource())
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=222s", withId.videoJumpUrl())
        assertEquals("03:42", withId.formattedTimestamp())

        val hourMark = withId.copy(videoTimestampMs = 3_912_000L)
        assertEquals("1:05:12", hourMark.formattedTimestamp())

        val titleOnly = VocabEntry(word = "pivotal", videoTitle = "TED Talk Climate")
        assertTrue(titleOnly.hasVideoSource())
        assertTrue(titleOnly.videoJumpUrl().startsWith("https://www.youtube.com/results?search_query="))
    }

    @Test
    fun `youtube video id extraction handles raw ids thumbnails and urls`() {
        assertEquals("dQw4w9WgXcQ", MediaSessionHook.extractYouTubeVideoId("dQw4w9WgXcQ"))
        assertEquals(
            "abcDEF_12-9",
            MediaSessionHook.extractYouTubeVideoId("https://i.ytimg.com/vi/abcDEF_12-9/hqdefault.jpg"),
        )
        assertEquals(
            "abcDEF_12-9",
            MediaSessionHook.extractYouTubeVideoId("https://i.ytimg.com/vi_webp/abcDEF_12-9/maxresdefault.webp"),
        )
        assertEquals(
            "xYz12345678",
            MediaSessionHook.extractYouTubeVideoId("https://www.youtube.com/watch?v=xYz12345678&t=42s"),
        )
        assertEquals(
            "xYz12345678",
            MediaSessionHook.extractYouTubeVideoId("https://youtu.be/xYz12345678?si=foo"),
        )
        assertEquals(
            "xYz12345678",
            MediaSessionHook.extractYouTubeVideoId("https://www.youtube.com/shorts/xYz12345678"),
        )
        assertEquals("", MediaSessionHook.extractYouTubeVideoId("not-a-valid-id"))
    }

    @Test
    fun `json and csv export round-trip preserves video url metadata`() {
        val entries = listOf(
            VocabEntry(
                word = "pivotal",
                meaning = "adj. 关键的",
                videoId = "dQw4w9WgXcQ",
                videoTitle = "How AI Works",
                videoTimestampMs = 95_000L,
            ),
        )
        val json = UniversalVocabImporter.exportAsJson(entries)
        val fromJson = UniversalVocabImporter.parse(json, "backup.json").entries.single()
        assertEquals("dQw4w9WgXcQ", fromJson.videoId)
        assertEquals("How AI Works", fromJson.videoTitle)
        assertEquals(95_000L, fromJson.videoTimestampMs)

        val csv = UniversalVocabImporter.exportAsCsv(entries)
        val fromCsv = UniversalVocabImporter.parse(csv, "backup.csv").entries.single()
        assertEquals("dQw4w9WgXcQ", fromCsv.videoId)
        assertEquals("How AI Works", fromCsv.videoTitle)
        assertEquals(95_000L, fromCsv.videoTimestampMs)
    }

    @Test
    fun `ielts synonym asset loads cleanly and supports lemmatized lookup`() {
        val file = File("src/main/assets/ielts_synonyms.tsv")
        assertTrue("ielts_synonyms.tsv should exist", file.exists())
        val parsed = IeltsSynonymBank.parseTsv(file.readText(Charsets.UTF_8))
        assertTrue("Expected >= 120 base words, got ${parsed.forward.size}", parsed.forward.size >= 120)

        val imp = IeltsSynonymBank.lookupInMap("important", parsed.forward)
        assertNotNull(imp)
        assertTrue(imp!!.upgrades.any { it.word == "pivotal" })

        // Inflected forms should resolve via lemmatizer
        val causing = IeltsSynonymBank.lookupInMap("causing", parsed.forward)
        assertNotNull(causing)
        assertEquals("cause", causing!!.baseWord)

        val problems = IeltsSynonymBank.lookupInMap("problems", parsed.forward)
        assertNotNull(problems)
        assertEquals("problem", problems!!.baseWord)

        // Reverse lookup recognizes Band 7+ upgrade words
        assertTrue("important" in parsed.reverse["pivotal"].orEmpty())
        assertTrue("solve" in parsed.reverse["mitigate"].orEmpty())
    }

    @Test
    fun `tv show subscription packs bundle and catalog parse cleanly`() {
        val jsonFile = File("src/main/assets/tv_packs_builtin.json")
        assertTrue("tv_packs_builtin.json should exist", jsonFile.exists())
        val bundleJson = jsonFile.readText(Charsets.UTF_8)
        val packs = TvShowPackCatalogManager.parseBundleJson(bundleJson)
        assertTrue("Expected >= 30 real TV show packs, got ${packs.size}", packs.size >= 30)
        for ((id, pack) in packs) {
            assertTrue("Show $id has no words", pack.wordCounts.isNotEmpty())
            assertTrue("Show $id has 0 tokens", pack.totalTokens > 1_000L)
            assertTrue("Show $id has too few IELTS words (${pack.ieltsWordCount})", pack.ieltsWordCount >= 150)
        }
        val expectedWatchlist = listOf(
            "dark", "squid-game", "breaking-bad", "better-call-saul", "black-mirror",
            "love-death-robots", "when-life-gives-you-tangerines", "stranger-things",
            "pluribus", "chernobyl", "house-of-cards", "westworld", "young-sheldon",
            "severance", "the-queens-gambit", "fleabag", "mare-of-easttown", "adolescence",
            "sherlock", "the-crown", "succession", "friends", "the-office",
        )
        for (id in expectedWatchlist) {
            assertTrue("Expected show pack '$id' in bundle", packs.containsKey(id))
        }

        val resolved = TvShowPackCatalogManager.resolveRelativeUrl(
            "https://cdn.jsdelivr.net/gh/XLHsy/PolySub@main/tv_packs/catalog.json",
            "shows/friends.json",
        )
        assertEquals(
            "https://cdn.jsdelivr.net/gh/XLHsy/PolySub@main/tv_packs/shows/friends.json",
            resolved,
        )
    }

    @Test
    fun `rolling asr word stats only counts newly added suffix words`() {
        val session = CaptionSession()
        assertEquals("this represents", session.extractNewTextForWordStats("this represents"))
        // Exact repeat is skipped
        assertEquals("", session.extractNewTextForWordStats("this represents"))
        // Growing ASR line only returns the newly appended suffix!
        assertEquals("an unprecedented", session.extractNewTextForWordStats("this represents an unprecedented"))
        assertEquals("breakthrough", session.extractNewTextForWordStats("this represents an unprecedented breakthrough"))
        // New unrelated cue returns full text
        assertEquals("climate policy matters", session.extractNewTextForWordStats("climate policy matters"))
    }

    @Test
    fun `github gist sync extractor handles 1mb truncated flag via raw_url fallback`() {
        val inlineBody = """
            {
              "files": {
                "polysub_sync.json": {
                  "truncated": false,
                  "content": "{\"schemaVersion\":1}",
                  "raw_url": "https://gist.githubusercontent.com/u/1/raw/polysub_sync.json"
                }
              }
            }
        """.trimIndent()
        var rawCalls = 0
        val inlineResult = CloudSyncManager.extractGistFileContent(inlineBody) {
            rawCalls++
            "FROM_RAW"
        }
        assertEquals("{\"schemaVersion\":1}", inlineResult)
        assertEquals(0, rawCalls)

        val truncatedBody = """
            {
              "files": {
                "polysub_sync.json": {
                  "truncated": true,
                  "content": "{\"schemaVersion\":1,\"vocab\":[{\"word\":\"cut_in_hal",
                  "raw_url": "https://gist.githubusercontent.com/u/1/raw/polysub_sync.json"
                }
              }
            }
        """.trimIndent()
        var fetchedUrl = ""
        val fullResult = CloudSyncManager.extractGistFileContent(truncatedBody) { url ->
            fetchedUrl = url
            "{\"schemaVersion\":1,\"vocab\":[]}"
        }
        assertEquals("https://gist.githubusercontent.com/u/1/raw/polysub_sync.json", fetchedUrl)
        assertEquals("{\"schemaVersion\":1,\"vocab\":[]}", fullResult)
    }

    @Test
    fun `full study archive extras and youtube url column parse cleanly`() {
        val csvOnlyUrl = """
            word,meaning,video_url
            resilient,有韧性的,https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=3m42s
        """.trimIndent()
        val entry = UniversalVocabImporter.parse(csvOnlyUrl, "my_words.csv").entries.single()
        assertEquals("resilient", entry.word)
        assertEquals("dQw4w9WgXcQ", entry.videoId)
        assertEquals(222_000L, entry.videoTimestampMs)

        val archiveJson = """
            {
              "schemaVersion": 2,
              "vocab": [{"word": "ubiquitous", "meaning": "无处不在的", "proficiency": 80}],
              "wordStats": {"youtubeTotalTokens": 1200, "youtubeWordCounts": {"ubiquitous": 9}, "tvShows": []},
              "vocabTestHistory": [
                {
                  "timestamp": 1700000000000,
                  "modeLabel": "极速测试",
                  "totalQuestions": 24,
                  "correctCount": 18,
                  "estimatedVocabSize": 6800,
                  "ieltsBandEstimate": "雅思 7.0",
                  "cefrLevel": "B2",
                  "unknownCount": 6
                }
              ]
            }
        """.trimIndent()
        val extras = UniversalVocabImporter.extractStudyArchiveExtras(archiveJson)
        assertNotNull(extras)
        assertNotNull(extras!!.wordStatsJson)
        assertNotNull(extras.vocabTestHistoryJson)

        val history = VocabTestEngine.parseHistoryJson(extras.vocabTestHistoryJson!!)
        assertEquals(1, history.size)
        assertEquals(6800, history.single().estimatedVocabSize)
        val merged = VocabTestEngine.mergeHistoryLists(history, history)
        assertEquals(1, merged.size)
    }

    @Test
    fun `media metadata transition handles pipe characters in youtube titles without false reset`() {
        val titleWithPipe = "IELTS Band 8 Vocabulary | 100 Essential Words | Speaking"
        val first = MediaSessionHook.evaluateMetadataTransition(
            prevTitle = "",
            prevKey = "",
            prevVideoId = "",
            incomingTitle = titleWithPipe,
            incomingKey = "",
            incomingVideoId = "",
        )
        assertFalse(first.isNewVideo)

        // Second metadata update arrives with resolved videoId for the exact same video -> MUST NOT reset timeline!
        val second = MediaSessionHook.evaluateMetadataTransition(
            prevTitle = first.newTitle,
            prevKey = first.newKey,
            prevVideoId = first.newVideoId,
            incomingTitle = titleWithPipe,
            incomingKey = "dQw4w9WgXcQ",
            incomingVideoId = "dQw4w9WgXcQ",
        )
        assertFalse(second.isNewVideo)
        assertEquals("dQw4w9WgXcQ", second.newVideoId)

        // Switching to a genuinely different video triggers reset and clears old videoId if new one is absent
        val third = MediaSessionHook.evaluateMetadataTransition(
            prevTitle = second.newTitle,
            prevKey = second.newKey,
            prevVideoId = second.newVideoId,
            incomingTitle = "Another Talk | TED",
            incomingKey = "",
            incomingVideoId = "",
        )
        assertTrue(third.isNewVideo)
        assertEquals("", third.newVideoId)
    }

    @Test
    fun `google oauth query parser tolerates malformed percent escapes`() {
        val parsed = GoogleDriveAuthManager.parseQueryParams("code=abc%20123&state=xyz%ZZbad")
        assertEquals("abc 123", parsed["code"])
        assertEquals("xyz%ZZbad", parsed["state"])
    }

    @Test
    fun `ielts zhenjing 22-chapter asset parses cleanly with complete ipa and meanings`() {
        val file = File("src/main/assets/ielts_zhenjing.tsv")
        assertTrue("ielts_zhenjing.tsv should exist", file.exists())
        val map = BuiltInLexicon.parseTsv(file.readText(Charsets.UTF_8), defaultTag = "自然地理")
        assertTrue("Expected >= 3500 Zhenjing words, got ${map.size}", map.size >= 3500)

        val chapters = map.values.map { it.tag }.distinct()
        assertEquals("Expected all 22 Zhenjing chapters", 22, chapters.size)
        assertEquals("自然地理", chapters.first())
        assertEquals("时间日期", chapters.last())

        for (entry in map.values) {
            assertFalse("Slash variant leaked into word: ${entry.word}", '/' in entry.word)
            assertTrue("Missing meaning for ${entry.word}", entry.meaning.isNotBlank())
            if (' ' !in entry.word) {
                assertTrue("Missing IPA for single word ${entry.word}", entry.phonetic.isNotBlank())
            }
        }
        assertEquals("自然地理", map["atmosphere"]?.tag)
        assertEquals("植物研究", map["photosynthesis"]?.tag)
        assertNotNull(map["jeopardize"])
        assertFalse(map["jeopardize"]!!.meaning.contains("等于"))

        // Multi-word Zhenjing phrases should not trigger needsAutoFill when meaning is present
        val phraseEntry = VocabEntry(
            word = "carbon dioxide",
            phonetic = "",
            meaning = map["carbon dioxide"]!!.meaning,
        )
        assertFalse(phraseEntry.needsAutoFill())
    }

    @Test
    fun `srs good rating preview matches auto-master threshold`() {
        val nearMastered = VocabEntry(
            word = "mitigate",
            proficiency = 80,
            intervalDays = 10,
            easeFactor = 2.5f,
        )
        assertEquals("自动掌握", SrsScheduler.previewIntervalLabel(nearMastered, SrsScheduler.Rating.GOOD))
        val reviewed = SrsScheduler.applyReview(nearMastered, SrsScheduler.Rating.GOOD)
        assertTrue(reviewed.mastered)
        assertEquals(0L, reviewed.nextReviewAt)
    }

    @Test
    fun `drive appdata file listing extracts deduplicated ids in newest-first order`() {
        val sampleJson = """
            {
              "files": [
                {"id": "newest_id_1", "name": "polysub_sync.json", "modifiedTime": "2026-12-25T12:00:00Z"},
                {"id": "older_dup_2", "name": "polysub_sync.json", "modifiedTime": "2026-12-25T11:59:00Z"},
                {"id": "newest_id_1", "name": "polysub_sync.json"}
              ]
            }
        """.trimIndent()
        val ids = CloudSyncManager.extractAppDataFileIds(sampleJson)
        assertEquals(listOf("newest_id_1", "older_dup_2"), ids)
        assertTrue(CloudSyncManager.extractAppDataFileIds("{}").isEmpty())
    }
}
