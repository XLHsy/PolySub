package icu.nullptr.polyglot.youtube.ui

import android.app.Activity
import android.app.Dialog
import android.content.Intent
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
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import icu.nullptr.polyglot.captions.BilingualFormatter
import icu.nullptr.polyglot.captions.CaptionCue
import icu.nullptr.polyglot.core.ConfigManager
import icu.nullptr.polyglot.core.PolyglotBridge
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.ui.UiIcons
import icu.nullptr.polyglot.ui.UiKit
import icu.nullptr.polyglot.ui.UiKit.setButtonLabel
import icu.nullptr.polyglot.youtube.CaptionHook
import icu.nullptr.polyglot.youtube.MediaSessionHook
import icu.nullptr.polyglot.youtube.ui.WordCardDialog.dp
import icu.nullptr.polyglot.youtube.ui.WordCardDialog.roundedBg

object TranscriptDialog {
    private var activeDialog: Dialog? = null
    private var activeQuickDialog: Dialog? = null
    private var activeWordPickerDialog: Dialog? = null
    private val wordRegex = Regex("[A-Za-z]+(?:['’][A-Za-z]+)?")

    fun dismissAll() {
        runCatching { activeWordPickerDialog?.dismiss() }
        activeWordPickerDialog = null
        runCatching { activeDialog?.dismiss() }
        activeDialog = null
        runCatching { activeQuickDialog?.dismiss() }
        activeQuickDialog = null
    }

    fun show(activity: Activity) {
        if (activity.isFinishing || activity.isDestroyed) return
        runCatching { activeDialog?.dismiss() }

        val allCues = CaptionHook.timelineCues()
        if (allCues.isEmpty()) {
            Toast.makeText(activity, "当前视频尚未加载字幕时间轴，请先开启 CC 字幕", Toast.LENGTH_SHORT).show()
            return
        }

        val p = UiKit.DARK
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val dm = activity.resources.displayMetrics
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(0xF7131317.toInt(), activity.dp(24f), strokeColor = p.strokeSubtle, strokeWidth = activity.dp(1f))
            setPadding(activity.dp(18f), activity.dp(12f), activity.dp(18f), activity.dp(14f))
        }
        root.addView(UiKit.sheetHandle(activity, p))

        var onlyVocabFilter = false
        var searchQuery = ""
        val activeCueIdxInAll = CaptionHook.currentCueIndex(allCues)
        val activeStartMs = allCues.getOrNull(activeCueIdxInAll)?.startMs ?: -1L

