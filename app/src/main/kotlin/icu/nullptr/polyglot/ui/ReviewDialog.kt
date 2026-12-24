package icu.nullptr.polyglot.ui

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import icu.nullptr.polyglot.core.PolyglotBridge
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.ui.UiKit.dp
import icu.nullptr.polyglot.vocab.DictionaryService
import icu.nullptr.polyglot.vocab.SrsScheduler
import icu.nullptr.polyglot.vocab.VocabEntry

/**
 * Built-in SM-2 spaced repetition flashcard review session sheet.
 */
object ReviewDialog {
    private const val SESSION_LIMIT = 25

    fun show(
        activity: Activity,
        initialScope: SrsScheduler.ReviewScope = SrsScheduler.ReviewScope.DUE,
        onFinished: () -> Unit,
    ) {
        if (activity.isFinishing || activity.isDestroyed) return

        val p = UiKit.palette(activity)
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        var currentScope = initialScope
        var queue = ArrayList(SrsScheduler.buildReviewQueue(PolyglotRuntime.vocab.activeEntries(), currentScope, SESSION_LIMIT))
        var index = 0
        var revealed = false
        var reviewedCount = 0
        var masteredInSession = 0
        var againCount = 0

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
        header.addView(TextView(activity).apply {
            text = "闪卡复习"
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18.5f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val progressBadge = TextView(activity).apply {
            setTextColor(p.accentText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            background = UiKit.rounded(p.accentSoft, activity.dp(9f))
            setPadding(activity.dp(9f), activity.dp(4f), activity.dp(9f), activity.dp(4f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = activity.dp(8f)
            }
        }
        header.addView(progressBadge)
        header.addView(
            UiKit.iconCircleButton(activity, UiIcons.Icon.CLOSE, p.textSecondary, p.bgElevated, 34f, 15f, p.ripple) {
                dialog.dismiss()
            },
        )
        outer.addView(header)

        // Scope Chips
        val scopeScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = activity.dp(10f)
                bottomMargin = activity.dp(12f)
            }
        }
        val scopeRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val scopeChips = LinkedHashMap<SrsScheduler.ReviewScope, TextView>()
        val contentSlot = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        lateinit var renderCurrent: () -> Unit

        for (scope in SrsScheduler.ReviewScope.entries) {
            val chip = TextView(activity).apply {
                text = scope.label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(activity.dp(11f), activity.dp(5.5f), activity.dp(11f), activity.dp(5.5f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = activity.dp(6f)
                }
                setOnClickListener {
                    if (currentScope != scope) {
                        currentScope = scope
                        queue = ArrayList(SrsScheduler.buildReviewQueue(PolyglotRuntime.vocab.activeEntries(), currentScope, SESSION_LIMIT))
                        index = 0
                        revealed = false
                        reviewedCount = 0
                        masteredInSession = 0
                        againCount = 0
                        renderCurrent()
                    }
                }
            }
            scopeChips[scope] = chip
            scopeRow.addView(chip)
        }
        scopeScroll.addView(scopeRow)
        outer.addView(scopeScroll)
        outer.addView(contentSlot)

        fun updateScopeStyles() {
            for ((sc, chip) in scopeChips) {
                val active = sc == currentScope
                chip.background = if (active) {
                    UiKit.rounded(p.accentSoft, activity.dp(10f), p.accent, activity.dp(1f))
                } else {
                    UiKit.rounded(p.bgElevated, activity.dp(10f))
                }
                chip.setTextColor(if (active) p.accentText else p.textSecondary)
                chip.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
        }

        renderCurrent = {
            updateScopeStyles()
            contentSlot.removeAllViews()

            if (queue.isEmpty()) {
                progressBadge.text = "0 / 0"
                contentSlot.addView(
                    LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        setPadding(activity.dp(12f), activity.dp(28f), activity.dp(12f), activity.dp(24f))
                        addView(TextView(activity).apply {
                            text = if (currentScope == SrsScheduler.ReviewScope.DUE) "今日待复习已全部清空！" else "当前分组暂无可复习生词"
                            setTextColor(p.textPrimary)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
                            typeface = Typeface.DEFAULT_BOLD
                            gravity = Gravity.CENTER
                        })
                        addView(TextView(activity).apply {
                            text = "可以切换上方分组继续刷词，或导入雅思词库开始计划。"
                            setTextColor(p.textSecondary)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                            gravity = Gravity.CENTER
                            setPadding(0, activity.dp(6f), 0, activity.dp(16f))
                        })
                        addView(
                            UiKit.button(activity, "完成", p.accent, p.accentOnFill, rippleColor = p.ripple) {
                                dialog.dismiss()
                            },
                        )
                    },
                )
            } else if (index >= queue.size) {
                progressBadge.text = "完成"
                contentSlot.addView(
                    LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        background = UiKit.rounded(p.bgElevated, activity.dp(16f), p.strokeSubtle, activity.dp(1f))
                        setPadding(activity.dp(18f), activity.dp(24f), activity.dp(18f), activity.dp(22f))
                        addView(TextView(activity).apply {
                            text = "本轮复习完成"
                            setTextColor(p.success)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
                            typeface = Typeface.DEFAULT_BOLD
                        })
                        addView(TextView(activity).apply {
                            text = "共复习 $reviewedCount 词  ·  新掌握 $masteredInSession 词  ·  需再巩固 $againCount 词"
                            setTextColor(p.textBody)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                            gravity = Gravity.CENTER
                            setPadding(0, activity.dp(8f), 0, activity.dp(18f))
                        })
                        val btnRow = LinearLayout(activity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                        }
                        btnRow.addView(
                            UiKit.button(activity, "再来一轮", p.accent, p.accentOnFill, rippleColor = p.ripple) {
                                queue = ArrayList(SrsScheduler.buildReviewQueue(PolyglotRuntime.vocab.activeEntries(), currentScope, SESSION_LIMIT))
                                index = 0
                                revealed = false
                                reviewedCount = 0
                                masteredInSession = 0
                                againCount = 0
                                renderCurrent()
                            }.apply {
                                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                    marginEnd = activity.dp(8f)
                                }
                            },
                        )
                        btnRow.addView(
                            UiKit.button(activity, "返回生词本", p.bgSurface, p.textPrimary, strokeColor = p.strokeSubtle, rippleColor = p.ripple) {
                                dialog.dismiss()
                            }.apply {
                                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                            },
                        )
                        addView(btnRow)
                    },
                )
            } else {
                val entry = queue[index]
                progressBadge.text = "${index + 1} / ${queue.size}"

                // Progress bar
                val ratio = (index.toFloat() / queue.size.toFloat()).coerceIn(0.02f, 1f)
                contentSlot.addView(
                    LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        background = UiKit.rounded(p.bgElevated, activity.dp(2f))
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dp(3.5f)).apply {
                            bottomMargin = activity.dp(12f)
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

                // Flashcard surface
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = UiKit.rounded(p.bgElevated, activity.dp(18f), p.strokeSubtle, activity.dp(1f))
                    setPadding(activity.dp(18f), activity.dp(20f), activity.dp(18f), activity.dp(18f))
                    minimumHeight = activity.dp(210f)
                }

                // Meta top row inside card
                val cardMeta = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                cardMeta.addView(TextView(activity).apply {
                    text = entry.proficiencyLabel()
                    setTextColor(if (entry.effectiveProficiency() >= 75) p.success else p.accentText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    typeface = Typeface.DEFAULT_BOLD
                    background = UiKit.rounded(if (entry.effectiveProficiency() >= 75) p.successSoft else p.accentSoft, activity.dp(8f))
                    setPadding(activity.dp(8f), activity.dp(3f), activity.dp(8f), activity.dp(3f))
                })
                cardMeta.addView(View(activity).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                })
                if (entry.tags.isNotBlank()) {
                    cardMeta.addView(TextView(activity).apply {
                        text = entry.tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(3).joinToString(" · ")
                        setTextColor(p.textMuted)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { marginStart = activity.dp(8f) }
                    })
                }
                card.addView(cardMeta)

                // Word + speak pill
                val wordRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    setPadding(0, activity.dp(18f), 0, activity.dp(6f))
                    setOnClickListener { DictionaryService.speakWord(activity, entry.word) }
                }
                wordRow.addView(TextView(activity).apply {
                    text = entry.word
                    setTextColor(p.textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
                    typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                    gravity = Gravity.CENTER
                })
                wordRow.addView(
                    UiKit.iconCircleButton(activity, UiIcons.Icon.VOLUME, p.accentText, p.accentSoft, 34f, 16f, p.ripple) {
                        DictionaryService.speakWord(activity, entry.word)
                    }.apply {
                        (layoutParams as LinearLayout.LayoutParams).marginStart = activity.dp(10f)
                    },
                )
                card.addView(wordRow)

                if (entry.phonetic.isNotBlank()) {
                    card.addView(TextView(activity).apply {
                        text = entry.phonetic
                        setTextColor(p.textSecondary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        gravity = Gravity.CENTER
                    })
                }

                // Context sentence (masked before reveal, highlighted after reveal)
                if (entry.contextSentence.isNotBlank()) {
                    card.addView(TextView(activity).apply {
                        text = if (revealed) {
                            highlightWord(entry.contextSentence, entry.word, p.accentText)
                        } else {
                            maskWordInSentence(entry.contextSentence, entry.word)
                        }
                        setTextColor(p.textBody)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setLineSpacing(0f, 1.28f)
                        gravity = Gravity.CENTER
                        background = UiKit.rounded(p.bgInput, activity.dp(12f))
                        setPadding(activity.dp(12f), activity.dp(10f), activity.dp(12f), activity.dp(10f))
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            topMargin = activity.dp(14f)
                        }
                    })
                }

                if (revealed) {
                    card.addView(UiKit.divider(activity, verticalMarginDp = 12f, p = p))
                    card.addView(TextView(activity).apply {
                        text = entry.meaning.ifBlank { "（暂未填写中文释义）" }
                        setTextColor(p.accentText)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                        typeface = Typeface.DEFAULT_BOLD
                        gravity = Gravity.CENTER
                        setLineSpacing(0f, 1.25f)
                    })
                    if (entry.contextTranslation.isNotBlank()) {
                        card.addView(TextView(activity).apply {
                            text = entry.contextTranslation
                            setTextColor(p.textSecondary)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                            gravity = Gravity.CENTER
                            setPadding(0, activity.dp(6f), 0, 0)
                        })
                    }
                    val statLine = buildList {
                        if (entry.encounters > 0) add("视频偶遇 ${entry.encounters} 次")
                        add("累计复习 ${entry.reviewCount} 次")
                        if (entry.intervalDays > 0) add("当前间隔 ${entry.intervalDays} 天")
                    }.joinToString("  ·  ")
                    card.addView(TextView(activity).apply {
                        text = statLine
                        setTextColor(p.textMuted)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        gravity = Gravity.CENTER
                        setPadding(0, activity.dp(10f), 0, 0)
                    })
                    if (entry.hasVideoSource()) {
                        val ts = entry.formattedTimestamp()
                        val jumpLabel = if (entry.videoId.isNotBlank()) {
                            if (ts.isNotEmpty()) "看原片语境 $ts" else "跳回 YouTube 原片"
                        } else {
                            "搜索原视频"
                        }
                        card.addView(
                            UiKit.button(
                                context = activity,
                                label = jumpLabel,
                                bgColor = p.bgInput,
                                textColor = p.accentText,
                                icon = UiIcons.Icon.PLAY,
                                strokeColor = p.strokeSubtle,
                                compact = true,
                                rippleColor = p.ripple,
                            ) {
                                openYouTubeTimestamp(activity, entry)
                            }.apply {
                                layoutParams = LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                ).apply {
                                    gravity = Gravity.CENTER_HORIZONTAL
                                    topMargin = activity.dp(10f)
                                }
                            },
                        )
                    }
                } else {
                    card.addView(TextView(activity).apply {
                        text = "先回想释义，再轻点下方翻面"
                        setTextColor(p.textMuted)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        gravity = Gravity.CENTER
                        setPadding(0, activity.dp(20f), 0, activity.dp(4f))
                    })
                    card.setOnClickListener {
                        revealed = true
                        renderCurrent()
                    }
                }

                contentSlot.addView(card)

                // Action buttons
                if (!revealed) {
                    contentSlot.addView(
                        UiKit.button(activity, "显示答案", p.accent, p.accentOnFill, rippleColor = p.ripple) {
                            revealed = true
                            renderCurrent()
                        }.apply {
                            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                topMargin = activity.dp(14f)
                            }
                        },
                    )
                } else {
                    val rateRow = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            topMargin = activity.dp(14f)
                        }
                    }

                    fun submitRating(rating: SrsScheduler.Rating) {
                        val updated = PolyglotRuntime.vocab.recordReview(entry.word, rating)
                        reviewedCount++
                        when (rating) {
                            SrsScheduler.Rating.AGAIN -> {
                                againCount++
                                // Re-insert 2 steps later in current session for immediate reinforcement
                                if (updated != null && queue.size < SESSION_LIMIT + 10) {
                                    val insertPos = (index + 3).coerceAtMost(queue.size)
                                    queue.add(insertPos, updated)
                                }
                            }
                            SrsScheduler.Rating.MASTERED -> masteredInSession++
                            SrsScheduler.Rating.GOOD -> if (updated?.mastered == true) masteredInSession++
                            SrsScheduler.Rating.HARD -> Unit
                        }
                        index++
                        revealed = false
                        renderCurrent()
                    }

                    fun rateTile(
                        title: String,
                        sub: String,
                        bg: Int,
                        fg: Int,
                        isLast: Boolean = false,
                        rating: SrsScheduler.Rating,
                    ): LinearLayout =
                        LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER
                            background = UiKit.ripple(bg, activity.dp(13f), rippleColor = p.ripple)
                            setPadding(activity.dp(4f), activity.dp(10f), activity.dp(4f), activity.dp(9f))
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                if (!isLast) marginEnd = activity.dp(6f)
                            }
                            addView(TextView(activity).apply {
                                text = title
                                gravity = Gravity.CENTER
                                setTextColor(fg)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                                typeface = Typeface.DEFAULT_BOLD
                            })
                            addView(TextView(activity).apply {
                                text = sub
                                gravity = Gravity.CENTER
                                setTextColor(fg)
                                alpha = 0.78f
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                                setPadding(0, activity.dp(2f), 0, 0)
                            })
                            setOnClickListener { submitRating(rating) }
                        }

                    rateRow.addView(rateTile("忘了", SrsScheduler.previewIntervalLabel(entry, SrsScheduler.Rating.AGAIN), p.dangerSoft, p.danger, rating = SrsScheduler.Rating.AGAIN))
                    rateRow.addView(rateTile("模糊", SrsScheduler.previewIntervalLabel(entry, SrsScheduler.Rating.HARD), p.warningSoft, p.warningText, rating = SrsScheduler.Rating.HARD))
                    rateRow.addView(rateTile("认识", SrsScheduler.previewIntervalLabel(entry, SrsScheduler.Rating.GOOD), p.accentSoft, p.accentText, rating = SrsScheduler.Rating.GOOD))
                    rateRow.addView(rateTile("已掌握", SrsScheduler.previewIntervalLabel(entry, SrsScheduler.Rating.MASTERED), p.successSoft, p.success, isLast = true, rating = SrsScheduler.Rating.MASTERED))
                    contentSlot.addView(rateRow)
                }
            }
        }

        renderCurrent()

        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(outer)
        }
        dialog.setContentView(scroll)
        dialog.setOnDismissListener { onFinished() }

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

    private fun buildWordMatchRegex(word: String): Regex {
        val clean = word.trim()
        val stems = LinkedHashSet<String>()
        stems += Regex.escape(clean)
        if (' ' !in clean && clean.length >= 4) {
            if (clean.endsWith("e", ignoreCase = true)) {
                stems += Regex.escape(clean.dropLast(1))
            } else if (clean.endsWith("y", ignoreCase = true)) {
                stems += Regex.escape(clean.dropLast(1) + "i")
            }
        }
        return Regex("\\b(?:${stems.joinToString("|")})[a-zA-Z']*\\b", RegexOption.IGNORE_CASE)
    }

    private fun maskWordInSentence(sentence: String, word: String): String =
        buildWordMatchRegex(word).replace(sentence, "_____")

    private fun highlightWord(sentence: String, word: String, color: Int): CharSequence {
        val sb = SpannableStringBuilder(sentence)
        for (m in buildWordMatchRegex(word).findAll(sentence)) {
            sb.setSpan(ForegroundColorSpan(color), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(StyleSpan(Typeface.BOLD), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    internal fun openYouTubeTimestamp(activity: Activity, entry: VocabEntry) {
        val url = entry.videoJumpUrl()
        if (url.isBlank()) return
        val uri = Uri.parse(url)
        val ytIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage(PolyglotBridge.YOUTUBE_PACKAGE)
        }
        val launched = runCatching {
            activity.startActivity(ytIntent)
            true
        }.getOrDefault(false)
        if (!launched) {
            runCatching {
                activity.startActivity(Intent(Intent.ACTION_VIEW, uri))
            }.onFailure {
                Toast.makeText(activity, "无法打开原视频链接", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
