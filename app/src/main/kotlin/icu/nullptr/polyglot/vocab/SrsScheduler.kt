package icu.nullptr.polyglot.vocab

import kotlin.math.roundToInt

/**
 * Lightweight SM-2 spaced repetition + proficiency scheduler for PolySub flashcard reviews.
 */
object SrsScheduler {
    enum class Rating {
        AGAIN,
        HARD,
        GOOD,
        MASTERED,
    }

    enum class ReviewScope(val label: String) {
        DUE("今日待复习"),
        IELTS("雅思词库"),
        YOUTUBE("视频收藏"),
        LOW_PROFICIENCY("薄弱生词"),
    }

    const val DAY_MS = 24L * 60L * 60L * 1000L
    const val RELEARN_MS = 10L * 60L * 1000L

    fun isDue(entry: VocabEntry, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (entry.deleted || entry.mastered) return false
        return entry.nextReviewAt <= 0L || entry.nextReviewAt <= nowMs
    }

    fun applyReview(
        entry: VocabEntry,
        rating: Rating,
        nowMs: Long = System.currentTimeMillis(),
    ): VocabEntry {
        val currentEase = entry.easeFactor.takeIf { it in 1.3f..3.0f } ?: 2.5f
        val currentProf = entry.effectiveProficiency()
        val currentInterval = entry.intervalDays.coerceAtLeast(0)
        val nextReviews = entry.reviewCount + 1

        return when (rating) {
            Rating.AGAIN -> entry.copy(
                mastered = false,
                proficiency = (currentProf - 25).coerceAtLeast(0),
                reviewCount = nextReviews,
                lapseCount = entry.lapseCount + 1,
                easeFactor = (currentEase - 0.2f).coerceAtLeast(1.3f),
                intervalDays = 0,
                nextReviewAt = nowMs + RELEARN_MS,
                lastReviewedAt = nowMs,
                updatedAt = nowMs,
            )

            Rating.HARD -> {
                val nextDays = if (currentInterval <= 0) 1 else (currentInterval * 1.2f).roundToInt().coerceAtLeast(1)
                entry.copy(
                    mastered = false,
                    proficiency = (currentProf + 15).coerceAtMost(90),
                    reviewCount = nextReviews,
                    easeFactor = (currentEase - 0.1f).coerceAtLeast(1.3f),
                    intervalDays = nextDays,
                    nextReviewAt = nowMs + nextDays * DAY_MS,
                    lastReviewedAt = nowMs,
                    updatedAt = nowMs,
                )
            }

            Rating.GOOD -> {
                val nextDays = when {
                    currentInterval <= 0 -> 1
                    currentInterval == 1 -> 3
                    else -> (currentInterval * currentEase).roundToInt().coerceAtLeast(currentInterval + 1)
                }.coerceAtMost(180)
                val nextProf = (currentProf + 28).coerceAtMost(100)
                val autoMaster = nextProf >= 100 && nextDays >= 21
                entry.copy(
                    mastered = autoMaster,
                    proficiency = if (autoMaster) 100 else nextProf,
                    reviewCount = nextReviews,
                    easeFactor = (currentEase + 0.05f).coerceAtMost(3.0f),
                    intervalDays = nextDays,
                    nextReviewAt = if (autoMaster) 0L else nowMs + nextDays * DAY_MS,
                    lastReviewedAt = nowMs,
                    updatedAt = nowMs,
                )
            }

            Rating.MASTERED -> entry.copy(
                mastered = true,
                proficiency = 100,
                reviewCount = nextReviews,
                easeFactor = (currentEase + 0.1f).coerceAtMost(3.0f),
                intervalDays = maxOf(30, currentInterval),
                nextReviewAt = 0L,
                lastReviewedAt = nowMs,
                updatedAt = nowMs,
            )
        }
    }

    fun previewIntervalLabel(entry: VocabEntry, rating: Rating): String {
        val currentInterval = entry.intervalDays.coerceAtLeast(0)
        val currentEase = entry.easeFactor.takeIf { it in 1.3f..3.0f } ?: 2.5f
        return when (rating) {
            Rating.AGAIN -> "10分钟后"
            Rating.HARD -> {
                val days = if (currentInterval <= 0) 1 else (currentInterval * 1.2f).roundToInt().coerceAtLeast(1)
                "${days}天后"
            }
            Rating.GOOD -> {
                val days = when {
                    currentInterval <= 0 -> 1
                    currentInterval == 1 -> 3
                    else -> (currentInterval * currentEase).roundToInt().coerceAtLeast(currentInterval + 1)
                }.coerceAtMost(180)
                val nextProf = (entry.effectiveProficiency() + 28).coerceAtMost(100)
                if (nextProf >= 100 && days >= 21) "自动掌握" else "${days}天后"
            }
            Rating.MASTERED -> "不再提示"
        }
    }

    fun buildReviewQueue(
        entries: List<VocabEntry>,
        scope: ReviewScope,
        limit: Int = 25,
        nowMs: Long = System.currentTimeMillis(),
    ): List<VocabEntry> {
        val candidates = entries.filter { e ->
            if (e.deleted || e.mastered) return@filter false
            when (scope) {
                ReviewScope.DUE -> isDue(e, nowMs)
                ReviewScope.IELTS -> e.isIeltsTagged() || BuiltInLexicon.isIeltsWord(e.word)
                ReviewScope.YOUTUBE -> e.tags.contains("YouTube", ignoreCase = true) ||
                    e.contextSentence.isNotBlank() ||
                    e.hasVideoSource()
                ReviewScope.LOW_PROFICIENCY -> e.effectiveProficiency() < 60
            }
        }
        return candidates
            .sortedWith(
                compareByDescending<VocabEntry> { isDue(it, nowMs) }
                    .thenBy { if (it.nextReviewAt > 0L) it.nextReviewAt else Long.MAX_VALUE }
                    .thenBy { it.effectiveProficiency() }
                    .thenByDescending { it.encounters }
                    .thenByDescending { it.addedAt },
            )
            .take(limit)
    }
}
