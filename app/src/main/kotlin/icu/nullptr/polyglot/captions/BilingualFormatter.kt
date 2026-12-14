package icu.nullptr.polyglot.captions

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import icu.nullptr.polyglot.core.ConfigManager
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.vocab.VocabEntry

class OriginalSentenceSpan(val sentence: String)
class VocabMatchSpan(val headword: String, val meaning: String)
class MaskedTranslationSpan(val normalizedOriginal: String)

object BilingualFormatter {
    private val WORD_TOKEN_REGEX = Regex("[A-Za-z][A-Za-z'-]{1,35}")
    private const val GLOSS_COLOR = 0xFFFFE082.toInt()
    private const val MASK_PLACEHOLDER_COLOR = 0xFFB0BEC5.toInt()
    private const val MAX_INLINE_GLOSSES_PER_LINE = 2

    fun format(
        original: CharSequence?,
        translated: String?,
        session: CaptionSession? = null,
    ): CharSequence {
        val originalText = CaptionCue.normalize(original?.toString().orEmpty())
        if (originalText.isEmpty()) return original ?: ""

        val config = PolyglotRuntime.config
        val learningMode = config.learningMode
        val translatedText = CaptionCue.normalize(translated.orEmpty())
        val hasDistinctTranslation = translatedText.isNotBlank() && translatedText != originalText

        // 1. Classic pure translation mode (no vocabulary highlighting)
        if (learningMode == ConfigManager.LEARNING_CLASSIC_TRANSLATE) {
            if (!hasDistinctTranslation) return original ?: ""
            return when (config.subtitleMode) {
                ConfigManager.SUBTITLE_ORIGINAL_FIRST -> "$originalText\n$translatedText"
                ConfigManager.SUBTITLE_TRANSLATION_FIRST -> "$translatedText\n$originalText"
                ConfigManager.SUBTITLE_TRANSLATION_ONLY -> translatedText
                else -> translatedText
            }
        }

        // Build annotated original line with phrase + word highlights (+ capped inline glosses)
        val showInlineGloss = learningMode == ConfigManager.LEARNING_SEMI_IMMERSIVE || config.inlineGlossEnabled
        val maxGlosses = if (learningMode == ConfigManager.LEARNING_SEMI_IMMERSIVE) 3 else MAX_INLINE_GLOSSES_PER_LINE
        val (annotatedOriginal, matchedHeadwords) = annotateOriginalLine(
            originalText = originalText,
            showInlineGloss = showInlineGloss,
            highlightColor = config.highlightColorInt(),
            includeMastered = config.includeMasteredHighlights,
            maxInlineGlosses = maxGlosses,
        )

        if (matchedHeadwords.isNotEmpty() && session != null) {
            val fresh = session.filterNewEncountersForCue(originalText, matchedHeadwords)
            if (fresh.isNotEmpty()) {
                PolyglotRuntime.vocab.recordEncounters(fresh)
            }
        }

        // 2. Semi-Immersive mode: only show English original + highlighted vocab words & inline glosses!
        if (learningMode == ConfigManager.LEARNING_SEMI_IMMERSIVE) {
            return annotatedOriginal
        }

        // 3. Masked Translation (Listening Practice) mode
        if (learningMode == ConfigManager.LEARNING_MASKED_TRANSLATION) {
            if (!hasDistinctTranslation) {
                return annotatedOriginal
            }
            val revealed = session?.isMaskRevealed(originalText) == true
            return SpannableStringBuilder().apply {
                append(annotatedOriginal)
                append('\n')
                val maskStart = length
                if (revealed) {
                    append(translatedText)
                } else {
                    append("🔒 点击显示中文译文")
                    setSpan(
                        ForegroundColorSpan(MASK_PLACEHOLDER_COLOR),
                        maskStart,
                        length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                    setSpan(
                        RelativeSizeSpan(0.86f),
                        maskStart,
                        length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                    setSpan(
                        MaskedTranslationSpan(originalText),
                        maskStart,
                        length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
            }
        }

        // 4. Default: Bilingual + Vocabulary Highlight
        if (!hasDistinctTranslation) {
            return annotatedOriginal
        }

        return when (config.subtitleMode) {
            ConfigManager.SUBTITLE_TRANSLATION_ONLY -> translatedText
            ConfigManager.SUBTITLE_TRANSLATION_FIRST -> SpannableStringBuilder().apply {
                append(translatedText)
                append('\n')
                append(annotatedOriginal)
            }
            else -> SpannableStringBuilder().apply {
                append(annotatedOriginal)
                append('\n')
                append(translatedText)
            }
        }
    }

    private data class MatchedSpanRange(
        val start: Int,
        val endExclusive: Int,
        val entry: VocabEntry,
    )

    fun annotateOriginalLine(
        originalText: String,
        showInlineGloss: Boolean,
        highlightColor: Int,
        includeMastered: Boolean,
        maxInlineGlosses: Int = MAX_INLINE_GLOSSES_PER_LINE,
    ): Pair<SpannableStringBuilder, Set<String>> {
        val matches = ArrayList<MatchedSpanRange>()
        val occupied = BooleanArray(originalText.length)

        // Pass 1: Match multi-word phrases (longest first, word-boundary checked)
        val phrases = PolyglotRuntime.vocab.activePhrases(includeMastered)
        if (phrases.isNotEmpty()) {
            val lowerText = originalText.lowercase()
            for (phraseEntry in phrases) {
                val target = phraseEntry.word
                var searchFrom = 0
                while (searchFrom < lowerText.length) {
                    val idx = lowerText.indexOf(target, searchFrom)
                    if (idx < 0) break
                    val endIdx = idx + target.length
                    val leftBoundary = idx == 0 || !lowerText[idx - 1].isLetterOrDigit()
                    val rightBoundary = endIdx >= lowerText.length || !lowerText[endIdx].isLetterOrDigit()
                    if (leftBoundary && rightBoundary && !(idx until endIdx).any { occupied[it] }) {
                        for (pos in idx until endIdx) occupied[pos] = true
                        matches += MatchedSpanRange(idx, endIdx, phraseEntry)
                    }
                    searchFrom = idx + 1
                }
            }
        }

        // Pass 2: Match individual words on remaining unoccupied ranges
        for (match in WORD_TOKEN_REGEX.findAll(originalText)) {
            val start = match.range.first
            val endEx = match.range.last + 1
            if ((start until endEx).any { occupied[it] }) continue
            val entry = PolyglotRuntime.vocab.findHighlightTarget(match.value, includeMastered) ?: continue
            for (pos in start until endEx) occupied[pos] = true
            matches += MatchedSpanRange(start, endEx, entry)
        }

        if (matches.isEmpty()) {
            val plain = SpannableStringBuilder(originalText)
            if (plain.isNotEmpty()) {
                plain.setSpan(OriginalSentenceSpan(originalText), 0, plain.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            return plain to emptySet()
        }

        matches.sortBy { it.start }

        val builder = SpannableStringBuilder()
        val matchedHeadwords = LinkedHashSet<String>()
        var cursor = 0
        var glossCount = 0

        for (m in matches) {
            if (m.start > cursor) {
                builder.append(originalText, cursor, m.start)
            }
            val wordStart = builder.length
            builder.append(originalText, m.start, m.endExclusive)
            val wordEnd = builder.length

            val isNewInLine = matchedHeadwords.add(m.entry.word)
            builder.setSpan(
                ForegroundColorSpan(highlightColor),
                wordStart,
                wordEnd,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            builder.setSpan(
                StyleSpan(Typeface.BOLD),
                wordStart,
                wordEnd,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            builder.setSpan(
                UnderlineSpan(),
                wordStart,
                wordEnd,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            builder.setSpan(
                VocabMatchSpan(m.entry.word, m.entry.meaning),
                wordStart,
                wordEnd,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )

            val shortGloss = m.entry.shortMeaning(maxLen = 10)
            if (showInlineGloss && isNewInLine && glossCount < maxInlineGlosses && shortGloss.isNotBlank()) {
                glossCount++
                val glossStart = builder.length
                builder.append("[$shortGloss]")
                val glossEnd = builder.length
                builder.setSpan(
                    ForegroundColorSpan(GLOSS_COLOR),
                    glossStart,
                    glossEnd,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
                builder.setSpan(
                    RelativeSizeSpan(0.84f),
                    glossStart,
                    glossEnd,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
            cursor = m.endExclusive
        }

        if (cursor < originalText.length) {
            builder.append(originalText, cursor, originalText.length)
        }

        if (builder.isNotEmpty()) {
            builder.setSpan(
                OriginalSentenceSpan(originalText),
                0,
                builder.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }

        return builder to matchedHeadwords
    }
}
