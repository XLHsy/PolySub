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

class OriginalSentenceSpan(val sentence: String)
class VocabMatchSpan(val headword: String, val meaning: String)
class MaskedTranslationSpan(val normalizedOriginal: String)

object BilingualFormatter {
    private val WORD_TOKEN_REGEX = Regex("[A-Za-z][A-Za-z'-]{1,35}")
    private const val GLOSS_COLOR = 0xFFFFE082.toInt()
    private const val MASK_PLACEHOLDER_COLOR = 0xFFB0BEC5.toInt()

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

        // Build annotated original line with vocabulary highlights (+ optional inline glosses)
        val showInlineGloss = learningMode == ConfigManager.LEARNING_SEMI_IMMERSIVE || config.inlineGlossEnabled
        val (annotatedOriginal, matchedHeadwords) = annotateOriginalLine(
            originalText = originalText,
            showInlineGloss = showInlineGloss,
            highlightColor = config.highlightColorInt(),
            includeMastered = config.includeMasteredHighlights,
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

    fun annotateOriginalLine(
        originalText: String,
        showInlineGloss: Boolean,
        highlightColor: Int,
        includeMastered: Boolean,
    ): Pair<SpannableStringBuilder, Set<String>> {
        val builder = SpannableStringBuilder()
        val matchedHeadwords = LinkedHashSet<String>()
        var cursor = 0

        for (match in WORD_TOKEN_REGEX.findAll(originalText)) {
            if (match.range.first > cursor) {
                builder.append(originalText, cursor, match.range.first)
            }
            val surface = match.value
            val entry = PolyglotRuntime.vocab.findHighlightTarget(surface, includeMastered)
            val wordStart = builder.length
            builder.append(surface)
            val wordEnd = builder.length

            if (entry != null) {
                matchedHeadwords += entry.word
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
                    VocabMatchSpan(entry.word, entry.meaning),
                    wordStart,
                    wordEnd,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )

                val shortGloss = entry.shortMeaning(maxLen = 10)
                if (showInlineGloss && shortGloss.isNotBlank()) {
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
            }
            cursor = match.range.last + 1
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
