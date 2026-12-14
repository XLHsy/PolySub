package icu.nullptr.polyglot.youtube.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.vocab.DictionaryService
import icu.nullptr.polyglot.vocab.EnglishLemmatizer
import icu.nullptr.polyglot.vocab.VocabEntry
import icu.nullptr.polyglot.youtube.CaptionHook
import icu.nullptr.polyglot.youtube.MediaSessionHook

object WordCardDialog {
    private var activeDialog: Dialog? = null

    fun show(
        activity: Activity,
        rawWord: String,
        contextSentence: String,
        existingTranslation: String,
        resumeOnDismiss: Boolean,
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        runCatching { activeDialog?.dismiss() }

        val cleanedWord = VocabEntry.normalizeWord(rawWord)
        val initialLemma = EnglishLemmatizer.primaryLemma(cleanedWord)
        val initialSaved = PolyglotRuntime.vocab.findActive(cleanedWord)

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        var currentAudioUrl = ""
        var currentLemma = initialSaved?.word ?: initialLemma
        var currentPhonetic = initialSaved?.phonetic.orEmpty()
        var currentMeaning = initialSaved?.meaning.orEmpty()
        var currentSentenceTrans = existingTranslation
        var isSaved = initialSaved != null
        var isMastered = initialSaved?.mastered == true

        val rootCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(0xF51A1E29.toInt(), activity.dp(22f), strokeColor = 0x33FFFFFF, strokeWidth = activity.dp(1f))
            setPadding(activity.dp(20f), activity.dp(18f), activity.dp(20f), activity.dp(18f))
        }

