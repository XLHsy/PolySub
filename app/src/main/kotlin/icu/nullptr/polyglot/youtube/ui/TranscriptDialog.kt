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
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import icu.nullptr.polyglot.captions.BilingualFormatter
import icu.nullptr.polyglot.captions.CaptionCue
import icu.nullptr.polyglot.core.ConfigManager
import icu.nullptr.polyglot.core.PolyglotBridge
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.youtube.CaptionHook
import icu.nullptr.polyglot.youtube.MediaSessionHook
import icu.nullptr.polyglot.youtube.ui.WordCardDialog.dp
import icu.nullptr.polyglot.youtube.ui.WordCardDialog.pillButton
import icu.nullptr.polyglot.youtube.ui.WordCardDialog.roundedBg

object TranscriptDialog {
    private var activeDialog: Dialog? = null

    fun show(activity: Activity) {
        if (activity.isFinishing || activity.isDestroyed) return
        runCatching { activeDialog?.dismiss() }

        val allCues = CaptionHook.timelineCues()
        if (allCues.isEmpty()) {
            Toast.makeText(activity, "当前视频尚未加载到字幕时间轴，请先开启视频 CC 字幕", Toast.LENGTH_SHORT).show()
            return
        }

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val dm = activity.resources.displayMetrics
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(0xF7161A23.toInt(), activity.dp(22f), strokeColor = 0x33FFFFFF, strokeWidth = activity.dp(1f))
            setPadding(activity.dp(16f), activity.dp(16f), activity.dp(16f), activity.dp(14f))
        }

        var onlyVocabFilter = false
        var searchQuery = ""
        val activeCueIdxInAll = CaptionHook.currentCueIndex(allCues)
        val activeStartMs = allCues.getOrNull(activeCueIdxInAll)?.startMs ?: -1L

