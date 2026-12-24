package icu.nullptr.polyglot.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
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
import icu.nullptr.polyglot.ui.UiKit.dp
import icu.nullptr.polyglot.ui.UiKit.setButtonLabel
import icu.nullptr.polyglot.vocab.DictionaryService
import icu.nullptr.polyglot.vocab.VocabEntry
import icu.nullptr.polyglot.vocab.VocabTestEngine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Interactive 2-5 minute adaptive vocabulary size & IELTS diagnostic test UI.
 */
object VocabTestDialog {
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    fun show(activity: Activity, onVocabUpdated: () -> Unit) {
        if (activity.isFinishing || activity.isDestroyed) return

        val p = UiKit.palette(activity)
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val outer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.rounded(p.bgSheet, activity.dp(24f), p.strokeSubtle, activity.dp(1f))
            setPadding(activity.dp(20f), activity.dp(12f), activity.dp(20f), activity.dp(20f))
        }
        outer.addView(UiKit.sheetHandle(activity, p))

        // Header
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleView = TextView(activity).apply {
            text = "词汇量与雅思水平测试"
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val stepBadge = TextView(activity).apply {
            visibility = View.GONE
            setTextColor(p.accentText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            background = UiKit.rounded(p.accentSoft, activity.dp(9f))
            setPadding(activity.dp(9f), activity.dp(4f), activity.dp(9f), activity.dp(4f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = activity.dp(8f)
            }
        }
        header.addView(titleView)
        header.addView(stepBadge)
        header.addView(
            UiKit.iconCircleButton(activity, UiIcons.Icon.CLOSE, p.textSecondary, p.bgElevated, 34f, 15f, p.ripple) {
                dialog.dismiss()
            },
        )
        outer.addView(header)

        val bodySlot = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = activity.dp(12f)
            }
        }
        outer.addView(bodySlot)

        var session: VocabTestEngine.AdaptiveSession? = null
        var lockedAnswer = false
        var pendingAdvance: Runnable? = null

        fun clearPendingAdvance() {
            pendingAdvance?.let { mainHandler.removeCallbacks(it) }
            pendingAdvance = null
        }

        lateinit var showIntro: () -> Unit
        lateinit var showNextQuestion: () -> Unit
        lateinit var showReport: (VocabTestEngine.TestReport) -> Unit

        showIntro = {
            clearPendingAdvance()
            titleView.text = "词汇量与雅思水平测试"
            stepBadge.visibility = View.GONE
            bodySlot.removeAllViews()

            bodySlot.addView(TextView(activity).apply {
                text = "采用 6 梯度自适应出题（基础核心 → 四六级 → 雅思核心 → 雅思高分 → 学术高阶），2–5 分钟即可估算词汇量与雅思词汇段位，并自动定位你不认识的生词。"
                setTextColor(p.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.2f)
                setLineSpacing(0f, 1.3f)
                setPadding(0, 0, 0, activity.dp(14f))
            })

            fun modeCard(mode: VocabTestEngine.TestMode, desc: String, primary: Boolean): LinearLayout =
                LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiKit.ripple(
                        fillColor = if (primary) p.accentSoft else p.bgElevated,
                        radiusPx = activity.dp(16f),
                        strokeColor = if (primary) p.accent else p.strokeSubtle,
                        strokeWidth = activity.dp(1f),
                        rippleColor = p.ripple,
                    )
                    setPadding(activity.dp(15f), activity.dp(14f), activity.dp(14f), activity.dp(14f))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = activity.dp(10f)
                    }
                    addView(
                        LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                marginEnd = activity.dp(10f)
                            }
                            addView(TextView(activity).apply {
                                text = "${mode.label}  ·  ${mode.durationHint}"
                                setTextColor(if (primary) p.accentText else p.textPrimary)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                                typeface = Typeface.DEFAULT_BOLD
                            })
                            addView(TextView(activity).apply {
                                text = desc
                                setTextColor(p.textSecondary)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                                setPadding(0, activity.dp(3f), 0, 0)
                            })
                        },
                    )
                    addView(
                        UiIcons.imageView(activity, UiIcons.Icon.CHEVRON_RIGHT, if (primary) p.accentText else p.textMuted, 17f, 2f).apply {
                            layoutParams = LinearLayout.LayoutParams(activity.dp(17f), activity.dp(17f))
                        },
                    )
                    setOnClickListener {
                        val s = VocabTestEngine.createSession(mode)
                        session = s
                        lockedAnswer = false
                        showNextQuestion()
                    }
                }

            bodySlot.addView(modeCard(VocabTestEngine.TestMode.QUICK, "快速摸底，定位薄弱梯度与生词盲区", primary = true))
            bodySlot.addView(modeCard(VocabTestEngine.TestMode.STANDARD, "采样更充分，雅思词汇段位估算更精准", primary = false))

            val history = VocabTestEngine.loadHistory()
            if (history.isNotEmpty()) {
                bodySlot.addView(UiKit.sectionHeader(activity, "最近测验记录", topMarginDp = 10f, p = p))
                val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                for (item in history.take(4)) {
                    bodySlot.addView(
                        LinearLayout(activity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            background = UiKit.rounded(p.bgInput, activity.dp(11f))
                            setPadding(activity.dp(12f), activity.dp(9f), activity.dp(12f), activity.dp(9f))
                            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                bottomMargin = activity.dp(6f)
                            }
                            addView(TextView(activity).apply {
                                text = "约 ${item.estimatedVocabSize} 词 · ${item.ieltsBandEstimate} (${item.cefrLevel})"
                                setTextColor(p.textPrimary)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                                typeface = Typeface.DEFAULT_BOLD
                                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                            })
                            addView(TextView(activity).apply {
                                text = fmt.format(Date(item.timestamp))
                                setTextColor(p.textMuted)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            })
                        },
                    )
                }
            }
        }

        showNextQuestion = {
            clearPendingAdvance()
            val s = session
            val q = s?.nextQuestion()
            if (s == null || q == null) {
                if (s != null) {
                    val report = s.buildReport()
                    if (report.totalQuestions <= 0) {
                        Toast.makeText(activity, "测试题库加载失败，请重试", Toast.LENGTH_SHORT).show()
                        showIntro()
                    } else {
                        VocabTestEngine.saveHistory(report)
                        showReport(report)
                    }
                }
            } else {
                lockedAnswer = false
                titleView.text = s.mode.label
                stepBadge.visibility = View.VISIBLE
                stepBadge.text = "${q.index + 1} / ${q.totalQuestions}"
                bodySlot.removeAllViews()

                // Progress bar
                val ratio = ((q.index + 1).toFloat() / q.totalQuestions.toFloat()).coerceIn(0.03f, 1f)
                bodySlot.addView(
                    LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        background = UiKit.rounded(p.bgElevated, activity.dp(2f))
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dp(3.5f)).apply {
                            bottomMargin = activity.dp(14f)
                        }
                        addView(View(activity).apply {
                            background = UiKit.rounded(p.accent, activity.dp(2f))
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, ratio)
                        })
                        addView(View(activity).apply {
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, (1f - ratio).coerceAtLeast(0.001f))
                        })
                    },
                )

                // Word prompt card
                val promptCard = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    background = UiKit.rounded(p.bgElevated, activity.dp(16f), p.strokeSubtle, activity.dp(1f))
                    setPadding(activity.dp(16f), activity.dp(18f), activity.dp(16f), activity.dp(16f))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = activity.dp(12f)
                    }
                    setOnClickListener { DictionaryService.speakWord(activity, q.target.word) }
                }
                promptCard.addView(TextView(activity).apply {
                    text = "梯度 ${q.target.band} / 6"
                    gravity = Gravity.CENTER
                    setTextColor(p.textMuted)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                })
                val headRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    setPadding(0, activity.dp(6f), 0, activity.dp(4f))
                }
                headRow.addView(TextView(activity).apply {
                    text = q.target.word
                    setTextColor(p.textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 27f)
                    typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                })
                headRow.addView(
                    UiKit.iconCircleButton(activity, UiIcons.Icon.VOLUME, p.accentText, p.accentSoft, 32f, 15f, p.ripple) {
                        DictionaryService.speakWord(activity, q.target.word)
                    }.apply {
                        (layoutParams as LinearLayout.LayoutParams).marginStart = activity.dp(10f)
                    },
                )
                promptCard.addView(headRow)
                if (q.target.phonetic.isNotBlank()) {
                    promptCard.addView(TextView(activity).apply {
                        text = q.target.phonetic
                        gravity = Gravity.CENTER
                        setTextColor(p.textSecondary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    })
                }
                bodySlot.addView(promptCard)

                // 4 Options
                val optionViews = ArrayList<TextView>(4)
                fun handleChoice(chosenIdx: Int) {
                    if (lockedAnswer) return
                    lockedAnswer = true
                    val correct = s.submitAnswer(chosenIdx)
                    optionViews.forEachIndexed { idx, tv ->
                        when {
                            idx == q.correctIndex -> {
                                tv.background = UiKit.rounded(p.successSoft, activity.dp(13f), p.success, activity.dp(1.2f))
                                tv.setTextColor(p.success)
                            }
                            idx == chosenIdx && !correct -> {
                                tv.background = UiKit.rounded(p.dangerSoft, activity.dp(13f), p.danger, activity.dp(1.2f))
                                tv.setTextColor(p.danger)
                            }
                        }
                    }
                    val nextRun = Runnable {
                        pendingAdvance = null
                        if (dialog.isShowing && !activity.isFinishing && !activity.isDestroyed) {
                            showNextQuestion()
                        }
                    }
                    pendingAdvance = nextRun
                    mainHandler.postDelayed(nextRun, if (correct) 260L else 620L)
                }

                q.options.forEachIndexed { idx, optLabel ->
                    val optView = TextView(activity).apply {
                        text = optLabel
                        setTextColor(p.textPrimary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.2f)
                        setLineSpacing(0f, 1.18f)
                        background = UiKit.ripple(p.bgInput, activity.dp(13f), p.strokeSubtle, activity.dp(1f), p.ripple)
                        setPadding(activity.dp(14f), activity.dp(12.5f), activity.dp(14f), activity.dp(12.5f))
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = activity.dp(8f)
                        }
                        setOnClickListener { handleChoice(idx) }
                    }
                    optionViews += optView
                    bodySlot.addView(optView)
                }

                // Explicit "Don't know" button (prevents random guessing inflation)
                bodySlot.addView(
                    UiKit.button(
                        context = activity,
                        label = "不认识（记入盲区词单）",
                        bgColor = p.bgElevated,
                        textColor = p.textSecondary,
                        strokeColor = p.strokeSubtle,
                        rippleColor = p.ripple,
                    ) {
                        handleChoice(-1)
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            topMargin = activity.dp(4f)
                        }
                    },
                )
            }
        }

        showReport = { report ->
            titleView.text = "词汇诊断报告"
            stepBadge.visibility = View.VISIBLE
            stepBadge.text = report.cefrLevel
            bodySlot.removeAllViews()

            // Hero estimate card
            val hero = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = UiKit.rounded(p.accentSoft, activity.dp(18f), p.accent, activity.dp(1f))
                setPadding(activity.dp(16f), activity.dp(18f), activity.dp(16f), activity.dp(16f))
            }
            hero.addView(TextView(activity).apply {
                text = "预估当前词汇量"
                setTextColor(p.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            })
            hero.addView(TextView(activity).apply {
                text = "约 ${report.estimatedVocabSize} 词"
                setTextColor(p.accentText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, activity.dp(2f), 0, activity.dp(4f))
            })
            hero.addView(TextView(activity).apply {
                text = "${report.ieltsBandEstimate}  ·  CEFR ${report.cefrLevel}  ·  答对 ${report.correctCount}/${report.totalQuestions}"
                setTextColor(p.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
            })
            bodySlot.addView(hero)

            // 6-Band Mastery Bars
            bodySlot.addView(UiKit.sectionHeader(activity, "各难度梯度掌握度", topMarginDp = 14f, p = p))
            for (bs in report.bandStats) {
                val pct = (bs.estimatedRate * 100.0).toInt().coerceIn(0, 100)
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = activity.dp(8f)
                    }
                }
                val top = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(TextView(activity).apply {
                        text = bs.label
                        setTextColor(p.textBody)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    addView(TextView(activity).apply {
                        val detail = if (bs.total > 0) "$pct% (${bs.correct}/${bs.total})" else "估算 $pct%"
                        text = detail
                        setTextColor(if (pct >= 70) p.success else if (pct >= 40) p.accentText else p.textMuted)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
                        typeface = Typeface.DEFAULT_BOLD
                    })
                }
                val track = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    background = UiKit.rounded(p.bgElevated, activity.dp(3f))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dp(5f)).apply {
                        topMargin = activity.dp(4f)
                    }
                    val w = (pct / 100f).coerceIn(0.01f, 1f)
                    addView(View(activity).apply {
                        background = UiKit.rounded(if (pct >= 70) p.success else p.accent, activity.dp(3f))
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, w)
                    })
                    addView(View(activity).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, (1f - w).coerceAtLeast(0.001f))
                    })
                }
                row.addView(top)
                row.addView(track)
                bodySlot.addView(row)
            }

            // Unknown words list & one-tap actions
            if (report.unknownWords.isNotEmpty()) {
                bodySlot.addView(UiKit.sectionHeader(activity, "本次不认识的单词（${report.unknownWords.size} 词）", topMarginDp = 12f, p = p))
                val previewBox = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = UiKit.rounded(p.bgInput, activity.dp(13f), p.strokeSubtle, activity.dp(1f))
                    setPadding(activity.dp(12f), activity.dp(8f), activity.dp(12f), activity.dp(8f))
                }
                for (w in report.unknownWords.take(15)) {
                    previewBox.addView(
                        LinearLayout(activity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(0, activity.dp(4.5f), 0, activity.dp(4.5f))
                            addView(TextView(activity).apply {
                                text = w.word
                                setTextColor(p.textPrimary)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                    marginEnd = activity.dp(8f)
                                }
                            })
                            addView(TextView(activity).apply {
                                text = w.meaning
                                setTextColor(p.textSecondary)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                                maxLines = 1
                                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                            })
                        },
                    )
                }
                if (report.unknownWords.size > 15) {
                    previewBox.addView(TextView(activity).apply {
                        text = "…另有 ${report.unknownWords.size - 15} 个词（一键导入时将全部加入）"
                        setTextColor(p.textMuted)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setPadding(0, activity.dp(4f), 0, 0)
                    })
                }
                bodySlot.addView(previewBox)

                var addedUnknown = false
                lateinit var addUnknownBtn: LinearLayout
                addUnknownBtn = UiKit.button(
                    context = activity,
                    label = "将 ${report.unknownWords.size} 个不认识的词加入生词本",
                    bgColor = p.accent,
                    textColor = p.accentOnFill,
                    icon = UiIcons.Icon.PLUS,
                    rippleColor = p.ripple,
                ) {
                    if (addedUnknown) return@button
                    addedUnknown = true
                    val now = System.currentTimeMillis()
                    val entries = report.unknownWords.map { tw ->
                        val tag = if (tw.band >= 4) "词汇测试, 雅思" else "词汇测试"
                        VocabEntry(
                            word = tw.word,
                            phonetic = tw.phonetic,
                            meaning = tw.meaning,
                            tags = tag,
                            mastered = false,
                            proficiency = 0,
                            addedAt = now,
                            updatedAt = now,
                        )
                    }
                    val stats = PolyglotRuntime.vocab.mergeEntries(entries, preferIncomingFieldsWhenBlankOnly = true)
                    // If any missed word was previously marked Mastered, demote it back to Learning so SRS schedules it!
                    for (tw in report.unknownWords) {
                        if (PolyglotRuntime.vocab.findActive(tw.word)?.mastered == true) {
                            PolyglotRuntime.vocab.upsert(word = tw.word, mastered = false)
                        }
                    }
                    addUnknownBtn.isEnabled = false
                    addUnknownBtn.alpha = 0.65f
                    addUnknownBtn.setButtonLabel("已加入生词本 ✓")
                    Toast.makeText(activity, "已加入生词本：新增 ${stats.added} 词，更新 ${stats.updated} 词", Toast.LENGTH_LONG).show()
                    onVocabUpdated()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = activity.dp(12f)
                    }
                }
                bodySlot.addView(addUnknownBtn)
            }

            // Optional button: mark answered-right words as Mastered
            if (report.knownWords.isNotEmpty()) {
                var markedMastered = false
                lateinit var markMasterBtn: LinearLayout
                markMasterBtn = UiKit.button(
                    context = activity,
                    label = "将答对的 ${report.knownWords.size} 词标为「已掌握」",
                    bgColor = p.successSoft,
                    textColor = p.success,
                    icon = UiIcons.Icon.CHECK_CIRCLE,
                    compact = true,
                    rippleColor = p.ripple,
                ) {
                    if (markedMastered) return@button
                    markedMastered = true
                    val now = System.currentTimeMillis()
                    val masteredEntries = report.knownWords.map { tw ->
                        val tag = if (tw.band >= 4) "词汇测试, 雅思" else "词汇测试"
                        VocabEntry(
                            word = tw.word,
                            phonetic = tw.phonetic,
                            meaning = tw.meaning,
                            tags = tag,
                            mastered = true,
                            proficiency = 100,
                            addedAt = now,
                            updatedAt = now,
                        )
                    }
                    PolyglotRuntime.vocab.mergeEntries(masteredEntries, preferIncomingFieldsWhenBlankOnly = true)
                    markMasterBtn.isEnabled = false
                    markMasterBtn.alpha = 0.65f
                    markMasterBtn.setButtonLabel("已标为「已掌握」✓")
                    Toast.makeText(activity, "已将 ${report.knownWords.size} 个词标为已掌握", Toast.LENGTH_SHORT).show()
                    onVocabUpdated()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = activity.dp(8f)
                    }
                }
                bodySlot.addView(markMasterBtn)
            }

            // Retry / Close row
            val footer = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = activity.dp(10f)
                }
            }
            footer.addView(
                UiKit.button(activity, "重新测试", p.bgElevated, p.textPrimary, compact = true, rippleColor = p.ripple) {
                    showIntro()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = activity.dp(8f)
                    }
                },
            )
            footer.addView(
                UiKit.button(activity, "完成", p.bgElevated, p.textSecondary, compact = true, rippleColor = p.ripple) {
                    dialog.dismiss()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                },
            )
            bodySlot.addView(footer)
        }

        showIntro()

        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(outer)
        }
        dialog.setContentView(scroll)
        dialog.setOnDismissListener {
            clearPendingAdvance()
            onVocabUpdated()
        }

        val dm = activity.resources.displayMetrics
        val width = (dm.widthPixels * 0.94f).toInt().coerceAtMost(activity.dp(500f))
        dialog.window?.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
        dialog.window?.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        dialog.window?.setDimAmount(if (p.isDark) 0.62f else 0.42f)
        dialog.window?.attributes = dialog.window?.attributes?.apply {
            y = activity.dp(14f)
        }
        if (!activity.isFinishing && !activity.isDestroyed) {
            dialog.show()
        }
    }
}
