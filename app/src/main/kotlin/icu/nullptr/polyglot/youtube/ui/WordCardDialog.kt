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
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.ui.UiIcons
import icu.nullptr.polyglot.ui.UiKit
import icu.nullptr.polyglot.vocab.BuiltInLexicon
import icu.nullptr.polyglot.vocab.DictionaryService
import icu.nullptr.polyglot.vocab.EnglishLemmatizer
import icu.nullptr.polyglot.vocab.IeltsSynonymBank
import icu.nullptr.polyglot.vocab.VocabEntry
import icu.nullptr.polyglot.youtube.CaptionHook
import icu.nullptr.polyglot.youtube.MediaSessionHook

object WordCardDialog {
    private var activeDialog: Dialog? = null

    fun dismissActive() {
        runCatching { activeDialog?.dismiss() }
        activeDialog = null
    }

    fun show(
        activity: Activity,
        rawWord: String,
        contextSentence: String,
        existingTranslation: String,
        resumeOnDismiss: Boolean,
        videoId: String = "",
        videoTitle: String = "",
        videoTimestampMs: Long = 0L,
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        runCatching { activeDialog?.dismiss() }

        val cleanedWord = VocabEntry.normalizeWord(rawWord)
        val initialLemma = EnglishLemmatizer.primaryLemma(cleanedWord)
        val initialSaved = PolyglotRuntime.vocab.findActive(cleanedWord)

        val p = UiKit.DARK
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
            background = roundedBg(
                fillColor = 0xF7131317.toInt(),
                radiusPx = activity.dp(24f),
                strokeColor = p.strokeSubtle,
                strokeWidth = activity.dp(1f),
            )
            setPadding(activity.dp(20f), activity.dp(12f), activity.dp(20f), activity.dp(18f))
        }
        rootCard.addView(UiKit.sheetHandle(activity, p))