        // Top row: Word + Lemma + Pronounce button
        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val wordColumn = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val wordTitle = TextView(activity).apply {
            text = cleanedWord
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 23f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val phoneticText = TextView(activity).apply {
            text = buildSubHeader(cleanedWord, currentLemma, currentPhonetic, loading = true)
            setTextColor(0xFF4FC3F7.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(0, activity.dp(2f), 0, 0)
        }
        wordColumn.addView(wordTitle)
        wordColumn.addView(phoneticText)

        val speakBtn = pillButton(
            context = activity,
            label = "🔊 发音",
            bgColor = 0xFF283142.toInt(),
            textColor = 0xFF81D4FA.toInt(),
        ).apply {
            setOnClickListener {
                DictionaryService.speakWord(activity, currentLemma, currentAudioUrl)
            }
        }
        headerRow.addView(wordColumn)
        headerRow.addView(speakBtn)
        rootCard.addView(headerRow)

        // Scrollable middle body
        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = activity.dp(12f)
            }
        }
        val bodyCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Chinese Meaning Box
        val meaningBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(0xFF232938.toInt(), activity.dp(14f))
            setPadding(activity.dp(14f), activity.dp(11f), activity.dp(14f), activity.dp(11f))
        }
        val meaningView = TextView(activity).apply {
            text = currentMeaning.ifBlank { "正在查询释义…" }
            setTextColor(0xFFFFD54F.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val engDefsView = TextView(activity).apply {
            visibility = View.GONE
            setTextColor(0xFFB0BEC5.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, activity.dp(6f), 0, 0)
        }
        meaningBox.addView(meaningView)
        meaningBox.addView(engDefsView)
        bodyCol.addView(meaningBox)

        // Context Sentence Box
        if (contextSentence.isNotBlank()) {
            val ctxBox = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBg(0xFF1F2430.toInt(), activity.dp(14f), strokeColor = 0x22FFFFFF, strokeWidth = activity.dp(1f))
                setPadding(activity.dp(14f), activity.dp(10f), activity.dp(14f), activity.dp(10f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = activity.dp(10f) }
            }
            val ctxLabel = TextView(activity).apply {
                text = "当前台词原句"
                setTextColor(0xFF78909C.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            }
            val ctxOrig = TextView(activity).apply {
                text = highlightWordInSentence(contextSentence, cleanedWord)
                setTextColor(0xFFECEFF1.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(0, activity.dp(3f), 0, 0)
            }
            val ctxTrans = TextView(activity).apply {
                text = currentSentenceTrans
                visibility = if (currentSentenceTrans.isNotBlank()) View.VISIBLE else View.GONE
                setTextColor(0xFF90A4AE.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(0, activity.dp(4f), 0, 0)
            }
            ctxBox.addView(ctxLabel)
            ctxBox.addView(ctxOrig)
            ctxBox.addView(ctxTrans)
            bodyCol.addView(ctxBox)

            // AI Context Analysis button & result
            val aiResultView = TextView(activity).apply {
                visibility = View.GONE
                background = roundedBg(0xFF1B2838.toInt(), activity.dp(12f))
                setPadding(activity.dp(12f), activity.dp(10f), activity.dp(12f), activity.dp(10f))
                setTextColor(0xFFE1F5FE.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = activity.dp(8f) }
            }

            val aiBtn = pillButton(
                context = activity,
                label = "✨ 结合当前台词深度解析用法",
                bgColor = 0xFF213145.toInt(),
                textColor = 0xFF80DEEA.toInt(),
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = activity.dp(10f) }
                setOnClickListener {
                    aiResultView.visibility = View.VISIBLE
                    aiResultView.text = "正在结合当前台词分析语境…"
                    DictionaryService.explainInContextAsync(cleanedWord, contextSentence) { explanation ->
                        aiResultView.text = explanation
                    }
                }
            }
            bodyCol.addView(aiBtn)
            bodyCol.addView(aiResultView)

            // Update ctxTrans when lookup finishes
            DictionaryService.lookupWordAsync(
                rawWord = cleanedWord,
                contextSentence = contextSentence,
                existingSentenceTranslation = existingTranslation,
            ) { res ->
                currentLemma = res.lemma
                currentPhonetic = res.phonetic
                currentAudioUrl = res.audioUrl
                if (res.chineseMeaning.isNotBlank()) currentMeaning = res.chineseMeaning
                if (res.contextTranslation.isNotBlank()) currentSentenceTrans = res.contextTranslation
                isSaved = res.inVocab
                isMastered = res.mastered

                phoneticText.text = buildSubHeader(cleanedWord, currentLemma, currentPhonetic, loading = false)
                meaningView.text = currentMeaning.ifBlank { "暂未获取到中文释义" }
                if (res.englishDefinitions.isNotEmpty()) {
                    engDefsView.text = res.englishDefinitions.joinToString("\n")
                    engDefsView.visibility = View.VISIBLE
                }
                if (currentSentenceTrans.isNotBlank()) {
                    ctxTrans.text = currentSentenceTrans
                    ctxTrans.visibility = View.VISIBLE
                }
            }
        } else {
            DictionaryService.lookupWordAsync(rawWord = cleanedWord) { res ->
                currentLemma = res.lemma
                currentPhonetic = res.phonetic
                currentAudioUrl = res.audioUrl
                if (res.chineseMeaning.isNotBlank()) currentMeaning = res.chineseMeaning
                isSaved = res.inVocab
                isMastered = res.mastered

                phoneticText.text = buildSubHeader(cleanedWord, currentLemma, currentPhonetic, loading = false)
                meaningView.text = currentMeaning.ifBlank { "暂未获取到中文释义" }
                if (res.englishDefinitions.isNotEmpty()) {
                    engDefsView.text = res.englishDefinitions.joinToString("\n")
                    engDefsView.visibility = View.VISIBLE
                }
            }
        }

        scroll.addView(bodyCol)
        rootCard.addView(scroll)

        // Footer action buttons
        val footerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = activity.dp(16f) }
        }

        lateinit var saveBtn: TextView
        lateinit var masterBtn: TextView

        fun refreshActionButtons() {
            if (!isSaved) {
                saveBtn.text = "⭐ 加入生词本"
                saveBtn.background = roundedBg(0xFFFFB300.toInt(), activity.dp(14f))
                saveBtn.setTextColor(0xFF14171F.toInt())
                masterBtn.visibility = View.GONE
            } else {
                saveBtn.text = "🗑 移出生词本"
                saveBtn.background = roundedBg(0xFF37292E.toInt(), activity.dp(14f))
                saveBtn.setTextColor(0xFFFF8A80.toInt())
                masterBtn.visibility = View.VISIBLE
                if (isMastered) {
                    masterBtn.text = "🎓 已掌握 (点此恢复高亮)"
                    masterBtn.background = roundedBg(0xFF1E3A2F.toInt(), activity.dp(14f))
                    masterBtn.setTextColor(0xFF81C784.toInt())
                } else {
                    masterBtn.text = "✓ 标为已掌握"
                    masterBtn.background = roundedBg(0xFF263244.toInt(), activity.dp(14f))
                    masterBtn.setTextColor(0xFFB3E5FC.toInt())
                }
            }
        }

        saveBtn = pillButton(activity, "⭐ 加入生词本", 0xFFFFB300.toInt(), 0xFF14171F.toInt()).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            gravity = Gravity.CENTER
            setOnClickListener {
                if (!isSaved) {
                    PolyglotRuntime.vocab.upsert(
                        word = currentLemma,
                        phonetic = currentPhonetic,
                        meaning = currentMeaning,
                        contextSentence = contextSentence,
                        contextTranslation = currentSentenceTrans,
                        tags = "YouTube收藏",
                        mastered = false,
                    )
                    isSaved = true
                    isMastered = false
                    CaptionHook.refreshAllVisibleRenderers(source = "word_added")
                    Toast.makeText(activity, "已加入生词本：$currentLemma", Toast.LENGTH_SHORT).show()
                } else {
                    PolyglotRuntime.vocab.delete(currentLemma)
                    isSaved = false
                    isMastered = false
                    CaptionHook.refreshAllVisibleRenderers(source = "word_removed")
                    Toast.makeText(activity, "已从生词本移除：$currentLemma", Toast.LENGTH_SHORT).show()
                }
                refreshActionButtons()
            }
        }

        masterBtn = pillButton(activity, "✓ 标为已掌握", 0xFF263244.toInt(), 0xFFB3E5FC.toInt()).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = activity.dp(8f) }
            setOnClickListener {
                isMastered = !isMastered
                PolyglotRuntime.vocab.upsert(
                    word = currentLemma,
                    phonetic = currentPhonetic,
                    meaning = currentMeaning,
                    contextSentence = contextSentence,
                    contextTranslation = currentSentenceTrans,
                    mastered = isMastered,
                )
                CaptionHook.refreshAllVisibleRenderers(source = "word_mastered")
                refreshActionButtons()
            }
        }

        val closeBtn = pillButton(
            context = activity,
            label = if (resumeOnDismiss) "▶ 继续" else "关闭",
            bgColor = 0xFF2B3242.toInt(),
            textColor = Color.WHITE,
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = activity.dp(8f) }
            setOnClickListener { dialog.dismiss() }
        }

        refreshActionButtons()
        footerRow.addView(saveBtn)
        footerRow.addView(masterBtn)
        footerRow.addView(closeBtn)
        rootCard.addView(footerRow)

        dialog.setContentView(rootCard)
        dialog.setOnDismissListener {
            if (activeDialog === dialog) activeDialog = null
            if (resumeOnDismiss) {
                MediaSessionHook.play()
            }
        }

        val dm = activity.resources.displayMetrics
        val targetWidth = (dm.widthPixels * 0.92f).toInt().coerceAtMost(activity.dp(460f))
        dialog.window?.setLayout(targetWidth, WindowManager.LayoutParams.WRAP_CONTENT)
        dialog.window?.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        dialog.window?.attributes = dialog.window?.attributes?.apply {
            y = activity.dp(24f)
        }

        activeDialog = dialog
        dialog.show()
    }

    private fun buildSubHeader(tapped: String, lemma: String, phonetic: String, loading: Boolean): String =
        buildString {
            if (phonetic.isNotBlank()) append(phonetic)
            if (lemma != tapped && lemma.isNotBlank()) {
                if (isNotEmpty()) append("  ·  ")
                append("词根: ").append(lemma)
            }
            if (isEmpty()) {
                append(if (loading) "正在获取音标与词典释义…" else "英文词汇")
            }
        }

    private fun highlightWordInSentence(sentence: String, word: String): CharSequence {
        val sb = SpannableStringBuilder(sentence)
        val regex = Regex("\\b${Regex.escape(word)}\\b", RegexOption.IGNORE_CASE)
        for (m in regex.findAll(sentence)) {
            sb.setSpan(
                ForegroundColorSpan(0xFFFFD54F.toInt()),
                m.range.first,
                m.range.last + 1,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            sb.setSpan(
                StyleSpan(Typeface.BOLD),
                m.range.first,
                m.range.last + 1,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        return sb
    }

    internal fun pillButton(context: Context, label: String, bgColor: Int, textColor: Int): TextView =
        TextView(context).apply {
            text = label
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(bgColor, context.dp(14f))
            setPadding(context.dp(14f), context.dp(9f), context.dp(14f), context.dp(9f))
        }

    internal fun roundedBg(
        fillColor: Int,
        radiusPx: Int,
        strokeColor: Int = 0,
        strokeWidth: Int = 0,
    ): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx.toFloat()
            setColor(fillColor)
            if (strokeWidth > 0) {
                setStroke(strokeWidth, strokeColor)
            }
        }

    internal fun Context.dp(value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics).toInt()
}