        // Header
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(activity).apply {
                text = "双语台词本"
                setTextColor(p.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                typeface = Typeface.DEFAULT_BOLD
            })
        }
        val countBadge = TextView(activity).apply {
            text = "${allCues.size} 句"
            setTextColor(p.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(p.bgElevated, activity.dp(9f))
            setPadding(activity.dp(8f), activity.dp(3f), activity.dp(8f), activity.dp(3f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = activity.dp(8f)
            }
        }
        titleRow.addView(countBadge)

        val closeBtn = UiKit.iconCircleButton(
            context = activity,
            icon = UiIcons.Icon.CLOSE,
            iconColor = p.textSecondary,
            bgColor = p.bgElevated,
            sizeDp = 38f,
            iconSizeDp = 16.5f,
            rippleColor = p.ripple,
        ) {
            dialog.dismiss()
        }
        header.addView(titleRow)
        header.addView(closeBtn)
        root.addView(header)

        // Search + Vocab Filter Row
        val filterRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = activity.dp(11f) }
        }

        val searchWrap = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(p.bgInput, activity.dp(13f), p.strokeSubtle, activity.dp(1f))
            setPadding(activity.dp(10f), 0, activity.dp(6f), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        searchWrap.addView(
            UiIcons.imageView(activity, UiIcons.Icon.SEARCH, p.textMuted, 15f, 2f).apply {
                layoutParams = LinearLayout.LayoutParams(activity.dp(15f), activity.dp(15f)).apply {
                    marginEnd = activity.dp(7f)
                }
            },
        )
        val searchInput = EditText(activity).apply {
            hint = "搜索台词或单词…"
            setHintTextColor(p.textMuted)
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            isSingleLine = true
            background = null
            setPadding(0, activity.dp(8.5f), 0, activity.dp(8.5f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val clearSearchBtn = ImageView(activity).apply {
            val px = activity.dp(26f)
            layoutParams = LinearLayout.LayoutParams(px, px)
            val pad = activity.dp(6f)
            setPadding(pad, pad, pad, pad)
            setImageDrawable(UiIcons.drawable(activity, UiIcons.Icon.CLOSE, p.textSecondary, 13f, 2f))
            visibility = View.GONE
            setOnClickListener { searchInput.setText("") }
        }
        searchWrap.addView(searchInput)
        searchWrap.addView(clearSearchBtn)

        lateinit var refreshList: () -> Unit

        val vocabFilterBtn = TextView(activity).apply {
            text = "仅看生词"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            background = UiKit.ripple(p.bgElevated, activity.dp(13f), p.strokeSubtle, activity.dp(1f), p.ripple)
            setTextColor(p.textSecondary)
            setPadding(activity.dp(13f), activity.dp(8.5f), activity.dp(13f), activity.dp(8.5f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = activity.dp(8f) }
            setOnClickListener {
                onlyVocabFilter = !onlyVocabFilter
                background = UiKit.ripple(
                    fillColor = if (onlyVocabFilter) p.accentSoft else p.bgElevated,
                    radiusPx = activity.dp(13f),
                    strokeColor = if (onlyVocabFilter) p.accent else p.strokeSubtle,
                    strokeWidth = activity.dp(1f),
                    rippleColor = p.ripple,
                )
                setTextColor(if (onlyVocabFilter) p.accentText else p.textSecondary)
                refreshList()
            }
        }
        filterRow.addView(searchWrap)
        filterRow.addView(vocabFilterBtn)
        root.addView(filterRow)

        root.addView(TextView(activity).apply {
            text = "轻点跳转播放  ·  长按挑选该句单词查词"
            setTextColor(p.textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(activity.dp(2f), activity.dp(7f), 0, 0)
        })

        val filtered = ArrayList<CaptionCue>(allCues)
        var isFlinging = false
        var refreshScheduled = false
        val listView = ListView(activity).apply {
            divider = ColorDrawable(p.divider)
            dividerHeight = activity.dp(1f)
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (dm.heightPixels * 0.55f).toInt(),
            ).apply { topMargin = activity.dp(8f) }
        }

        lateinit var scheduleNotify: () -> Unit

        val adapter = object : BaseAdapter() {
            override fun getCount(): Int = filtered.size
            override fun getItem(position: Int): CaptionCue = filtered[position]
            override fun getItemId(position: Int): Long = position.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val cue = filtered[position]
                val row = (convertView as? LinearLayout) ?: LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(activity.dp(12f), activity.dp(10f), activity.dp(10f), activity.dp(10f))
                    addView(
                        LinearLayout(activity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            addView(TextView(activity).apply {
                                tag = "time"
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                                typeface = Typeface.MONOSPACE
                                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                            })
                            addView(ImageView(activity).apply {
                                tag = "loop"
                                val wPx = activity.dp(40f)
                                val hPx = activity.dp(34f)
                                layoutParams = LinearLayout.LayoutParams(wPx, hPx)
                                setPadding(activity.dp(11f), activity.dp(8f), activity.dp(11f), activity.dp(8f))
                                scaleType = ImageView.ScaleType.CENTER_INSIDE
                                isClickable = true
                                isFocusable = true
                            })
                        },
                    )
                    addView(TextView(activity).apply {
                        tag = "orig"
                        setTextColor(p.textPrimary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.2f)
                        setLineSpacing(0f, 1.2f)
                        setPadding(0, activity.dp(2f), activity.dp(4f), 0)
                    })
                    addView(TextView(activity).apply {
                        tag = "trans"
                        setTextColor(p.textSecondary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
                        setLineSpacing(0f, 1.16f)
                        setPadding(0, activity.dp(3f), activity.dp(4f), 0)
                    })
                }

                val isActive = cue.startMs == activeStartMs && activeStartMs >= 0L
                val isLooping = MediaSessionHook.currentLoopCue()?.startMs == cue.startMs && cue.startMs >= 0L
                row.background = if (isActive) {
                    UiKit.ripple(p.accentSoft, activity.dp(13f), 0x4CE5A93B, activity.dp(1f), p.ripple)
                } else {
                    UiKit.clearRipple(activity.dp(10f), p.ripple)
                }

                val timeView = row.findViewWithTag<TextView>("time")
                val loopIv = row.findViewWithTag<ImageView>("loop")
                val origView = row.findViewWithTag<TextView>("orig")
                val transView = row.findViewWithTag<TextView>("trans")

                timeView.text = (if (isActive) "▶ " else "") + formatMs(cue.startMs)
                timeView.setTextColor(if (isActive) p.accentText else p.textMuted)

                loopIv.setImageDrawable(
                    UiIcons.drawable(
                        context = activity,
                        icon = UiIcons.Icon.REPEAT,
                        color = if (isLooping) p.accentText else p.textMuted,
                        sizeDp = 15f,
                        strokeDp = 1.9f,
                    ),
                )
                loopIv.background = if (isLooping) {
                    roundedBg(p.accentSoft, activity.dp(13f))
                } else {
                    UiKit.clearRipple(activity.dp(13f), p.ripple)
                }
                loopIv.setOnClickListener {
                    if (isLooping) {
                        MediaSessionHook.setLoopCue(null)
                    } else {
                        MediaSessionHook.setLoopCue(cue)
                    }
                    notifyDataSetChanged()
                }

                val normText = cue.normalizedText()
                val (annotated, _) = BilingualFormatter.annotateOriginalLine(
                    originalText = normText,
                    showInlineGloss = PolyglotRuntime.config.inlineGlossEnabled,
                    highlightColor = PolyglotRuntime.config.highlightColorInt(),
                    includeMastered = PolyglotRuntime.config.includeMasteredHighlights,
                )
                origView.text = annotated

                val trans = CaptionHook.translationForCue(normText)
                if (!trans.isNullOrBlank()) {
                    transView.text = trans
                    transView.visibility = View.VISIBLE
                } else if (PolyglotRuntime.config.learningMode == ConfigManager.LEARNING_SEMI_IMMERSIVE) {
                    transView.visibility = View.GONE
                } else {
                    transView.text = if (isFlinging) "…" else "正在翻译…"
                    transView.visibility = View.VISIBLE
                    if (!isFlinging) {
                        CaptionHook.ensureCueTranslated(normText) {
                            scheduleNotify()
                        }
                    }
                }

                row.setOnClickListener {
                    if (cue.startMs >= 0L) {
                        MediaSessionHook.seekTo(cue.startMs, autoPlay = true)
                        dialog.dismiss()
                    }
                }
                row.setOnLongClickListener {
                    showCueWordPicker(activity, cue)
                    true
                }
                return row
            }
        }

        scheduleNotify = {
            if (!refreshScheduled && dialog.isShowing) {
                refreshScheduled = true
                listView.postDelayed({
                    refreshScheduled = false
                    if (dialog.isShowing) {
                        adapter.notifyDataSetChanged()
                    }
                }, 280L)
            }
        }

        listView.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, scrollState: Int) {
                val wasFling = isFlinging
                isFlinging = scrollState == AbsListView.OnScrollListener.SCROLL_STATE_FLING
                if (wasFling && scrollState == AbsListView.OnScrollListener.SCROLL_STATE_IDLE) {
                    adapter.notifyDataSetChanged()
                }
            }

            override fun onScroll(
                view: AbsListView?,
                firstVisibleItem: Int,
                visibleItemCount: Int,
                totalItemCount: Int,
            ) = Unit
        })

        listView.adapter = adapter

        refreshList = {
            val q = searchQuery.trim().lowercase()
            filtered.clear()
            for (c in allCues) {
                val text = c.normalizedText()
                if (onlyVocabFilter) {
                    val (_, matched) = BilingualFormatter.annotateOriginalLine(
                        originalText = text,
                        showInlineGloss = false,
                        highlightColor = 0,
                        includeMastered = PolyglotRuntime.config.includeMasteredHighlights,
                    )
                    if (matched.isEmpty()) continue
                }
                if (q.isNotEmpty()) {
                    val tr = CaptionHook.translationForCue(text).orEmpty()
                    if (!text.lowercase().contains(q) && !tr.lowercase().contains(q)) continue
                }
                filtered += c
            }
            countBadge.text = if (filtered.size == allCues.size) {
                "${allCues.size} 句"
            } else {
                "${filtered.size}/${allCues.size} 句"
            }
            adapter.notifyDataSetChanged()
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString().orEmpty()
                clearSearchBtn.visibility = if (searchQuery.isNotEmpty()) View.VISIBLE else View.GONE
                refreshList()
            }
        })

        root.addView(listView)
        dialog.setContentView(root)
        val width = (dm.widthPixels * 0.95f).toInt().coerceAtMost(activity.dp(500f))
        dialog.window?.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
        dialog.window?.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        dialog.window?.setDimAmount(0.58f)
        dialog.window?.attributes = dialog.window?.attributes?.apply {
            y = activity.dp(12f)
        }

        activeDialog = dialog
        dialog.setOnDismissListener {
            if (activeDialog === dialog) activeDialog = null
        }
        dialog.show()

        if (activeCueIdxInAll > 0) {
            listView.post {
                listView.setSelection((activeCueIdxInAll - 1).coerceAtLeast(0))
            }
        }
    }

    private fun showCueWordPicker(activity: Activity, cue: CaptionCue) {
        if (activity.isFinishing || activity.isDestroyed) return
        val normText = cue.normalizedText()
        val seen = LinkedHashSet<String>()
        val words = ArrayList<String>()
        for (m in wordRegex.findAll(normText)) {
            val w = m.value.trim('\'', '’')
            if (w.length < 2) continue
            if (seen.add(w.lowercase())) {
                words += w
            }
        }
        if (words.isEmpty()) {
            Toast.makeText(activity, "该句无可查询的英文单词", Toast.LENGTH_SHORT).show()
            return
        }

        runCatching { activeWordPickerDialog?.dismiss() }
        val p = UiKit.DARK
        val existingTrans = CaptionHook.translationForCue(normText).orEmpty()

        val picker = UiKit.showBottomSheet(activity, maxWidthDp = 460f, p = p) { dialog, box ->
            val header = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(activity).apply {
                    text = "挑词查释义"
                    setTextColor(p.textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                    typeface = Typeface.DEFAULT_BOLD
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                addView(UiKit.iconCircleButton(activity, UiIcons.Icon.CLOSE, p.textSecondary, p.bgElevated, 34f, 15f, p.ripple) {
                    dialog.dismiss()
                })
            }
            box.addView(header)

            box.addView(TextView(activity).apply {
                text = normText
                setTextColor(p.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setLineSpacing(0f, 1.22f)
                setPadding(0, activity.dp(8f), 0, activity.dp(12f))
            })

            // Responsive wrapping chip rows
            val dm = activity.resources.displayMetrics
            val sheetWidth = (dm.widthPixels * 0.94f).toInt().coerceAtMost(activity.dp(460f))
            val availableWidth = (sheetWidth - activity.dp(40f)).coerceAtLeast(activity.dp(240f))
            val gapPx = activity.dp(7f)

            val measurePaint = android.graphics.Paint().apply {
                textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f, dm)
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            }

            var currentRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }
            var usedWidth = 0
            box.addView(currentRow)

            for (word in words) {
                val inVocab = PolyglotRuntime.vocab.findActive(word) != null
                val chipWidth = measurePaint.measureText(word).toInt() + activity.dp(26f)
                if (usedWidth > 0 && usedWidth + gapPx + chipWidth > availableWidth) {
                    currentRow = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { topMargin = gapPx }
                    }
                    box.addView(currentRow)
                    usedWidth = 0
                }
                val chip = TextView(activity).apply {
                    text = word
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    typeface = if (inVocab) Typeface.create(Typeface.SERIF, Typeface.BOLD) else Typeface.create(Typeface.SERIF, Typeface.NORMAL)
                    setTextColor(if (inVocab) p.accentText else p.textPrimary)
                    background = UiKit.ripple(
                        fillColor = if (inVocab) p.accentSoft else p.bgElevated,
                        radiusPx = activity.dp(11f),
                        strokeColor = if (inVocab) 0x4CE5A93B else p.strokeSubtle,
                        strokeWidth = activity.dp(1f),
                        rippleColor = p.ripple,
                    )
                    setPadding(activity.dp(12f), activity.dp(7.5f), activity.dp(12f), activity.dp(7.5f))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        if (usedWidth > 0) marginStart = gapPx
                    }
                    setOnClickListener {
                        dialog.dismiss()
                        val vid = MediaSessionHook.currentVideoId().ifBlank {
                            if (MediaSessionHook.isInitialVideo()) {
                                MediaSessionHook.extractYouTubeVideoId(activity.intent?.dataString)
                            } else {
                                ""
                            }
                        }
                        WordCardDialog.show(
                            activity = activity,
                            rawWord = word,
                            contextSentence = normText,
                            existingTranslation = existingTrans,
                            resumeOnDismiss = false,
                            videoId = vid,
                            videoTitle = MediaSessionHook.currentVideoTitle(),
                            videoTimestampMs = cue.startMs.coerceAtLeast(0L),
                        )
                    }
                }
                currentRow.addView(chip)
                usedWidth += (if (usedWidth > 0) gapPx else 0) + chipWidth
            }
        }
        activeWordPickerDialog = picker
        picker.setOnDismissListener {
            if (activeWordPickerDialog === picker) activeWordPickerDialog = null
        }
    }

    fun showQuickLearningPanel(activity: Activity, onFloatingBarToggled: () -> Unit) {
        if (activity.isFinishing || activity.isDestroyed) return
        runCatching { activeQuickDialog?.dismiss() }
        val p = UiKit.DARK
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val config = PolyglotRuntime.config
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(0xF7131317.toInt(), activity.dp(24f), strokeColor = p.strokeSubtle, strokeWidth = activity.dp(1f))
            setPadding(activity.dp(18f), activity.dp(12f), activity.dp(18f), activity.dp(18f))
        }
        root.addView(UiKit.sheetHandle(activity, p))

        // Header
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(activity).apply {
            text = "英语精听控制"
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(activity).apply {
            text = "词库 ${PolyglotRuntime.vocab.activeCount()} 词"
            setTextColor(p.accentText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(p.accentSoft, activity.dp(9f))
            setPadding(activity.dp(8f), activity.dp(3.5f), activity.dp(8f), activity.dp(3.5f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = activity.dp(8f)
            }
        })
        header.addView(
            UiKit.iconCircleButton(activity, UiIcons.Icon.CLOSE, p.textSecondary, p.bgElevated, 36f, 16f, p.ripple) {
                dialog.dismiss()
            },
        )
        root.addView(header)

        // Master Subtitle Switch Row (long-pressing the top-right YouTube icon still toggles directly)
        val masterSubView = TextView(activity).apply {
            text = if (config.enabled) "已开启 · 长按顶部图标可快捷开关" else "已暂停 · 开启后立即恢复双语字幕"
            setTextColor(p.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, activity.dp(2f), 0, 0)
        }
        val masterSwitch = UiKit.PillSwitch(activity, p).apply {
            setChecked(config.enabled, animate = false, notify = false)
            setOnCheckedChangeListener { checked ->
                config.enabled = checked
                masterSubView.text = if (checked) "已开启 · 长按顶部图标可快捷开关" else "已暂停 · 开启后立即恢复双语字幕"
                CaptionHook.refreshAllVisibleRenderers(source = "quick_panel_toggle")
                onFloatingBarToggled()
            }
        }
        val masterRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.ripple(p.bgElevated, activity.dp(14f), p.strokeSubtle, activity.dp(1f), p.ripple)
            setPadding(activity.dp(14f), activity.dp(11f), activity.dp(12f), activity.dp(11f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = activity.dp(12f) }
            addView(
                LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = activity.dp(12f)
                    }
                    addView(TextView(activity).apply {
                        text = "双语字幕"
                        setTextColor(p.textPrimary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                        typeface = Typeface.DEFAULT_BOLD
                    })
                    addView(masterSubView)
                },
            )
            addView(masterSwitch)
            setOnClickListener {
                masterSwitch.setChecked(!masterSwitch.isChecked, animate = true, notify = true)
            }
        }
        root.addView(masterRow)

        // Row 1: 4 Vector Playback Tiles (Prev / Replay / Loop / Next)
        val controlRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = activity.dp(10f) }
        }

        fun controlTile(
            icon: UiIcons.Icon,
            label: String,
            highlight: Boolean = false,
            isLast: Boolean = false,
            onClick: (LinearLayout, UiIcons.VectorIconDrawable, TextView) -> Unit,
        ): LinearLayout {
            val iconColor = if (highlight) p.accentText else p.textPrimary
            val drawable = UiIcons.drawable(activity, icon, iconColor, 18f, 2f)
            val tv = TextView(activity).apply {
                text = label
                setTextColor(if (highlight) p.accentText else p.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, activity.dp(4f), 0, 0)
            }
            return LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = UiKit.ripple(
                    fillColor = if (highlight) p.accentSoft else p.bgElevated,
                    radiusPx = activity.dp(14f),
                    strokeColor = if (highlight) 0x55E5A93B else p.strokeSubtle,
                    strokeWidth = activity.dp(1f),
                    rippleColor = p.ripple,
                )
                setPadding(activity.dp(6f), activity.dp(10f), activity.dp(6f), activity.dp(9f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (!isLast) marginEnd = activity.dp(8f)
                }
                addView(
                    ImageView(activity).apply {
                        setImageDrawable(drawable)
                        layoutParams = LinearLayout.LayoutParams(activity.dp(18f), activity.dp(18f))
                    },
                )
                addView(tv)
                setOnClickListener { onClick(this, drawable, tv) }
            }
        }

        controlRow.addView(controlTile(UiIcons.Icon.SKIP_PREV, "上一句") { _, _, _ ->
            MediaSessionHook.jumpRelativeCue(-1)
        })
        controlRow.addView(controlTile(UiIcons.Icon.REPLAY, "重播") { _, _, _ ->
            MediaSessionHook.jumpRelativeCue(0)
        })
        controlRow.addView(
            controlTile(
                icon = UiIcons.Icon.REPEAT,
                label = "单句循环",
                highlight = MediaSessionHook.currentLoopCue() != null,
            ) { tile, drawable, tv ->
                val looping = MediaSessionHook.toggleLoopCurrentCue() != null
                tile.background = UiKit.ripple(
                    fillColor = if (looping) p.accentSoft else p.bgElevated,
                    radiusPx = activity.dp(14f),
                    strokeColor = if (looping) 0x55E5A93B else p.strokeSubtle,
                    strokeWidth = activity.dp(1f),
                    rippleColor = p.ripple,
                )
                drawable.color = if (looping) p.accentText else p.textPrimary
                tv.setTextColor(if (looping) p.accentText else p.textSecondary)
            },
        )
        controlRow.addView(controlTile(UiIcons.Icon.SKIP_NEXT, "下一句", isLast = true) { _, _, _ ->
            MediaSessionHook.jumpRelativeCue(+1)
        })
        root.addView(controlRow)

        // Full Transcript Button
        val transcriptBtn = UiKit.button(
            context = activity,
            label = "打开全片双语台词本",
            bgColor = p.accentSoft,
            textColor = p.accentText,
            icon = UiIcons.Icon.TRANSCRIPT,
            strokeColor = 0x44E5A93B,
            rippleColor = p.ripple,
        ) {
            dialog.dismiss()
            show(activity)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = activity.dp(10f) }
        }
        root.addView(transcriptBtn)

        // Compact 2x2 Learning Mode Grid
        root.addView(TextView(activity).apply {
            text = "学习模式"
            setTextColor(p.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(activity.dp(2f), activity.dp(14f), 0, activity.dp(8f))
        })

        val modes = listOf(
            Triple(ConfigManager.LEARNING_BILINGUAL_HIGHLIGHT, "双语高亮", "中英对照 · 标注生词"),
            Triple(ConfigManager.LEARNING_SEMI_IMMERSIVE, "半沉浸", "隐藏译文 · 生词简义"),
            Triple(ConfigManager.LEARNING_MASKED_TRANSLATION, "盲听遮罩", "遮挡译文 · 轻点揭晓"),
            Triple(ConfigManager.LEARNING_CLASSIC_TRANSLATE, "纯净双语", "双语翻译 · 不标生词"),
        )
        val modeViews = ArrayList<Triple<String, LinearLayout, TextView>>()
        fun updateModeSelectionUI() {
            for ((modeKey, card, titleTv) in modeViews) {
                val selected = config.learningMode == modeKey
                card.background = UiKit.ripple(
                    fillColor = if (selected) p.accentSoft else p.bgElevated,
                    radiusPx = activity.dp(13f),
                    strokeColor = if (selected) p.accent else p.strokeSubtle,
                    strokeWidth = activity.dp(if (selected) 1.3f else 1f),
                    rippleColor = p.ripple,
                )
                titleTv.setTextColor(if (selected) p.accentText else p.textPrimary)
            }
        }

        for (r in 0..1) {
            val gridRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { if (r > 0) topMargin = activity.dp(8f) }
            }
            for (c in 0..1) {
                val (modeKey, title, sub) = modes[r * 2 + c]
                val titleTv = TextView(activity).apply {
                    text = title
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    typeface = Typeface.DEFAULT_BOLD
                }
                val cell = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(activity.dp(12f), activity.dp(10f), activity.dp(12f), activity.dp(10f))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (c == 0) marginEnd = activity.dp(8f)
                    }
                    addView(titleTv)
                    addView(TextView(activity).apply {
                        text = sub
                        setTextColor(p.textSecondary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setPadding(0, activity.dp(2f), 0, 0)
                    })
                    setOnClickListener {
                        config.learningMode = modeKey
                        updateModeSelectionUI()
                        CaptionHook.refreshAllVisibleRenderers(source = "mode_switch")
                    }
                }
                modeViews += Triple(modeKey, cell, titleTv)
                gridRow.addView(cell)
            }
            root.addView(gridRow)
        }
        updateModeSelectionUI()

        // Bottom Row: Floating Capsule Toggle + Open Manager App
        val bottomRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = activity.dp(12f) }
        }

        lateinit var floatToggleBtn: LinearLayout
        floatToggleBtn = UiKit.button(
            context = activity,
            label = if (config.showFloatingLrBar) "精听胶囊：开" else "精听胶囊：关",
            bgColor = p.bgElevated,
            textColor = p.textPrimary,
            icon = UiIcons.Icon.LAYERS,
            strokeColor = p.strokeSubtle,
            compact = true,
            rippleColor = p.ripple,
        ) {
            config.showFloatingLrBar = !config.showFloatingLrBar
            floatToggleBtn.setButtonLabel(if (config.showFloatingLrBar) "精听胶囊：开" else "精听胶囊：关")
            onFloatingBarToggled()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = activity.dp(8f)
            }
        }

        val openAppBtn = UiKit.button(
            context = activity,
            label = "打开管理 App",
            bgColor = p.bgElevated,
            textColor = p.accentText,
            icon = UiIcons.Icon.EXTERNAL,
            strokeColor = p.strokeSubtle,
            compact = true,
            rippleColor = p.ripple,
        ) {
            dialog.dismiss()
            runCatching {
                val intent = Intent().apply {
                    setClassName(PolyglotBridge.MODULE_PACKAGE, "icu.nullptr.polyglot.ui.MainActivity")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                activity.startActivity(intent)
            }.onFailure {
                Toast.makeText(activity, "请从手机桌面打开 PolySub", Toast.LENGTH_SHORT).show()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        bottomRow.addView(floatToggleBtn)
        bottomRow.addView(openAppBtn)
        root.addView(bottomRow)

        dialog.setContentView(root)
        val dm = activity.resources.displayMetrics
        dialog.window?.setLayout(
            (dm.widthPixels * 0.94f).toInt().coerceAtMost(activity.dp(460f)),
            WindowManager.LayoutParams.WRAP_CONTENT,
        )
        dialog.window?.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        dialog.window?.setDimAmount(0.58f)
        dialog.window?.attributes = dialog.window?.attributes?.apply {
            y = activity.dp(14f)
        }
        activeQuickDialog = dialog
        dialog.setOnDismissListener {
            if (activeQuickDialog === dialog) activeQuickDialog = null
        }
        dialog.show()
    }

    private fun formatMs(ms: Long): String {
        if (ms < 0L) return "--:--"
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val min = totalSec / 60L
        val sec = totalSec % 60L
        return String.format("%02d:%02d", min, sec)
    }
}