        // Header
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleView = TextView(activity).apply {
            text = "📜 双语台词本 (${allCues.size} 句)"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val closeBtn = pillButton(activity, "✕ 关闭", 0xFF283040.toInt(), Color.WHITE).apply {
            setOnClickListener { dialog.dismiss() }
        }
        header.addView(titleView)
        header.addView(closeBtn)
        root.addView(header)

        // Search + Filter row
        val filterRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = activity.dp(10f) }
        }

        val searchInput = EditText(activity).apply {
            hint = "搜索台词或生词…"
            setHintTextColor(0xFF607D8B.toInt())
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            isSingleLine = true
            background = roundedBg(0xFF222836.toInt(), activity.dp(12f))
            setPadding(activity.dp(12f), activity.dp(8f), activity.dp(12f), activity.dp(8f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        lateinit var refreshList: () -> Unit

        val vocabFilterBtn = pillButton(activity, "⭐ 仅含生词", 0xFF242B3B.toInt(), 0xFFB0BEC5.toInt()).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = activity.dp(8f) }
            setOnClickListener {
                onlyVocabFilter = !onlyVocabFilter
                if (onlyVocabFilter) {
                    background = roundedBg(0xFFFFB300.toInt(), activity.dp(14f))
                    setTextColor(0xFF14171F.toInt())
                } else {
                    background = roundedBg(0xFF242B3B.toInt(), activity.dp(14f))
                    setTextColor(0xFFB0BEC5.toInt())
                }
                refreshList()
            }
        }
        filterRow.addView(searchInput)
        filterRow.addView(vocabFilterBtn)
        root.addView(filterRow)

        val filtered = ArrayList<CaptionCue>(allCues)
        var isFlinging = false
        var refreshScheduled = false
        val listView = ListView(activity).apply {
            divider = ColorDrawable(0x18FFFFFF)
            dividerHeight = activity.dp(1f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (dm.heightPixels * 0.58f).toInt(),
            ).apply { topMargin = activity.dp(10f) }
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
                    setPadding(activity.dp(12f), activity.dp(10f), activity.dp(12f), activity.dp(10f))
                    addView(
                        LinearLayout(activity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            addView(TextView(activity).apply {
                                tag = "time"
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                                typeface = Typeface.MONOSPACE
                            })
                            addView(TextView(activity).apply {
                                tag = "loop"
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                                setPadding(activity.dp(8f), activity.dp(2f), activity.dp(8f), activity.dp(2f))
                            })
                        },
                    )
                    addView(TextView(activity).apply {
                        tag = "orig"
                        setTextColor(Color.WHITE)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                        setPadding(0, activity.dp(3f), 0, 0)
                    })
                    addView(TextView(activity).apply {
                        tag = "trans"
                        setTextColor(0xFF90A4AE.toInt())
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setPadding(0, activity.dp(2f), 0, 0)
                    })
                }

                val isActive = cue.startMs == activeStartMs && activeStartMs >= 0L
                val isLooping = MediaSessionHook.currentLoopCue()?.startMs == cue.startMs && cue.startMs >= 0L
                row.background = if (isActive) {
                    roundedBg(0xFF223046.toInt(), activity.dp(12f))
                } else {
                    null
                }

                val timeView = row.findViewWithTag<TextView>("time")
                val loopBtn = row.findViewWithTag<TextView>("loop")
                val origView = row.findViewWithTag<TextView>("orig")
                val transView = row.findViewWithTag<TextView>("trans")

                timeView.text = (if (isActive) "▶ " else "") + formatMs(cue.startMs)
                timeView.setTextColor(if (isActive) 0xFF4FC3F7.toInt() else 0xFF78909C.toInt())

                loopBtn.text = if (isLooping) "🔁 循环中" else "🔁 单句循环"
                loopBtn.setTextColor(if (isLooping) 0xFFFFD54F.toInt() else 0xFF78909C.toInt())
                loopBtn.setOnClickListener {
                    if (isLooping) {
                        MediaSessionHook.setLoopCue(null)
                    } else {
                        MediaSessionHook.setLoopCue(cue)
                        Toast.makeText(activity, "已开启该句循环播放", Toast.LENGTH_SHORT).show()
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
                    transView.text = if (isFlinging) "…" else "翻译加载中…"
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
            titleView.text = "📜 双语台词本 (${filtered.size}/${allCues.size} 句)"
            adapter.notifyDataSetChanged()
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString().orEmpty()
                refreshList()
            }
        })

        root.addView(listView)
        dialog.setContentView(root)
        val width = (dm.widthPixels * 0.94f).toInt().coerceAtMost(activity.dp(500f))
        dialog.window?.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)

        activeDialog = dialog
        dialog.show()

        if (activeCueIdxInAll > 0) {
            listView.post {
                listView.setSelection((activeCueIdxInAll - 1).coerceAtLeast(0))
            }
        }
    }

    fun showQuickLearningPanel(activity: Activity, onFloatingBarToggled: () -> Unit) {
        if (activity.isFinishing || activity.isDestroyed) return
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val config = PolyglotRuntime.config
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(0xF5191D28.toInt(), activity.dp(22f), strokeColor = 0x33FFFFFF, strokeWidth = activity.dp(1f))
            setPadding(activity.dp(18f), activity.dp(18f), activity.dp(18f), activity.dp(16f))
        }

        // Title
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(activity).apply {
            text = "🎓 Language Reactor 英语精听助手"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(activity).apply {
            text = "词库 ${PolyglotRuntime.vocab.activeCount()} 词"
            setTextColor(0xFFFFD54F.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        })
        root.addView(header)

        // Row 1: Sentence Controls (Prev / Replay / Loop / Next)
        val controlRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = activity.dp(14f) }
        }

        fun controlChip(label: String, weight: Float = 1f, highlight: Boolean = false, onClick: () -> Unit): TextView =
            pillButton(
                context = activity,
                label = label,
                bgColor = if (highlight) 0xFFFFB300.toInt() else 0xFF252C3D.toInt(),
                textColor = if (highlight) 0xFF14171F.toInt() else Color.WHITE,
            ).apply {
                gravity = Gravity.CENTER
                setPadding(activity.dp(8f), activity.dp(10f), activity.dp(8f), activity.dp(10f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight).apply {
                    marginEnd = activity.dp(6f)
                }
                setOnClickListener { onClick() }
            }

        controlRow.addView(controlChip("⏮ 上句") {
            MediaSessionHook.jumpRelativeCue(-1)
        })
        controlRow.addView(controlChip("🔄 重播") {
            MediaSessionHook.jumpRelativeCue(0)
        })
        lateinit var loopBtn: TextView
        loopBtn = controlChip("🔁 循环", highlight = MediaSessionHook.currentLoopCue() != null) {
            val looping = MediaSessionHook.toggleLoopCurrentCue() != null
            loopBtn.background = roundedBg(if (looping) 0xFFFFB300.toInt() else 0xFF252C3D.toInt(), activity.dp(14f))
            loopBtn.setTextColor(if (looping) 0xFF14171F.toInt() else Color.WHITE)
            Toast.makeText(activity, if (looping) "已开启单句循环" else "已关闭单句循环", Toast.LENGTH_SHORT).show()
        }
        controlRow.addView(loopBtn)
        controlRow.addView(controlChip("⏭ 下句") {
            MediaSessionHook.jumpRelativeCue(+1)
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = 0
        })
        root.addView(controlRow)

        // Full Transcript Button
        val transcriptBtn = pillButton(
            context = activity,
            label = "📜 打开全片双语台词本 (点击任意句跳转进度)",
            bgColor = 0xFF21344D.toInt(),
            textColor = 0xFF81D4FA.toInt(),
        ).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = activity.dp(10f) }
            setOnClickListener {
                dialog.dismiss()
                show(activity)
            }
        }
        root.addView(transcriptBtn)

        // Learning Mode Selector
        root.addView(TextView(activity).apply {
            text = "字幕学习模式"
            setTextColor(0xFF90A4AE.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, activity.dp(14f), 0, activity.dp(6f))
        })

        val modes = listOf(
            ConfigManager.LEARNING_BILINGUAL_HIGHLIGHT to "🌟 双语 + 生词高亮/简注（推荐）",
            ConfigManager.LEARNING_SEMI_IMMERSIVE to "🧠 半沉浸（隐藏整句译文，仅提示生词）",
            ConfigManager.LEARNING_MASKED_TRANSLATION to "👂 盲听遮罩（默认遮住译文，点击显示）",
            ConfigManager.LEARNING_CLASSIC_TRANSLATE to "💬 传统纯翻译（不标注生词）",
        )
        val modeViews = ArrayList<Pair<String, TextView>>()
        fun updateModeSelectionUI() {
            for ((modeKey, tv) in modeViews) {
                val selected = config.learningMode == modeKey
                tv.background = roundedBg(
                    if (selected) 0xFF283B56.toInt() else 0xFF1F2432.toInt(),
                    activity.dp(12f),
                    strokeColor = if (selected) 0xFF4FC3F7.toInt() else 0,
                    strokeWidth = if (selected) activity.dp(1.2f) else 0,
                )
                tv.setTextColor(if (selected) Color.WHITE else 0xFFB0BEC5.toInt())
            }
        }

        for ((modeKey, label) in modes) {
            val tv = TextView(activity).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setPadding(activity.dp(14f), activity.dp(10f), activity.dp(14f), activity.dp(10f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = activity.dp(6f) }
                setOnClickListener {
                    config.learningMode = modeKey
                    updateModeSelectionUI()
                    CaptionHook.refreshAllVisibleRenderers(source = "mode_switch")
                }
            }
            modeViews += modeKey to tv
            root.addView(tv)
        }
        updateModeSelectionUI()

        // Bottom row: Floating LR capsule toggle + Open Desktop App
        val bottomRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = activity.dp(8f) }
        }

        val floatToggleBtn = pillButton(
            context = activity,
            label = if (config.showFloatingLrBar) "🎛 精听悬浮条: 开" else "🎛 精听悬浮条: 关",
            bgColor = 0xFF252C3D.toInt(),
            textColor = 0xFFE0E0E0.toInt(),
        ).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = activity.dp(8f)
            }
            setOnClickListener {
                config.showFloatingLrBar = !config.showFloatingLrBar
                text = if (config.showFloatingLrBar) "🎛 精听悬浮条: 开" else "🎛 精听悬浮条: 关"
                onFloatingBarToggled()
            }
        }

        val openAppBtn = pillButton(
            context = activity,
            label = "📱 打开生词管理 App",
            bgColor = 0xFF2E3B2F.toInt(),
            textColor = 0xFFA5D6A7.toInt(),
        ).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                dialog.dismiss()
                runCatching {
                    val intent = Intent().apply {
                        setClassName(PolyglotBridge.MODULE_PACKAGE, "icu.nullptr.polyglot.ui.MainActivity")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    activity.startActivity(intent)
                }.onFailure {
                    Toast.makeText(activity, "请从手机桌面打开 PolyglotYT 管理应用", Toast.LENGTH_SHORT).show()
                }
            }
        }

        bottomRow.addView(floatToggleBtn)
        bottomRow.addView(openAppBtn)
        root.addView(bottomRow)

        dialog.setContentView(root)
        val dm = activity.resources.displayMetrics
        dialog.window?.setLayout(
            (dm.widthPixels * 0.92f).toInt().coerceAtMost(activity.dp(460f)),
            WindowManager.LayoutParams.WRAP_CONTENT,
        )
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
