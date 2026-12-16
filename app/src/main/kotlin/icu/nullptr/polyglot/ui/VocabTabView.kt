package icu.nullptr.polyglot.ui

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.ui.UiKit.dp
import icu.nullptr.polyglot.ui.UiKit.setButtonLabel
import icu.nullptr.polyglot.vocab.BuiltInLexicon
import icu.nullptr.polyglot.vocab.DictionaryService
import icu.nullptr.polyglot.vocab.UniversalVocabImporter
import icu.nullptr.polyglot.vocab.VocabEntry

class VocabTabView(
    private val activity: Activity,
    private val onPickImportFile: () -> Unit,
    private val onExportToFile: (fileName: String, mimeType: String, content: String) -> Unit,
) : LinearLayout(activity) {

    private enum class Filter { ALL, LEARNING, MASTERED, YOUTUBE }

    private val p = UiKit.palette(activity)

    private var activeFilter = Filter.ALL
    private var searchQuery = ""
    private var isAutoFilling = false
    private val displayedEntries = ArrayList<VocabEntry>()

    private val countSummaryView: TextView
    private val progressRow: LinearLayout
    private val progressFillView: View
    private val progressLabelView: TextView
    private val missingBanner: LinearLayout
    private val missingBannerText: TextView
    private val autoFillBtn: LinearLayout
    private val searchEditText: EditText
    private val clearSearchBtn: ImageView
    private val filterChips = LinkedHashMap<Filter, TextView>()
    private val listAdapter: BaseAdapter
    private val emptyLibraryView: LinearLayout
    private val emptySearchView: TextView
    private val listView: ListView

    init {
        orientation = VERTICAL
        setPadding(context.dp(20f), context.dp(8f), context.dp(20f), 0)

        // 1. Clean Editorial Top Bar
        val topBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, context.dp(6f), 0, context.dp(8f))
        }
        val titleRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.BOTTOM
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(context).apply {
                text = "生词本"
                setTextColor(p.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 23f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            })
        }
        countSummaryView = TextView(context).apply {
            setTextColor(p.textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(context.dp(8f), 0, 0, context.dp(2f))
        }
        titleRow.addView(countSummaryView)

        val addWordBtn = UiKit.button(
            context = context,
            label = "添词",
            bgColor = p.bgElevated,
            textColor = p.textPrimary,
            icon = UiIcons.Icon.PLUS,
            compact = true,
            rippleColor = p.ripple,
        ) { showWordDetailOrAddSheet(null) }.apply {
            layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = context.dp(8f)
            }
        }

        val importBtn = UiKit.button(
            context = context,
            label = "导入",
            bgColor = p.accent,
            textColor = p.accentOnFill,
            icon = UiIcons.Icon.IMPORT,
            compact = true,
            rippleColor = p.ripple,
        ) { showImportHubSheet() }.apply {
            layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = context.dp(8f)
            }
        }

        val moreBtn = UiKit.iconCircleButton(
            context = context,
            icon = UiIcons.Icon.MORE,
            iconColor = p.textPrimary,
            bgColor = p.bgElevated,
            sizeDp = 34f,
            iconSizeDp = 17f,
            rippleColor = p.ripple,
        ) { showMoreMenuSheet() }

        topBar.addView(titleRow)
        topBar.addView(addWordBtn)
        topBar.addView(importBtn)
        topBar.addView(moreBtn)
        addView(topBar)

        // 2. Slim Inline Mastery Progress Strip (Replaces heavy stat boxes)
        progressRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = context.dp(10f)
            }
            visibility = View.GONE
        }
        val track = LinearLayout(context).apply {
            orientation = HORIZONTAL
            background = UiKit.rounded(p.bgElevated, context.dp(2f))
            layoutParams = LayoutParams(0, context.dp(3.5f), 1f).apply {
                marginEnd = context.dp(10f)
            }
        }
        progressFillView = View(context).apply {
            background = UiKit.rounded(p.success, context.dp(2f))
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0f)
        }
        val progressEmptyView = View(context).apply {
            tag = "progress_rest"
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        }
        track.addView(progressFillView)
        track.addView(progressEmptyView)
        progressLabelView = TextView(context).apply {
            setTextColor(p.textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        }
        progressRow.addView(track)
        progressRow.addView(progressLabelView)
        addView(progressRow)

        // 3. Contextual Missing-Definition Banner (Auto-hides when 0 missing)
        missingBanner = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.rounded(p.warningSoft, context.dp(12f))
            setPadding(context.dp(12f), context.dp(8f), context.dp(10f), context.dp(8f))
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = context.dp(10f)
            }
            visibility = View.GONE
        }
        missingBanner.addView(
            UiIcons.imageView(context, UiIcons.Icon.SPARKLES, p.warningText, 15f, 2f).apply {
                layoutParams = LayoutParams(context.dp(15f), context.dp(15f)).apply {
                    marginEnd = context.dp(8f)
                }
            },
        )
        missingBannerText = TextView(context).apply {
            setTextColor(p.warningText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = context.dp(8f)
            }
        }
        autoFillBtn = UiKit.button(
            context = context,
            label = "补全",
            bgColor = p.warning,
            textColor = if (p.isDark) 0xFF141008.toInt() else Color.WHITE,
            compact = true,
            rippleColor = p.ripple,
        ) { runBatchAutoFill() }
        missingBanner.addView(missingBannerText)
        missingBanner.addView(autoFillBtn)
        addView(missingBanner)

        // 4. Recessed Search Pill
        val searchBox = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.rounded(p.bgInput, context.dp(13f))
            setPadding(context.dp(12f), context.dp(1f), context.dp(8f), context.dp(1f))
        }
        searchBox.addView(
            UiIcons.imageView(context, UiIcons.Icon.SEARCH, p.textMuted, 16f, 2f).apply {
                layoutParams = LayoutParams(context.dp(16f), context.dp(16f)).apply {
                    marginEnd = context.dp(8f)
                }
            },
        )
        searchEditText = EditText(context).apply {
            hint = "搜索单词、释义或原句…"
            setHintTextColor(p.textMuted)
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = null
            isSingleLine = true
            setPadding(0, context.dp(9.5f), 0, context.dp(9.5f))
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        clearSearchBtn = ImageView(context).apply {
            val px = context.dp(30f)
            layoutParams = LayoutParams(px, px)
            val pad = context.dp(8f)
            setPadding(pad, pad, pad, pad)
            background = UiKit.clearRipple(px / 2, p.ripple)
            setImageDrawable(UiIcons.drawable(context, UiIcons.Icon.CLOSE, p.textSecondary, 14f, 2f))
            visibility = View.GONE
            setOnClickListener { searchEditText.setText("") }
        }
        searchEditText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString().orEmpty()
                clearSearchBtn.visibility = if (searchQuery.isNotEmpty()) View.VISIBLE else View.GONE
                refreshList()
            }
        })
        searchBox.addView(searchEditText)
        searchBox.addView(clearSearchBtn)
        addView(searchBox)

        // 5. Filter Pills
        val chipScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dp(10f)
                bottomMargin = context.dp(4f)
            }
        }
        val chipRow = LinearLayout(context).apply { orientation = HORIZONTAL }
        val chipDefs = listOf(
            Filter.ALL to "全部",
            Filter.LEARNING to "学习中",
            Filter.MASTERED to "已掌握",
            Filter.YOUTUBE to "视频收藏",
        )
        for ((f, label) in chipDefs) {
            val chip = TextView(context).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(context.dp(12f), context.dp(6f), context.dp(12f), context.dp(6f))
                layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = context.dp(6f)
                }
                setOnClickListener {
                    activeFilter = f
                    refreshList()
                }
            }
            filterChips[f] = chip
            chipRow.addView(chip)
        }
        chipScroll.addView(chipRow)
        addView(chipScroll)
        addView(UiKit.divider(context, p = p))

        // 6. Empty States
        emptyLibraryView = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            setPadding(context.dp(16f), context.dp(48f), context.dp(16f), context.dp(32f))
            addView(
                FrameLayout(context).apply {
                    val s = context.dp(50f)
                    layoutParams = LayoutParams(s, s).apply { bottomMargin = context.dp(14f) }
                    background = UiKit.rounded(p.accentSoft, s / 2)
                    addView(
                        UiIcons.imageView(context, UiIcons.Icon.BOOK, p.accentText, 23f, 1.9f).apply {
                            layoutParams = FrameLayout.LayoutParams(context.dp(23f), context.dp(23f), Gravity.CENTER)
                        },
                    )
                },
            )
            addView(TextView(context).apply {
                text = "词本里还没有单词"
                setTextColor(p.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                typeface = Typeface.DEFAULT_BOLD
            })
            addView(TextView(context).apply {
                text = "看视频时点词即可收录，也可以导入欧路、有道、Anki、CSV 或任意英文段落。"
                setTextColor(p.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setLineSpacing(0f, 1.28f)
                gravity = Gravity.CENTER
                setPadding(0, context.dp(6f), 0, context.dp(20f))
            })

            val emptyBtns = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER
            }
            emptyBtns.addView(
                UiKit.button(
                    context = context,
                    label = "导入词库",
                    bgColor = p.accent,
                    textColor = p.accentOnFill,
                    icon = UiIcons.Icon.IMPORT,
                    compact = true,
                    rippleColor = p.ripple,
                ) { showImportHubSheet() }.apply {
                    layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = context.dp(10f)
                    }
                },
            )
            emptyBtns.addView(
                UiKit.button(
                    context = context,
                    label = "装入 50 高频词",
                    bgColor = p.bgElevated,
                    textColor = p.textPrimary,
                    icon = UiIcons.Icon.SPARKLES,
                    compact = true,
                    rippleColor = p.ripple,
                ) { importStarterPack() },
            )
            addView(emptyBtns)
        }
        addView(emptyLibraryView)

        emptySearchView = TextView(context).apply {
            text = "没有匹配的生词"
            setTextColor(p.textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            setPadding(0, context.dp(48f), 0, context.dp(48f))
            visibility = View.GONE
        }
        addView(emptySearchView)

        // 7. Editorial Dictionary List (Full-bleed hairline-divided rows, serif English headwords!)
        listView = ListView(context).apply {
            divider = ColorDrawable(p.divider)
            dividerHeight = context.dp(1f)
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(0, 0, 0, context.dp(16f))
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        listAdapter = object : BaseAdapter() {
            override fun getCount(): Int = displayedEntries.size
            override fun getItem(position: Int): VocabEntry = displayedEntries[position]
            override fun getItemId(position: Int): Long = position.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val entry = displayedEntries[position]
                val row = (convertView as? LinearLayout) ?: createDictionaryRow()

                val wordTv = row.findViewWithTag<TextView>("word")
                val phonTv = row.findViewWithTag<TextView>("phon")
                val speakIv = row.findViewWithTag<ImageView>("speak")
                val masterIv = row.findViewWithTag<ImageView>("master")
                val meaningTv = row.findViewWithTag<TextView>("meaning")
                val ctxWrap = row.findViewWithTag<LinearLayout>("ctx_wrap")
                val ctxTv = row.findViewWithTag<TextView>("ctx")
                val metaTv = row.findViewWithTag<TextView>("meta")

                wordTv.text = entry.word
                wordTv.setTextColor(if (entry.mastered) p.textMuted else p.textPrimary)

                phonTv.text = entry.phonetic
                phonTv.visibility = if (entry.phonetic.isNotBlank()) View.VISIBLE else View.GONE

                if (entry.meaning.isNotBlank()) {
                    meaningTv.text = entry.meaning
                    meaningTv.setTextColor(if (entry.mastered) p.textSecondary else p.textBody)
                } else {
                    meaningTv.text = "点击补充释义"
                    meaningTv.setTextColor(p.textMuted)
                }

                if (entry.contextSentence.isNotBlank()) {
                    ctxTv.text = entry.contextSentence
                    ctxWrap.visibility = View.VISIBLE
                } else {
                    ctxWrap.visibility = View.GONE
                }

                val metaParts = ArrayList<String>()
                if (entry.encounters > 0) metaParts += "偶遇 ${entry.encounters} 次"
                if (entry.tags.isNotBlank()) metaParts += entry.tags
                metaTv.text = metaParts.joinToString("  ")
                metaTv.visibility = if (metaParts.isNotEmpty()) View.VISIBLE else View.GONE

                speakIv.setOnClickListener {
                    DictionaryService.speakWord(context, entry.word)
                }

                masterIv.setImageDrawable(
                    UiIcons.drawable(
                        context = context,
                        icon = if (entry.mastered) UiIcons.Icon.CHECK_CIRCLE else UiIcons.Icon.CIRCLE_OUTLINE,
                        color = if (entry.mastered) p.success else p.textMuted,
                        sizeDp = 18.5f,
                        strokeDp = 1.9f,
                    ),
                )
                masterIv.setOnClickListener {
                    PolyglotRuntime.vocab.upsert(word = entry.word, mastered = !entry.mastered)
                    refreshList()
                }

                row.setOnClickListener {
                    showWordDetailOrAddSheet(entry)
                }

                return row
            }
        }
        listView.adapter = listAdapter
        addView(listView)
        refreshList()
    }

    private fun createDictionaryRow(): LinearLayout =
        LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiKit.clearRipple(context.dp(10f), p.ripple)
            setPadding(context.dp(2f), context.dp(13f), 0, context.dp(13f))
            isClickable = true
            isFocusable = true

            val row1 = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(context).apply {
                    tag = "word"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 19.5f)
                    typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                })
                addView(TextView(context).apply {
                    tag = "phon"
                    setTextColor(p.textMuted)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(context.dp(9f), context.dp(1f), context.dp(6f), 0)
                })
                addView(View(context).apply {
                    layoutParams = LayoutParams(0, 1, 1f)
                })
                addView(ImageView(context).apply {
                    tag = "speak"
                    val px = context.dp(36f)
                    layoutParams = LayoutParams(px, px)
                    val pad = context.dp(9f)
                    setPadding(pad, pad, pad, pad)
                    background = UiKit.clearRipple(px / 2, p.ripple)
                    setImageDrawable(UiIcons.drawable(context, UiIcons.Icon.VOLUME, p.textSecondary, 17.5f, 1.9f))
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                })
                addView(ImageView(context).apply {
                    tag = "master"
                    val px = context.dp(36f)
                    layoutParams = LayoutParams(px, px)
                    val pad = context.dp(8.5f)
                    setPadding(pad, pad, pad, pad)
                    background = UiKit.clearRipple(px / 2, p.ripple)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                })
            }
            addView(row1)

            addView(TextView(context).apply {
                tag = "meaning"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.2f)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setLineSpacing(0f, 1.2f)
                setPadding(0, context.dp(2f), context.dp(8f), 0)
            })

            val ctxWrap = LinearLayout(context).apply {
                tag = "ctx_wrap"
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = context.dp(6f)
                    marginEnd = context.dp(6f)
                }
                addView(View(context).apply {
                    background = UiKit.rounded(p.accentSoft, context.dp(2f))
                    layoutParams = LayoutParams(context.dp(2.5f), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                        marginEnd = context.dp(8f)
                    }
                })
                addView(TextView(context).apply {
                    tag = "ctx"
                    setTextColor(p.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
            addView(ctxWrap)

            addView(TextView(context).apply {
                tag = "meta"
                setTextColor(p.textMuted)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(0, context.dp(5f), 0, 0)
            })
        }

    fun refreshList() {
        val all = PolyglotRuntime.vocab.activeEntries()
        val q = searchQuery.trim().lowercase()

        var learningCnt = 0
        var masteredCnt = 0
        var ytCnt = 0
        var missingCnt = 0

        displayedEntries.clear()
        for (item in all) {
            if (item.mastered) masteredCnt++ else learningCnt++
            val isYt = item.tags.contains("YouTube", ignoreCase = true) || item.contextSentence.isNotBlank()
            if (isYt) ytCnt++
            if (item.meaning.isBlank() || item.phonetic.isBlank()) missingCnt++

            val passFilter = when (activeFilter) {
                Filter.ALL -> true
                Filter.LEARNING -> !item.mastered
                Filter.MASTERED -> item.mastered
                Filter.YOUTUBE -> isYt
            }
            if (!passFilter) continue
            if (q.isNotEmpty()) {
                val hit = item.word.contains(q) ||
                    item.meaning.lowercase().contains(q) ||
                    item.tags.lowercase().contains(q) ||
                    item.contextSentence.lowercase().contains(q)
                if (!hit) continue
            }
            displayedEntries += item
        }

        countSummaryView.text = "${all.size} 词"

        if (all.isNotEmpty()) {
            progressRow.visibility = View.VISIBLE
            val ratio = (masteredCnt.toFloat() / all.size.toFloat()).coerceIn(0f, 1f)
            (progressFillView.layoutParams as LayoutParams).weight = ratio
            val restView = progressRow.findViewWithTag<View>("progress_rest")
            (restView?.layoutParams as? LayoutParams)?.weight = (1f - ratio).coerceAtLeast(0.001f)
            progressFillView.requestLayout()
            progressLabelView.text = "已掌握 $masteredCnt/${all.size}"
        } else {
            progressRow.visibility = View.GONE
        }

        if (isAutoFilling || missingCnt > 0) {
            missingBanner.visibility = View.VISIBLE
            if (!isAutoFilling) {
                missingBannerText.text = "$missingCnt 个词缺少音标或释义"
                autoFillBtn.setButtonLabel("补全")
            }
        } else {
            missingBanner.visibility = View.GONE
        }

        val counts = mapOf(
            Filter.ALL to all.size,
            Filter.LEARNING to learningCnt,
            Filter.MASTERED to masteredCnt,
            Filter.YOUTUBE to ytCnt,
        )
        val baseLabels = mapOf(
            Filter.ALL to "全部",
            Filter.LEARNING to "学习中",
            Filter.MASTERED to "已掌握",
            Filter.YOUTUBE to "视频收藏",
        )
        for ((f, chip) in filterChips) {
            val active = f == activeFilter
            val cnt = counts[f] ?: 0
            chip.text = "${baseLabels[f]} $cnt"
            chip.background = if (active) {
                UiKit.rounded(p.accentSoft, context.dp(10f))
            } else {
                UiKit.clearRipple(context.dp(10f), p.ripple)
            }
            chip.setTextColor(if (active) p.accentText else p.textSecondary)
            chip.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }

        emptyLibraryView.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
        emptySearchView.visibility = if (all.isNotEmpty() && displayedEntries.isEmpty()) View.VISIBLE else View.GONE
        listView.visibility = if (displayedEntries.isNotEmpty()) View.VISIBLE else View.GONE
        listAdapter.notifyDataSetChanged()
    }

    private fun importStarterPack() {
        val stats = PolyglotRuntime.vocab.mergeEntries(
            BuiltInLexicon.starterPackVocabEntries(),
            preferIncomingFieldsWhenBlankOnly = true,
        )
        Toast.makeText(context, "已装入 ${stats.added} 个高频词", Toast.LENGTH_SHORT).show()
        refreshList()
    }

    fun handleImportedContent(rawText: String, fileNameHint: String = "", tagHint: String = "") {
        val report = UniversalVocabImporter.parse(rawText, fileNameHint = fileNameHint, defaultTag = tagHint)
        if (report.entries.isEmpty()) {
            Toast.makeText(context, "未能识别出有效英文单词", Toast.LENGTH_LONG).show()
            return
        }
        val stats = PolyglotRuntime.vocab.mergeEntries(
            report.entries,
            preferIncomingFieldsWhenBlankOnly = true,
        )
        refreshList()
        Toast.makeText(
            context,
            "已导入（${report.detectedFormat}）：新增 ${stats.added} 词，更新 ${stats.updated} 词",
            Toast.LENGTH_LONG,
        ).show()
    }

    private fun showMoreMenuSheet() {
        val entries = PolyglotRuntime.vocab.activeEntries()
        val options = listOf(
            "补全缺失音标与释义",
            "导出 JSON 备份 (.json)",
            "导出 CSV 表格 (.csv)",
            "导出 Anki 牌组 (.tsv)",
            "分享文本词表",
            "装入 50 个高频词包",
            "清空全部生词",
        )
        UiKit.showOptionSheet(
            activity = activity,
            title = "词库管理（${entries.size} 词）",
            options = options,
            destructiveIndices = setOf(6),
            p = p,
        ) { which ->
            when (which) {
                0 -> runBatchAutoFill()
                1 -> {
                    if (entries.isEmpty()) {
                        Toast.makeText(context, "词本为空", Toast.LENGTH_SHORT).show()
                    } else {
                        onExportToFile("polyglot_vocab.json", "application/json", UniversalVocabImporter.exportAsJson(entries))
                    }
                }
                2 -> {
                    if (entries.isEmpty()) {
                        Toast.makeText(context, "词本为空", Toast.LENGTH_SHORT).show()
                    } else {
                        onExportToFile("polyglot_vocab.csv", "text/csv", UniversalVocabImporter.exportAsCsv(entries))
                    }
                }
                3 -> {
                    if (entries.isEmpty()) {
                        Toast.makeText(context, "词本为空", Toast.LENGTH_SHORT).show()
                    } else {
                        onExportToFile("polyglot_anki.tsv", "text/tab-separated-values", UniversalVocabImporter.exportAsAnkiTsv(entries))
                    }
                }
                4 -> {
                    if (entries.isEmpty()) {
                        Toast.makeText(context, "词本为空", Toast.LENGTH_SHORT).show()
                    } else {
                        val plain = entries.joinToString("\n") { e ->
                            buildString {
                                append(e.word)
                                if (e.phonetic.isNotBlank()) append(" ").append(e.phonetic)
                                if (e.meaning.isNotBlank()) append(" - ").append(e.meaning)
                            }
                        }
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, plain)
                        }
                        activity.startActivity(Intent.createChooser(send, "分享词表"))
                    }
                }
                5 -> importStarterPack()
                6 -> {
                    if (entries.isEmpty()) {
                        Toast.makeText(context, "词本已是空的", Toast.LENGTH_SHORT).show()
                    } else {
                        UiKit.showConfirmSheet(
                            activity = activity,
                            title = "清空全部生词？",
                            message = "将移除当前 ${entries.size} 个词条。建议先导出或完成云同步再清空。",
                            confirmLabel = "清空",
                            isDanger = true,
                            p = p,
                        ) {
                            val removed = PolyglotRuntime.vocab.clearAllActive()
                            refreshList()
                            Toast.makeText(context, "已清空 $removed 个词条", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }

    private fun showImportHubSheet() {
        UiKit.showBottomSheet(activity, p = p) { dialog, box ->
            val header = LinearLayout(activity).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(activity).apply {
                    text = "导入生词"
                    setTextColor(p.textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                    typeface = Typeface.DEFAULT_BOLD
                    layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                addView(UiKit.iconCircleButton(activity, UiIcons.Icon.CLOSE, p.textSecondary, p.bgElevated, 34f, 15f, p.ripple) {
                    dialog.dismiss()
                })
            }
            box.addView(header)

            box.addView(TextView(activity).apply {
                text = "支持 TXT、CSV、TSV、Anki、欧路/有道 XML、JSON，或直接粘贴英文文章提取生词。"
                setTextColor(p.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setLineSpacing(0f, 1.24f)
                setPadding(0, context.dp(6f), 0, context.dp(14f))
            })

            val quickRow = LinearLayout(activity).apply {
                orientation = HORIZONTAL
                layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = context.dp(10f)
                }
            }
            quickRow.addView(
                UiKit.button(
                    context = activity,
                    label = "选择文件",
                    bgColor = p.bgElevated,
                    textColor = p.textPrimary,
                    icon = UiIcons.Icon.IMPORT,
                    rippleColor = p.ripple,
                ) {
                    dialog.dismiss()
                    onPickImportFile()
                }.apply {
                    layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = context.dp(8f)
                    }
                },
            )
            val pasteClipBtn = UiKit.button(
                context = activity,
                label = "读取剪贴板",
                bgColor = p.bgElevated,
                textColor = p.textPrimary,
                icon = UiIcons.Icon.CLIPBOARD,
                rippleColor = p.ripple,
            ) {}.apply {
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            quickRow.addView(pasteClipBtn)
            box.addView(quickRow)

            val tagInput = UiKit.inputField(activity, "分组标签（可选，如 雅思）", p = p).apply {
                layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = context.dp(8f)
                }
            }
            box.addView(tagInput)

            val pasteInput = UiKit.inputField(
                context = activity,
                hintText = "在此粘贴单词列表、表格或英文段落…",
                multiLine = true,
                p = p,
            ).apply {
                minLines = 5
            }
            box.addView(pasteInput)

            pasteClipBtn.setOnClickListener {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                if (clip.isBlank()) {
                    Toast.makeText(context, "剪贴板为空", Toast.LENGTH_SHORT).show()
                } else {
                    pasteInput.setText(clip)
                }
            }

            val confirmRow = LinearLayout(activity).apply {
                orientation = HORIZONTAL
                layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = context.dp(14f)
                }
            }
            confirmRow.addView(
                UiKit.button(activity, "取消", p.bgElevated, p.textSecondary, rippleColor = p.ripple) {
                    dialog.dismiss()
                }.apply {
                    layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f).apply {
                        marginEnd = context.dp(10f)
                    }
                },
            )
            confirmRow.addView(
                UiKit.button(activity, "解析导入", p.accent, p.accentOnFill, rippleColor = p.ripple) {
                    val raw = pasteInput.text?.toString().orEmpty()
                    val tag = tagInput.text?.toString()?.trim().orEmpty()
                    if (raw.isBlank()) {
                        Toast.makeText(context, "请先粘贴文本或选择文件", Toast.LENGTH_SHORT).show()
                        return@button
                    }
                    dialog.dismiss()
                    handleImportedContent(raw, tagHint = tag)
                }.apply {
                    layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f)
                },
            )
            box.addView(confirmRow)
        }
    }

    private fun runBatchAutoFill() {
        if (isAutoFilling) return
        val missingCount = PolyglotRuntime.vocab.activeEntries().count { it.meaning.isBlank() || it.phonetic.isBlank() }
        if (missingCount == 0) {
            Toast.makeText(context, "所有词条均已有音标和释义", Toast.LENGTH_SHORT).show()
            return
        }
        isAutoFilling = true
        missingBanner.visibility = View.VISIBLE
        autoFillBtn.isEnabled = false
        val batchTotal = minOf(missingCount, 100)
        missingBannerText.text = "正在联网补全…"
        autoFillBtn.setButtonLabel("0/$batchTotal")

        DictionaryService.autoFillMissingVocabAsync(
            maxBatch = 100,
            onProgress = { done, total ->
                autoFillBtn.setButtonLabel("$done/$total")
            },
            onComplete = { filled ->
                isAutoFilling = false
                autoFillBtn.isEnabled = true
                autoFillBtn.setButtonLabel("补全")
                refreshList()
                Toast.makeText(context, "已补全 $filled 个词条", Toast.LENGTH_SHORT).show()
            },
        )
    }

    private fun showWordDetailOrAddSheet(existing: VocabEntry?) {
        UiKit.showBottomSheet(activity, p = p) { dialog, box ->
            val header = LinearLayout(activity).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, context.dp(6f))
            }

            // Tap the serif headword itself to pronounce!
            val wordTapArea = LinearLayout(activity).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiKit.clearRipple(context.dp(10f), p.ripple)
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = context.dp(8f)
                }
                addView(TextView(activity).apply {
                    text = existing?.word ?: "添加生词"
                    setTextColor(p.textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (existing != null) 25f else 19f)
                    typeface = if (existing != null) {
                        Typeface.create(Typeface.SERIF, Typeface.BOLD)
                    } else {
                        Typeface.DEFAULT_BOLD
                    }
                })
                if (existing != null) {
                    addView(
                        UiIcons.imageView(activity, UiIcons.Icon.VOLUME, p.accentText, 18f, 2f).apply {
                            layoutParams = LayoutParams(context.dp(18f), context.dp(18f)).apply {
                                marginStart = context.dp(10f)
                            }
                        },
                    )
                    setOnClickListener { DictionaryService.speakWord(context, existing.word) }
                }
            }
            header.addView(wordTapArea)
            header.addView(
                UiKit.iconCircleButton(activity, UiIcons.Icon.CLOSE, p.textSecondary, p.bgElevated, 34f, 15f, p.ripple) {
                    dialog.dismiss()
                },
            )
            box.addView(header)

            var masteredState = existing?.mastered == true
            if (existing != null) {
                val statusRow = LinearLayout(activity).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 0, 0, context.dp(10f))
                }
                val masterChip = TextView(activity).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(context.dp(10f), context.dp(5f), context.dp(10f), context.dp(5f))
                }
                fun updateMasterChip() {
                    masterChip.text = if (masteredState) "已掌握（点此改为学习中）" else "学习中（点此标为已掌握）"
                    masterChip.setTextColor(if (masteredState) p.success else p.textSecondary)
                    masterChip.background = UiKit.ripple(
                        fillColor = if (masteredState) p.successSoft else p.bgElevated,
                        radiusPx = context.dp(10f),
                        rippleColor = p.ripple,
                    )
                }
                updateMasterChip()
                masterChip.setOnClickListener {
                    masteredState = !masteredState
                    updateMasterChip()
                }
                statusRow.addView(masterChip)
                if (existing.encounters > 0) {
                    statusRow.addView(TextView(activity).apply {
                        text = "偶遇 ${existing.encounters} 次"
                        setTextColor(p.textMuted)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setPadding(context.dp(10f), 0, 0, 0)
                    })
                }
                box.addView(statusRow)
            }

            if (existing != null && existing.contextSentence.isNotBlank()) {
                val quoteCard = LinearLayout(activity).apply {
                    orientation = VERTICAL
                    background = UiKit.rounded(p.bgInput, context.dp(12f))
                    setPadding(context.dp(13f), context.dp(10f), context.dp(13f), context.dp(10f))
                    layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = context.dp(6f)
                    }
                }
                quoteCard.addView(TextView(activity).apply {
                    text = existing.contextSentence
                    setTextColor(p.textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    typeface = Typeface.SERIF
                    setLineSpacing(0f, 1.25f)
                })
                if (existing.contextTranslation.isNotBlank()) {
                    quoteCard.addView(TextView(activity).apply {
                        text = existing.contextTranslation
                        setTextColor(p.textSecondary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setPadding(0, context.dp(4f), 0, 0)
                    })
                }
                box.addView(quoteCard)
            }

            val wordInput = if (existing == null) {
                box.addView(UiKit.fieldLabel(activity, "单词或短语", p))
                UiKit.inputField(activity, "例如 resilient 或 take for granted", p = p).also { box.addView(it) }
            } else {
                null
            }

            box.addView(UiKit.fieldLabel(activity, "音标", p))
            val phonInput = UiKit.inputField(activity, "留空自动获取", existing?.phonetic.orEmpty(), p = p)
            box.addView(phonInput)

            box.addView(UiKit.fieldLabel(activity, "释义", p))
            val meaningInput = UiKit.inputField(activity, "留空自动翻译", existing?.meaning.orEmpty(), p = p)
            box.addView(meaningInput)

            box.addView(UiKit.fieldLabel(activity, "标签", p))
            val tagInput = UiKit.inputField(activity, "可选", existing?.tags.orEmpty(), p = p)
            box.addView(tagInput)

            val footer = LinearLayout(activity).apply {
                orientation = HORIZONTAL
                layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = context.dp(16f)
                }
            }

            if (existing != null) {
                footer.addView(
                    UiKit.button(
                        context = activity,
                        label = "删除",
                        bgColor = p.dangerSoft,
                        textColor = p.danger,
                        icon = UiIcons.Icon.TRASH,
                        rippleColor = p.ripple,
                    ) {
                        PolyglotRuntime.vocab.delete(existing.word)
                        dialog.dismiss()
                        refreshList()
                    }.apply {
                        layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            marginEnd = context.dp(10f)
                        }
                    },
                )
            } else {
                footer.addView(
                    UiKit.button(activity, "取消", p.bgElevated, p.textSecondary, rippleColor = p.ripple) {
                        dialog.dismiss()
                    }.apply {
                        layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f).apply {
                            marginEnd = context.dp(10f)
                        }
                    },
                )
            }

            footer.addView(
                UiKit.button(activity, "保存", p.accent, p.accentOnFill, rippleColor = p.ripple) {
                    val w = existing?.word ?: VocabEntry.normalizeWord(wordInput?.text?.toString().orEmpty())
                    if (w.isBlank()) {
                        Toast.makeText(context, "请输入英文单词", Toast.LENGTH_SHORT).show()
                        return@button
                    }
                    val ph = phonInput.text?.toString()?.trim().orEmpty()
                    val mn = meaningInput.text?.toString()?.trim().orEmpty()
                    val tg = tagInput.text?.toString()?.trim().orEmpty()
                    PolyglotRuntime.vocab.upsert(
                        word = w,
                        phonetic = ph,
                        meaning = mn,
                        tags = tg,
                        mastered = masteredState,
                    )
                    dialog.dismiss()
                    refreshList()
                    if (ph.isBlank() || mn.isBlank()) {
                        DictionaryService.lookupWordAsync(w) { res ->
                            PolyglotRuntime.vocab.upsert(
                                word = w,
                                phonetic = ph.ifBlank { res.phonetic },
                                meaning = mn.ifBlank { res.chineseMeaning },
                                tags = tg,
                            )
                            refreshList()
                        }
                    }
                }.apply {
                    layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f)
                },
            )
            box.addView(footer)
        }
    }
}
