package icu.nullptr.polyglot.vocab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class VocabTestEngineTest {
    private fun sampleBank(): Map<Int, List<VocabTestEngine.TestWord>> =
        (1..6).associateWith { band ->
            (1..20).map { i ->
                VocabTestEngine.TestWord(
                    band = band,
                    word = "wordb${band}n$i",
                    phonetic = "/w$band$i/",
                    meaning = "梯度${band}释义$i",
                )
            }
        }

    @Test
    fun `adaptive test distinguishes strong and weak learners and collects unknown words`() {
        val bank = sampleBank()

        // Strong learner gets everything right
        val strongSession = VocabTestEngine.createSession(VocabTestEngine.TestMode.QUICK, bank, Random(42))
        while (!strongSession.isFinished()) {
            val q = strongSession.nextQuestion()!!
            assertEquals(4, q.options.size)
            assertEquals(4, q.options.distinct().size)
            assertTrue(strongSession.submitAnswer(q.correctIndex))
        }
        val strongReport = strongSession.buildReport()

        // Beginner marks everything "不认识" (-1)
        val weakSession = VocabTestEngine.createSession(VocabTestEngine.TestMode.QUICK, bank, Random(42))
        while (!weakSession.isFinished()) {
            weakSession.nextQuestion()!!
            weakSession.submitAnswer(-1)
        }
        val weakReport = weakSession.buildReport()

        assertEquals(24, strongReport.totalQuestions)
        assertEquals(0, strongReport.unknownWords.size)
        assertEquals(24, weakReport.unknownWords.size)
        assertEquals(24, weakReport.unknownClickCount)
        assertTrue(
            "Expected strong estimate (${strongReport.estimatedVocabSize}) >> weak estimate (${weakReport.estimatedVocabSize})",
            strongReport.estimatedVocabSize >= 10_000 && weakReport.estimatedVocabSize <= 1_500,
        )
        assertEquals(6, strongReport.bandStats.size)
    }
}
