package icu.nullptr.polyglot.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.ui.UiKit.dp
import icu.nullptr.polyglot.vocab.TvShowPackCatalogManager
import icu.nullptr.polyglot.vocab.VocabEntry
import icu.nullptr.polyglot.vocab.WordStatsRepository
import java.util.Locale

/**
 * Word frequency & Watched TV Show subtitle analytics hub.
 */
object StatsDialog {
    fun show(
        activity: Activity,
        onPickSubtitleCorpus: () -> Unit,
        onExportCsv: (fileName: String, content: String) -> Unit,
        onVocabUpdated: () -> Unit,
    ) {
        if (activity.isFinishing || activity.isDestroyed) return

        val p = UiKit.palette(activity)
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        var selectedSource = WordStatsRepository.SOURCE_ALL
        var onlyUnmastered = false
        var onlyIelts = false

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
            text = "词频统计与剧集分析"
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(
            UiKit.iconCircleButton(activity, UiIcons.Icon.CLOSE, p.textSecondary, p.bgElevated, 34f, 15f, p.ripple) {
                dialog.dismiss()
            },
        )
        outer.addView(header)
        outer.addView(UiKit.divider(activity, verticalMarginDp = 6f, p = p))

        val innerScroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            val maxH = (activity.resources.displayMetrics.heightPixels * 0.74f).toInt()
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH)
        }
        val scrollBody = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        innerScroll.addView(scrollBody)
        outer.addView(innerScroll)

        // Opt-in recording toggle (default OFF)
        val (recRow, _) = UiKit.switchRow(
            context = activity,
            title = "记录 YouTube 视频全词频",
            subtitle = "默认关闭以省内存；开启后自动统计观看视频中每个单词出现次数",
            initialChecked = PolyglotRuntime.config.wordStatsRecordingEnabled,
            p = p,
        ) { enabled ->
            PolyglotRuntime.config.wordStatsRecordingEnabled = enabled
            Toast.makeText(
                activity,
                if (enabled) "已开启视频词频记录" else "已关闭视频词频记录（不占内存）",
                Toast.LENGTH_SHORT,
            ).show()
        }
        scrollBody.addView(recRow)
        scrollBody.addView(UiKit.divider(activity, p = p))

        val bodySlot = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        scrollBody.addView(bodySlot)

        lateinit var renderAll: () -> Unit
        renderAll = {
            bodySlot.removeAllViews()
            val stats = PolyglotRuntime.wordStats
            val shows = stats.allTvShows()
            val ytWords = stats.youtubeUniqueWordCount()
            val ytTokens = stats.youtubeTotalTokenCount()
            val kb = (stats.storageSizeBytes() / 1024.0)

            // Summary strip
            val summaryRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiKit.rounded(p.bgInput, activity.dp(12f))
                setPadding(activity.dp(12f), activity.dp(9f), activity.dp(12f), activity.dp(9f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = activity.dp(10f)
                }
            }
            summaryRow.addView(TextView(activity).apply {
                text = "YouTube 已录 $ytWords 词（$ytTokens 词次） · 已导剧集 ${shows.size} 部 · 占磁盘 ${String.format(Locale.US, "%.1f", kb)} KB"
                setTextColor(p.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (ytWords > 0) {
                summaryRow.addView(TextView(activity).apply {
                    text = "清空视频"
                    setTextColor(p.danger)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(activity.dp(8f), activity.dp(4f), activity.dp(2f), activity.dp(4f))
                    setOnClickListener {
                        stats.clearYoutubeStats()
                        Toast.makeText(activity, "已清空 YouTube 词频统计", Toast.LENGTH_SHORT).show()
                        renderAll()
                    }
                })
            }
            bodySlot.addView(summaryRow)

            // TV Shows Section
            bodySlot.addView(UiKit.sectionHeader(activity, "我看过的英文剧集（字幕词频）", topMarginDp = 14f, p = p))
            val tvActionRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = activity.dp(8f)
                }
            }
            tvActionRow.addView(
                UiKit.button(
                    context = activity,
                    label = "热门美剧在线订阅",
                    bgColor = p.accent,
                    textColor = p.accentOnFill,
                    icon = UiIcons.Icon.SPARKLES,
                    compact = true,
                    rippleColor = p.ripple,
                ) {
                    showTvPackCatalogSheet(activity, p) { renderAll() }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f).apply {
                        marginEnd = activity.dp(8f)
                    }
                },
            )
            tvActionRow.addView(
                UiKit.button(
                    context = activity,
                    label = "导入字幕/ZIP",
                    bgColor = p.bgElevated,
                    textColor = p.textPrimary,
                    icon = UiIcons.Icon.FILM,
                    compact = true,
                    rippleColor = p.ripple,
                ) {
                    dialog.dismiss()
                    onPickSubtitleCorpus()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                },
            )
            bodySlot.addView(tvActionRow)

            if (shows.isEmpty()) {
                bodySlot.addView(TextView(activity).apply {
                    text = "可直接点击「热门美剧在线订阅」一键勾选看过的剧集（含绝命毒师、怪奇物语、人生切割术、老友记等 34 部真实台词词频），或导入本地 .srt/.vtt/.ass/.zip 字幕包。"
                    setTextColor(p.textMuted)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                    setLineSpacing(0f, 1.25f)
                    background = UiKit.rounded(p.bgElevated, activity.dp(12f))
                    setPadding(activity.dp(12f), activity.dp(10f), activity.dp(12f), activity.dp(10f))
                })
            } else {
                for (show in shows) {
                    val row = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = UiKit.rounded(p.bgElevated, activity.dp(12f), if (selectedSource == show.id) p.accent else p.strokeSubtle, activity.dp(1f))
                        setPadding(activity.dp(12f), activity.dp(9f), activity.dp(8f), activity.dp(9f))
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = activity.dp(6f)
                        }
                        setOnClickListener {
                            selectedSource = if (selectedSource == show.id) WordStatsRepository.SOURCE_ALL else show.id
                            renderAll()
                        }
                    }
                    row.addView(
                        LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                marginEnd = activity.dp(8f)
                            }
                            addView(TextView(activity).apply {
                                text = show.title
                                setTextColor(if (show.enabled) p.textPrimary else p.textMuted)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                                typeface = Typeface.DEFAULT_BOLD
                            })
                            addView(TextView(activity).apply {
                                text = "${show.episodeCount} 集 · ${show.uniqueWordCount} 词 · 共 ${show.totalTokens} 词次"
                                setTextColor(p.textSecondary)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                                setPadding(0, activity.dp(2f), 0, 0)
                            })
                        },
                    )
                    row.addView(TextView(activity).apply {
                        text = if (show.enabled) "计入" else "忽略"
                        setTextColor(if (show.enabled) p.success else p.textMuted)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        typeface = Typeface.DEFAULT_BOLD
                        background = UiKit.rounded(if (show.enabled) p.successSoft else p.bgInput, activity.dp(8f))
                        setPadding(activity.dp(8f), activity.dp(4f), activity.dp(8f), activity.dp(4f))
                        setOnClickListener {
                            stats.toggleTvShow(show.id)
                            renderAll()
                        }
                    })
                    row.addView(
                        UiKit.iconCircleButton(activity, UiIcons.Icon.TRASH, p.danger, Color.TRANSPARENT, 32f, 15f, p.ripple) {
                            stats.removeTvShow(show.id)
                            if (selectedSource == show.id) selectedSource = WordStatsRepository.SOURCE_ALL
                            renderAll()
                        }.apply {
                            (layoutParams as LinearLayout.LayoutParams).marginStart = activity.dp(4f)
                        },
                    )
                    bodySlot.addView(row)
                }
            }

            // Source + Filter chips
            bodySlot.addView(UiKit.sectionHeader(activity, "单词出现频率榜", topMarginDp = 14f, p = p))
            val chipScroll = HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = activity.dp(8f)
                }
            }
            val chipRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }

            fun addChip(label: String, active: Boolean, onClick: () -> Unit) {
                chipRow.addView(TextView(activity).apply {
                    text = label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    setTextColor(if (active) p.accentText else p.textSecondary)
                    background = UiKit.rounded(
                        fillColor = if (active) p.accentSoft else p.bgElevated,
                        radiusPx = activity.dp(10f),
                        strokeColor = if (active) p.accent else 0,
                        strokeWidth = if (active) activity.dp(1f) else 0,
                    )
                    setPadding(activity.dp(10f), activity.dp(5.5f), activity.dp(10f), activity.dp(5.5f))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = activity.dp(6f)
                    }
                    setOnClickListener { onClick() }
                })
            }

            addChip("全部汇总", selectedSource == WordStatsRepository.SOURCE_ALL) {
                selectedSource = WordStatsRepository.SOURCE_ALL
                renderAll()
            }
            addChip("仅 YouTube", selectedSource == WordStatsRepository.SOURCE_YOUTUBE) {
                selectedSource = WordStatsRepository.SOURCE_YOUTUBE
                renderAll()
            }
            addChip("仅剧集", selectedSource == WordStatsRepository.SOURCE_SHOWS) {
                selectedSource = WordStatsRepository.SOURCE_SHOWS
                renderAll()
            }
            addChip("仅未掌握", onlyUnmastered) {
                onlyUnmastered = !onlyUnmastered
                renderAll()
            }
            addChip("仅雅思词", onlyIelts) {
                onlyIelts = !onlyIelts
                renderAll()
            }
            chipScroll.addView(chipRow)
            bodySlot.addView(chipScroll)

            val (totalTokens, items) = stats.buildFrequencyList(
                sourceKey = selectedSource,
                onlyUnmastered = onlyUnmastered,
                onlyIelts = onlyIelts,
                limit = 80,
            )

            if (items.isEmpty()) {
                bodySlot.addView(TextView(activity).apply {
                    text = "暂无符合条件的词频数据。开启上方视频记录开关看几个视频，或导入一部美剧字幕即可生成词频榜。"
                    setTextColor(p.textMuted)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
                    gravity = Gravity.CENTER
                    setPadding(activity.dp(12f), activity.dp(22f), activity.dp(12f), activity.dp(20f))
                })
            } else {
                // Quick actions row: batch add top 30 + export CSV
                val actionRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = activity.dp(10f)
                    }
                }
                val unmasteredTop = items.filter { !it.mastered && !it.inVocab }.take(30)
                if (unmasteredTop.isNotEmpty()) {
                    actionRow.addView(
                        UiKit.button(
                            context = activity,
                            label = "一键收录前 ${unmasteredTop.size} 高频词",
                            bgColor = p.accentSoft,
                            textColor = p.accentText,
                            icon = UiIcons.Icon.PLUS,
                            compact = true,
                            rippleColor = p.ripple,
                        ) {
                            val now = System.currentTimeMillis()
                            val toAdd = unmasteredTop.map { item ->
                                VocabEntry(
                                    word = item.word,
                                    phonetic = item.phonetic,
                                    meaning = item.meaning,
                                    tags = if (item.isIelts) "高频词, 雅思" else "高频词",
                                    encounters = item.count,
                                    addedAt = now,
                                    updatedAt = now,
                                )
                            }
                            val res = PolyglotRuntime.vocab.mergeEntries(toAdd, preferIncomingFieldsWhenBlankOnly = true)
                            Toast.makeText(activity, "已收录 ${res.added} 个高频生词", Toast.LENGTH_SHORT).show()
                            onVocabUpdated()
                            renderAll()
                        }.apply {
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f).apply {
                                marginEnd = activity.dp(8f)
                            }
                        },
                    )
                }
                actionRow.addView(
                    UiKit.button(
                        context = activity,
                        label = "导出 CSV",
                        bgColor = p.bgElevated,
                        textColor = p.textPrimary,
                        icon = UiIcons.Icon.EXPORT,
                        compact = true,
                        rippleColor = p.ripple,
                    ) {
                        val csv = stats.exportFrequencyCsv(selectedSource)
                        dialog.dismiss()
                        onExportCsv("polysub_word_frequency.csv", csv)
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f)
                    },
                )
                bodySlot.addView(actionRow)

                bodySlot.addView(TextView(activity).apply {
                    text = "统计基数：$totalTokens 词次 · 展示前 ${items.size} 高频词"
                    setTextColor(p.textMuted)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
                    setPadding(0, 0, 0, activity.dp(6f))
                })

                val listBox = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = UiKit.rounded(p.bgInput, activity.dp(14f), p.strokeSubtle, activity.dp(1f))
                    setPadding(activity.dp(12f), activity.dp(4f), activity.dp(10f), activity.dp(4f))
                }
                items.forEachIndexed { idx, item ->
                    val row = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, activity.dp(8f), 0, activity.dp(8f))
                    }
                    row.addView(TextView(activity).apply {
                        text = "${idx + 1}"
                        setTextColor(p.textMuted)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        typeface = Typeface.MONOSPACE
                        layoutParams = LinearLayout.LayoutParams(activity.dp(24f), ViewGroup.LayoutParams.WRAP_CONTENT)
                    })
                    row.addView(
                        LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                marginEnd = activity.dp(8f)
                            }
                            addView(
                                LinearLayout(activity).apply {
                                    orientation = LinearLayout.HORIZONTAL
                                    gravity = Gravity.CENTER_VERTICAL
                                    addView(TextView(activity).apply {
                                        text = item.word
                                        setTextColor(if (item.mastered) p.textMuted else p.textPrimary)
                                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                                        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                                    })
                                    if (item.ieltsTier != null) {
                                        addView(TextView(activity).apply {
                                            text = item.ieltsTier
                                            setTextColor(p.accentText)
                                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                                            typeface = Typeface.DEFAULT_BOLD
                                            background = UiKit.rounded(p.accentSoft, activity.dp(6f))
                                            setPadding(activity.dp(5f), activity.dp(1.5f), activity.dp(5f), activity.dp(1.5f))
                                            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                                marginStart = activity.dp(6f)
                                            }
                                        })
                                    }
                                },
                            )
                            val sub = buildString {
                                append("出现 ${item.count} 次 (${String.format(Locale.US, "%.2f", item.ratePerThousand)}‰)")
                                if (item.meaning.isNotBlank()) {
                                    append("  ·  ").append(item.meaning)
                                }
                            }
                            addView(TextView(activity).apply {
                                text = sub
                                setTextColor(p.textSecondary)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
                                maxLines = 1
                                setPadding(0, activity.dp(2f), 0, 0)
                            })
                        },
                    )
                    if (!item.inVocab) {
                        row.addView(
                            UiKit.iconCircleButton(activity, UiIcons.Icon.PLUS, p.accentText, p.accentSoft, 30f, 14f, p.ripple) {
                                val now = System.currentTimeMillis()
                                PolyglotRuntime.vocab.mergeEntries(
                                    listOf(
                                        VocabEntry(
                                            word = item.word,
                                            phonetic = item.phonetic,
                                            meaning = item.meaning,
                                            tags = if (item.isIelts) "高频词, 雅思" else "高频词",
                                            mastered = false,
                                            encounters = item.count,
                                            addedAt = now,
                                            updatedAt = now,
                                        ),
                                    ),
                                    preferIncomingFieldsWhenBlankOnly = true,
                                )
                                onVocabUpdated()
                                renderAll()
                            },
                        )
                    } else {
                        row.addView(
                            UiKit.iconCircleButton(
                                activity,
                                if (item.mastered) UiIcons.Icon.CHECK_CIRCLE else UiIcons.Icon.CIRCLE_OUTLINE,
                                if (item.mastered) p.success else p.textMuted,
                                Color.TRANSPARENT,
                                30f,
                                16f,
                                p.ripple,
                            ) {
                                PolyglotRuntime.vocab.upsert(word = item.word, mastered = !item.mastered)
                                onVocabUpdated()
                                renderAll()
                            },
                        )
                    }
                    listBox.addView(row)
                    if (idx < items.lastIndex) {
                        listBox.addView(UiKit.divider(activity, p = p))
                    }
                }
                bodySlot.addView(listBox)
            }
        }

        renderAll()

        dialog.setContentView(outer)
        val dm = activity.resources.displayMetrics
        val width = (dm.widthPixels * 0.95f).toInt().coerceAtMost(activity.dp(520f))
        dialog.window?.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
        dialog.window?.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        dialog.window?.setDimAmount(if (p.isDark) 0.62f else 0.42f)
        dialog.window?.attributes = dialog.window?.attributes?.apply {
            y = activity.dp(12f)
        }
        if (!activity.isFinishing && !activity.isDestroyed) {
            dialog.show()
        }
    }

    private fun showTvPackCatalogSheet(
        activity: Activity,
        p: UiPalette,
        onShowsChanged: () -> Unit,
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val outer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.rounded(p.bgSheet, activity.dp(24f), p.strokeSubtle, activity.dp(1f))
            setPadding(activity.dp(20f), activity.dp(12f), activity.dp(20f), activity.dp(18f))
        }
        outer.addView(UiKit.sheetHandle(activity, p))

        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(activity).apply {
            text = "热门美剧词频订阅包"
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(
            UiKit.iconCircleButton(activity, UiIcons.Icon.CLOSE, p.textSecondary, p.bgElevated, 34f, 15f, p.ripple) {
                dialog.dismiss()
            },
        )
        outer.addView(header)

        val statusView = TextView(activity).apply {
            text = "正在获取最新剧集词频订阅目录…"
            setTextColor(p.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, activity.dp(6f), 0, activity.dp(8f))
        }
        outer.addView(statusView)

        var catalogQuery = ""
        var onlySubscribed = false
        var catalogEntries: List<TvShowPackCatalogManager.CatalogEntry> = emptyList()
        val busyIds = HashSet<String>()

        lateinit var renderCatalog: () -> Unit
        lateinit var reloadCatalog: () -> Unit

        // Search + Subscribed Filter Row
        val searchRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = activity.dp(8f)
            }
        }
        val searchInput = UiKit.inputField(activity, "搜索剧名（如 绝命毒师 / Severance）…", p = p).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = activity.dp(8f)
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    catalogQuery = s?.toString().orEmpty()
                    renderCatalog()
                }
            })
        }
        val filterSubChip = TextView(activity).apply {
            text = "已订阅"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(activity.dp(11f), activity.dp(8.5f), activity.dp(11f), activity.dp(8.5f))
            setOnClickListener {
                onlySubscribed = !onlySubscribed
                renderCatalog()
            }
        }
        searchRow.addView(searchInput)
        searchRow.addView(filterSubChip)
        outer.addView(searchRow)

        val listSlot = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            val maxH = (activity.resources.displayMetrics.heightPixels * 0.56f).toInt()
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH)
            addView(listSlot)
        }
        outer.addView(scroll)

        renderCatalog = {
            val subCount = catalogEntries.count {
                PolyglotRuntime.wordStats.isShowSubscribed(TvShowPackCatalogManager.subscriptionIdFor(it.id))
            }
            filterSubChip.text = "已订阅 $subCount"
            filterSubChip.setTextColor(if (onlySubscribed) p.accentText else p.textSecondary)
            filterSubChip.background = UiKit.rounded(
                fillColor = if (onlySubscribed) p.accentSoft else p.bgElevated,
                radiusPx = activity.dp(11f),
                strokeColor = if (onlySubscribed) p.accent else p.strokeSubtle,
                strokeWidth = activity.dp(1f),
            )

            val q = catalogQuery.trim().lowercase()
            val visibleEntries = catalogEntries.filter { entry ->
                val isSub = PolyglotRuntime.wordStats.isShowSubscribed(TvShowPackCatalogManager.subscriptionIdFor(entry.id))
                if (onlySubscribed && !isSub) return@filter false
                if (q.isNotEmpty()) {
                    val hay = "${entry.title} ${entry.subtitle} ${entry.difficulty} ${entry.id}".lowercase()
                    if (!hay.contains(q)) return@filter false
                }
                true
            }

            listSlot.removeAllViews()
            if (visibleEntries.isEmpty()) {
                listSlot.addView(TextView(activity).apply {
                    text = if (catalogEntries.isEmpty()) "暂无可用剧集订阅包" else "没有匹配的剧集"
                    setTextColor(p.textMuted)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    gravity = Gravity.CENTER
                    setPadding(0, activity.dp(24f), 0, activity.dp(24f))
                })
            } else {
                for (entry in visibleEntries) {
                    val subId = TvShowPackCatalogManager.subscriptionIdFor(entry.id)
                    val subscribed = PolyglotRuntime.wordStats.isShowSubscribed(subId)
                    val isBusy = entry.id in busyIds

                    val card = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        background = UiKit.rounded(
                            fillColor = if (subscribed) p.accentSoft else p.bgElevated,
                            radiusPx = activity.dp(14f),
                            strokeColor = if (subscribed) p.accent else p.strokeSubtle,
                            strokeWidth = activity.dp(1f),
                        )
                        setPadding(activity.dp(13f), activity.dp(11f), activity.dp(12f), activity.dp(11f))
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = activity.dp(8f)
                        }
                    }

                    val topRow = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    val infoCol = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = activity.dp(10f)
                        }
                        addView(TextView(activity).apply {
                            text = entry.title
                            setTextColor(p.textPrimary)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                            typeface = Typeface.DEFAULT_BOLD
                        })
                        val meta = buildList {
                            if (entry.subtitle.isNotBlank()) add(entry.subtitle)
                            add("${entry.episodeCount} 集")
                            if (entry.ieltsWordCount > 0) add("覆盖 ${entry.ieltsWordCount} 雅思词")
                        }.joinToString(" · ")
                        addView(TextView(activity).apply {
                            text = meta
                            setTextColor(p.textSecondary)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setPadding(0, activity.dp(2.5f), 0, 0)
                        })
                    }

                    val actionPill = TextView(activity).apply {
                        text = when {
                            isBusy -> "拉取中…"
                            subscribed -> "已订阅 ✓"
                            else -> "+ 订阅"
                        }
                        setTextColor(
                            when {
                                isBusy -> p.textMuted
                                subscribed -> p.success
                                else -> p.accentOnFill
                            },
                        )
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        typeface = Typeface.DEFAULT_BOLD
                        background = UiKit.ripple(
                            fillColor = when {
                                isBusy -> p.bgInput
                                subscribed -> p.successSoft
                                else -> p.accent
                            },
                            radiusPx = activity.dp(10f),
                            rippleColor = p.ripple,
                        )
                        setPadding(activity.dp(11f), activity.dp(6.5f), activity.dp(11f), activity.dp(6.5f))
                        setOnClickListener {
                            if (isBusy) return@setOnClickListener
                            if (subscribed) {
                                PolyglotRuntime.wordStats.removeTvShow(subId)
                                onShowsChanged()
                                renderCatalog()
                                Toast.makeText(activity, "已取消订阅：${entry.title}", Toast.LENGTH_SHORT).show()
                            } else {
                                busyIds += entry.id
                                renderCatalog()
                                TvShowPackCatalogManager.subscribePackAsync(entry) { res ->
                                    busyIds -= entry.id
                                    if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return@subscribePackAsync
                                    res.onSuccess { corpus ->
                                        onShowsChanged()
                                        renderCatalog()
                                        Toast.makeText(
                                            activity,
                                            "已订阅 ${corpus.title}（${corpus.uniqueWordCount} 词）",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }.onFailure { e ->
                                        renderCatalog()
                                        Toast.makeText(activity, "订阅失败：${e.message}", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                        }
                    }

                    topRow.addView(infoCol)
                    topRow.addView(actionPill)
                    card.addView(topRow)

                    val detailLine = buildList {
                        if (entry.difficulty.isNotBlank()) add(entry.difficulty)
                        if (entry.topPreview.isNotEmpty()) add("高频词：${entry.topPreview.take(5).joinToString(", ")}")
                    }.joinToString("  ·  ")
                    if (detailLine.isNotEmpty()) {
                        card.addView(TextView(activity).apply {
                            text = detailLine
                            setTextColor(p.textMuted)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            setPadding(0, activity.dp(5f), 0, 0)
                        })
                    }
                    listSlot.addView(card)
                }
            }
        }

        reloadCatalog = {
            if (catalogEntries.isEmpty()) {
                TvShowPackCatalogManager.loadBuiltinCatalogAsync { builtinList ->
                    if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return@loadBuiltinCatalogAsync
                    if (catalogEntries.isEmpty() && builtinList.isNotEmpty()) {
                        catalogEntries = builtinList
                        statusView.text = "已加载内置 ${builtinList.size} 部经典英美剧词频包（后台正在检查在线更新…）"
                        renderCatalog()
                    }
                }
            } else {
                statusView.text = "正在同步在线剧集订阅目录…"
            }
            TvShowPackCatalogManager.loadCatalogAsync(PolyglotRuntime.config.tvPackCatalogUrl) { res ->
                if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return@loadCatalogAsync
                catalogEntries = res.entries
                statusView.text = res.statusText
                renderCatalog()
            }
        }

        // Bottom bar: Custom online subscription URL + Refresh
        val footer = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = activity.dp(10f)
            }
        }
        footer.addView(
            UiKit.button(activity, "自定义订阅源", p.bgElevated, p.textPrimary, compact = true, rippleColor = p.ripple) {
                UiKit.showBottomSheet(activity, p = p) { urlDialog, box ->
                    box.addView(TextView(activity).apply {
                        text = "自定义美剧词频订阅源"
                        setTextColor(p.textPrimary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                        typeface = Typeface.DEFAULT_BOLD
                    })
                    box.addView(TextView(activity).apply {
                        text = "留空使用默认官方订阅源（GitHub / jsDelivr + 内置离线镜像），也可填入自定义 catalog.json 地址。"
                        setTextColor(p.textSecondary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setPadding(0, activity.dp(6f), 0, activity.dp(10f))
                    })
                    val urlInput = UiKit.inputField(
                        activity,
                        TvShowPackCatalogManager.DEFAULT_CATALOG_URL,
                        PolyglotRuntime.config.tvPackCatalogUrl,
                        p = p,
                    )
                    box.addView(urlInput)
                    val btnRow = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            topMargin = activity.dp(14f)
                        }
                    }
                    btnRow.addView(
                        UiKit.button(activity, "恢复默认", p.bgElevated, p.textSecondary, compact = true, rippleColor = p.ripple) {
                            PolyglotRuntime.config.tvPackCatalogUrl = ""
                            urlDialog.dismiss()
                            reloadCatalog()
                        }.apply {
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                marginEnd = activity.dp(8f)
                            }
                        },
                    )
                    btnRow.addView(
                        UiKit.button(activity, "保存并刷新", p.accent, p.accentOnFill, compact = true, rippleColor = p.ripple) {
                            PolyglotRuntime.config.tvPackCatalogUrl = urlInput.text?.toString()?.trim().orEmpty()
                            urlDialog.dismiss()
                            reloadCatalog()
                        }.apply {
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f)
                        },
                    )
                    box.addView(btnRow)
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.1f).apply {
                    marginEnd = activity.dp(8f)
                }
            },
        )
        footer.addView(
            UiKit.button(activity, "刷新目录", p.bgElevated, p.accentText, compact = true, rippleColor = p.ripple) {
                reloadCatalog()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f)
            },
        )
        outer.addView(footer)

        dialog.setContentView(outer)
        val dm = activity.resources.displayMetrics
        val width = (dm.widthPixels * 0.95f).toInt().coerceAtMost(activity.dp(520f))
        dialog.window?.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
        dialog.window?.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        dialog.window?.setDimAmount(if (p.isDark) 0.62f else 0.42f)
        dialog.window?.attributes = dialog.window?.attributes?.apply {
            y = activity.dp(12f)
        }
        if (!activity.isFinishing && !activity.isDestroyed) {
            dialog.show()
            reloadCatalog()
        }
    }
}
