package icu.nullptr.polyglot.vocab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SrsSchedulerTest {
    @Test
    fun `good ratings advance interval and proficiency smoothly`() {
        val t0 = 1_700_000_000_000L
        val word = VocabEntry(word = "resilient", meaning = "adj. 有韧性的")

        val r1 = SrsScheduler.applyReview(word, SrsScheduler.Rating.GOOD, t0)
        assertEquals(1, r1.intervalDays)
        assertEquals(28, r1.proficiency)
        assertEquals(1, r1.reviewCount)
        assertFalse(r1.mastered)
        assertEquals(t0 + SrsScheduler.DAY_MS, r1.nextReviewAt)

        val r2 = SrsScheduler.applyReview(r1, SrsScheduler.Rating.GOOD, t0 + SrsScheduler.DAY_MS)
        assertEquals(3, r2.intervalDays)
        assertEquals(56, r2.proficiency)
        assertEquals(2, r2.reviewCount)

        val r3 = SrsScheduler.applyReview(r2, SrsScheduler.Rating.GOOD, t0 + 4 * SrsScheduler.DAY_MS)
        assertTrue(r3.intervalDays >= 7)
        assertEquals(84, r3.proficiency)

        val r4 = SrsScheduler.applyReview(r3, SrsScheduler.Rating.GOOD, t0 + 12 * SrsScheduler.DAY_MS)
        assertEquals(100, r4.proficiency)
        assertTrue(r4.intervalDays >= 18)
    }

    @Test
    fun `again rating resets interval and increments lapse`() {
        val t0 = 1_700_000_000_000L
        val word = VocabEntry(word = "mitigate", proficiency = 60, intervalDays = 7, reviewCount = 3, easeFactor = 2.5f)
        val after = SrsScheduler.applyReview(word, SrsScheduler.Rating.AGAIN, t0)

        assertEquals(0, after.intervalDays)
        assertEquals(35, after.proficiency)
        assertEquals(1, after.lapseCount)
        assertFalse(after.mastered)
        assertEquals(t0 + SrsScheduler.RELEARN_MS, after.nextReviewAt)
        assertTrue(after.easeFactor < 2.5f)
    }

    @Test
    fun `mastered rating marks proficiency 100 and excludes from due queue`() {
        val t0 = 1_700_000_000_000L
        val w1 = VocabEntry(word = "paradigm", meaning = "范式")
        val mastered = SrsScheduler.applyReview(w1, SrsScheduler.Rating.MASTERED, t0)

        assertTrue(mastered.mastered)
        assertEquals(100, mastered.proficiency)
        assertFalse(SrsScheduler.isDue(mastered, t0 + 100 * SrsScheduler.DAY_MS))

        val w2 = VocabEntry(word = "ubiquitous", meaning = "无处不在的", nextReviewAt = t0 - 1000L)
        val queue = SrsScheduler.buildReviewQueue(listOf(mastered, w2), SrsScheduler.ReviewScope.DUE, limit = 10, nowMs = t0)
        assertEquals(listOf("ubiquitous"), queue.map { it.word })
    }
}
