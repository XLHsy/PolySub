package icu.nullptr.polyglot.vocab

import icu.nullptr.polyglot.sync.GoogleDriveAuthManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UniversalVocabImporterAndAuthTest {
    @Test
    fun `json and csv export preserve proficiency and srs progress`() {
        val entries = listOf(
            VocabEntry(
                word = "mitigate",
                phonetic = "/ˈmɪtɪɡeɪt/",
                meaning = "v. 缓解",
                contextSentence = "We must mitigate the risk.",
                contextTranslation = "我们必须降低风险。",
                tags = "雅思, 雅思核心",
                mastered = false,
                encounters = 7,
                proficiency = 56,
                reviewCount = 2,
                lapseCount = 1,
                easeFactor = 2.4f,
                intervalDays = 3,
                nextReviewAt = 1_800_000_000_000L,
                lastReviewedAt = 1_799_000_000_000L,
            ),
            VocabEntry(
                word = "resilient",
                phonetic = "/rɪˈzɪliənt/",
                meaning = "adj. 有韧性的",
                mastered = true,
                proficiency = 100,
                reviewCount = 5,
            ),
        )

        val json = UniversalVocabImporter.exportAsJson(entries)
        val parsed = UniversalVocabImporter.parse(json, fileNameHint = "backup.json")
        assertEquals(2, parsed.entries.size)
        val first = parsed.entries.first { it.word == "mitigate" }
        assertEquals(56, first.proficiency)
        assertEquals(2, first.reviewCount)
        assertEquals(3, first.intervalDays)
        assertEquals(1_800_000_000_000L, first.nextReviewAt)
        assertEquals("我们必须降低风险。", first.contextTranslation)

        val csv = UniversalVocabImporter.exportAsCsv(entries)
        assertTrue(csv.startsWith("word,phonetic,meaning,context_sentence,context_translation,tags,proficiency,mastered,encounters,review_count,interval_days,next_review_at"))
        assertTrue(",56,false,7,2,3," in csv)
        assertTrue(",100,true," in csv)

        val parsedCsv = UniversalVocabImporter.parse(csv, fileNameHint = "backup.csv")
        assertEquals(2, parsedCsv.entries.size)
        val csvFirst = parsedCsv.entries.first { it.word == "mitigate" }
        assertEquals(56, csvFirst.proficiency)
        assertEquals(false, csvFirst.mastered)
        assertEquals(7, csvFirst.encounters)
        assertEquals(2, csvFirst.reviewCount)
        assertEquals(3, csvFirst.intervalDays)
        assertEquals("我们必须降低风险。", csvFirst.contextTranslation)
        val csvSecond = parsedCsv.entries.first { it.word == "resilient" }
        assertEquals(true, csvSecond.mastered)
        assertEquals(100, csvSecond.proficiency)
    }

    @Test
    fun `pkce s256 matches rfc 7636 reference vector`() {
        // RFC 7636 Appendix B test vector
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val expectedChallenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        assertEquals(expectedChallenge, GoogleDriveAuthManager.sha256Base64Url(verifier))
    }
}
