package icu.nullptr.polyglot.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Context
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
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.ui.UiKit.dp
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

    private var activeFilter = Filter.ALL
    private var searchQuery = ""
    private val displayedEntries = ArrayList<VocabEntry>()

    private val countSummaryText: TextView
    private val autoFillBtn: TextView
    private val filterChips = LinkedHashMap<Filter, TextView>()
    private val listAdapter: BaseAdapter
    private val emptyStateView: LinearLayout

    init {
        orientation = VERTICAL
        setPadding(context.dp(16f), context.dp(8f), context.dp(16f), context.dp(8f))

        // Top Action Buttons Bar
        val actionCard = UiKit.card(context, topMarginDp = 4f)
        val topTitleRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        countSummaryText = TextView(context).apply {
            setTextColor(UiKit.TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val addOneBtn = UiKit.button(
            context = context,
            label = "➕ 添词",
            bgColor = UiKit.BG_ELEVATED,
            textColor = UiKit.ACCENT_CYAN,
        ) { showAddOrEditWordDialog(null) }
        topTitleRow.addView(countSummaryText)
        topTitleRow.addView(addOneBtn)
        actionCard.addView(topTitleRow)

        val btnRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dp(10f)
            }
        }

        val importBtn = UiKit.button(
            context = context,
            label = "📥 导入生词",
            bgColor = UiKit.ACCENT_GOLD,
            textColor = 0xFF12161F.toInt(),
        ) { showImportHubDialog() }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f).apply {
                marginEnd = context.dp(6f)
            }
        }

        autoFillBtn = UiKit.button(
            context = context,
            label = "✨ 补全释义",
            bgColor = UiKit.BG_ELEVATED,
            textColor = UiKit.ACCENT_GOLD_TEXT,
        ) { runBatchAutoFill() }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = context.dp(6f)
            }
        }

        val exportBtn = UiKit.button(
            context = context,
            label = "📤 导出",
            bgColor = UiKit.BG_ELEVATED,
            textColor = UiKit.TEXT_PRIMARY,
        ) { showExportDialog() }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f)
        }

        btnRow.addView(importBtn)
        btnRow.addView(autoFillBtn)
        btnRow.addView(exportBtn)
        actionCard.addView(btnRow)
        addView(actionCard)

        // Search + Filter Chips
        val searchInput = UiKit.inputField(context, "搜索单词、中文释义、视频原句或标签…").apply {
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dp(10f)
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    searchQuery = s?.toString().orEmpty()
                    refreshList()
                }
            })
        }
        addView(searchInput)

        val chipScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dp(8f)
                bottomMargin = context.dp(6f)
            }
        }
        val chipRow = LinearLayout(context).apply { orientation = HORIZONTAL }
        val chipDefs = listOf(
            Filter.ALL to "全部",
            Filter.LEARNING to "学习中",
            Filter.MASTERED to "已掌握",
            Filter.YOUTUBE to "YouTube 收藏",
        )
        for ((f, label) in chipDefs) {
            val chip = TextView(context).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(context.dp(13f), context.dp(7f), context.dp(13f), context.dp(7f))
                layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = context.dp(8f)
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

        // Empty state view
        emptyStateView = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            background = UiKit.rounded(UiKit.BG_SURFACE, context.dp(18f), UiKit.STROKE_SUBTLE, context.dp(1f))
            setPadding(context.dp(20f), context.dp(28f), context.dp(20f), context.dp(28f))
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dp(12f)
            }
            addView(TextView(context).apply {
                text = "📚 生词本还是空的"
                setTextColor(UiKit.TEXT_PRIMARY)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                typeface = Typeface.DEFAULT_BOLD
            })
            addView(TextView(context).apply {
                text = "支持导入 TXT / CSV / TSV / Anki / 欧路 XML / 有道 XML / JSON，或直接复制粘贴单词表与英文段落；也可以先导入内置高频词包立刻去 YouTube 看高亮效果！"
                setTextColor(UiKit.TEXT_SECONDARY)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                gravity = Gravity.CENTER
                setPadding(0, context.dp(8f), 0, context.dp(14f))
            })
            addView(
                UiKit.button(
                    context = context,
                    label = "🎁 一键导入 50 个雅思/科技高频词体验",
                    bgColor = UiKit.ACCENT_GOLD,
                    textColor = 0xFF12161F.toInt(),
                ) {
                    val stats = PolyglotRuntime.vocab.mergeEntries(
                        BuiltInLexicon.starterPackVocabEntries(),
                        preferIncomingFieldsWhenBlankOnly = true,
                    )
                    Toast.makeText(context, "已导入高频词包：新增 ${stats.added} 词，共 ${stats.totalActive} 词", Toast.LENGTH_SHORT).show()
                    refreshList()
                },
            )
        }
        addView(emptyStateView)

        // Virtualized Vocabulary ListView
        val listView = ListView(context).apply {
            divider = ColorDrawable(Color.TRANSPARENT)
            dividerHeight = context.dp(8f)
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        listAdapter = object : BaseAdapter() {
            override fun getCount(): Int = displayedEntries.size
            override fun getItem(position: Int): VocabEntry = displayedEntries[position]
            override fun getItemId(position: Int): Long = position.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val entry = displayedEntries[position]
                val card = (convertView as? LinearLayout) ?: createVocabItemCard()

                val wordTv = card.findViewWithTag<TextView>("word")
                val phonTv = card.findViewWithTag<TextView>("phon")
                val badgeTv = card.findViewWithTag<TextView>("badge")
                val speakTv = card.findViewWithTag<TextView>("speak")
                val meaningTv = card.findViewWithTag<TextView>("meaning")
                val ctxTv = card.findViewWithTag<TextView>("ctx")
                val toggleMasterBtn = card.findViewWithTag<TextView>("toggle_master")
                val editBtn = card.findViewWithTag<TextView>("edit")
                val delBtn = card.findViewWithTag<TextView>("del")

                wordTv.text = entry.word
                wordTv.setTextColor(if (entry.mastered) UiKit.ACCENT_GREEN else Color.WHITE)

                phonTv.text = entry.phonetic
                phonTv.visibility = if (entry.phonetic.isNotBlank()) View.VISIBLE else View.GONE

                val metaParts = ArrayList<String>()
                if (entry.encounters > 0) metaParts += "遇见 ${entry.encounters} 次"
                if (entry.tags.isNotBlank()) metaParts += entry.tags
                badgeTv.text = metaParts.joinToString(" · ")
                badgeTv.visibility = if (metaParts.isNotEmpty()) View.VISIBLE else View.GONE

                meaningTv.text = entry.meaning.ifBlank { "（暂无释义，可点击上方“✨ 补全释义”自动填充）" }
                meaningTv.setTextColor(if (entry.meaning.isNotBlank()) UiKit.ACCENT_GOLD_TEXT else UiKit.TEXT_MUTED)

                if (entry.contextSentence.isNotBlank()) {
                    ctxTv.text = buildString {
                        append("🎬 ").append(entry.contextSentence)
                        if (entry.contextTranslation.isNotBlank()) {
                            append("\n     ").append(entry.contextTranslation)
                        }
                    }
                    ctxTv.visibility = View.VISIBLE
                } else {
                    ctxTv.visibility = View.GONE
                }

                speakTv.setOnClickListener {
                    DictionaryService.speakWord(context, entry.word)
                }

                toggleMasterBtn.text = if (entry.mastered) "🎓 已掌握" else "✓ 标为掌握"
                toggleMasterBtn.setTextColor(if (entry.mastered) UiKit.ACCENT_GREEN else UiKit.ACCENT_CYAN)
                toggleMasterBtn.setOnClickListener {
                    PolyglotRuntime.vocab.upsert(word = entry.word, mastered = !entry.mastered)
                    refreshList()
                }

                editBtn.setOnClickListener { showAddOrEditWordDialog(entry) }
                delBtn.setOnClickListener {
                    PolyglotRuntime.vocab.delete(entry.word)
                    refreshList()
                }

                return card
            }
        }
        listView.adapter = listAdapter
        addView(listView)
        refreshList()
    }

    private fun createVocabItemCard(): LinearLayout =
        LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiKit.rounded(UiKit.BG_SURFACE, context.dp(16f), UiKit.STROKE_SUBTLE, context.dp(1f))
            setPadding(context.dp(14f), context.dp(12f), context.dp(14f), context.dp(10f))

            val row1 = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(context).apply {
                    tag = "word"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                    typeface = Typeface.DEFAULT_BOLD
                })
                addView(TextView(context).apply {
                    tag = "phon"
                    setTextColor(UiKit.ACCENT_CYAN)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setPadding(context.dp(8f), 0, 0, 0)
                })
                addView(View(context).apply {
                    layoutParams = LayoutParams(0, 1, 1f)
                })
                addView(TextView(context).apply {
                    tag = "speak"
                    text = "🔊"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    setPadding(context.dp(8f), context.dp(2f), context.dp(4f), context.dp(2f))
                })
            }
            addView(row1)

            addView(TextView(context).apply {
                tag = "badge"
                setTextColor(UiKit.TEXT_MUTED)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(0, context.dp(2f), 0, 0)
            })

            addView(TextView(context).apply {
                tag = "meaning"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(0, context.dp(5f), 0, 0)
            })

            addView(TextView(context).apply {
                tag = "ctx"
                setTextColor(UiKit.TEXT_SECONDARY)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, context.dp(5f), 0, 0)
            })

            val actions = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.END
                setPadding(0, context.dp(8f), 0, 0)
                addView(TextView(context).apply {
                    tag = "toggle_master"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(context.dp(10f), context.dp(4f), context.dp(10f), context.dp(4f))
                })
                addView(TextView(context).apply {
                    tag = "edit"
                    text = "编辑"
                    setTextColor(UiKit.TEXT_SECONDARY)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setPadding(context.dp(10f), context.dp(4f), context.dp(10f), context.dp(4f))
                })
                addView(TextView(context).apply {
                    tag = "del"
                    text = "删除"
                    setTextColor(UiKit.ACCENT_CORAL)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setPadding(context.dp(10f), context.dp(4f), context.dp(4f), context.dp(4f))
                })
            }
            addView(actions)
        }

    fun refreshList() {
        val all = PolyglotRuntime.vocab.activeEntries()
        val q = searchQuery.trim().lowercase()

        displayedEntries.clear()
        for (item in all) {
            val passFilter = when (activeFilter) {
                Filter.ALL -> true
                Filter.LEARNING -> !item.mastered
                Filter.MASTERED -> item.mastered
                Filter.YOUTUBE -> item.tags.contains("YouTube", ignoreCase = true) || item.contextSentence.isNotBlank()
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

        countSummaryText.text = "生词本 · 共 ${all.size} 词 (学习中 ${PolyglotRuntime.vocab.learningCount()})"

        for ((f, chip) in filterChips) {
            val active = f == activeFilter
            chip.background = UiKit.rounded(
                fillColor = if (active) UiKit.ACCENT_GOLD else UiKit.BG_SURFACE,
                radiusPx = context.dp(14f),
            )
            chip.setTextColor(if (active) 0xFF12161F.toInt() else UiKit.TEXT_SECONDARY)
        }

        emptyStateView.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
        listAdapter.notifyDataSetChanged()
    }

    fun handleImportedContent(rawText: String, fileNameHint: String = "", tagHint: String = "") {
        val report = UniversalVocabImporter.parse(rawText, fileNameHint = fileNameHint, defaultTag = tagHint)
        if (report.entries.isEmpty()) {
            Toast.makeText(context, "未能识别出有效的英文单词，请检查格式或内容", Toast.LENGTH_LONG).show()
            return
        }
        val stats = PolyglotRuntime.vocab.mergeEntries(
            report.entries,
            preferIncomingFieldsWhenBlankOnly = true,
        )
        refreshList()
        val missingCount = PolyglotRuntime.vocab.activeEntries().count { it.meaning.isBlank() }
        val extraTip = if (missingCount > 0) "\n（有 $missingCount 个词暂无释义，可点“✨ 补全释义”自动联网补齐）" else ""
        Toast.makeText(
            context,
            "识别格式：${report.detectedFormat}\n新增 ${stats.added} 词，更新 ${stats.updated} 词，当前共 ${stats.totalActive} 词$extraTip",
            Toast.LENGTH_LONG,
        ).show()
    }

    private fun showImportHubDialog() {
        val scroll = ScrollView(context)
        val box = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(context.dp(20f), context.dp(16f), context.dp(20f), context.dp(10f))
            background = ColorDrawable(UiKit.BG_SURFACE)
        }

        box.addView(TextView(context).apply {
            text = "📥 全格式导入生词"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.DEFAULT_BOLD
        })
        box.addView(TextView(context).apply {
            text = "支持自动识别：\n• 纯单词列表（换行/逗号分隔）或「单词 - 中文释义」\n• 欧路词典 (XML/TXT)、有道词典 (XML)\n• Anki 牌组文本 (.txt/.tsv)、墨墨/扇贝/Excel (.csv)\n• Relingo / Trancy / Polyglot (.json)\n• 直接粘贴一段英文文章或字幕自动提取生词！"
            setTextColor(UiKit.TEXT_SECONDARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, context.dp(6f), 0, context.dp(12f))
        })

        lateinit var dialog: AlertDialog

        // File picker + Starter pack buttons row
        val quickRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = context.dp(10f)
            }
        }
        quickRow.addView(
            UiKit.button(context, "📁 选择本地文件导入", UiKit.BG_ELEVATED, UiKit.ACCENT_CYAN) {
                dialog.dismiss()
                onPickImportFile()
            }.apply {
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = context.dp(6f)
                }
            },
        )
        quickRow.addView(
            UiKit.button(context, "🎁 内置高频词包", UiKit.BG_ELEVATED, UiKit.ACCENT_GOLD_TEXT) {
                dialog.dismiss()
                val stats = PolyglotRuntime.vocab.mergeEntries(
                    BuiltInLexicon.starterPackVocabEntries(),
                    preferIncomingFieldsWhenBlankOnly = true,
                )
                refreshList()
                Toast.makeText(context, "已导入高频词包（新增 ${stats.added} 词）", Toast.LENGTH_SHORT).show()
            }.apply {
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        box.addView(quickRow)

        val tagInput = UiKit.inputField(context, "可选分组标签（如：雅思、经济学人、日常积累）").apply {
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = context.dp(8f)
            }
        }
        box.addView(tagInput)

        val pasteInput = UiKit.inputField(
            context = context,
            hintText = "在此直接粘贴生词文本、CSV/XML/JSON 或一整段英文文章…\n例如：\nunprecedented - 史无前例的\nresilient /rɪˈzɪliənt/ adj. 有韧性的\nubiquitous",
            multiLine = true,
        ).apply {
            minLines = 6
        }
        box.addView(pasteInput)

        val pasteFromClipboardBtn = UiKit.button(
            context = context,
            label = "📋 一键读取系统剪贴板并填入",
            bgColor = UiKit.BG_ELEVATED,
            textColor = UiKit.TEXT_PRIMARY,
        ) {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
            if (clip.isBlank()) {
                Toast.makeText(context, "剪贴板为空", Toast.LENGTH_SHORT).show()
            } else {
                pasteInput.setText(clip)
                Toast.makeText(context, "已读取剪贴板（${clip.length} 字）", Toast.LENGTH_SHORT).show()
            }
        }.apply {
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dp(8f)
            }
        }
        box.addView(pasteFromClipboardBtn)

        val confirmRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dp(14f)
            }
        }
        confirmRow.addView(
            UiKit.button(context, "取消", UiKit.BG_ELEVATED, UiKit.TEXT_SECONDARY) {
                dialog.dismiss()
            }.apply {
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f).apply {
                    marginEnd = context.dp(8f)
                }
            },
        )
        confirmRow.addView(
            UiKit.button(context, "立即解析并导入", UiKit.ACCENT_GOLD, 0xFF12161F.toInt()) {
                val raw = pasteInput.text?.toString().orEmpty()
                val tag = tagInput.text?.toString()?.trim().orEmpty()
                if (raw.isBlank()) {
                    Toast.makeText(context, "请先粘贴内容，或点击上方“选择本地文件导入”", Toast.LENGTH_SHORT).show()
                    return@button
                }
                dialog.dismiss()
                handleImportedContent(raw, tagHint = tag)
            }.apply {
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f)
            },
        )
        box.addView(confirmRow)

        scroll.addView(box)
        dialog = AlertDialog.Builder(activity)
            .setView(scroll)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(UiKit.BG_SURFACE))
        dialog.show()
    }

    private fun runBatchAutoFill() {
        val missingCount = PolyglotRuntime.vocab.activeEntries().count { it.meaning.isBlank() || it.phonetic.isBlank() }
        if (missingCount == 0) {
            Toast.makeText(context, "所有单词都已有音标和释义啦！", Toast.LENGTH_SHORT).show()
            return
        }
        autoFillBtn.isEnabled = false
        autoFillBtn.text = "补全中 0/${minOf(missingCount, 100)}"
        DictionaryService.autoFillMissingVocabAsync(
            maxBatch = 100,
            onProgress = { done, total ->
                autoFillBtn.text = "补全 $done/$total"
            },
            onComplete = { filled ->
                autoFillBtn.isEnabled = true
                autoFillBtn.text = "✨ 补全释义"
                refreshList()
                Toast.makeText(context, "已自动补全 $filled 个单词的音标与中文释义", Toast.LENGTH_SHORT).show()
            },
        )
    }

    private fun showExportDialog() {
        val entries = PolyglotRuntime.vocab.activeEntries()
        if (entries.isEmpty()) {
            Toast.makeText(context, "生词本为空，暂无可导出内容", Toast.LENGTH_SHORT).show()
            return
        }
        val options = arrayOf(
            "保存为 JSON 完整词库文件 (.json)",
            "保存为 CSV 表格文件 (.csv · Excel/墨墨/扇贝通用)",
            "保存为 Anki 牌组导入文件 (.tsv)",
            "直接分享文本词表到其他应用",
            "清空当前所有生词",
        )
        AlertDialog.Builder(activity)
            .setTitle("导出生词本（共 ${entries.size} 词）")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> onExportToFile("polyglot_vocab.json", "application/json", UniversalVocabImporter.exportAsJson(entries))
                    1 -> onExportToFile("polyglot_vocab.csv", "text/csv", UniversalVocabImporter.exportAsCsv(entries))
                    2 -> onExportToFile("polyglot_anki.tsv", "text/tab-separated-values", UniversalVocabImporter.exportAsAnkiTsv(entries))
                    3 -> {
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
                        activity.startActivity(Intent.createChooser(send, "分享生词表"))
                    }
                    4 -> {
                        AlertDialog.Builder(activity)
                            .setTitle("确认清空生词本？")
                            .setMessage("清空前建议先导出备份或同步到云端。")
                            .setPositiveButton("清空") { _, _ ->
                                val removed = PolyglotRuntime.vocab.clearAllActive()
                                refreshList()
                                Toast.makeText(context, "已清空 $removed 个生词", Toast.LENGTH_SHORT).show()
                            }
                            .setNegativeButton("取消", null)
                            .show()
                    }
                }
            }
            .show()
    }

    private fun showAddOrEditWordDialog(existing: VocabEntry?) {
        val box = LinearLayout(context).apply {
            orientation = VERTICAL
            background = ColorDrawable(UiKit.BG_SURFACE)
            setPadding(context.dp(20f), context.dp(18f), context.dp(20f), context.dp(12f))
        }
        box.addView(TextView(context).apply {
            text = if (existing == null) "➕ 添加生词" else "✏️ 编辑生词：${existing.word}"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, context.dp(10f))
        })

        val wordInput = UiKit.inputField(context, "英文单词（如 resilient）", existing?.word.orEmpty()).apply {
            isEnabled = existing == null
        }
        val phonInput = UiKit.inputField(context, "音标（可留空自动联网获取）", existing?.phonetic.orEmpty()).apply {
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dp(8f)
            }
        }
        val meaningInput = UiKit.inputField(context, "中文释义（可留空自动联网翻译）", existing?.meaning.orEmpty()).apply {
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dp(8f)
            }
        }
        val tagInput = UiKit.inputField(context, "标签（可选）", existing?.tags.orEmpty()).apply {
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dp(8f)
            }
        }

        box.addView(wordInput)
        box.addView(phonInput)
        box.addView(meaningInput)
        box.addView(tagInput)

        lateinit var dialog: AlertDialog
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dp(14f)
            }
        }
        row.addView(
            UiKit.button(context, "取消", UiKit.BG_ELEVATED, UiKit.TEXT_SECONDARY) { dialog.dismiss() }.apply {
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(8f) }
            },
        )
        row.addView(
            UiKit.button(context, "保存", UiKit.ACCENT_GOLD, 0xFF12161F.toInt()) {
                val w = VocabEntry.normalizeWord(wordInput.text?.toString().orEmpty())
                if (w.isBlank()) {
                    Toast.makeText(context, "请输入英文单词", Toast.LENGTH_SHORT).show()
                    return@button
                }
                val ph = phonInput.text?.toString()?.trim().orEmpty()
                val mn = meaningInput.text?.toString()?.trim().orEmpty()
                val tg = tagInput.text?.toString()?.trim().orEmpty()
                PolyglotRuntime.vocab.upsert(word = w, phonetic = ph, meaning = mn, tags = tg)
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
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        box.addView(row)

        dialog = AlertDialog.Builder(activity).setView(box).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(UiKit.BG_SURFACE))
        dialog.show()
    }
}
