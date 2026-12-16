package icu.nullptr.polyglot.captions

import android.graphics.Color
import android.graphics.Paint
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.CharacterStyle
import android.text.style.UpdateAppearance
import icu.nullptr.polyglot.core.ConfigManager
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.vocab.VocabEntry

class OriginalSentenceSpan(val sentence: String)
class VocabMatchSpan(val headword: String, val meaning: String)
class MaskedTranslationSpan(val normalizedOriginal: String)

/**
 * Custom color span that intentionally does NOT subclass [android.text.style.ForegroundColorSpan].
 *
 * Why:
 * 1. YouTube's custom SubtitleLineView (`aucd`) strips `ForegroundColorSpan.class` when applying
 *    user caption style overrides or preparing edge/outline buffers.
 * 2. By skipping `Paint.Style.STROKE` and dark outline/drop-shadow paints, YouTube's black caption
 *    outline and drop shadow remain razor-sharp black while foreground text renders in crisp color.
 * 3. Avoiding `MetricAffectingSpan` (`RelativeSizeSpan`, `StyleSpan(BOLD)`, `UnderlineSpan`) inside
 *    YouTube's dual-layout (`textLayout` + `edgeLayout`) renderer guarantees 100% identical glyph
 *    widths and line breaks between foreground text and black outline — zero ghosting or misalignment.
 */
class SubtitleColorSpan(val color: Int) : CharacterStyle(), UpdateAppearance {
    override fun updateDrawState(tp: TextPaint) {
        if (tp.style == Paint.Style.STROKE) return
        val existing = tp.color
        if (Color.alpha(existing) > 0 &&
            Color.red(existing) < 45 &&
            Color.green(existing) < 45 &&
            Color.blue(existing) < 45
        ) {
            // Preserve dark outline / drop-shadow pass in YouTube's dual-StaticLayout caption view
            return
        }
        tp.color = color
    }
}

object BilingualFormatter {
    private val WORD_TOKEN_REGEX = Regex("[A-Za-z][A-Za-z'-]{1,35}")
    private val NON_SPEECH_CUE_REGEX = Regex(
        "^(?:\\[[^\\]]{1,24}]|\\([^)]{1,24}\\)|[♪♫♬\\s.,!?;:'\"-]|>>)+$",
    )

    private const val GLOSS_LINE_COLOR = 0xFFFFE082.toInt()
    private const val MASK_PLACEHOLDER_COLOR = 0xFF94A3B8.toInt()
    private const val TRANSLATION_WARM_CREAM = 0xFFFDE68A.toInt()
    private const val TRANSLATION_COOL_ICE = 0xFFBAE6FD.toInt()
    private const val MAX_GLOSSES_PER_CUE = 3

    fun isNonSpeechCue(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return true
        if (trimmed.none { it.isLetter() }) return true
        return NON_SPEECH_CUE_REGEX.matches(trimmed)
    }

    /**
     * Picks a harmonious, high-legibility translation line color that contrasts cleanly with
     * both pure-white English text and the user's chosen vocabulary highlight color.
     */
    fun translationLineColor(highlightColorKey: String = PolyglotRuntime.config.highlightColor): Int =
        when (highlightColorKey) {
            ConfigManager.COLOR_CYAN, ConfigManager.COLOR_GREEN -> TRANSLATION_WARM_CREAM
            else -> TRANSLATION_COOL_ICE
        }

