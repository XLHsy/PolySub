# Privacy Policy — PolySub / 隐私政策

**Effective Date / 生效日期**: 2026-12-24  
**Applies to / 适用范围**: PolySub Android App (`io.github.xlhsy.polysub`) and PolySub Chrome Extension (`bjkpmigmghklnaeaplepmgmboeobmhfc`).

---

## 中文说明

PolySub 是一款开源、本地优先（Local-First）的 YouTube 英语学习工具。我们不会架设中心服务器收集你的个人数据，也不接入任何广告或第三方统计 SDK。

### 1. 我们访问哪些数据及用途
- **本地学习数据**：你的生词本、音标与释义、原片例句与时间戳、SM-2 复习进度、词汇量测评记录、已订阅剧集词频与字幕外观设置均默认仅保存在你的设备本地（Android 私有目录或 Chrome `chrome.storage.local`）。
- **观影词频记录（默认关闭）**：仅当你主动在设置中开启「记录观影全词频」开关后，PolySub 才会在本地统计当前播放字幕中的单词出现次数；你可以随时关闭或一键清空。
- **Google 账号与 Google Drive 同步（可选）**：仅当你主动点击「使用 Google 账号一键登录」时，PolySub 会申请以下最小权限：
  - `https://www.googleapis.com/auth/drive.appdata`：仅用于在你的个人 Google Drive 隐藏应用专用文件夹中读写 PolySub 自己的备份文件 `polysub_sync.json`。**PolySub 无法查看、读取、修改或删除你 Google Drive 中的任何其他文件。**
  - `userinfo.email` / `userinfo.profile`：仅用于在界面中显示当前已登录的账号名称与邮箱，方便你确认手机与电脑登录的是同一账号。
- **外部翻译与词典请求**：为实现字幕翻译与点词查词，PolySub 会将当前字幕文本或你点击查询的单词发送至你选择的翻译/词典服务（默认 Google Translate 与 Free Dictionary API，或你自行填写的 OpenAI 兼容接口）。你填写的 OpenAI API Key、WebDAV 密码、GitHub Gist Token 仅保存在本机，**绝不会上传至云端备份文件**。

### 2. 数据共享与保留
- 我们**不出售、不出租、不向任何第三方共享**你的学习数据或 Google 用户数据。
- 你可以随时在 PolySub 内导出全部数据（JSON / CSV / Anki TSV）、清空本地词库，或在 [Google 账号权限管理页面](https://myaccount.google.com/permissions) 随时撤销对 PolySub 的授权并删除应用数据。

---

## English Version (Google API Services User Data Policy Compliance)

PolySub is an open-source, local-first YouTube language-learning companion available for Android and Google Chrome. PolySub operates **no central backend servers**, contains **no advertising**, and collects **no third-party analytics or telemetry**.

### 1. Data Accessed and Purpose
- **Local Learning Data**: Your vocabulary list, definitions, context quotes, video timestamps, spaced-repetition (SRS) progress, vocabulary test history, subscribed TV show frequency packs, and subtitle display preferences are stored locally on your device (`Android app private storage` or Chrome `chrome.storage.local`).
- **YouTube Word Frequency Recording (Opt-in, Off by Default)**: Disabled by default. Only when you explicitly enable it in Settings does PolySub count content-word occurrences locally from subtitles you watch. You may disable or clear these counts at any time.
- **Google Account & Google Drive Sync (Optional)**: Only when you explicitly initiate Google Sign-In does PolySub request these minimal OAuth 2.0 scopes:
  - `https://www.googleapis.com/auth/drive.appdata`: Used solely to read and write PolySub's single backup file (`polysub_sync.json`) inside your personal Google Drive hidden App Data folder so your Android device and Chrome browser stay in sync. **PolySub cannot view, read, modify, or delete any other files in your Google Drive.**
  - `https://www.googleapis.com/auth/userinfo.email` and `https://www.googleapis.com/auth/userinfo.profile`: Used solely to display your signed-in account name and email in the app UI.
- **Translation & Dictionary Lookups**: Subtitle text and words you tap to look up are sent directly from your device to the translation/dictionary endpoint you choose (Google Translate, Free Dictionary API, or your own OpenAI-compatible endpoint). User-supplied credentials (OpenAI API keys, WebDAV passwords, GitHub tokens) are stored exclusively on-device and are **never included** in cloud sync payloads.

### 2. Google API Services User Data Policy — Limited Use Disclosure
PolySub's use and transfer to any other app of information received from Google APIs strictly adheres to the [Google API Services User Data Policy](https://developers.google.com/terms/api-services-user-data-policy), including the **Limited Use** requirements. Specifically:
- Google Drive `appDataFolder` access is used solely to provide user-initiated cross-device backup and synchronization for PolySub.
- User data is never transferred to third parties, never used for advertising, and never used to train generalized AI/ML models.

### 3. Data Control, Export & Deletion
- You can export all your learning data at any time (JSON, CSV, or Anki TSV) or clear local records inside PolySub.
- You can sign out inside PolySub or revoke PolySub's access and delete its Drive App Data at any time from [Google Account Permissions](https://myaccount.google.com/permissions).

### 4. Contact
For privacy questions or issues, please open an issue at [https://github.com/XLHsy/PolySub/issues](https://github.com/XLHsy/PolySub/issues).
