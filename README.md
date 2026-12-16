# PolyglotYT Learner

基于 [Dr-TSNG/PolyglotYT](https://github.com/Dr-TSNG/PolyglotYT) 深度增强的安卓原生 YouTube 英语沉浸式学习模块（Xposed / libxposed API 101+），将官方原生 YouTube 客户端打造成 **安卓原生版 Language Reactor + 个人生词本精听工作台**，并自带跟随系统深浅色的独立管理 App（桌面图标名 **Polyglot Learn**）。

> **独立共存声明**：本分支使用独立包名 `io.github.xlhsy.polyglotlearner` 与独立签名证书，可与上游原版 PolyglotYT 独立共存安装，互不冲突。

---

## 核心功能

### 1. YouTube 原生双语字幕与 4 种学习模式
- **双语高亮（默认）**：中英双语对照，自动高亮个人生词本内的单词、变形词与多词短语，译文行采用高对比柔和配色与原生黑边精准对齐。
- **半沉浸**：隐藏整句中文译文，仅高亮生词并在下方以独立紧凑行附简明释义。
- **盲听遮罩**：默认遮挡中文译文练习听力，轻点遮罩区域即可实时揭晓。
- **纯净双语**：传统双语字幕对照，不标注生词。
- **多行 & 滚动字幕优化**：直接挂钩 `SubtitleWindowView` 快照更新，将多行字幕统一为完整语句后再翻译，解决逐词滚动字幕译文被裁切、重复行及半句断义问题，并带 12 句滑动预翻译窗口。

### 2. 点词查词、发音与语境解析
- 播放时直接**轻点字幕中的任意英文单词**（可选自动暂停播放，关闭词卡后自动恢复）。
- 自动词形还原（Lemmatization）、在线获取音标与真人 MP3 发音（离线自动降级系统 TTS）、中文释义与英英释义，支持可选 OpenAI 兼容接口深度拆解当前台词语境。
- 一键加入生词本 / 标为已掌握 / 移出，字幕高亮实时刷新。

### 3. 精听控制胶囊与全片双语台词本
- 播放器顶部新增翻译入口：**轻点**打开精听控制面板（含总开关、模式切换、单句跳转与管理 App 入口），**长按**快捷开关双语字幕。
- 播放器边缘悬浮 **3 键精听胶囊**（上一句 / 重播 / 展开循环、下一句、台词本），支持自由拖拽并自动左右吸边，自动适配横竖屏切换与画中画小窗（PiP）。
- **全片双语台词本**：支持搜索、仅看含生词句、单句循环、**轻点跳转播放**与**长按挑词查释义**。

### 4. 独立管理 App（Polyglot Learn）与多渠道云端备份
- 零 AndroidX / Compose 极简原生构建（Release APK 约 3.4 MB），跟随系统深浅色切换，精简为 **放映室 / 生词本 / 设置** 三标签布局。
- **全格式生词导入导出**：自动识别 TXT / CSV / TSV / Anki / 欧路 XML / 有道 XML / Markdown / Relingo & Trancy JSON 及粘贴英文段落智能提词，支持系统全局文本分享导词，可导出 JSON / CSV / Anki TSV。
- **三种云端同步与备份**：
  - **Google 云盘（零配置）**：通过 Android 系统文件选择器（SAF）直接读写手机中的 Google 云端硬盘（亦支持 OneDrive / 本地存储），无需申请 API Key，支持增量合并与自动兜底保存。
  - **WebDAV**：内置坚果云模板，支持多设备双向增量合并（含删除墓碑与偶遇次数合并）。
  - **GitHub Secret Gist**：私密 Gist 一键双向同步。
- **多翻译引擎**：默认免费 Google（YouTube 评论接口）、免费 Microsoft Edge（可选 Azure 备用密钥）以及任意 OpenAI 兼容接口。

---

## 环境要求

- **Android**：9.0 及以上（`minSdk = 28`，已适配 Android 15–17 Edge-to-Edge）
- **Xposed 框架**：支持 `libxposed` API 101 / 102+（LSPosed / Vector 等）
- **YouTube**：已在 `21.49.127` 真机完整验证（含 ART AOT 内联调用方反优化修复）

## 使用步骤

1. 安装 Release APK（包名 `io.github.xlhsy.polyglotlearner`）。
2. 在 LSPosed / Vector 管理器中启用 **PolyglotYT Learner**，作用域勾选 **YouTube**，强行停止并重新打开 YouTube。
3. 从桌面打开 **Polyglot Learn** 管理生词本、切换学习模式或配置 Google 云盘 / WebDAV / Gist 备份；YouTube 端自动实时同步生效。

## 本地构建

在项目根目录的 `local.properties`（已被 `.gitignore` 忽略）中配置 SDK 路径与独立签名信息：

```properties
sdk.dir=/path/to/Android/Sdk
androidStoreFile=/path/to/your-release.jks
androidStorePassword=YOUR_STORE_PASSWORD
androidKeyAlias=YOUR_KEY_ALIAS
androidKeyPassword=YOUR_KEY_PASSWORD
```

然后执行：

```bash
./gradlew :app:assembleRelease
```

## 致谢

- 上游项目：[Dr-TSNG/PolyglotYT](https://github.com/Dr-TSNG/PolyglotYT)
- 核心依赖：`libxposed`、`DexKit`、`MMKV`、`Gson`
