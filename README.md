# PolySub v1.1

面向 YouTube 英语精听与雅思备考的双端联动学习工具，包含 **Android（LSPosed / Vector 模块 + 独立学习 App）** 与 **Chrome 扩展（Manifest V3）**，通过 **Google 账号一键登录** 在手机与电脑之间实时双向同步生词本。

> 基于 [Dr-TSNG/PolyglotYT](https://github.com/Dr-TSNG/PolyglotYT) 深度扩展，精听体验参考 Language Reactor。

---

## 核心功能

### 1. YouTube 原生双语字幕与精听（Android + Chrome）
- **实时字幕样式定制**：生词高亮色（6 色）、译文颜色（自动对比 / 6 色）、字幕底色与不透明度、生词下方附简短中文释义、中英排列顺序。
- **点击单词即查即收**：自动词形还原、离线内置词典 + 在线释义与真人/TTS 发音、查词自动暂停播放；收藏时自动保存**原片例句、译文与时间戳（`▶ 回跳 mm:ss`）**，复习时一键跳回 YouTube 原画面。
- **雅思 7+ 高分同义替换**：在字幕中点击常见基础词（如 `important` / `solve` / `big`）时，词卡自动推荐 Band 7.0–8.0 写作/口语高分替换词并支持一键收录。
- **全片双语台词本与精听控制**：单句重播、上一句/下一句、单句循环、按句筛选与跳转；Chrome 端支持键盘快捷键（`A` 上一句、`S` 重播、`D` 下一句、`R` 单句循环、`Q` 开关侧边台词本、`Esc` 关闭）。

### 2. 雅思词库、SRS 复习与词汇量诊断
- **内置《雅思词汇真经》完整版**：收录 **3,628 词 / 22 个逻辑主题群**，100% 覆盖单词音标与中文释义，支持全量装入或按 22 章自选导入；另附分级雅思词库（3,575 词）与 50 词高频起步包。
- **SM-2 间隔记忆闪卡**：支持按「今日待复习 / 雅思词库 / 视频收藏 / 薄弱生词」分组刷卡，例句自动挖空、实时计算下次复习间隔，支持一键标记「已掌握」。
- **6 级自适应词汇量与雅思水平测试**：2 分钟极速版（24 题）或 4–5 分钟精准版（42 题），输出估算词汇量、雅思预估分数、CEFR 等级与各频段掌握率，并一键把不认识的词加入生词本、把答对词标为已掌握。

### 3. 词频统计与 34 部英美剧词频包
- **内置 34 部热门英美剧台词词频包**：涵盖《老友记》《绝命毒师》《风骚律师》《暗黑》《鱿鱼游戏》《怪奇物语》《人生切割术》《后翼弃兵》《黑镜》《切尔诺贝利》《伦敦生活》《东城梦魇》《混沌少年时》等，一键订阅即可查看全剧高频词与雅思重合词并批量收录。
- **本地字幕分析 & 观影全词频记录**：支持导入 `.srt / .vtt / .ass` 字幕文件本地统计词频；YouTube 观影全词频记录**默认关闭**，按需手动开启。

### 4. 双端无缝云同步与全格式导出
- **Google 账号一键登录同步**：Android 与 Chrome 共用同一套 Google Drive 私有应用空间（`appDataFolder` / `polysub_sync.json`），采用 LWW（最后写入优先）+ 删除墓碑机制合并词条、熟练度、SRS 曲线、测评历史、词频与观影设置。
- **多云端备选方案**：同时支持 **WebDAV**（坚果云 / Nextcloud 等）与 **GitHub Gist**（自动处理 >1 MB 截断回退）。
- **数据随时带走**：支持一键导出/导入 PolySub 完整学习档案（JSON）、完整词本/已掌握词表（CSV）、Anki 制卡（TSV）以及有道/欧路 XML 与英文文章提词。

---

## 安装与使用

### Android 端
1. 环境要求：Android 9+（API 28+），已安装支持 libxposed API 101+ 的框架（如 **Vector** 或新版 **LSPosed**）。
2. 在 [Releases](https://github.com/XLHsy/PolySub/releases) 下载 `PolySub-v1.1.0.apk`（包名 `io.github.xlhsy.polysub`）并安装。
3. 在 LSPosed / Vector 管理器中启用 **PolySub** 并勾选作用域 **YouTube**，强行停止后重启 YouTube。
4. 打开 PolySub App，点击「设置 → 使用 Google 账号一键登录」即可开启双端同步（或选用 WebDAV / GitHub Gist）。

### Chrome 扩展端
1. 在 [Releases](https://github.com/XLHsy/PolySub/releases) 下载 `polysub-chrome-v1.1.0.zip` 并解压到任意固定目录（或直接使用本仓库的 `chrome-extension/` 目录）。
2. 打开 Chrome 地址栏输入 `chrome://extensions/`，开启右上角 **开发者模式（Developer mode）**。
3. 点击 **加载已解压的扩展程序（Load unpacked）**，选择解压后的目录。
4. 扩展 ID 已通过 `manifest.json` 公钥固定为 `bjkpmigmghklnaeaplepmgmboeobmhfc`，点击浏览器工具栏 PolySub 图标或「打开学习工作台 → 设置与同步 → 使用 Google 账号一键登录」，即可与手机端实时同步同一份云端词库。

> **关于云端同步说明**：Google 账号登录仅申请 `drive.appdata` 隐藏应用空间，不访问你云盘中的其他文件；若自行 Fork 二次构建，可在 Google Cloud Console 配置自己的 OAuth 客户端，或直接使用 WebDAV / GitHub Gist 同步。

---

## 本地构建

### Android APK
```bash
./gradlew testDebugUnitTest assembleDebug assembleRelease
```

### Chrome 扩展打包与单测
```bash
# 同步共享词库资源并生成 release/polysub-chrome-v1.1.0.zip
python scripts/build_chrome_extension.py

# 运行 Chrome 扩展核心模块单元测试
node --test chrome-extension/tests/core.test.mjs
```

---

## 隐私政策与致谢

- 隐私政策请参阅 [PRIVACY.md](PRIVACY.md)（仅申请 `drive.appdata` 隐藏应用空间，不访问你的任何其他 Google 云盘文件，无任何第三方数据追踪）。
- 致谢上游项目：[Dr-TSNG/PolyglotYT](https://github.com/Dr-TSNG/PolyglotYT)。
