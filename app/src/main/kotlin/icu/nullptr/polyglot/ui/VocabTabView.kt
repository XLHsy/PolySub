package icu.nullptr.polyglot.ui

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import java.util.concurrent.atomic.AtomicLong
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
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.ui.UiKit.dp
import icu.nullptr.polyglot.ui.UiKit.setButtonLabel
import icu.nullptr.polyglot.vocab.BuiltInLexicon
import icu.nullptr.polyglot.vocab.DictionaryService
import icu.nullptr.polyglot.vocab.IeltsSynonymBank
import icu.nullptr.polyglot.vocab.SrsScheduler
import icu.nullptr.polyglot.vocab.UniversalVocabImporter
import icu.nullptr.polyglot.vocab.VocabEntry
import icu.nullptr.polyglot.vocab.VocabTestEngine

class VocabTabView(
    private val activity: Activity,
    private val onPickImportFile: () -> Unit,
    private val onPickSubtitleCorpus: () -> Unit,
    private val onExportToFile: (fileName: String, mimeType: String, content: String) -> Unit,
) : LinearLayout(activity) {

    private enum class Filter { ALL, DUE, LEARNING, MASTERED, IELTS, YOUTUBE }

    private val p = UiKit.palette(activity)
    private val masteredIconDrawable = UiIcons.drawable(activity, UiIcons.Icon.CHECK_CIRCLE, p.success, 18.5f, 1.9f)
    private val unmasteredIconDrawable = UiIcons.drawable(activity, UiIcons.Icon.CIRCLE_OUTLINE, p.textMuted, 18.5f, 1.9f)

    private var activeFilter = Filter.ALL
    private var searchQuery = ""
    private var isAutoFilling = false
    private val displayedEntries = ArrayList<VocabEntry>()
    private val uiHandler = Handler(Looper.getMainLooper())
    private val refreshGeneration = AtomicLong(0L)
    private val searchDebounceRunnable = Runnable { refreshList() }

    private val countSummaryView: TextView
    private val reviewToolBtn: LinearLayout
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

        // 1b. Learning Toolkit Strip: SRS Flashcard Review · Vocab Size Test · Word Freq / TV Shows
        val toolStrip = LinearLayout(context).apply {
            orientation = HORIZONTAL
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = context.dp(10f)
            }
        }
        reviewToolBtn = UiKit.button(
            context = context,
            label = "复习",
            bgColor = p.accentSoft,
            textColor = p.accentText,
            icon = UiIcons.Icon.FLASHCARD,
            strokeColor = if (p.isDark) 0x3CE5A93B else 0x2AB8730B,
            compact = true,
            rippleColor = p.ripple,
        ) {
            ReviewDialog.show(activity) { refreshList() }
        }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f).apply {
                marginEnd = context.dp(7f)
            }
        }
        val testToolBtn = UiKit.button(
            context = context,
            label = "词汇测试",
            bgColor = p.bgElevated,
            textColor = p.textPrimary,
            icon = UiIcons.Icon.QUIZ,
            compact = true,
            rippleColor = p.ripple,
        ) {
            VocabTestDialog.show(activity) { refreshList() }
        }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = context.dp(7f)
            }
        }
        val statsToolBtn = UiKit.button(
            context = context,
            label = "词频/剧集",
            bgColor = p.bgElevated,
            textColor = p.textPrimary,
            icon = UiIcons.Icon.CHART,
            compact = true,
            rippleColor = p.ripple,
        ) {
            openStatsDialog()
        }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        toolStrip.addView(reviewToolBtn)
        toolStrip.addView(testToolBtn)
        toolStrip.addView(statsToolBtn)
        addView(toolStrip)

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
                uiHandler.removeCallbacks(searchDebounceRunnable)
                if (searchQuery.isEmpty()) {
                    refreshList()
                } else {
                    uiHandler.postDelayed(searchDebounceRunnable, 120L)
                }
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
            Filter.DUE to "待复习",
            Filter.LEARNING to "学习中",
            Filter.MASTERED to "已掌握",
            Filter.IELTS to "雅思",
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
                    label = "装入雅思词库",
                    bgColor = p.bgElevated,
                    textColor = p.textPrimary,
                    icon = UiIcons.Icon.SPARKLES,
                    compact = true,
                    rippleColor = p.ripple,
                ) { showIeltsPackSheet() },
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
                metaParts += entry.proficiencyLabel()
                if (entry.encounters > 0) metaParts += "偶遇 ${entry.encounters} 次"
                if (entry.reviewCount > 0) metaParts += "复习 ${entry.reviewCount} 次"
                if (entry.tags.isNotBlank()) metaParts += entry.tags
                metaTv.text = metaParts.joinToString("  ·  ")
                metaTv.visibility = if (metaParts.isNotEmpty()) View.VISIBLE else View.GONE

                speakIv.setOnClickListener {
                    DictionaryService.speakWord(context, entry.word)
                }

                masterIv.setImageDrawable(if (entry.mastered) masteredIconDrawable else unmasteredIconDrawable)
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
        BuiltInLexicon.warmUpAsync()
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

    private data class ComputedListSnapshot(
        val totalCount: Int,
        val dueCnt: Int,
        val learningCnt: Int,
        val masteredCnt: Int,
        val ieltsCnt: Int,
        val ytCnt: Int,
        val missingCnt: Int,
        val matched: List<VocabEntry>,
    )

    private fun computeListSnapshot(
        all: List<VocabEntry>,
        filter: Filter,
        q: String,
        nowMs: Long,
    ): ComputedListSnapshot {
        var dueCnt = 0
        var learningCnt = 0
        var masteredCnt = 0
        var ieltsCnt = 0
        var ytCnt = 0
        var missingCnt = 0
        val matched = ArrayList<VocabEntry>(minOf(all.size, 512))

        for (item in all) {
            val isDue = SrsScheduler.isDue(item, nowMs)
            if (isDue) dueCnt++
            if (item.mastered) masteredCnt++ else learningCnt++
            val isIelts = item.isIeltsTagged() || BuiltInLexicon.isIeltsWord(item.word)
            if (isIelts) ieltsCnt++
            val isYt = item.tags.contains("YouTube", ignoreCase = true) ||
                item.contextSentence.isNotBlank() ||
                item.hasVideoSource()
            if (isYt) ytCnt++
            if (item.needsAutoFill()) missingCnt++

            val passFilter = when (filter) {
                Filter.ALL -> true
                Filter.DUE -> isDue
                Filter.LEARNING -> !item.mastered
                Filter.MASTERED -> item.mastered
                Filter.IELTS -> isIelts
                Filter.YOUTUBE -> isYt
            }
            if (!passFilter) continue
            if (q.isNotEmpty()) {
                val hit = item.word.contains(q) ||
                    item.meaning.contains(q, ignoreCase = true) ||
                    item.tags.contains(q, ignoreCase = true) ||
                    item.contextSentence.contains(q, ignoreCase = true) ||
                    item.videoTitle.contains(q, ignoreCase = true)
                if (!hit) continue
            }
            matched += item
        }
        return ComputedListSnapshot(
            totalCount = all.size,
            dueCnt = dueCnt,
            learningCnt = learningCnt,
            masteredCnt = masteredCnt,
            ieltsCnt = ieltsCnt,
            ytCnt = ytCnt,
            missingCnt = missingCnt,
            matched = matched,
        )
    }

    private fun applyListSnapshot(snap: ComputedListSnapshot) {
        if (activity.isFinishing || activity.isDestroyed) return
        displayedEntries.clear()
        displayedEntries.addAll(snap.matched)

        countSummaryView.text = "${snap.totalCount} 词"
        reviewToolBtn.setButtonLabel(if (snap.dueCnt > 0) "复习 ${snap.dueCnt}" else "闪卡复习")

        if (snap.totalCount > 0) {
            progressRow.visibility = View.VISIBLE
            val ratio = (snap.masteredCnt.toFloat() / snap.totalCount.toFloat()).coerceIn(0f, 1f)
            (progressFillView.layoutParams as LayoutParams).weight = ratio
            val restView = progressRow.findViewWithTag<View>("progress_rest")
            (restView?.layoutParams as? LayoutParams)?.weight = (1f - ratio).coerceAtLeast(0.001f)
            progressFillView.requestLayout()
            progressLabelView.text = "已掌握 ${snap.masteredCnt}/${snap.totalCount}"
        } else {
            progressRow.visibility = View.GONE
        }

        if (isAutoFilling || snap.missingCnt > 0) {
            missingBanner.visibility = View.VISIBLE
            if (!isAutoFilling) {
                missingBannerText.text = "${snap.missingCnt} 个词缺少音标或释义"
                autoFillBtn.setButtonLabel("补全")
            }
        } else {
            missingBanner.visibility = View.GONE
        }

        val counts = mapOf(
            Filter.ALL to snap.totalCount,
            Filter.DUE to snap.dueCnt,
            Filter.LEARNING to snap.learningCnt,
            Filter.MASTERED to snap.masteredCnt,
            Filter.IELTS to snap.ieltsCnt,
            Filter.YOUTUBE to snap.ytCnt,
        )
        val baseLabels = mapOf(
            Filter.ALL to "全部",
            Filter.DUE to "待复习",
            Filter.LEARNING to "学习中",
            Filter.MASTERED to "已掌握",
            Filter.IELTS to "雅思",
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

        emptyLibraryView.visibility = if (snap.totalCount == 0) View.VISIBLE else View.GONE
        emptySearchView.visibility = if (snap.totalCount > 0 && displayedEntries.isEmpty()) View.VISIBLE else View.GONE
        listView.visibility = if (displayedEntries.isNotEmpty()) View.VISIBLE else View.GONE
        listAdapter.notifyDataSetChanged()
    }

    fun refreshList() {
        val gen = refreshGeneration.incrementAndGet()
        val filter = activeFilter
        val q = searchQuery.trim().lowercase()
        val approxCount = PolyglotRuntime.vocab.activeCount()

        // Fast synchronous path for small vocabularies; background executor for large lexicons (e.g. 3,628+ Zhenjing)
        if (approxCount <= 250) {
            val snap = computeListSnapshot(PolyglotRuntime.vocab.activeEntries(), filter, q, System.currentTimeMillis())
            applyListSnapshot(snap)
            return
        }

        PolyglotRuntime.ioExecutor.execute {
            if (gen != refreshGeneration.get()) return@execute
            val all = PolyglotRuntime.vocab.activeEntries()
            if (gen != refreshGeneration.get()) return@execute
            val snap = computeListSnapshot(all, filter, q, System.currentTimeMillis())
            uiHandler.post {
                if (gen == refreshGeneration.get()) {
                    applyListSnapshot(snap)
                }
            }
        }
    }

    fun openStatsDialog() {
        StatsDialog.show(
            activity = activity,
            onPickSubtitleCorpus = onPickSubtitleCorpus,
            onExportCsv = { fileName, content -> onExportToFile(fileName, "text/csv", content) },
            onVocabUpdated = { refreshList() },
        )
    }

    private fun showIeltsPackSheet() {
        val options = listOf(
            "《雅思词汇真经》完整版（3,628 词 · 22 主题词群）",
            "《雅思词汇真经》按章节自选导入（22 章可选）",
            "通用雅思词库完整版（约 3,575 词 · 分级备考）",
            "雅思核心 + 高阶（约 1,900 词 · 跳过基础词）",
            "雅思 Band 7+ 高阶词（约 1,260 词 · 冲刺高分）",
            "雅思基础词（约 1,676 词 · 夯实四级/基础）",
            "50 高频体验包（快速体验高亮效果）",
        )
        UiKit.showOptionSheet(
            activity = activity,
            title = "选择内置雅思词库",
            options = options,
            p = p,
        ) { which ->
            when (which) {
                0 -> importZhenjingPack(null, "《雅思词汇真经》完整版")
                1 -> showZhenjingChapterPickerSheet()
                2 -> importIeltsPack(BuiltInLexicon.TIER_FILTER_ALL, "通用雅思词库")
                3 -> importIeltsPack(BuiltInLexicon.TIER_FILTER_CORE_PLUS, "雅思核心+高阶词库")
                4 -> importIeltsPack(BuiltInLexicon.TIER_FILTER_ADVANCED, "雅思高阶词库")
                5 -> importIeltsPack(BuiltInLexicon.TIER_FILTER_BASIC, "雅思基础词库")
                6 -> importStarterPack()
            }
        }
    }

    private fun showZhenjingChapterPickerSheet() {
        val chapters = BuiltInLexicon.zhenjingChapters()
        if (chapters.isEmpty()) {
            Toast.makeText(context, "词汇真经资源正在加载，请稍候重试", Toast.LENGTH_SHORT).show()
            return
        }
        val selected = LinkedHashSet<String>()
        UiKit.showBottomSheet(activity, p = p) { dialog, box ->
            val header = LinearLayout(activity).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(activity).apply {
                    text = "《雅思词汇真经》按章导入"
                    setTextColor(p.textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f)
                    typeface = Typeface.DEFAULT_BOLD
                    layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                addView(
                    UiKit.iconCircleButton(activity, UiIcons.Icon.CLOSE, p.textSecondary, p.bgElevated, 34f, 15f, p.ripple) {
                        dialog.dismiss()
                    },
                )
            }
            box.addView(header)

            lateinit var selectAllBtn: TextView
            lateinit var importBtn: LinearLayout
            val tileUpdaters = ArrayList<() -> Unit>(chapters.size)

            fun refreshSummary() {
                val wordTotal = chapters.filter { it.first in selected }.sumOf { it.second }
                selectAllBtn.text = if (selected.size == chapters.size) "取消全选" else "全选 22 章"
                importBtn.setButtonLabel(
                    if (selected.isEmpty()) "请先选择章节" else "导入已选（${selected.size} 章 · $wordTotal 词）",
                )
                importBtn.alpha = if (selected.isEmpty()) 0.55f else 1f
            }

            val subRow = LinearLayout(activity).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, context.dp(6f), 0, context.dp(10f))
                addView(TextView(activity).apply {
                    text = "导入后自动打上章节标签，搜索章节名即可专项复习"
                    setTextColor(p.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = context.dp(8f)
                    }
                })
            }
            selectAllBtn = TextView(activity).apply {
                text = "全选 22 章"
                setTextColor(p.accentText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                background = UiKit.ripple(p.accentSoft, context.dp(8f), rippleColor = p.ripple)
                setPadding(context.dp(9f), context.dp(5f), context.dp(9f), context.dp(5f))
                setOnClickListener {
                    if (selected.size == chapters.size) {
                        selected.clear()
                    } else {
                        chapters.forEach { selected.add(it.first) }
                    }
                    tileUpdaters.forEach { it() }
                    refreshSummary()
                }
            }
            subRow.addView(selectAllBtn)
            box.addView(subRow)

            // 2-column compact grid for all 22 chapters
            var idx = 0
            while (idx < chapters.size) {
                val row = LinearLayout(activity).apply {
                    orientation = HORIZONTAL
                    layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        if (idx > 0) topMargin = context.dp(6f)
                    }
                }
                for (col in 0..1) {
                    val itemIdx = idx + col
                    if (itemIdx >= chapters.size) {
                        row.addView(View(activity).apply {
                            layoutParams = LayoutParams(0, 1, 1f).apply {
                                if (col == 0) marginEnd = context.dp(6f)
                            }
                        })
                        continue
                    }
                    val (chName, chCount) = chapters[itemIdx]
                    val titleTv = TextView(activity).apply {
                        text = String.format(java.util.Locale.US, "%02d  %s", itemIdx + 1, chName)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        typeface = Typeface.DEFAULT_BOLD
                        isSingleLine = true
                        ellipsize = TextUtils.TruncateAt.END
                    }
                    val countTv = TextView(activity).apply {
                        text = "$chCount 词"
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setPadding(0, context.dp(1.5f), 0, 0)
                    }
                    val tile = LinearLayout(activity).apply {
                        orientation = VERTICAL
                        setPadding(context.dp(11f), context.dp(8f), context.dp(10f), context.dp(8f))
                        layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (col == 0) marginEnd = context.dp(6f)
                        }
                        addView(titleTv)
                        addView(countTv)
                    }
                    fun updateTile() {
                        val on = chName in selected
                        tile.background = UiKit.ripple(
                            fillColor = if (on) p.accentSoft else p.bgElevated,
                            radiusPx = context.dp(11f),
                            strokeColor = if (on) p.accent else p.strokeSubtle,
                            strokeWidth = context.dp(if (on) 1.2f else 1f),
                            rippleColor = p.ripple,
                        )
                        titleTv.setTextColor(if (on) p.accentText else p.textPrimary)
                        countTv.setTextColor(if (on) p.accentText else p.textMuted)
                    }
                    updateTile()
                    tileUpdaters += ::updateTile
                    tile.setOnClickListener {
                        if (chName in selected) selected.remove(chName) else selected.add(chName)
                        updateTile()
                        refreshSummary()
                    }
                    row.addView(tile)
                }
                box.addView(row)
                idx += 2
            }

            importBtn = UiKit.button(
                context = activity,
                label = "请先选择章节",
                bgColor = p.accent,
                textColor = p.accentOnFill,
                icon = UiIcons.Icon.IMPORT,
                rippleColor = p.ripple,
            ) {
                if (selected.isEmpty()) {
                    Toast.makeText(context, "请至少选择 1 个章节", Toast.LENGTH_SHORT).show()
                    return@button
                }
                val chosen = selected.toSet()
                val label = if (chosen.size == 1) {
                    "《词汇真经》${chosen.first()}"
                } else {
                    "《词汇真经》${chosen.size} 个章节"
                }
                dialog.dismiss()
                importZhenjingPack(chosen, label)
            }.apply {
                layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = context.dp(14f)
                }
            }
            refreshSummary()
            box.addView(importBtn)
        }
    }

    private fun importZhenjingPack(chapterFilters: Set<String>?, label: String) {
        Toast.makeText(context, "正在装入 $label…", Toast.LENGTH_SHORT).show()
        Thread {
            val pack = BuiltInLexicon.zhenjingPackVocabEntries(chapterFilters)
            val stats = PolyglotRuntime.vocab.mergeEntries(pack, preferIncomingFieldsWhenBlankOnly = true)
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                refreshList()
                Toast.makeText(
                    context,
                    "已装入 $label：新增 ${stats.added} 词，更新 ${stats.updated} 词",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }.apply { isDaemon = true }.start()
    }

    private fun importIeltsPack(tierFilter: String, label: String) {
        Toast.makeText(context, "正在装入 $label…", Toast.LENGTH_SHORT).show()
        Thread {
            val pack = BuiltInLexicon.ieltsPackVocabEntries(tierFilter)
            val stats = PolyglotRuntime.vocab.mergeEntries(pack, preferIncomingFieldsWhenBlankOnly = true)
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                refreshList()
                Toast.makeText(
                    context,
                    "已装入 $label：新增 ${stats.added} 词，更新 ${stats.updated} 词",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }.apply { isDaemon = true }.start()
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
        val archiveExtras = UniversalVocabImporter.restoreStudyArchiveExtrasIfPresent(rawText)
        if (report.entries.isEmpty() && !archiveExtras.hasAnyRestored()) {
            Toast.makeText(context, "未能识别出有效英文单词", Toast.LENGTH_LONG).show()
            return
        }
        val stats = if (report.entries.isNotEmpty()) {
            PolyglotRuntime.vocab.mergeEntries(
                report.entries,
                preferIncomingFieldsWhenBlankOnly = true,
            )
        } else {
            null
        }
        refreshList()
        val msg = if (stats != null) {
            "已导入（${report.detectedFormat}）：新增 ${stats.added} 词，更新 ${stats.updated} 词${archiveExtras.formatSuffix()}"
        } else {
            "已恢复学习档案${archiveExtras.formatSuffix()}"
        }
        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
    }

    private fun buildFullStudyArchiveJson(entries: List<VocabEntry>): String {
        val gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
        val root = JsonObject().apply {
            addProperty("schemaVersion", 2)
            addProperty("exportedAt", System.currentTimeMillis())
            addProperty("vocabCount", entries.size)
            addProperty("masteredCount", entries.count { it.mastered })
            add("vocab", JsonParser.parseString(UniversalVocabImporter.exportAsJson(entries)))
            add("wordStats", JsonParser.parseString(PolyglotRuntime.wordStats.exportFullJson()))
            add("vocabTestHistory", JsonParser.parseString(VocabTestEngine.exportHistoryJson()))
        }
        return gson.toJson(root)
    }

    private fun showMoreMenuSheet() {
        val entries = PolyglotRuntime.vocab.activeEntries()
        val masteredEntries = entries.filter { it.mastered }
        val options = listOf(
            "装入内置雅思词库（含词汇真经）",
            "补全缺失音标与释义",
            "导出完整学习档案 (.json 含熟练度/词频/测验)",
            "导出词库表格 CSV (.csv 含熟练度与复习进度)",
            "仅导出已掌握单词 (.csv · ${masteredEntries.size} 词)",
            "导出 Anki 牌组 (.tsv)",
            "分享文本词表",
            "清空全部生词",
        )
        UiKit.showOptionSheet(
            activity = activity,
            title = "词库管理（${entries.size} 词 · 已掌握 ${masteredEntries.size}）",
            options = options,
            destructiveIndices = setOf(7),
            p = p,
        ) { which ->
            when (which) {
                0 -> showIeltsPackSheet()
                1 -> runBatchAutoFill()
                2 -> onExportToFile("polysub_full_archive.json", "application/json", buildFullStudyArchiveJson(entries))
                3 -> {
                    if (entries.isEmpty()) {
                        Toast.makeText(context, "词本为空", Toast.LENGTH_SHORT).show()
                    } else {
                        onExportToFile("polysub_vocab_full.csv", "text/csv", UniversalVocabImporter.exportAsCsv(entries))
                    }
                }
                4 -> {
                    if (masteredEntries.isEmpty()) {
                        Toast.makeText(context, "暂无已掌握单词", Toast.LENGTH_SHORT).show()
                    } else {
                        onExportToFile("polysub_mastered.csv", "text/csv", UniversalVocabImporter.exportAsCsv(masteredEntries))
                    }
                }
                5 -> {
                    if (entries.isEmpty()) {
                        Toast.makeText(context, "词本为空", Toast.LENGTH_SHORT).show()
                    } else {
                        onExportToFile("polysub_anki.tsv", "text/tab-separated-values", UniversalVocabImporter.exportAsAnkiTsv(entries))
                    }
                }
                6 -> {
                    if (entries.isEmpty()) {
                        Toast.makeText(context, "词本为空", Toast.LENGTH_SHORT).show()
                    } else {
                        val maxPlain = 600
                        val slice = entries.take(maxPlain)
                        val plain = buildString {
                            for (e in slice) {
                                append(e.word)
                                if (e.phonetic.isNotBlank()) append(" ").append(e.phonetic)
                                if (e.meaning.isNotBlank()) append(" - ").append(e.meaning)
                                append(" [").append(e.proficiencyLabel()).append("]\n")
                            }
                            if (entries.size > maxPlain) {
                                append("\n…共 ${entries.size} 词（纯文本分享展示前 $maxPlain 词，完整导出请使用 CSV / JSON）")
                            }
                        }
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, plain)
                        }
                        runCatching {
                            activity.startActivity(Intent.createChooser(send, "分享词表"))
                        }.onFailure {
                            Toast.makeText(context, "词表过大，建议使用 CSV 或完整 JSON 导出", Toast.LENGTH_LONG).show()
                        }
                    }
                }
                7 -> {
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
        val missingCount = PolyglotRuntime.vocab.activeEntries().count { it.needsAutoFill() }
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
                statusRow.addView(TextView(activity).apply {
                    val info = buildList {
                        add("熟练度 ${existing.effectiveProficiency()}%")
                        if (existing.reviewCount > 0) add("复习 ${existing.reviewCount} 次")
                        if (existing.encounters > 0) add("偶遇 ${existing.encounters} 次")
                    }.joinToString(" · ")
                    text = info
                    setTextColor(p.textMuted)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setPadding(context.dp(8f), 0, 0, 0)
                })
                box.addView(statusRow)
            }

            if (existing != null && (existing.contextSentence.isNotBlank() || existing.hasVideoSource())) {
                val quoteCard = LinearLayout(activity).apply {
                    orientation = VERTICAL
                    background = UiKit.rounded(p.bgInput, context.dp(12f))
                    setPadding(context.dp(13f), context.dp(10f), context.dp(13f), context.dp(10f))
                    layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = context.dp(8f)
                    }
                }
                if (existing.contextSentence.isNotBlank()) {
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
                }
                if (existing.hasVideoSource()) {
                    val ts = existing.formattedTimestamp()
                    val srcRow = LinearLayout(activity).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, if (existing.contextSentence.isNotBlank()) context.dp(8f) else 0, 0, 0)
                    }
                    srcRow.addView(TextView(activity).apply {
                        text = existing.videoTitle.ifBlank { "YouTube 原视频" }
                        setTextColor(p.textMuted)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = context.dp(8f)
                        }
                    })
                    srcRow.addView(
                        UiKit.button(
                            context = activity,
                            label = if (existing.videoId.isNotBlank()) {
                                if (ts.isNotEmpty()) "回跳 $ts" else "看原片"
                            } else {
                                "搜原片"
                            },
                            bgColor = p.accentSoft,
                            textColor = p.accentText,
                            icon = UiIcons.Icon.PLAY,
                            compact = true,
                            rippleColor = p.ripple,
                        ) {
                            ReviewDialog.openYouTubeTimestamp(activity, existing)
                        },
                    )
                    quoteCard.addView(srcRow)
                }
                box.addView(quoteCard)
            }

            if (existing != null) {
                val upGroup = IeltsSynonymBank.lookupUpgrades(existing.word)
                if (upGroup != null) {
                    val synCard = LinearLayout(activity).apply {
                        orientation = VERTICAL
                        background = UiKit.rounded(p.accentSoft, context.dp(12f), if (p.isDark) 0x3CE5A93B else 0x2AB8730B, context.dp(1f))
                        setPadding(context.dp(12f), context.dp(9f), context.dp(10f), context.dp(9f))
                        layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = context.dp(8f)
                        }
                    }
                    synCard.addView(TextView(activity).apply {
                        text = "雅思 7+ ${upGroup.category}高分替换"
                        setTextColor(p.accentText)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        typeface = Typeface.DEFAULT_BOLD
                        setPadding(0, 0, 0, context.dp(5f))
                    })
                    for (up in upGroup.upgrades) {
                        var inLib = PolyglotRuntime.vocab.findActive(up.word) != null
                        val r = LinearLayout(activity).apply {
                            orientation = HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(0, context.dp(3.5f), 0, context.dp(3.5f))
                        }
                        r.addView(TextView(activity).apply {
                            text = "${up.word} (${up.bandTag}) · ${up.meaning}"
                            setTextColor(p.textPrimary)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.4f)
                            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                marginEnd = context.dp(8f)
                            }
                        })
                        lateinit var pill: TextView
                        fun syncPill() {
                            pill.text = if (inLib) "已收" else "+ 收录"
                            pill.setTextColor(if (inLib) p.success else p.accentOnFill)
                            pill.background = UiKit.ripple(if (inLib) p.successSoft else p.accent, context.dp(8f), rippleColor = p.ripple)
                        }
                        pill = TextView(activity).apply {
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            typeface = Typeface.DEFAULT_BOLD
                            setPadding(context.dp(8f), context.dp(3.5f), context.dp(8f), context.dp(3.5f))
                            setOnClickListener {
                                if (inLib) return@setOnClickListener
                                val lex = BuiltInLexicon.lookup(up.word)
                                PolyglotRuntime.vocab.upsert(
                                    word = up.word,
                                    phonetic = lex?.phonetic.orEmpty(),
                                    meaning = lex?.meaning?.ifBlank { up.meaning } ?: up.meaning,
                                    tags = "雅思, 写作替换",
                                    mastered = false,
                                )
                                inLib = true
                                syncPill()
                                refreshList()
                            }
                        }
                        syncPill()
                        r.addView(pill)
                        synCard.addView(r)
                    }
                    box.addView(synCard)
                } else {
                    val upgradedFrom = IeltsSynonymBank.lookupUpgradedFrom(existing.word)
                    if (upgradedFrom.isNotEmpty()) {
                        box.addView(TextView(activity).apply {
                            text = "✨ 雅思 7+ 高分表达 · 写作/口语可替代：${upgradedFrom.joinToString(" / ")}"
                            setTextColor(p.success)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            typeface = Typeface.DEFAULT_BOLD
                            background = UiKit.rounded(p.successSoft, context.dp(10f))
                            setPadding(context.dp(11f), context.dp(7f), context.dp(11f), context.dp(7f))
                            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                bottomMargin = context.dp(8f)
                            }
                        })
                    }
                }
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
                        allowClearFields = existing != null,
                    )
                    dialog.dismiss()
                    refreshList()
                    if (existing == null && (ph.isBlank() || mn.isBlank())) {
                        DictionaryService.lookupWordAsync(w) { res ->
                            PolyglotRuntime.vocab.upsert(
                                word = w,
                                phonetic = ph.ifBlank { res.phonetic },
                                meaning = mn.ifBlank { res.chineseMeaning },
                                tags = tg,
                            )
                            if (!activity.isFinishing && !activity.isDestroyed) {
                                refreshList()
                            }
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