        // Top Header: Large Serif Headword + Entire Title Area Clickable to Pronounce + Close/Resume
        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }

        val wordColumn = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.clearRipple(activity.dp(12f), p.ripple)
            setPadding(activity.dp(2f), 0, activity.dp(6f), activity.dp(2f))
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = activity.dp(10f)
            }
            setOnClickListener {
                DictionaryService.speakWord(activity, currentLemma, currentAudioUrl)
            }
        }

        val wordTitleRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val wordTitle = TextView(activity).apply {
            text = cleanedWord
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }
        val speakPill = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            val sz = activity.dp(32f)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                marginStart = activity.dp(10f)
            }
            background = roundedBg(p.accentSoft, sz / 2)
            addView(
                UiIcons.imageView(activity, UiIcons.Icon.VOLUME, p.accentText, 16f, 2f).apply {
                    layoutParams = LinearLayout.LayoutParams(activity.dp(16f), activity.dp(16f))
                },
            )
        }
        wordTitleRow.addView(wordTitle)
        wordTitleRow.addView(speakPill)

        val phoneticText = TextView(activity).apply {
            text = buildSubHeader(cleanedWord, currentLemma, currentPhonetic, loading = true)
            setTextColor(p.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, activity.dp(4f), 0, 0)
        }
        wordColumn.addView(wordTitleRow)
        wordColumn.addView(phoneticText)

        val closeBtn = UiKit.iconCircleButton(
            context = activity,
            icon = if (resumeOnDismiss) UiIcons.Icon.PLAY else UiIcons.Icon.CLOSE,
            iconColor = if (resumeOnDismiss) p.accentText else p.textSecondary,
            bgColor = p.bgElevated,
            sizeDp = 38f,
            iconSizeDp = 16.5f,
            rippleColor = p.ripple,
        ) {
            dialog.dismiss()
        }

        headerRow.addView(wordColumn)
        headerRow.addView(closeBtn)
        rootCard.addView(headerRow)

        // Scrollable Body
        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = activity.dp(13f)
            }
        }
        val bodyCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Definition Block
        val meaningBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(p.bgElevated, activity.dp(14f), p.strokeSubtle, activity.dp(1f))
            setPadding(activity.dp(14f), activity.dp(12f), activity.dp(14f), activity.dp(12f))
        }
        val meaningView = TextView(activity).apply {
            text = currentMeaning.ifBlank { "正在查询释义…" }
            setTextColor(p.accentText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.DEFAULT_BOLD
            setLineSpacing(0f, 1.2f)
        }
        val engDefsView = TextView(activity).apply {
            visibility = View.GONE
            setTextColor(p.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setLineSpacing(0f, 1.22f)
            setPadding(0, activity.dp(6f), 0, 0)
        }
        meaningBox.addView(meaningView)
        meaningBox.addView(engDefsView)
        bodyCol.addView(meaningBox)

        // IELTS Band 7+ Writing / Speaking Synonym Upgrades Slot
        val synonymSlot = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = activity.dp(9f) }
        }
        bodyCol.addView(synonymSlot)

        fun renderIeltsSynonyms(targetWord: String) {
            synonymSlot.removeAllViews()
            val group = IeltsSynonymBank.lookupUpgrades(targetWord)
                ?: IeltsSynonymBank.lookupUpgrades(cleanedWord)
            if (group != null) {
                synonymSlot.visibility = View.VISIBLE
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = roundedBg(0xFF1A1710.toInt(), activity.dp(14f), 0x42E5A93B, activity.dp(1f))
                    setPadding(activity.dp(13f), activity.dp(10f), activity.dp(11f), activity.dp(10f))
                }
                val titleBar = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 0, 0, activity.dp(6f))
                    addView(UiIcons.imageView(activity, UiIcons.Icon.SPARKLES, p.accentText, 13.5f, 2f).apply {
                        layoutParams = LinearLayout.LayoutParams(activity.dp(13.5f), activity.dp(13.5f)).apply {
                            marginEnd = activity.dp(6f)
                        }
                    })
                    addView(TextView(activity).apply {
                        text = "雅思 7+ ${group.category}高分替换"
                        setTextColor(p.accentText)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        typeface = Typeface.DEFAULT_BOLD
                    })
                }
                card.addView(titleBar)

                group.upgrades.forEachIndexed { idx, up ->
                    var added = PolyglotRuntime.vocab.findActive(up.word) != null
                    val itemRow = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, activity.dp(4.5f), 0, activity.dp(4.5f))
                    }
                    val textCol = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = activity.dp(8f)
                        }
                        addView(
                            LinearLayout(activity).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                addView(TextView(activity).apply {
                                    text = up.word
                                    setTextColor(p.textPrimary)
                                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.2f)
                                    typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                                })
                                addView(TextView(activity).apply {
                                    text = up.bandTag
                                    setTextColor(p.accentText)
                                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f)
                                    typeface = Typeface.DEFAULT_BOLD
                                    background = roundedBg(p.accentSoft, activity.dp(6f))
                                    setPadding(activity.dp(5f), activity.dp(1f), activity.dp(5f), activity.dp(1f))
                                    layoutParams = LinearLayout.LayoutParams(
                                        ViewGroup.LayoutParams.WRAP_CONTENT,
                                        ViewGroup.LayoutParams.WRAP_CONTENT,
                                    ).apply { marginStart = activity.dp(6f) }
                                })
                            },
                        )
                        addView(TextView(activity).apply {
                            text = up.meaning
                            setTextColor(p.textSecondary)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            setPadding(0, activity.dp(1.5f), 0, 0)
                        })
                    }
                    textCol.setOnClickListener { DictionaryService.speakWord(activity, up.word) }

                    lateinit var addPill: TextView
                    fun refreshPill() {
                        addPill.text = if (added) "已收" else "+ 收藏"
                        addPill.setTextColor(if (added) p.success else p.accentText)
                        addPill.background = UiKit.ripple(
                            fillColor = if (added) p.successSoft else p.accentSoft,
                            radiusPx = activity.dp(9f),
                            rippleColor = p.ripple,
                        )
                    }
                    addPill = TextView(activity).apply {
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
                        typeface = Typeface.DEFAULT_BOLD
                        setPadding(activity.dp(9f), activity.dp(4.5f), activity.dp(9f), activity.dp(4.5f))
                        setOnClickListener {
                            if (added) return@setOnClickListener
                            val builtIn = BuiltInLexicon.lookup(up.word)
                            PolyglotRuntime.vocab.upsert(
                                word = up.word,
                                phonetic = builtIn?.phonetic.orEmpty(),
                                meaning = builtIn?.meaning?.ifBlank { up.meaning } ?: up.meaning,
                                contextSentence = contextSentence,
                                contextTranslation = currentSentenceTrans,
                                tags = "雅思, 写作替换",
                                mastered = false,
                                videoId = videoId,
                                videoTitle = videoTitle,
                                videoTimestampMs = videoTimestampMs,
                            )
                            added = true
                            refreshPill()
                            CaptionHook.refreshAllVisibleRenderers(source = "synonym_added")
                        }
                    }
                    refreshPill()

                    itemRow.addView(textCol)
                    itemRow.addView(addPill)
                    card.addView(itemRow)
                    if (idx < group.upgrades.lastIndex) {
                        card.addView(UiKit.divider(activity, p = p))
                    }
                }
                synonymSlot.addView(card)
            } else {
                val upgradedFrom = IeltsSynonymBank.lookupUpgradedFrom(targetWord)
                    .ifEmpty { IeltsSynonymBank.lookupUpgradedFrom(cleanedWord) }
                if (upgradedFrom.isNotEmpty()) {
                    synonymSlot.visibility = View.VISIBLE
                    synonymSlot.addView(TextView(activity).apply {
                        text = "✨ 雅思 7+ 高分表达 · 写作/口语中可替代：${upgradedFrom.joinToString(" / ")}"
                        setTextColor(p.success)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        typeface = Typeface.DEFAULT_BOLD
                        background = roundedBg(p.successSoft, activity.dp(11f), 0x384ADE80, activity.dp(1f))
                        setPadding(activity.dp(12f), activity.dp(8f), activity.dp(12f), activity.dp(8f))
                    })
                } else {
                    synonymSlot.visibility = View.GONE
                }
            }
        }
        renderIeltsSynonyms(currentLemma)

        lateinit var rebuildFooter: () -> Unit

        fun applyLookupResult(res: DictionaryService.WordLookupResult, ctxTransView: TextView?) {
            if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return
            currentLemma = res.lemma
            if (res.phonetic.isNotBlank()) currentPhonetic = res.phonetic
            if (res.audioUrl.isNotBlank()) currentAudioUrl = res.audioUrl
            if (res.chineseMeaning.isNotBlank()) currentMeaning = res.chineseMeaning
            if (res.contextTranslation.isNotBlank()) currentSentenceTrans = res.contextTranslation

            // Check live repository state on UI thread so fast user clicks on "+ 加入生词本" aren't overwritten!
            val liveSaved = PolyglotRuntime.vocab.findActive(currentLemma)
                ?: PolyglotRuntime.vocab.findActive(cleanedWord)
            if (liveSaved != null) {
                currentLemma = liveSaved.word
                isSaved = true
                isMastered = liveSaved.mastered
                // If user clicked "+ 加入生词本" before dictionary finished, enrich blank fields automatically
                if ((liveSaved.phonetic.isBlank() && currentPhonetic.isNotBlank()) ||
                    (liveSaved.meaning.isBlank() && currentMeaning.isNotBlank())
                ) {
                    PolyglotRuntime.vocab.upsert(
                        word = currentLemma,
                        phonetic = currentPhonetic,
                        meaning = currentMeaning,
                        contextSentence = contextSentence,
                        contextTranslation = currentSentenceTrans,
                        videoId = videoId,
                        videoTitle = videoTitle,
                        videoTimestampMs = videoTimestampMs,
                    )
                    CaptionHook.refreshAllVisibleRenderers(source = "word_enriched")
                }
            } else {
                isSaved = false
                isMastered = false
            }

            phoneticText.text = buildSubHeader(cleanedWord, currentLemma, currentPhonetic, loading = false)
            meaningView.text = currentMeaning.ifBlank { "暂未获取到中文释义" }
            if (res.englishDefinitions.isNotEmpty()) {
                engDefsView.text = res.englishDefinitions.joinToString("\n")
                engDefsView.visibility = View.VISIBLE
            }
            if (ctxTransView != null && currentSentenceTrans.isNotBlank()) {
                ctxTransView.text = currentSentenceTrans
                ctxTransView.visibility = View.VISIBLE
            }
            renderIeltsSynonyms(currentLemma)
            rebuildFooter()
        }

        // Context Sentence Blockquote
        if (contextSentence.isNotBlank()) {
            val ctxOuter = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                background = roundedBg(p.bgSurface, activity.dp(14f), p.strokeSubtle, activity.dp(1f))
                setPadding(activity.dp(12f), activity.dp(10f), activity.dp(13f), activity.dp(10f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = activity.dp(10f) }
            }
            val quoteBar = View(activity).apply {
                background = roundedBg(p.accent, activity.dp(2f))
                layoutParams = LinearLayout.LayoutParams(activity.dp(3f), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                    marginEnd = activity.dp(10f)
                }
            }
            val ctxCol = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val ctxOrig = TextView(activity).apply {
                text = highlightWordInSentence(contextSentence, cleanedWord)
                setTextColor(p.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.8f)
                setLineSpacing(0f, 1.22f)
            }
            val ctxTrans = TextView(activity).apply {
                text = currentSentenceTrans
                visibility = if (currentSentenceTrans.isNotBlank()) View.VISIBLE else View.GONE
                setTextColor(p.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setLineSpacing(0f, 1.18f)
                setPadding(0, activity.dp(4f), 0, 0)
            }
            ctxCol.addView(ctxOrig)
            ctxCol.addView(ctxTrans)
            ctxOuter.addView(quoteBar)
            ctxOuter.addView(ctxCol)
            bodyCol.addView(ctxOuter)

            // AI Context Grammar Analysis Chip & Output
            val aiResultView = TextView(activity).apply {
                visibility = View.GONE
                background = roundedBg(0xFF1C1A15.toInt(), activity.dp(13f), 0x30E5A93B, activity.dp(1f))
                setPadding(activity.dp(13f), activity.dp(10f), activity.dp(13f), activity.dp(10f))
                setTextColor(p.textBody)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
                setLineSpacing(0f, 1.25f)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = activity.dp(8f) }
            }

            val aiBtn = UiKit.button(
                context = activity,
                label = "AI 语境解析",
                bgColor = p.bgElevated,
                textColor = p.accentText,
                icon = UiIcons.Icon.SPARKLES,
                strokeColor = p.strokeSubtle,
                compact = true,
                rippleColor = p.ripple,
            ) {
                aiResultView.visibility = View.VISIBLE
                aiResultView.text = "正在结合当前台词拆解用法…"
                DictionaryService.explainInContextAsync(cleanedWord, contextSentence) { explanation ->
                    if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return@explainInContextAsync
                    aiResultView.text = explanation
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = activity.dp(9f) }
            }
            bodyCol.addView(aiBtn)
            bodyCol.addView(aiResultView)

            DictionaryService.lookupWordAsync(
                rawWord = cleanedWord,
                contextSentence = contextSentence,
                existingSentenceTranslation = existingTranslation,
            ) { res ->
                applyLookupResult(res, ctxTrans)
            }
        } else {
            DictionaryService.lookupWordAsync(rawWord = cleanedWord) { res ->
                applyLookupResult(res, null)
            }
        }

        scroll.addView(bodyCol)
        rootCard.addView(scroll)

        // Clean Non-Overflowing Footer Action Row (silent inline state feedback, no noisy Toasts)
        val footerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = activity.dp(15f) }
        }

        rebuildFooter = {
            footerRow.removeAllViews()
            if (!isSaved) {
                val addBtn = UiKit.button(
                    context = activity,
                    label = "加入生词本",
                    bgColor = p.accent,
                    textColor = p.accentOnFill,
                    icon = UiIcons.Icon.PLUS,
                    rippleColor = p.ripple,
                ) {
                    PolyglotRuntime.vocab.upsert(
                        word = currentLemma,
                        phonetic = currentPhonetic,
                        meaning = currentMeaning,
                        contextSentence = contextSentence,
                        contextTranslation = currentSentenceTrans,
                        tags = "YouTube收藏",
                        mastered = false,
                        videoId = videoId,
                        videoTitle = videoTitle,
                        videoTimestampMs = videoTimestampMs,
                    )
                    isSaved = true
                    isMastered = false
                    CaptionHook.refreshAllVisibleRenderers(source = "word_added")
                    rebuildFooter()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                footerRow.addView(addBtn)
            } else {
                val masterToggle = UiKit.button(
                    context = activity,
                    label = if (isMastered) "已掌握 · 恢复高亮" else "标为已掌握",
                    bgColor = if (isMastered) p.successSoft else p.bgElevated,
                    textColor = if (isMastered) p.success else p.accentText,
                    icon = UiIcons.Icon.CHECK_CIRCLE,
                    strokeColor = if (isMastered) 0x384ADE80 else p.strokeSubtle,
                    rippleColor = p.ripple,
                ) {
                    isMastered = !isMastered
                    PolyglotRuntime.vocab.upsert(
                        word = currentLemma,
                        phonetic = currentPhonetic,
                        meaning = currentMeaning,
                        contextSentence = contextSentence,
                        contextTranslation = currentSentenceTrans,
                        mastered = isMastered,
                        videoId = videoId,
                        videoTitle = videoTitle,
                        videoTimestampMs = videoTimestampMs,
                    )
                    CaptionHook.refreshAllVisibleRenderers(source = "word_mastered")
                    rebuildFooter()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = activity.dp(8f)
                    }
                }

                val removeBtn = UiKit.button(
                    context = activity,
                    label = "移出",
                    bgColor = p.dangerSoft,
                    textColor = p.danger,
                    icon = UiIcons.Icon.TRASH,
                    rippleColor = p.ripple,
                ) {
                    PolyglotRuntime.vocab.delete(currentLemma)
                    isSaved = false
                    isMastered = false
                    CaptionHook.refreshAllVisibleRenderers(source = "word_removed")
                    rebuildFooter()
                }

                footerRow.addView(masterToggle)
                footerRow.addView(removeBtn)
            }
        }

        rebuildFooter()
        rootCard.addView(footerRow)

        dialog.setContentView(rootCard)
        dialog.setOnDismissListener {
            if (activeDialog === dialog) activeDialog = null
            if (resumeOnDismiss) {
                MediaSessionHook.play()
            }
        }

        val dm = activity.resources.displayMetrics
        val targetWidth = (dm.widthPixels * 0.94f).toInt().coerceAtMost(activity.dp(470f))
        dialog.window?.setLayout(targetWidth, WindowManager.LayoutParams.WRAP_CONTENT)
        dialog.window?.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        dialog.window?.setDimAmount(0.55f)
        dialog.window?.attributes = dialog.window?.attributes?.apply {
            y = activity.dp(16f)
        }

        activeDialog = dialog
        dialog.show()
    }

    private fun buildSubHeader(tapped: String, lemma: String, phonetic: String, loading: Boolean): String =
        buildString {
            if (phonetic.isNotBlank()) append(phonetic)
            if (lemma != tapped && lemma.isNotBlank()) {
                if (isNotEmpty()) append("  ·  ")
                append("原型: ").append(lemma)
            }
            if (isEmpty()) {
                append(if (loading) "正在获取音标与释义…" else "英文词汇")
            }
        }

    private fun highlightWordInSentence(sentence: String, word: String): CharSequence {
        val sb = SpannableStringBuilder(sentence)
        val color = PolyglotRuntime.config.highlightColorInt()
        val regex = Regex("\\b${Regex.escape(word)}\\b", RegexOption.IGNORE_CASE)
        for (m in regex.findAll(sentence)) {
            sb.setSpan(
                ForegroundColorSpan(color),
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            background = UiKit.ripple(bgColor, context.dp(13f), rippleColor = UiKit.DARK.ripple)
            setPadding(context.dp(13f), context.dp(8.5f), context.dp(13f), context.dp(8.5f))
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