    fun format(
        original: CharSequence?,
        translated: String?,
        session: CaptionSession? = null,
        forYouTubeOverlay: Boolean = true,
    ): CharSequence {
        val rawStr = original?.toString().orEmpty()
        val normalizedOriginal = CaptionCue.normalize(rawStr)
        if (normalizedOriginal.isEmpty()) return original ?: ""
        if (isNonSpeechCue(normalizedOriginal)) return original ?: ""

        val config = PolyglotRuntime.config
        val learningMode = config.learningMode
        val translatedText = CaptionCue.normalize(translated.orEmpty())
        val hasDistinctTranslation = translatedText.isNotBlank() &&
            !translatedText.equals(normalizedOriginal, ignoreCase = true)
        val transColor = translationLineColor(config.highlightColor)

        // 1. Classic pure bilingual translation mode (no vocabulary matching, clean two-tone lines)
        if (learningMode == ConfigManager.LEARNING_CLASSIC_TRANSLATE) {
            if (!hasDistinctTranslation) return normalizedOriginal
            return when (config.subtitleMode) {
                ConfigManager.SUBTITLE_TRANSLATION_ONLY -> SpannableStringBuilder(translatedText).apply {
                    setColorSpan(0, length, transColor)
                }
                ConfigManager.SUBTITLE_TRANSLATION_FIRST -> SpannableStringBuilder().apply {
                    appendColored(translatedText, transColor)
                    append('\n')
                    append(normalizedOriginal)
                }
                else -> SpannableStringBuilder().apply {
                    append(normalizedOriginal)
                    append('\n')
                    appendColored(translatedText, transColor)
                }
            }
        }

        // Build clean English line (pure English words highlighted in color — NEVER mutilated mid-sentence!)
        val maxGlosses = if (learningMode == ConfigManager.LEARNING_SEMI_IMMERSIVE) {
            MAX_GLOSSES_PER_CUE
        } else {
            2
        }
        val annotation = annotateOriginalLineDetailed(
            originalText = normalizedOriginal,
            collectGlosses = learningMode == ConfigManager.LEARNING_SEMI_IMMERSIVE || config.inlineGlossEnabled,
            highlightColor = config.highlightColorInt(),
            includeMastered = config.includeMasteredHighlights,
            maxGlosses = maxGlosses,
        )
        val annotatedOriginal = annotation.annotatedText
        val matchedHeadwords = annotation.matchedHeadwords
        val glossItems = annotation.glossPairs

        if (matchedHeadwords.isNotEmpty() && session != null && forYouTubeOverlay) {
            val fresh = session.filterNewEncountersForCue(normalizedOriginal, matchedHeadwords)
            if (fresh.isNotEmpty()) {
                PolyglotRuntime.vocab.recordEncounters(fresh)
            }
        }

        val glossLine = if (glossItems.isNotEmpty()) {
            glossItems.joinToString("  ·  ") { (word, gloss) -> "$word $gloss" }
        } else {
            ""
        }

        // 2. Semi-Immersive mode: Pure highlighted English line + dedicated compact vocab gloss line
        if (learningMode == ConfigManager.LEARNING_SEMI_IMMERSIVE) {
            if (glossLine.isEmpty()) return annotatedOriginal
            return SpannableStringBuilder().apply {
                append(annotatedOriginal)
                append('\n')
                appendColored(glossLine, GLOSS_LINE_COLOR)
            }
        }

        // 3. Masked Translation (Listening Practice) mode
        if (learningMode == ConfigManager.LEARNING_MASKED_TRANSLATION) {
            if (!hasDistinctTranslation) {
                return if (config.inlineGlossEnabled && glossLine.isNotEmpty()) {
                    SpannableStringBuilder().apply {
                        append(annotatedOriginal)
                        append('\n')
                        appendColored(glossLine, GLOSS_LINE_COLOR)
                    }
                } else {
                    annotatedOriginal
                }
            }
            val revealed = session?.isMaskRevealed(normalizedOriginal) == true
            return SpannableStringBuilder().apply {
                append(annotatedOriginal)
                if (config.inlineGlossEnabled && glossLine.isNotEmpty()) {
                    append('\n')
                    appendColored(glossLine, GLOSS_LINE_COLOR)
                }
                append('\n')
                val maskStart = length
                if (revealed) {
                    appendColored(translatedText, transColor)
                } else {
                    append("· 轻点显示译文 ·")
                    setColorSpan(maskStart, length, MASK_PLACEHOLDER_COLOR)
                    setSpan(
                        MaskedTranslationSpan(normalizedOriginal),
                        maskStart,
                        length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
            }
        }

        // 4. Default: Bilingual + Vocabulary Highlight
        if (!hasDistinctTranslation) {
            return if (config.inlineGlossEnabled && glossLine.isNotEmpty()) {
                SpannableStringBuilder().apply {
                    append(annotatedOriginal)
                    append('\n')
                    appendColored(glossLine, GLOSS_LINE_COLOR)
                }
            } else {
                annotatedOriginal
            }
        }

        return when (config.subtitleMode) {
            ConfigManager.SUBTITLE_TRANSLATION_ONLY -> SpannableStringBuilder(translatedText).apply {
                setColorSpan(0, length, transColor)
            }
            ConfigManager.SUBTITLE_TRANSLATION_FIRST -> SpannableStringBuilder().apply {
                appendColored(translatedText, transColor)
                append('\n')
                append(annotatedOriginal)
                if (config.inlineGlossEnabled && glossLine.isNotEmpty()) {
                    append('\n')
                    appendColored(glossLine, GLOSS_LINE_COLOR)
                }
            }
            else -> SpannableStringBuilder().apply {
                append(annotatedOriginal)
                if (config.inlineGlossEnabled && glossLine.isNotEmpty()) {
                    append('\n')
                    appendColored(glossLine, GLOSS_LINE_COLOR)
                }
                append('\n')
                appendColored(translatedText, transColor)
            }
        }
    }

    data class LineAnnotation(
        val annotatedText: SpannableStringBuilder,
        val matchedHeadwords: Set<String>,
        val glossPairs: List<Pair<String, String>>,
    )

    private data class MatchedSpanRange(
        val start: Int,
        val endExclusive: Int,
        val surfaceWord: String,
        val entry: VocabEntry,
    )

    fun annotateOriginalLine(
        originalText: String,
        showInlineGloss: Boolean,
        highlightColor: Int,
        includeMastered: Boolean,
        maxInlineGlosses: Int = MAX_GLOSSES_PER_CUE,
    ): Pair<SpannableStringBuilder, Set<String>> {
        val res = annotateOriginalLineDetailed(
            originalText = originalText,
            collectGlosses = showInlineGloss,
            highlightColor = highlightColor,
            includeMastered = includeMastered,
            maxGlosses = maxInlineGlosses,
        )
        return res.annotatedText to res.matchedHeadwords
    }

    fun annotateOriginalLineDetailed(
        originalText: String,
        collectGlosses: Boolean,
        highlightColor: Int,
        includeMastered: Boolean,
        maxGlosses: Int = MAX_GLOSSES_PER_CUE,
    ): LineAnnotation {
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
                        matches += MatchedSpanRange(
                            start = idx,
                            endExclusive = endIdx,
                            surfaceWord = originalText.substring(idx, endIdx),
                            entry = phraseEntry,
                        )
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
            matches += MatchedSpanRange(
                start = start,
                endExclusive = endEx,
                surfaceWord = match.value,
                entry = entry,
            )
        }

        val builder = SpannableStringBuilder(originalText)
        if (builder.isNotEmpty()) {
            builder.setSpan(
                OriginalSentenceSpan(originalText),
                0,
                builder.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }

        if (matches.isEmpty()) {
            return LineAnnotation(builder, emptySet(), emptyList())
        }

        matches.sortBy { it.start }
        val matchedHeadwords = LinkedHashSet<String>()
        val glossPairs = ArrayList<Pair<String, String>>()

        for (m in matches) {
            val isNewHeadword = matchedHeadwords.add(m.entry.word)
            if (highlightColor != 0) {
                builder.setColorSpan(m.start, m.endExclusive, highlightColor)
            }
            builder.setSpan(
                VocabMatchSpan(m.entry.word, m.entry.meaning),
                m.start,
                m.endExclusive,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )

            if (collectGlosses && isNewHeadword && glossPairs.size < maxGlosses) {
                val shortGloss = m.entry.shortMeaning(maxLen = 10)
                if (shortGloss.isNotBlank()) {
                    glossPairs += m.entry.word to shortGloss
                }
            }
        }

        return LineAnnotation(
            annotatedText = builder,
            matchedHeadwords = matchedHeadwords,
            glossPairs = glossPairs,
        )
    }

    private fun SpannableStringBuilder.appendColored(text: String, color: Int) {
        val start = length
        append(text)
        if (length > start) {
            setColorSpan(start, length, color)
        }
    }

    private fun SpannableStringBuilder.setColorSpan(start: Int, end: Int, color: Int) {
        if (end <= start) return
        setSpan(
            SubtitleColorSpan(color),
            start,
            end,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
    }
}
