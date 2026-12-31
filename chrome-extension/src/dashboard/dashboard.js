import { lookupWordRich, translateText } from '../shared/dictionary.js';
import { analyzeSubtitleText, exportAnkiTsv, exportVocabCsv, parseVocabImport } from '../shared/importer.js';
import {
  getBuiltinTvPacks,
  getIeltsMap,
  getVocabTestBank,
  getZhenjingChapters,
  getZhenjingMap,
  ieltsTier,
  lookupBuiltIn,
  lookupSynonymUpgradedFrom,
  lookupSynonymUpgrades,
} from '../shared/lexicon.js';
import {
  buildReviewQueue,
  isDue,
  previewIntervalLabel,
  proficiencyLabel,
  Rating,
} from '../shared/srs.js';
import { buildSyncPayloadFromState } from '../shared/sync.js';
import {
  formattedTimestamp,
  hasVideoSource,
  loadState,
  needsAutoFill,
  shortMeaning,
  sortActiveEntries,
  videoJumpUrl,
} from '../shared/vocab-store.js';
import { AdaptiveVocabSession, TEST_MODES } from '../shared/vocab-test.js';

const BUILTIN_ALLOWED_HOSTS = new Set([
  'www.youtube.com',
  'www.googleapis.com',
  'oauth2.googleapis.com',
  'translate.googleapis.com',
  'api.cognitive.microsofttranslator.com',
  'api.dictionaryapi.dev',
  'api.openai.com',
  'dav.jianguoyun.com',
  'api.github.com',
  'gist.githubusercontent.com',
  'cdn.jsdelivr.net',
  'raw.githubusercontent.com',
]);

async function ensureOptionalOriginPermission(rawUrl) {
  if (!rawUrl || !chrome?.permissions?.request) return true;
  let u;
  try {
    u = new URL(rawUrl);
  } catch {
    return false;
  }
  if (!/^https?:$/.test(u.protocol)) return false;
  if (BUILTIN_ALLOWED_HOSTS.has(u.hostname)) return true;
  const originPattern = `${u.origin}/*`;
  try {
    const has = await chrome.permissions.contains({ origins: [originPattern] });
    if (has) return true;
    return await chrome.permissions.request({ origins: [originPattern] });
  } catch {
    return false;
  }
}

const $ = (id) => document.getElementById(id);

let appState = null;
let activeTab = 'vocab';
let vocabFilter = 'all';
let vocabQuery = '';
let vocabVisibleLimit = 120;

// Review state
let reviewScope = 'DUE';
let reviewQueue = [];
let reviewIdx = 0;
let reviewRevealed = false;
let reviewDoneCount = 0;

// Vocab test state
let testSession = null;
let testQuestion = null;
let testLocked = false;
let testReport = null;

// Stats state
let statsSubtab = 'leaderboard';
let statsSourceFilter = 'all';
let statsIeltsOnly = false;
let statsHideMastered = true;
let showCatalogQuery = '';
let showSubscribedOnly = false;
let builtinTvPacksCache = null;

let toastTimer = null;

function esc(s) {
  return String(s ?? '')
    .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
}

function showToast(msg, kind = '') {
  const el = $('dashToast');
  el.textContent = msg;
  el.className = `toast show ${kind}`;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { el.className = 'toast'; }, 3400);
}

function sendBg(msg) {
  return new Promise((resolve) => {
    chrome.runtime.sendMessage(msg, (resp) => {
      if (chrome.runtime.lastError) resolve({ ok: false, error: chrome.runtime.lastError.message });
      else resolve(resp || { ok: false });
    });
  });
}

function speakWord(word) {
  if (!word || !window.speechSynthesis) return;
  try {
    window.speechSynthesis.cancel();
    const u = new SpeechSynthesisUtterance(word);
    u.lang = 'en-US';
    u.rate = 0.94;
    window.speechSynthesis.speak(u);
  } catch { /* ignore */ }
}

function downloadText(filename, content, mime = 'text/plain;charset=utf-8') {
  const blob = new Blob([content], { type: mime });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

function openModal(html) {
  $('modalSheet').innerHTML = html;
  $('modalBackdrop').classList.remove('hidden');
}

function closeModal() {
  $('modalBackdrop').classList.add('hidden');
  $('modalSheet').innerHTML = '';
}

async function reloadState({ render = true } = {}) {
  appState = await loadState();
  if (render) {
    renderSidebar();
    if (activeTab === 'vocab') renderVocabTab();
    if (activeTab === 'review') renderReviewTab();
    if (activeTab === 'test') renderTestTab();
    if (activeTab === 'stats') renderStatsTab();
    if (activeTab === 'settings') renderSettingsTab();
  }
}

function switchTab(tab) {
  activeTab = tab;
  location.hash = `#${tab}`;
  document.querySelectorAll('#sideNav .nav-item').forEach((el) => {
    el.classList.toggle('active', el.dataset.tab === tab);
  });
  document.querySelectorAll('.tab-panel').forEach((p) => {
    p.classList.toggle('active', p.id === `tab-${tab}`);
  });
  if (tab === 'vocab') renderVocabTab();
  else if (tab === 'review') initReviewQueue();
  else if (tab === 'test') renderTestTab();
  else if (tab === 'stats') renderStatsTab();
  else if (tab === 'settings') renderSettingsTab();
}

// ==================== SIDEBAR ====================
function renderSidebar() {
  const active = sortActiveEntries(appState.vocabMap);
  const due = active.filter((e) => isDue(e)).length;
  const latestTest = appState.vocabTestHistory?.[0];
  const showsCount = (appState.wordStats?.tvShows || []).length;

  $('navVocabCount').textContent = String(active.length);
  $('navDueCount').textContent = String(due);
  $('navTestBadge').textContent = latestTest ? `${latestTest.estimatedVocabSize}` : '未测';
  $('navShowsCount').textContent = String(showsCount);

  const cfg = appState.config;
  if (cfg.sync_provider === 'gdrive_oauth' && cfg.google_account_email) {
    $('dockAvatar').textContent = (cfg.google_account_name || cfg.google_account_email).slice(0, 1).toUpperCase();
    $('dockName').textContent = cfg.google_account_name || cfg.google_account_email;
    $('dockStatus').textContent = cfg.last_sync_summary || cfg.google_account_email;
  } else if (cfg.sync_provider === 'webdav' && cfg.webdav_username) {
    $('dockAvatar').textContent = 'W';
    $('dockName').textContent = 'WebDAV 云同步';
    $('dockStatus').textContent = cfg.last_sync_summary || cfg.webdav_username;
  } else if (cfg.sync_provider === 'gist' && cfg.gist_token) {
    $('dockAvatar').textContent = 'GH';
    $('dockName').textContent = 'GitHub Gist';
    $('dockStatus').textContent = cfg.last_sync_summary || '已配置令牌';
  } else {
    $('dockAvatar').textContent = 'G';
    $('dockName').textContent = '尚未登录云同步';
    $('dockStatus').textContent = '支持 Google 账号一键同步';
  }
}

// ==================== TAB 1: VOCABULARY ====================
function filterVocabEntries(allActive) {
  const q = vocabQuery.trim().toLowerCase();
  return allActive.filter((e) => {
    if (vocabFilter === 'due' && !isDue(e)) return false;
    if (vocabFilter === 'learning' && e.mastered) return false;
    if (vocabFilter === 'mastered' && !e.mastered) return false;
    if (vocabFilter === 'ielts') {
      const t = (e.tags || '').toLowerCase();
      if (!t.includes('雅思') && !t.includes('ielts') && !t.includes('真经')) return false;
    }
    if (vocabFilter === 'video' && !hasVideoSource(e)) return false;
    if (q) {
      const hay = `${e.word} ${e.meaning} ${e.tags} ${e.contextSentence} ${e.videoTitle}`.toLowerCase();
      if (!hay.includes(q)) return false;
    }
    return true;
  });
}

function renderVocabTab() {
  const allActive = sortActiveEntries(appState.vocabMap);
  const masteredCount = allActive.filter((e) => e.mastered).length;
  const pct = allActive.length > 0 ? Math.round((masteredCount * 100) / allActive.length) : 0;

  $('vocabHeadingCount').textContent = `${allActive.length} 词`;
  $('vocabMasteredNum').textContent = String(masteredCount);
  $('vocabTotalNum').textContent = String(allActive.length);
  $('vocabMasteredPct').textContent = `${pct}%`;
  $('vocabMasteredFill').style.width = `${pct}%`;

  const missingCount = allActive.filter(needsAutoFill).length;
  const banner = $('autoFillBanner');
  if (missingCount > 0) {
    banner.classList.remove('hidden');
    $('autoFillText').textContent = `检测到 ${missingCount} 个词条缺少音标或释义`;
  } else {
    banner.classList.add('hidden');
  }

  const filtered = filterVocabEntries(allActive);
  const listEl = $('vocabList');
  const loadMoreWrap = $('vocabLoadMoreWrap');

  if (filtered.length === 0) {
    loadMoreWrap.classList.add('hidden');
    listEl.innerHTML = allActive.length === 0
      ? `<div class="empty-state">
           <h3>生词本还是空的</h3>
           <p>你可以装入内置《雅思词汇真经》3,628 词，或登录 Google 账号直接同步手机端生词本。</p>
           <div style="display:flex;gap:10px;justify-content:center;flex-wrap:wrap">
             <button type="button" class="btn primary" id="emptyOpenZhenjing">装入雅思词库</button>
             <button type="button" class="btn" id="emptyGoSync">登录同步手机端词本</button>
           </div>
         </div>`
      : `<div class="empty-state"><h3>没有匹配的词条</h3><p>换一个关键词或切换上方筛选标签试试。</p></div>`;

    $('emptyOpenZhenjing')?.addEventListener('click', openZhenjingModal);
    $('emptyGoSync')?.addEventListener('click', () => switchTab('settings'));
    return;
  }

  const slice = filtered.slice(0, vocabVisibleLimit);
  listEl.innerHTML = slice.map((e) => {
    const jump = videoJumpUrl(e);
    const ts = formattedTimestamp(e.videoTimestampMs);
    const tagChips = (e.tags || '').split(/[,，]/).map((t) => t.trim()).filter(Boolean).slice(0, 3);
    const isIelts = tagChips.some((t) => /雅思|真经|ielts/i.test(t));
    return `
      <article class="vocab-row ${e.mastered ? 'is-mastered' : ''}" data-word="${esc(e.word)}">
        <div class="vocab-main">
          <div class="vocab-top">
            <span class="vocab-word">${esc(e.word)}</span>
            ${e.phonetic ? `<span class="vocab-ipa">${esc(e.phonetic)}</span>` : ''}
            <button type="button" class="speak-btn" data-speak="${esc(e.word)}" title="朗读发音" aria-label="朗读发音">
              <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2"><polygon points="11 5 6 9 2 9 2 15 6 15 11 19 11 5"/><path d="M15.54 8.46a5 5 0 0 1 0 7.07"/></svg>
            </button>
            <span class="status-chip ${e.mastered ? 'mastered' : ''}">${esc(proficiencyLabel(e))}</span>
            ${isIelts ? '<span class="status-chip ielts">雅思</span>' : ''}
          </div>
          ${e.meaning ? `<div class="vocab-meaning">${esc(e.meaning)}</div>` : '<div class="vocab-meaning" style="color:var(--ink-muted)">暂无释义（点此编辑或上方自动补全）</div>'}
          ${e.contextSentence ? `<div class="vocab-context">${esc(e.contextSentence)}</div>` : ''}
          <div class="vocab-meta">
            ${tagChips.length > 0 ? `<span>${esc(tagChips.join(' / '))}</span>` : ''}
            ${e.encounters > 0 ? `<span>字幕偶遇 ${e.encounters} 次</span>` : ''}
            ${jump ? `<a class="jump-pill" href="${esc(jump)}" target="_blank" rel="noopener" data-stop="1">▶ ${ts ? `回跳 ${ts}` : '原视频'}</a>` : ''}
          </div>
        </div>
        <button type="button" class="master-toggle ${e.mastered ? 'checked' : ''}" data-master="${esc(e.word)}" title="${e.mastered ? '取消已掌握' : '标为已掌握'}">
          ✓
        </button>
      </article>
    `;
  }).join('');

  if (filtered.length > slice.length) {
    loadMoreWrap.classList.remove('hidden');
    $('btnVocabLoadMore').textContent = `加载更多（剩余 ${filtered.length - slice.length} 词）`;
  } else {
    loadMoreWrap.classList.add('hidden');
  }
}

async function openWordDetailModal(wordKey) {
  const entry = appState.vocabMap[wordKey];
  if (!entry || entry.deleted) return;
  const [upgrades, upgradedFrom] = await Promise.all([
    lookupSynonymUpgrades(entry.word),
    lookupSynonymUpgradedFrom(entry.word),
  ]);
  const jump = videoJumpUrl(entry);
  const ts = formattedTimestamp(entry.videoTimestampMs);

  openModal(`
    <div class="modal-head">
      <div style="display:flex;align-items:baseline;gap:10px;flex-wrap:wrap">
        <h2 style="font-family:var(--serif);font-size:24px">${esc(entry.word)}</h2>
        ${entry.phonetic ? `<span class="vocab-ipa">${esc(entry.phonetic)}</span>` : ''}
        <button type="button" class="speak-btn" id="mdSpeak" title="发音">🔊</button>
      </div>
      <button type="button" class="btn small" id="mdClose">关闭</button>
    </div>

    ${jump ? `<div style="margin-bottom:14px"><a class="jump-pill" href="${esc(jump)}" target="_blank" rel="noopener">▶ ${ts ? `回跳 YouTube 原片 ${ts}` : '打开来源视频'}${entry.videoTitle ? ` · ${esc(entry.videoTitle.slice(0, 36))}` : ''}</a></div>` : ''}

    <div class="form-grid">
      <label class="field">
        <span>音标</span>
        <input type="text" id="mdPhonetic" value="${esc(entry.phonetic)}">
      </label>
      <label class="field">
        <span>标签（逗号分隔）</span>
        <input type="text" id="mdTags" value="${esc(entry.tags)}">
      </label>
    </div>
    <div style="margin-top:12px">
      <label class="field">
        <span>中文释义</span>
        <textarea id="mdMeaning" rows="2">${esc(entry.meaning)}</textarea>
      </label>
    </div>
    <div style="margin-top:12px">
      <label class="field">
        <span>原片例句</span>
        <textarea id="mdCtx" rows="2">${esc(entry.contextSentence)}</textarea>
      </label>
    </div>
    <div style="margin-top:12px">
      <label class="field">
        <span>例句译文</span>
        <input type="text" id="mdCtxTr" value="${esc(entry.contextTranslation)}">
      </label>
    </div>

    ${upgrades ? `
      <div style="margin-top:16px;padding-top:14px;border-top:1px solid var(--border)">
        <div style="font-size:13px;font-weight:600;color:var(--accent)">雅思 7+ 高分同义替换（${esc(upgrades.category)}）</div>
        <div class="upgrade-list">
          ${upgrades.upgrades.map((u) => {
            const exists = appState.vocabMap[u.word] && !appState.vocabMap[u.word].deleted;
            return `<div class="upgrade-row">
              <div>
                <strong style="font-family:var(--serif);font-size:15px">${esc(u.word)}</strong>
                <span class="status-chip ielts" style="margin-left:6px">${esc(u.bandTag)}</span>
                <div style="font-size:12.5px;color:var(--ink-dim);margin-top:2px">${esc(u.meaning)}</div>
              </div>
              <button type="button" class="btn small ${exists ? '' : 'primary'}" data-add-upgrade="${esc(u.word)}" data-upgrade-meaning="${esc(u.meaning)}" ${exists ? 'disabled' : ''}>
                ${exists ? '已在词本' : '收录'}
              </button>
            </div>`;
          }).join('')}
        </div>
      </div>
    ` : ''}

    ${upgradedFrom.length > 0 ? `<div style="margin-top:12px;font-size:12.5px;color:var(--ink-dim)">该词是以下基础词的雅思高分替换：<strong>${esc(upgradedFrom.join(', '))}</strong></div>` : ''}

    <div class="form-footer" style="margin-top:18px;justify-content:space-between">
      <button type="button" class="btn danger" id="mdDelete">删除词条</button>
      <div style="display:flex;gap:8px">
        <button type="button" class="btn" id="mdMaster">${entry.mastered ? '取消已掌握' : '标为已掌握'}</button>
        <button type="button" class="btn primary" id="mdSave">保存修改</button>
      </div>
    </div>
  `);

  $('mdClose').addEventListener('click', closeModal);
  $('mdSpeak').addEventListener('click', () => speakWord(entry.word));
  $('mdSave').addEventListener('click', async () => {
    await sendBg({
      type: 'UPSERT_WORD',
      payload: {
        word: entry.word,
        phonetic: $('mdPhonetic').value.trim(),
        meaning: $('mdMeaning').value.trim(),
        tags: $('mdTags').value.trim(),
        contextSentence: $('mdCtx').value.trim(),
        contextTranslation: $('mdCtxTr').value.trim(),
        allowClearFields: true,
      },
    });
    closeModal();
    await reloadState();
    showToast(`已保存 ${entry.word}`, 'ok');
  });
  $('mdMaster').addEventListener('click', async () => {
    await sendBg({ type: 'UPSERT_WORD', payload: { word: entry.word, mastered: !entry.mastered } });
    closeModal();
    await reloadState();
    showToast(entry.mastered ? `已移回学习中：${entry.word}` : `已掌握：${entry.word}`, 'ok');
  });
  $('mdDelete').addEventListener('click', async () => {
    await sendBg({ type: 'DELETE_WORD', word: entry.word });
    closeModal();
    await reloadState();
    showToast(`已删除 ${entry.word}`);
  });
  $('modalSheet').querySelectorAll('[data-add-upgrade]').forEach((btn) => {
    btn.addEventListener('click', async () => {
      const w = btn.dataset.addUpgrade;
      const m = btn.dataset.upgradeMeaning;
      await sendBg({ type: 'UPSERT_WORD', payload: { word: w, meaning: m, tags: '雅思, 高分替换' } });
      btn.textContent = '已在词本';
      btn.disabled = true;
      await reloadState();
      showToast(`已收录高分替换词：${w}`, 'ok');
    });
  });
}

function openAddWordModal() {
  openModal(`
    <div class="modal-head">
      <h2>添加生词</h2>
      <button type="button" class="btn small" id="addClose">关闭</button>
    </div>
    <div style="display:flex;gap:8px;margin-bottom:12px">
      <input type="text" id="addWordIn" class="search-input" placeholder="输入英文单词或短语，例如 paradigm">
      <button type="button" class="btn" id="btnAddLookup">自动查词</button>
    </div>
    <div class="form-grid">
      <label class="field"><span>音标</span><input type="text" id="addPhonetic" placeholder="/ˈpærədaɪm/"></label>
      <label class="field"><span>标签</span><input type="text" id="addTags" placeholder="雅思, 手动添加"></label>
    </div>
    <div style="margin-top:12px">
      <label class="field"><span>中文释义</span><textarea id="addMeaning" rows="2" placeholder="自动查词或手动填写"></textarea></label>
    </div>
    <div style="margin-top:12px">
      <label class="field"><span>例句（可选）</span><input type="text" id="addCtx" placeholder="贴入一句原声台词"></label>
    </div>
    <div class="form-footer">
      <button type="button" class="btn primary" id="btnAddSave">加入生词本</button>
    </div>
  `);

  $('addClose').addEventListener('click', closeModal);
  $('addWordIn').focus();

  $('btnAddLookup').addEventListener('click', async () => {
    const raw = $('addWordIn').value.trim();
    if (!raw) return;
    $('btnAddLookup').disabled = true;
    $('btnAddLookup').textContent = '查询中…';
    try {
      const res = await lookupWordRich({ rawWord: raw, config: appState.config });
      if (res) {
        if (res.phonetic) $('addPhonetic').value = res.phonetic;
        if (res.chineseMeaning) $('addMeaning').value = res.chineseMeaning;
        showToast(`已查得 ${res.lemma}`);
      }
    } finally {
      $('btnAddLookup').disabled = false;
      $('btnAddLookup').textContent = '自动查词';
    }
  });

  $('btnAddSave').addEventListener('click', async () => {
    const raw = $('addWordIn').value.trim();
    if (!raw) return showToast('请输入英文单词', 'err');
    await sendBg({
      type: 'UPSERT_WORD',
      payload: {
        word: raw,
        phonetic: $('addPhonetic').value.trim(),
        meaning: $('addMeaning').value.trim(),
        tags: $('addTags').value.trim() || '手动添加',
        contextSentence: $('addCtx').value.trim(),
      },
    });
    closeModal();
    await reloadState();
    showToast(`已添加 ${raw}`, 'ok');
  });
}

async function openZhenjingModal() {
  const chapters = await getZhenjingChapters();
  openModal(`
    <div class="modal-head">
      <h2>装入内置雅思词库</h2>
      <button type="button" class="btn small" id="zjClose">关闭</button>
    </div>

    <button type="button" class="pack-choice" id="packZjAll">
      <div>
        <strong>《雅思词汇真经》完整版（3,628 词）</strong>
        <small>全部 22 个主题逻辑群，100% 附音标与中文释义，保留原书 Ch.01→Ch.22 顺序</small>
      </div>
      <span class="btn small primary">装入</span>
    </button>

    <div style="padding:13px 14px;border-radius:8px;background:var(--bg-page);border:1px solid var(--border);margin-bottom:10px">
      <div style="display:flex;align-items:center;justify-content:space-between;gap:8px;flex-wrap:wrap">
        <div>
          <strong style="font-size:14px">《雅思词汇真经》22 章自选导入</strong>
          <div style="font-size:12px;color:var(--ink-muted)">勾选当前复习的主题章节，按需装入</div>
        </div>
        <div style="display:flex;gap:6px">
          <button type="button" class="btn small" id="zjSelectAll">全选</button>
          <button type="button" class="btn small" id="zjClearAll">清空</button>
        </div>
      </div>
      <div class="chapter-grid" id="zjChapterGrid">
        ${chapters.map((c, idx) => `
          <label class="chapter-check">
            <span style="display:flex;align-items:center;gap:7px">
              <input type="checkbox" value="${esc(c.name)}" ${idx < 3 ? 'checked' : ''}>
              <span>${String(idx + 1).padStart(2, '0')} ${esc(c.name)}</span>
            </span>
            <span>${c.count} 词</span>
          </label>
        `).join('')}
      </div>
      <div style="display:flex;justify-content:flex-end">
        <button type="button" class="btn primary small" id="btnImportSelectedZj">导入已选章节</button>
      </div>
    </div>

    <button type="button" class="pack-choice" id="packIeltsAll">
      <div>
        <strong>分级雅思全量词库（3,575 词）</strong>
        <small>含雅思基础 / 核心 / 高阶三档分级标签</small>
      </div>
      <span class="btn small">装入</span>
    </button>

    <button type="button" class="pack-choice" id="packIeltsAdv">
      <div>
        <strong>雅思核心 + 高阶词（7.0+ 冲刺）</strong>
        <small>聚焦学术写作与听力高频进阶词</small>
      </div>
      <span class="btn small">装入</span>
    </button>

    <button type="button" class="pack-choice" id="packStarter">
      <div>
        <strong>50 词高频起步包</strong>
        <small>先快速体验 YouTube 字幕标亮与点词查词</small>
      </div>
      <span class="btn small">装入</span>
    </button>
  `);

  $('zjClose').addEventListener('click', closeModal);
  const runPack = async (packPayload) => {
    const res = await sendBg({ type: 'IMPORT_BUILTIN_PACK', ...packPayload });
    closeModal();
    await reloadState();
    if (res.ok && res.stats) {
      showToast(`装入完成：新增 ${res.stats.added} 词，更新 ${res.stats.updated} 词（共 ${res.stats.totalActive} 词）`, 'ok');
    } else {
      showToast(res.error || '装入失败', 'err');
    }
  };

  $('packZjAll').addEventListener('click', () => runPack({ packType: 'zhenjing' }));
  $('zjSelectAll').addEventListener('click', () => $('zjChapterGrid').querySelectorAll('input').forEach((i) => { i.checked = true; }));
  $('zjClearAll').addEventListener('click', () => $('zjChapterGrid').querySelectorAll('input').forEach((i) => { i.checked = false; }));
  $('btnImportSelectedZj').addEventListener('click', async () => {
    const chosen = Array.from($('zjChapterGrid').querySelectorAll('input:checked')).map((i) => i.value);
    if (chosen.length === 0) return showToast('请至少勾选一个章节', 'err');
    await runPack({ packType: 'zhenjing', chapters: chosen });
  });
  $('packIeltsAll').addEventListener('click', () => runPack({ packType: 'ielts', tierFilter: 'all' }));
  $('packIeltsAdv').addEventListener('click', () => runPack({ packType: 'ielts', tierFilter: 'core_plus' }));
  $('packStarter').addEventListener('click', () => runPack({ packType: 'starter' }));
}

function openImportExportModal() {
  openModal(`
    <div class="modal-head">
      <h2>导入与导出学习档案</h2>
      <button type="button" class="btn small" id="ieClose">关闭</button>
    </div>

    <div style="margin-bottom:18px">
      <div style="font-weight:600;margin-bottom:8px">从文件或文本导入</div>
      <p style="font-size:12.5px;color:var(--ink-muted);margin-bottom:10px">支持 PolySub 完整 JSON 档案、CSV、TSV、Anki 导出、有道/欧路 XML 或任意英文文章提词。</p>
      <div style="display:flex;gap:8px;align-items:center;margin-bottom:10px;flex-wrap:wrap">
        <input type="file" id="ieFileInput" accept=".json,.csv,.tsv,.txt,.xml">
        <input type="text" id="ieDefaultTag" placeholder="可选默认标签" style="padding:5px 9px;border-radius:6px;background:var(--bg-page);border:1px solid var(--border-strong);width:150px">
      </div>
      <textarea id="iePasteBox" rows="4" style="width:100%;padding:9px 11px;border-radius:7px;background:var(--bg-page);border:1px solid var(--border-strong)" placeholder="也可以直接粘贴单词列表、CSV、JSON 或英文段落…"></textarea>
      <div style="display:flex;justify-content:space-between;align-items:center;margin-top:8px">
        <span id="ieDetectHint" style="font-size:12px;color:var(--ink-muted)">等待输入或选择文件</span>
        <button type="button" class="btn primary small" id="btnRunImport">识别并合并导入</button>
      </div>
    </div>

    <div style="padding-top:16px;border-top:1px solid var(--border);margin-bottom:16px">
      <div style="font-weight:600;margin-bottom:10px">随时导出你的数据</div>
      <div style="display:flex;gap:8px;flex-wrap:wrap">
        <button type="button" class="btn" id="btnExpJson">完整学习档案 (JSON)</button>
        <button type="button" class="btn" id="btnExpCsv">完整生词本 (CSV)</button>
        <button type="button" class="btn" id="btnExpMastered">已掌握词表 (CSV)</button>
        <button type="button" class="btn" id="btnExpAnki">Anki 制卡 (TSV)</button>
      </div>
    </div>

    <div style="padding-top:14px;border-top:1px solid var(--border);display:flex;align-items:center;justify-content:space-between">
      <span style="font-size:12.5px;color:var(--ink-muted)">清空生词本会保留删除记录以同步至云端</span>
      <button type="button" class="btn small danger" id="btnClearVocab">清空全部生词</button>
    </div>
  `);

  $('ieClose').addEventListener('click', closeModal);
  let loadedFileName = '';
  $('ieFileInput').addEventListener('change', async (ev) => {
    const file = ev.target.files?.[0];
    if (!file) return;
    loadedFileName = file.name;
    const text = await file.text();
    $('iePasteBox').value = text;
    const preview = parseVocabImport(text, { fileNameHint: file.name });
    $('ieDetectHint').textContent = `已识别：${preview.detectedFormat}（约 ${preview.entries.length} 词）`;
  });

  $('iePasteBox').addEventListener('input', () => {
    const val = $('iePasteBox').value;
    if (!val.trim()) {
      $('ieDetectHint').textContent = '等待输入或选择文件';
      return;
    }
    const preview = parseVocabImport(val, { fileNameHint: loadedFileName });
    $('ieDetectHint').textContent = `已识别：${preview.detectedFormat}（约 ${preview.entries.length} 词）`;
  });

  $('btnRunImport').addEventListener('click', async () => {
    const raw = $('iePasteBox').value;
    if (!raw.trim()) return showToast('请先选择文件或粘贴内容', 'err');
    const parsed = parseVocabImport(raw, { fileNameHint: loadedFileName, defaultTag: $('ieDefaultTag').value.trim() });
    if (parsed.entries.length === 0 && !parsed.extras) {
      return showToast('未识别出有效词条', 'err');
    }
    const res = await sendBg({
      type: 'MERGE_VOCAB',
      entries: parsed.entries,
      extras: parsed.extras,
      preferIncomingFieldsWhenBlankOnly: true,
    });
    closeModal();
    await reloadState();
    const stats = res.stats || { added: 0, updated: 0 };
    showToast(`${parsed.detectedFormat} 导入成功：新增 ${stats.added}，更新 ${stats.updated}`, 'ok');
  });

  const active = sortActiveEntries(appState.vocabMap);
  $('btnExpJson').addEventListener('click', () => {
    downloadText('polysub_full_archive.json', buildSyncPayloadFromState(appState), 'application/json;charset=utf-8');
    showToast('已导出完整学习档案 JSON', 'ok');
  });
  $('btnExpCsv').addEventListener('click', () => {
    downloadText('polysub_vocab_full.csv', '\uFEFF' + exportVocabCsv(active), 'text/csv;charset=utf-8');
    showToast(`已导出 ${active.length} 词 CSV`, 'ok');
  });
  $('btnExpMastered').addEventListener('click', () => {
    const mastered = active.filter((e) => e.mastered);
    downloadText('polysub_mastered.csv', '\uFEFF' + exportVocabCsv(mastered), 'text/csv;charset=utf-8');
    showToast(`已导出 ${mastered.length} 个已掌握单词`, 'ok');
  });
  $('btnExpAnki').addEventListener('click', () => {
    downloadText('polysub_anki.tsv', exportAnkiTsv(active), 'text/tab-separated-values;charset=utf-8');
    showToast(`已导出 ${active.length} 条 Anki 制卡 TSV`, 'ok');
  });
  $('btnClearVocab').addEventListener('click', async () => {
    if (!confirm(`确定清空全部 ${active.length} 个生词吗？建议先导出备份。`)) return;
    await sendBg({ type: 'CLEAR_ALL_VOCAB' });
    closeModal();
    await reloadState();
    showToast('已清空生词本');
  });
}

async function runAutoFillMissing() {
  const btn = $('btnAutoFill');
  btn.disabled = true;
  btn.textContent = '补全中…';
  try {
    const res = await sendBg({ type: 'AUTO_FILL_MISSING' });
    await reloadState();
    showToast(`已补全 ${res.filled || 0} 个词条的音标与释义`, 'ok');
  } finally {
    btn.disabled = false;
    btn.textContent = '自动补全缺项';
  }
}

// ==================== TAB 2: SRS FLASHCARD REVIEW ====================
async function initReviewQueue() {
  const [ieltsMap, zjMap] = await Promise.all([getIeltsMap(), getZhenjingMap()]);
  const allActive = sortActiveEntries(appState.vocabMap);
  reviewQueue = buildReviewQueue(allActive, reviewScope, {
    limit: 25,
    isIeltsFn: (w) => ieltsMap.has(w) || zjMap.has(w),
  });
  reviewIdx = 0;
  reviewRevealed = false;
  reviewDoneCount = 0;
  renderReviewTab();
}

function renderReviewTab() {
  const stage = $('reviewStage');
  if (!reviewQueue || reviewQueue.length === 0) {
    $('reviewCountLabel').textContent = '暂无待复习词条';
    stage.innerHTML = `
      <div class="empty-state">
        <h3>这个分组暂时没有待复习的词</h3>
        <p>你可以切换上方复习范围，或在生词本装入《雅思词汇真经》开始今日复习。</p>
        <button type="button" class="btn primary" id="rvGoVocab">前往生词本</button>
      </div>`;
    $('rvGoVocab')?.addEventListener('click', () => switchTab('vocab'));
    return;
  }

  if (reviewIdx >= reviewQueue.length) {
    $('reviewCountLabel').textContent = `已完成 ${reviewDoneCount} 词`;
    stage.innerHTML = `
      <div class="empty-state">
        <h3>本组复习完成</h3>
        <p>本次共巩固 ${reviewDoneCount} 个单词，记忆曲线已更新并可随时云同步到手机端。</p>
        <button type="button" class="btn primary" id="rvNextBatch">再来一组</button>
      </div>`;
    $('rvNextBatch')?.addEventListener('click', initReviewQueue);
    return;
  }

  const entry = appState.vocabMap[reviewQueue[reviewIdx].word] || reviewQueue[reviewIdx];
  const pct = Math.round(((reviewIdx) * 100) / reviewQueue.length);
  $('reviewCountLabel').textContent = `第 ${reviewIdx + 1} / ${reviewQueue.length} 词`;

  const tags = (entry.tags || '').split(/[,，]/).map((t) => t.trim()).filter(Boolean).slice(0, 3);
  const jump = videoJumpUrl(entry);
  const ts = formattedTimestamp(entry.videoTimestampMs);

  let sentenceHtml = '';
  if (entry.contextSentence) {
    const escapedWord = entry.word.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    const re = new RegExp(`\\b(${escapedWord}[a-z']*)\\b`, 'gi');
    sentenceHtml = reviewRevealed
      ? esc(entry.contextSentence).replace(re, '<mark>$1</mark>')
      : esc(entry.contextSentence).replace(re, '______');
  }

  stage.innerHTML = `
    <div class="review-progress-meta">
      <span>本组进度 ${reviewIdx + 1} / ${reviewQueue.length}</span>
      <span>快捷键：Space 翻面 · 1–4 评分</span>
    </div>
    <div class="progress-track"><div class="progress-fill" style="width:${pct}%"></div></div>

    <div class="flashcard" id="flashcardBox">
      <div class="fc-top">
        <div class="fc-tags">
          ${tags.map((t) => `<span class="status-chip ${/雅思|真经/.test(t) ? 'ielts' : ''}">${esc(t)}</span>`).join('')}
        </div>
        <span class="status-chip">${esc(proficiencyLabel(entry))}</span>
      </div>

      <div class="fc-center">
        <div class="fc-word">${esc(entry.word)}</div>
        <div class="fc-ipa-row">
          ${entry.phonetic ? `<span>${esc(entry.phonetic)}</span>` : ''}
          <button type="button" class="speak-btn" id="fcSpeak" title="朗读发音">🔊</button>
        </div>
        ${sentenceHtml ? `<div class="fc-sentence">${sentenceHtml}</div>` : ''}
      </div>

      ${reviewRevealed ? `
        <div class="fc-answer">
          <div class="fc-meaning">${esc(entry.meaning || '暂无中文释义')}</div>
          ${entry.contextTranslation ? `<div class="fc-ctx-trans">${esc(entry.contextTranslation)}</div>` : ''}
          ${jump ? `<div style="margin-top:12px"><a class="jump-pill" href="${esc(jump)}" target="_blank" rel="noopener" data-stop="1">▶ 看原片语境 ${ts || ''}</a></div>` : ''}
        </div>
      ` : '<div class="fc-flip-hint">点击卡片或按 Space 显示中文释义</div>'}
    </div>

    <div class="rating-bar">
      <button type="button" class="rate-btn again" data-rate="AGAIN">
        <strong>忘了 (1)</strong>
        <span>${esc(previewIntervalLabel(entry, Rating.AGAIN))}</span>
      </button>
      <button type="button" class="rate-btn hard" data-rate="HARD">
        <strong>模糊 (2)</strong>
        <span>${esc(previewIntervalLabel(entry, Rating.HARD))}</span>
      </button>
      <button type="button" class="rate-btn good" data-rate="GOOD">
        <strong>认识 (3)</strong>
        <span>${esc(previewIntervalLabel(entry, Rating.GOOD))}</span>
      </button>
      <button type="button" class="rate-btn mastered" data-rate="MASTERED">
        <strong>已掌握 (4)</strong>
        <span>${esc(previewIntervalLabel(entry, Rating.MASTERED))}</span>
      </button>
    </div>
  `;

  $('fcSpeak')?.addEventListener('click', (ev) => {
    ev.stopPropagation();
    speakWord(entry.word);
  });
  $('flashcardBox')?.addEventListener('click', (ev) => {
    if (ev.target.closest('[data-stop]')) return;
    reviewRevealed = !reviewRevealed;
    renderReviewTab();
  });
  stage.querySelectorAll('.rate-btn').forEach((btn) => {
    btn.addEventListener('click', () => submitFlashcardRating(btn.dataset.rate));
  });
}

async function submitFlashcardRating(rating) {
  const cur = reviewQueue[reviewIdx];
  if (!cur) return;
  const res = await sendBg({ type: 'RECORD_REVIEW', word: cur.word, rating });
  const updated = res.entry || cur;
  appState.vocabMap[cur.word] = updated;

  reviewDoneCount++;
  if (rating === Rating.AGAIN) {
    // Re-queue failed card 3 slots later in the current session
    const insertPos = Math.min(reviewQueue.length, reviewIdx + 4);
    reviewQueue.splice(insertPos, 0, updated);
  }
  reviewIdx++;
  reviewRevealed = false;
  renderSidebar();
  renderReviewTab();
}

// ==================== TAB 3: ADAPTIVE VOCAB TEST ====================
function renderTestTab() {
  const root = $('testContainer');

  if (testSession && testQuestion) {
    const q = testQuestion;
    const pct = Math.round((q.index * 100) / q.totalQuestions);
    const bandNames = ['', '基础核心', '大学四级', '大学六级', '雅思核心', '雅思高分', '学术高阶'];
    root.innerHTML = `
      <div class="review-progress-meta">
        <span>第 ${q.index + 1} / ${q.totalQuestions} 题</span>
        <span>当前难度：Band ${q.target.band} · ${bandNames[q.target.band] || ''}</span>
      </div>
      <div class="progress-track" style="margin-bottom:16px"><div class="progress-fill" style="width:${pct}%"></div></div>

      <div class="test-card">
        <div style="display:flex;align-items:baseline;justify-content:space-between;gap:12px">
          <div>
            <div style="font-family:var(--serif);font-size:36px;font-weight:700">${esc(q.target.word)}</div>
            <div class="fc-ipa-row" style="margin-top:4px">
              ${q.target.phonetic ? `<span>${esc(q.target.phonetic)}</span>` : ''}
              <button type="button" class="speak-btn" id="tqSpeak" title="发音">🔊</button>
            </div>
          </div>
          <button type="button" class="btn small" id="btnCancelTest">结束测试</button>
        </div>

        <div class="test-options" id="testOptions">
          ${q.options.map((opt, idx) => `
            <button type="button" class="test-opt" data-opt="${idx}">
              <span class="opt-key">${idx + 1}</span>
              <span>${esc(opt)}</span>
            </button>
          `).join('')}
          <button type="button" class="test-opt" data-opt="-1" style="color:var(--ink-dim)">
            <span class="opt-key">0</span>
            <span>不认识（直接跳过，不做猜测）</span>
          </button>
        </div>
      </div>
    `;

    $('tqSpeak')?.addEventListener('click', () => speakWord(q.target.word));
    $('btnCancelTest')?.addEventListener('click', () => {
      testSession = null;
      testQuestion = null;
      renderTestTab();
    });
    $('testOptions').querySelectorAll('.test-opt').forEach((btn) => {
      btn.addEventListener('click', () => handleTestAnswer(Number(btn.dataset.opt)));
    });
    return;
  }

  if (testReport) {
    const r = testReport;
    root.innerHTML = `
      <div class="report-hero">
        <div>
          <div style="font-size:12.5px;color:var(--ink-dim);margin-bottom:4px">估算词汇量</div>
          <div class="report-big">${r.estimatedVocabSize.toLocaleString()}</div>
        </div>
        <div style="display:flex;gap:18px;flex-wrap:wrap">
          <div><div style="font-size:12px;color:var(--ink-muted)">雅思预估</div><strong style="font-size:18px">${esc(r.ieltsBandEstimate)}</strong></div>
          <div><div style="font-size:12px;color:var(--ink-muted)">CEFR 等级</div><strong style="font-size:18px">${esc(r.cefrLevel)}</strong></div>
          <div><div style="font-size:12px;color:var(--ink-muted)">答对题数</div><strong style="font-size:18px">${r.correctCount} / ${r.totalQuestions}</strong></div>
        </div>
        <div style="margin-left:auto">
          <button type="button" class="btn" id="btnTestAgain">再测一次</button>
        </div>
      </div>

      <h3 style="font-size:15px;margin-bottom:8px">各词频段掌握率</h3>
      <div class="band-bars">
        ${r.bandStats.map((b) => {
          const pct = Math.round(b.estimatedRate * 100);
          return `<div class="band-row">
            <span>${esc(b.label)}</span>
            <div class="progress-track"><div class="progress-fill" style="width:${pct}%"></div></div>
            <span style="text-align:right;color:var(--ink-dim)">${pct}%</span>
          </div>`;
        }).join('')}
      </div>

      <div style="display:flex;gap:10px;flex-wrap:wrap;margin-bottom:18px">
        ${r.unknownWords.length > 0 ? `<button type="button" class="btn primary" id="btnAddUnknowns">将 ${r.unknownWords.length} 个不认识的词加入生词本</button>` : ''}
        ${r.knownWords.length > 0 ? `<button type="button" class="btn" id="btnMarkKnowns">将 ${r.knownWords.length} 个答对词标为已掌握</button>` : ''}
      </div>

      ${r.unknownWords.length > 0 ? `
        <h3 style="font-size:14.5px;margin-bottom:8px">本次未掌握生词 (${r.unknownWords.length})</h3>
        <div class="ledger">
          ${r.unknownWords.map((w) => `
            <div class="vocab-row" style="cursor:default">
              <div class="vocab-main">
                <div class="vocab-top">
                  <span class="vocab-word">${esc(w.word)}</span>
                  <span class="vocab-ipa">${esc(w.phonetic)}</span>
                  <span class="status-chip">Band ${w.band}</span>
                </div>
                <div class="vocab-meaning">${esc(w.meaning)}</div>
              </div>
            </div>
          `).join('')}
        </div>
      ` : ''}
    `;

    $('btnTestAgain')?.addEventListener('click', () => { testReport = null; renderTestTab(); });
    $('btnAddUnknowns')?.addEventListener('click', async () => {
      const now = Date.now();
      const entries = r.unknownWords.map((w) => ({
        word: w.word,
        phonetic: w.phonetic,
        meaning: w.meaning,
        tags: `词汇测试, Band ${w.band}`,
        mastered: false,
        addedAt: now,
        updatedAt: now,
      }));
      const res = await sendBg({
        type: 'MERGE_VOCAB',
        entries,
        demoteMasteredWords: r.unknownWords.map((w) => w.word),
        preferIncomingFieldsWhenBlankOnly: true,
      });
      await reloadState({ render: false });
      renderSidebar();
      const stats = res.stats || { added: 0, updated: 0 };
      showToast(`已收录 ${r.unknownWords.length} 个薄弱词（新增 ${stats.added}，更新 ${stats.updated}）`, 'ok');
    });
    $('btnMarkKnowns')?.addEventListener('click', async () => {
      const now = Date.now();
      const entries = r.knownWords.map((w) => ({
        word: w.word,
        phonetic: w.phonetic,
        meaning: w.meaning,
        tags: '测试已掌握',
        mastered: true,
        proficiency: 100,
        addedAt: now,
        updatedAt: now,
      }));
      const res = await sendBg({
        type: 'MERGE_VOCAB',
        entries,
        preferIncomingFieldsWhenBlankOnly: true,
      });
      await reloadState({ render: false });
      renderSidebar();
      const stats = res.stats || { added: 0, updated: 0 };
      showToast(`已标记 ${r.knownWords.length} 个词为已掌握（新增 ${stats.added}，更新 ${stats.updated}）`, 'ok');
    });
    return;
  }

  // Start screen + History
  const hist = appState.vocabTestHistory || [];
  root.innerHTML = `
    <div class="mode-grid">
      <button type="button" class="mode-option" id="btnStartQuick">
        <h3>${TEST_MODES.QUICK.label}</h3>
        <p>自适应快速定位你的当前词汇量区间与雅思大致段位。</p>
        <div class="mode-meta">${TEST_MODES.QUICK.durationHint}</div>
      </button>
      <button type="button" class="mode-option" id="btnStartStandard">
        <h3>${TEST_MODES.STANDARD.label}</h3>
        <p>更细粒度覆盖 6 个频段，适合备考雅思前精准摸底薄弱词。</p>
        <div class="mode-meta">${TEST_MODES.STANDARD.durationHint}</div>
      </button>
    </div>

    ${hist.length > 0 ? `
      <h3 style="font-size:15px;margin-bottom:10px">历史测评记录（与 Android 端云同步）</h3>
      <div class="ledger">
        ${hist.slice(0, 10).map((h) => {
          const d = new Date(h.timestamp);
          const dateStr = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')} ${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`;
          return `<div class="vocab-row" style="cursor:default;align-items:center">
            <div>
              <strong style="font-family:var(--serif);font-size:18px;color:var(--accent)">${Number(h.estimatedVocabSize).toLocaleString()} 词</strong>
              <span style="margin-left:10px;font-weight:600">${esc(h.ieltsBandEstimate)}</span>
              <span class="status-chip" style="margin-left:8px">${esc(h.cefrLevel)}</span>
            </div>
            <div style="font-size:12.5px;color:var(--ink-muted);font-variant-numeric:tabular-nums">
              ${esc(h.modeLabel || '')} · ${h.correctCount}/${h.totalQuestions} · ${dateStr}
            </div>
          </div>`;
        }).join('')}
      </div>
    ` : '<p style="font-size:13px;color:var(--ink-muted)">完成首次测试后，你的词汇量曲线会保存在本地并随云同步至手机端。</p>'}
  `;

  $('btnStartQuick').addEventListener('click', () => startVocabTest(TEST_MODES.QUICK));
  $('btnStartStandard').addEventListener('click', () => startVocabTest(TEST_MODES.STANDARD));
}

async function startVocabTest(mode) {
  const bank = await getVocabTestBank();
  testSession = new AdaptiveVocabSession(mode, bank);
  testReport = null;
  testLocked = false;
  testQuestion = testSession.nextQuestion();
  renderTestTab();
}

async function handleTestAnswer(optIdx) {
  if (testLocked || !testSession || !testQuestion) return;
  testLocked = true;
  const correctIdx = testQuestion.correctIndex;
  const btns = document.querySelectorAll('#testOptions .test-opt');
  btns.forEach((b) => {
    const idx = Number(b.dataset.opt);
    if (idx === correctIdx) b.classList.add('correct');
    else if (idx === optIdx && optIdx !== correctIdx) b.classList.add('wrong');
  });

  testSession.submitAnswer(optIdx);
  setTimeout(async () => {
    testLocked = false;
    if (testSession.isFinished()) {
      const report = testSession.buildReport();
      testReport = report;
      testSession = null;
      testQuestion = null;
      const summary = {
        timestamp: report.timestamp,
        modeLabel: report.modeLabel,
        totalQuestions: report.totalQuestions,
        correctCount: report.correctCount,
        estimatedVocabSize: report.estimatedVocabSize,
        ieltsBandEstimate: report.ieltsBandEstimate,
        cefrLevel: report.cefrLevel,
      };
      const res = await sendBg({ type: 'ADD_TEST_HISTORY', summary });
      if (res.ok && res.vocabTestHistory) {
        appState.vocabTestHistory = res.vocabTestHistory;
      }
      renderSidebar();
      renderTestTab();
    } else {
      testQuestion = testSession.nextQuestion();
      renderTestTab();
    }
  }, 360);
}

// ==================== TAB 4: WORD FREQUENCY & 34 TV SHOWS ====================
async function renderStatsTab() {
  $('swStatsRecord').checked = Boolean(appState.config.word_stats_recording_enabled);
  if (!builtinTvPacksCache) {
    builtinTvPacksCache = await getBuiltinTvPacks();
  }
  const ws = appState.wordStats;
  const ytUnique = Object.keys(ws.youtubeWordCounts || {}).length;
  const subscribedIds = new Set((ws.tvShows || []).map((s) => s.id));
  $('statsSummaryLabel').textContent = `已订阅 ${ws.tvShows.length} 部剧集 · 观影累计 ${ytUnique} 独立词`;

  document.querySelectorAll('#statsSubtabs .subtab').forEach((b) => {
    b.classList.toggle('active', b.dataset.subtab === statsSubtab);
  });

  const body = $('statsBody');

  if (statsSubtab === 'shows') {
    const shows = Array.from(builtinTvPacksCache.values()).filter((s) => {
      if (showSubscribedOnly && !subscribedIds.has(s.id)) return false;
      if (showCatalogQuery.trim()) {
        const q = showCatalogQuery.trim().toLowerCase();
        if (!`${s.title} ${s.subtitle} ${s.difficulty}`.toLowerCase().includes(q)) return false;
      }
      return true;
    });

    body.innerHTML = `
      <div style="display:flex;gap:10px;align-items:center;margin-bottom:14px;flex-wrap:wrap">
        <input type="search" id="inShowSearch" class="search-input" style="flex:1;min-width:220px" value="${esc(showCatalogQuery)}" placeholder="搜索剧名（如 Breaking Bad / 怪奇物语 / 人生切割术 / 暗黑…）">
        <label class="inline-switch-label">
          <input type="checkbox" id="chkShowSubOnly" ${showSubscribedOnly ? 'checked' : ''}>
          <span>仅看已订阅 (${ws.tvShows.length})</span>
        </label>
      </div>
      <div class="shows-grid">
        ${shows.map((s) => {
          const isSub = subscribedIds.has(s.id);
          return `<div class="show-row">
            <div style="min-width:0">
              <div class="show-title">${esc(s.title)} ${s.difficulty ? `<span class="status-chip" style="margin-left:5px">${esc(s.difficulty)}</span>` : ''}</div>
              <div class="show-sub">${esc(s.subtitle)} · ${s.uniqueWordCount} 词（雅思 ${s.ieltsWordCount}）</div>
              ${s.topPreview.length > 0 ? `<div class="show-preview">${esc(s.topPreview.slice(0, 6).join(', '))}</div>` : ''}
            </div>
            <button type="button" class="btn small ${isSub ? '' : 'primary'}" data-toggle-show="${esc(s.id)}">
              ${isSub ? '已订阅 ✓' : '订阅'}
            </button>
          </div>`;
        }).join('')}
      </div>
    `;

    $('inShowSearch')?.addEventListener('input', (e) => {
      showCatalogQuery = e.target.value;
      renderStatsTab();
    });
    $('chkShowSubOnly')?.addEventListener('change', (e) => {
      showSubscribedOnly = e.target.checked;
      renderStatsTab();
    });
    body.querySelectorAll('[data-toggle-show]').forEach((btn) => {
      btn.addEventListener('click', async () => {
        const id = btn.dataset.toggleShow;
        const wasSub = appState.wordStats.tvShows.some((x) => x.id === id);
        const pack = builtinTvPacksCache.get(id);
        await sendBg({ type: 'UPDATE_WORD_STATS', action: 'TOGGLE_BUILTIN_SHOW', showId: id });
        await reloadState({ render: false });
        showToast(wasSub ? '已取消订阅该剧词频包' : `已订阅《${pack?.title || id}》词频统计`, wasSub ? '' : 'ok');
        renderSidebar();
        renderStatsTab();
      });
    });
    return;
  }

  if (statsSubtab === 'upload') {
    body.innerHTML = `
      <div class="provider-panel">
        <h3 style="font-size:15px;margin-bottom:6px">上传本地英文字幕分析台词词频</h3>
        <p class="panel-note">支持一次选择单个或多个 <code>.srt</code> / <code>.vtt</code> / <code>.ass</code> 字幕文件，完全在浏览器本地完成词形还原与词频统计。</p>
        <input type="file" id="inSubtitleFiles" accept=".srt,.vtt,.ass,.txt" multiple>
        <div style="margin-top:16px">
          <div style="font-size:13px;font-weight:600;margin-bottom:8px">已加入的剧集与字幕 (${ws.tvShows.length})</div>
          ${ws.tvShows.length === 0
            ? '<p style="font-size:12.5px;color:var(--ink-muted)">尚未导入任何本地字幕或剧集词频包。</p>'
            : `<div class="ledger">${ws.tvShows.map((s) => `
                <div class="vocab-row" style="cursor:default;align-items:center">
                  <div>
                    <strong>${esc(s.title)}</strong>
                    <div style="font-size:12px;color:var(--ink-muted)">${s.uniqueWordCount} 独立词 · 总词次 ${s.totalTokens}</div>
                  </div>
                  <button type="button" class="btn small danger" data-del-show="${esc(s.id)}">移除</button>
                </div>
              `).join('')}</div>`}
        </div>
      </div>
    `;

    $('inSubtitleFiles')?.addEventListener('change', async (ev) => {
      const files = Array.from(ev.target.files || []);
      if (files.length === 0) return;
      const shows = [];
      for (const f of files) {
        const txt = await f.text();
        const parsed = analyzeSubtitleText(txt, f.name);
        if (parsed.uniqueWordCount > 0) shows.push(parsed);
      }
      await sendBg({ type: 'UPDATE_WORD_STATS', action: 'ADD_LOCAL_SHOWS', shows });
      await reloadState({ render: false });
      renderSidebar();
      showToast(`已分析并加入 ${shows.length} 份字幕词频`, 'ok');
      renderStatsTab();
    });

    body.querySelectorAll('[data-del-show]').forEach((btn) => {
      btn.addEventListener('click', async () => {
        const id = btn.dataset.delShow;
        await sendBg({ type: 'UPDATE_WORD_STATS', action: 'REMOVE_SHOW', showId: id });
        await reloadState({ render: false });
        renderSidebar();
        renderStatsTab();
      });
    });
    return;
  }

  // Leaderboard subtab
  const counts = {};
  const addMap = (m) => {
    for (const [k, v] of Object.entries(m || {})) {
      counts[k] = (counts[k] || 0) + (Number(v) || 0);
    }
  };
  if (statsSourceFilter === 'all' || statsSourceFilter === 'youtube') {
    addMap(ws.youtubeWordCounts);
  }
  if (statsSourceFilter === 'all' || statsSourceFilter === 'shows') {
    for (const s of ws.tvShows || []) {
      if (s.enabled !== false) addMap(s.wordCounts);
    }
  } else if (statsSourceFilter.startsWith('show:')) {
    const id = statsSourceFilter.slice(5);
    const hit = (ws.tvShows || []).find((s) => s.id === id);
    if (hit) addMap(hit.wordCounts);
  }

  const [ieltsMap, zjMap] = await Promise.all([getIeltsMap(), getZhenjingMap()]);
  let rows = Object.entries(counts)
    .map(([word, count]) => {
      const entry = appState.vocabMap[word];
      const activeEntry = entry && !entry.deleted ? entry : null;
      const tier = ieltsMap.get(word)?.tag || (zjMap.has(word) ? '词汇真经' : '');
      const mean = activeEntry?.meaning || zjMap.get(word)?.meaning || ieltsMap.get(word)?.meaning || '';
      return { word, count, tier, mean, inVocab: Boolean(activeEntry), mastered: Boolean(activeEntry?.mastered) };
    })
    .filter((r) => {
      if (statsIeltsOnly && !r.tier) return false;
      if (statsHideMastered && r.mastered) return false;
      return true;
    })
    .sort((a, b) => b.count - a.count)
    .slice(0, 150);

  const maxCount = rows[0]?.count || 1;

  body.innerHTML = `
    <div style="display:flex;gap:10px;align-items:center;flex-wrap:wrap;margin-bottom:14px">
      <select id="selStatsSource" style="padding:6px 10px;border-radius:7px;background:var(--bg-surface);border:1px solid var(--border-strong)">
        <option value="all" ${statsSourceFilter === 'all' ? 'selected' : ''}>全部来源（YouTube + 已订阅剧集）</option>
        <option value="youtube" ${statsSourceFilter === 'youtube' ? 'selected' : ''}>仅 YouTube 观影记录</option>
        <option value="shows" ${statsSourceFilter === 'shows' ? 'selected' : ''}>仅已订阅剧集 (${ws.tvShows.length})</option>
        ${(ws.tvShows || []).map((s) => `<option value="show:${esc(s.id)}" ${statsSourceFilter === `show:${s.id}` ? 'selected' : ''}>剧集：${esc(s.title)}</option>`).join('')}
      </select>
      <label class="inline-switch-label"><input type="checkbox" id="chkStatsIelts" ${statsIeltsOnly ? 'checked' : ''}><span>只看雅思词</span></label>
      <label class="inline-switch-label"><input type="checkbox" id="chkStatsHideMaster" ${statsHideMastered ? 'checked' : ''}><span>隐藏已掌握</span></label>
      <div style="margin-left:auto;display:flex;gap:8px;flex-wrap:wrap">
        <button type="button" class="btn small primary" id="btnBatchAddTop30" ${rows.length === 0 ? 'disabled' : ''}>收录前 30 生词</button>
        <button type="button" class="btn small" id="btnExportFreqCsv" ${rows.length === 0 ? 'disabled' : ''}>导出 CSV</button>
        ${ytUnique > 0 ? '<button type="button" class="btn small danger" id="btnClearYtStats">清空观影统计</button>' : ''}
      </div>
    </div>

    ${rows.length === 0 ? `
      <div class="empty-state">
        <h3>当前筛选下还没有词频数据</h3>
        <p>切换到「34 部英美剧词频包」一键订阅你追过的剧，或开启右上角「记录 YouTube 词频」。</p>
        <button type="button" class="btn primary" id="btnGoShowsSubtab">浏览 34 部英美剧词频包</button>
      </div>
    ` : `
      <div class="ledger">
        ${rows.map((r, i) => `
          <div class="freq-row">
            <span class="freq-rank">#${i + 1}</span>
            <span class="freq-word">${esc(r.word)} ${r.tier ? `<span class="status-chip ielts" style="font-family:var(--sans);font-weight:500;margin-left:4px">${esc(r.tier)}</span>` : ''}</span>
            <span class="freq-meaning">${esc(shortMeaning(r.mean, 26) || '—')}</span>
            <div class="freq-bar-wrap">
              <div class="progress-track" style="flex:1"><div class="progress-fill" style="width:${Math.max(8, Math.round((r.count * 100) / maxCount))}%"></div></div>
              <span>${r.count}</span>
            </div>
            <button type="button" class="btn small ${r.inVocab ? '' : 'primary'}" data-freq-add="${esc(r.word)}" ${r.inVocab ? 'disabled' : ''}>
              ${r.inVocab ? '已收录' : '收录'}
            </button>
          </div>
        `).join('')}
      </div>
    `}
  `;

  $('selStatsSource')?.addEventListener('change', (e) => { statsSourceFilter = e.target.value; renderStatsTab(); });
  $('chkStatsIelts')?.addEventListener('change', (e) => { statsIeltsOnly = e.target.checked; renderStatsTab(); });
  $('chkStatsHideMaster')?.addEventListener('change', (e) => { statsHideMastered = e.target.checked; renderStatsTab(); });
  $('btnGoShowsSubtab')?.addEventListener('click', () => { statsSubtab = 'shows'; renderStatsTab(); });

  $('btnBatchAddTop30')?.addEventListener('click', async () => {
    const candidates = rows.filter((r) => !r.inVocab).slice(0, 30);
    if (candidates.length === 0) return showToast('当前前 30 词都已在生词本中');
    const now = Date.now();
    const pack = await Promise.all(candidates.map(async (r) => {
      const hit = await lookupBuiltIn(r.word);
      const tier = await ieltsTier(r.word);
      return {
        word: r.word,
        phonetic: hit?.phonetic || '',
        meaning: hit?.meaning || '',
        tags: tier ? `高频词频, 雅思, ${tier}` : '高频词频',
        addedAt: now,
        updatedAt: now,
      };
    }));
    const res = await sendBg({ type: 'MERGE_VOCAB', entries: pack, preferIncomingFieldsWhenBlankOnly: true });
    await reloadState();
    showToast(`已批量收录 ${res.stats?.added || 0} 个高频生词`, 'ok');
  });

  $('btnExportFreqCsv')?.addEventListener('click', () => {
    const csv = ['rank,word,count,ielts_tier,meaning', ...rows.map((r, i) => `${i + 1},${r.word},${r.count},${r.tier},"${(r.mean || '').replace(/"/g, '""')}"`)].join('\n');
    downloadText('polysub_word_frequency.csv', '\uFEFF' + csv, 'text/csv;charset=utf-8');
    showToast('已导出高频词频 CSV', 'ok');
  });

  $('btnClearYtStats')?.addEventListener('click', async () => {
    if (!confirm('确定清空本地 YouTube 观影词频记录吗？已订阅剧集不受影响。')) return;
    await sendBg({ type: 'UPDATE_WORD_STATS', action: 'CLEAR_YOUTUBE' });
    await reloadState({ render: false });
    renderStatsTab();
    showToast('已清空 YouTube 观影词频');
  });

  body.querySelectorAll('[data-freq-add]').forEach((btn) => {
    btn.addEventListener('click', async () => {
      const w = btn.dataset.freqAdd;
      await sendBg({ type: 'UPSERT_WORD', payload: { word: w, tags: '高频词频' } });
      btn.textContent = '已收录';
      btn.disabled = true;
      await reloadState({ render: false });
      renderSidebar();
      showToast(`已收录 ${w}`, 'ok');
    });
  });
}

function updateMsFieldVisibility() {
  const isMs = $('selTranslator').value === 'microsoft';
  document.querySelectorAll('.ms-only-field').forEach((el) => el.classList.toggle('hidden', !isMs));
}

// ==================== TAB 5: SETTINGS & SYNC ====================
function renderSettingsTab() {
  const cfg = appState.config;
  $('syncLastSummary').textContent = cfg.last_sync_summary || '尚未同步';
  $('setAutoSync').checked = cfg.auto_sync_enabled !== false;

  const provider = cfg.sync_provider || 'gdrive_oauth';
  document.querySelectorAll('#syncProviderTabs .provider-tab').forEach((b) => {
    b.classList.toggle('active', b.dataset.provider === provider);
  });
  ['gdrive_oauth', 'webdav', 'gist'].forEach((p) => {
    $(`panel-${p}`).classList.toggle('hidden', p !== provider);
  });

  // Google account state
  const signedIn = Boolean(cfg.google_account_email);
  $('googleSignedOutView').classList.toggle('hidden', signedIn);
  $('googleSignedInView').classList.toggle('hidden', !signedIn);
  if (signedIn) {
    $('gProfileAvatar').textContent = (cfg.google_account_name || cfg.google_account_email).slice(0, 1).toUpperCase();
    $('gProfileName').textContent = cfg.google_account_name || 'Google 用户';
    $('gProfileEmail').textContent = cfg.google_account_email;
  }

  // WebDAV & Gist
  $('inWebdavUrl').value = cfg.webdav_url || 'https://dav.jianguoyun.com/dav/';
  $('inWebdavPath').value = cfg.webdav_path || 'PolySub/polysub_sync.json';
  $('inWebdavUser').value = cfg.webdav_username || '';
  $('inWebdavPass').value = cfg.webdav_password || '';
  $('inGistToken').value = cfg.gist_token || '';
  $('inGistId').value = cfg.gist_id || '';

  // Translation
  $('selTranslator').value = cfg.translator_provider || 'google';
  $('selTargetLang').value = cfg.target_language || 'zh-Hans';
  $('selBilingualOrder').value = cfg.bilingual_order || 'original_first';
  $('inOpenAiEndpoint').value = cfg.openai_endpoint || 'https://api.openai.com/v1/chat/completions';
  $('inOpenAiModel').value = cfg.openai_model || 'gpt-4o-mini';
  $('inOpenAiKey').value = cfg.openai_api_key || '';
  $('inMsKey').value = cfg.microsoft_api_key || '';
  $('inMsRegion').value = cfg.microsoft_region || '';
  updateMsFieldVisibility();

  // Subtitle style & switches
  $('selLearningMode').value = cfg.learning_mode || 'bilingual_highlight';
  $('selHighlightColor').value = cfg.highlight_color || 'gold';
  $('selTranslationColor').value = cfg.translation_color || 'auto';
  $('selBgColor').value = cfg.subtitle_bg_color || 'default';
  $('inSetOpacity').value = String(cfg.subtitle_bg_opacity ?? 75);
  $('setOpacityVal').textContent = `${cfg.subtitle_bg_opacity ?? 75}%`;

  $('setEnabled').checked = Boolean(cfg.enabled);
  $('setInlineGloss').checked = Boolean(cfg.inline_gloss_enabled);
  $('setTapLookup').checked = Boolean(cfg.tap_lookup_enabled);
  $('setAutoPause').checked = Boolean(cfg.auto_pause_on_lookup);
  $('setIncludeMastered').checked = Boolean(cfg.include_mastered_highlights);
  $('setWordStats').checked = Boolean(cfg.word_stats_recording_enabled);
}

async function triggerSync(mode) {
  showToast('正在连接云端同步…');
  const res = await sendBg({ type: 'CLOUD_SYNC', mode });
  await reloadState();
  if (res.ok && res.outcome?.success) {
    showToast(res.outcome.message, 'ok');
  } else {
    showToast(res.outcome?.message || res.error || '同步失败', 'err');
  }
}

async function saveSharedPartial(partial) {
  await sendBg({ type: 'SAVE_CONFIG', partial, touchSharedTimestamp: true });
  await reloadState({ render: false });
  renderSidebar();
}

// ==================== GLOBAL EVENT BINDING ====================
function bindAllEvents() {
  // Navigation
  $('sideNav').addEventListener('click', (ev) => {
    const item = ev.target.closest('.nav-item[data-tab]');
    if (item) switchTab(item.dataset.tab);
  });

  $('btnDockSync').addEventListener('click', () => triggerSync('BIDIRECTIONAL_MERGE'));

  // Modal backdrop close
  $('modalBackdrop').addEventListener('click', (ev) => {
    if (ev.target === $('modalBackdrop')) closeModal();
  });

  // Vocab tab events
  $('btnOpenAddWord').addEventListener('click', openAddWordModal);
  $('btnOpenZhenjing').addEventListener('click', openZhenjingModal);
  $('btnOpenImport').addEventListener('click', openImportExportModal);
  $('btnAutoFill').addEventListener('click', runAutoFillMissing);

  $('vocabSearch').addEventListener('input', (e) => {
    vocabQuery = e.target.value;
    vocabVisibleLimit = 120;
    renderVocabTab();
  });

  $('vocabFilterPills').addEventListener('click', (ev) => {
    const pill = ev.target.closest('.pill[data-filter]');
    if (!pill) return;
    vocabFilter = pill.dataset.filter;
    vocabVisibleLimit = 120;
    document.querySelectorAll('#vocabFilterPills .pill').forEach((p) => p.classList.toggle('active', p === pill));
    renderVocabTab();
  });

  $('btnVocabLoadMore').addEventListener('click', () => {
    vocabVisibleLimit += 150;
    renderVocabTab();
  });

  $('vocabList').addEventListener('click', async (ev) => {
    if (ev.target.closest('[data-stop]')) return;
    const speakBtn = ev.target.closest('[data-speak]');
    if (speakBtn) {
      ev.stopPropagation();
      speakWord(speakBtn.dataset.speak);
      return;
    }
    const masterBtn = ev.target.closest('[data-master]');
    if (masterBtn) {
      ev.stopPropagation();
      const w = masterBtn.dataset.master;
      const cur = appState.vocabMap[w];
      if (!cur) return;
      await sendBg({ type: 'UPSERT_WORD', payload: { word: w, mastered: !cur.mastered } });
      await reloadState();
      showToast(cur.mastered ? `已移回学习中：${w}` : `已掌握：${w}`, 'ok');
      return;
    }
    const row = ev.target.closest('.vocab-row[data-word]');
    if (row) openWordDetailModal(row.dataset.word);
  });

  // Review tab events
  $('reviewScopePills').addEventListener('click', (ev) => {
    const pill = ev.target.closest('.pill[data-scope]');
    if (!pill) return;
    reviewScope = pill.dataset.scope;
    document.querySelectorAll('#reviewScopePills .pill').forEach((p) => p.classList.toggle('active', p === pill));
    initReviewQueue();
  });
  $('btnRestartReview').addEventListener('click', initReviewQueue);

  // Stats tab events
  $('swStatsRecord').addEventListener('change', async (e) => {
    await saveSharedPartial({ word_stats_recording_enabled: e.target.checked });
    showToast(e.target.checked ? '已开启 YouTube 观影词频记录' : '已关闭 YouTube 观影词频记录');
  });
  $('statsSubtabs').addEventListener('click', (ev) => {
    const btn = ev.target.closest('.subtab[data-subtab]');
    if (!btn) return;
    statsSubtab = btn.dataset.subtab;
    renderStatsTab();
  });

  // Settings tab events
  $('btnSyncBidirectional').addEventListener('click', () => triggerSync('BIDIRECTIONAL_MERGE'));
  $('btnSyncPull').addEventListener('click', () => triggerSync('PULL_MERGE'));
  $('btnSyncPush').addEventListener('click', () => {
    if (confirm('确定用本机数据覆盖云端备份吗？通常建议使用「立即双向同步」自动合并两边进度。')) {
      triggerSync('PUSH_OVERWRITE');
    }
  });

  $('syncProviderTabs').addEventListener('click', async (ev) => {
    const tab = ev.target.closest('.provider-tab[data-provider]');
    if (!tab) return;
    await sendBg({ type: 'SAVE_CONFIG', partial: { sync_provider: tab.dataset.provider } });
    await reloadState();
  });

  $('setAutoSync').addEventListener('change', async (e) => {
    await sendBg({ type: 'SAVE_CONFIG', partial: { auto_sync_enabled: e.target.checked } });
    await reloadState({ render: false });
    if (e.target.checked) sendBg({ type: 'TRIGGER_AUTO_SYNC_IF_DUE', minIntervalMs: 30000 }).catch(() => {});
    showToast(e.target.checked ? '已开启无感自动云同步' : '已关闭自动云同步');
  });

  const doGoogleSignIn = async () => {
    showToast('正在唤起 Google 账号授权窗口…');
    const res = await sendBg({ type: 'GOOGLE_SIGN_IN' });
    await reloadState();
    if (res.ok && res.success) {
      showToast(res.message, 'ok');
    } else {
      showToast(res.error || 'Google 登录未完成', 'err');
    }
  };
  $('btnGoogleSignIn').addEventListener('click', doGoogleSignIn);
  $('btnGoogleReauth').addEventListener('click', doGoogleSignIn);
  $('btnGoogleSignOut').addEventListener('click', async () => {
    const res = await sendBg({ type: 'GOOGLE_SIGN_OUT' });
    await reloadState();
    showToast(res.message || '已退出 Google 账号');
  });

  $('btnSaveWebdav').addEventListener('click', async () => {
    const webdavUrl = $('inWebdavUrl').value.trim();
    const granted = await ensureOptionalOriginPermission(webdavUrl);
    if (!granted) {
      return showToast('需要授予该自定义 WebDAV 域名的访问权限才能同步', 'err');
    }
    await sendBg({
      type: 'SAVE_CONFIG',
      partial: {
        sync_provider: 'webdav',
        webdav_url: webdavUrl,
        webdav_path: $('inWebdavPath').value.trim() || 'PolySub/polysub_sync.json',
        webdav_username: $('inWebdavUser').value.trim(),
        webdav_password: $('inWebdavPass').value,
      },
    });
    await reloadState();
    showToast('已保存 WebDAV 配置', 'ok');
  });

  $('btnSaveGist').addEventListener('click', async () => {
    await sendBg({
      type: 'SAVE_CONFIG',
      partial: {
        sync_provider: 'gist',
        gist_token: $('inGistToken').value.trim(),
        gist_id: $('inGistId').value.trim(),
      },
    });
    await reloadState();
    showToast('已保存 GitHub Gist 配置', 'ok');
  });

  $('selTranslator').addEventListener('change', updateMsFieldVisibility);

  $('btnSaveTranslation').addEventListener('click', async () => {
    const oaEndpoint = $('inOpenAiEndpoint').value.trim();
    if (($('selTranslator').value === 'openai' || $('inOpenAiKey').value.trim()) && oaEndpoint) {
      const granted = await ensureOptionalOriginPermission(oaEndpoint);
      if (!granted) {
        return showToast('需要授予该自定义 AI 接口域名的访问权限', 'err');
      }
    }
    await saveSharedPartial({
      translator_provider: $('selTranslator').value,
      target_language: $('selTargetLang').value,
      bilingual_order: $('selBilingualOrder').value,
      openai_endpoint: oaEndpoint,
      openai_model: $('inOpenAiModel').value.trim() || 'gpt-4o-mini',
      openai_api_key: $('inOpenAiKey').value.trim(),
      microsoft_api_key: $('inMsKey').value.trim(),
      microsoft_region: $('inMsRegion').value.trim(),
    });
    showToast('已保存翻译设置', 'ok');
  });

  $('btnTestTranslate').addEventListener('click', async () => {
    showToast('正在测试翻译连接…');
    try {
      const oaEndpoint = $('inOpenAiEndpoint').value.trim();
      if ($('selTranslator').value === 'openai' && oaEndpoint) {
        await ensureOptionalOriginPermission(oaEndpoint);
      }
      const testCfg = {
        ...appState.config,
        translator_provider: $('selTranslator').value,
        target_language: $('selTargetLang').value,
        openai_endpoint: oaEndpoint,
        openai_model: $('inOpenAiModel').value.trim() || 'gpt-4o-mini',
        openai_api_key: $('inOpenAiKey').value.trim(),
        microsoft_api_key: $('inMsKey').value.trim(),
        microsoft_region: $('inMsRegion').value.trim(),
      };
      const out = await translateText('Hello, welcome to PolySub.', testCfg);
      if (out) showToast(`翻译测试通过：${out}`, 'ok');
      else showToast('返回空译文，请检查网络或密钥', 'err');
    } catch (err) {
      showToast(`测试失败：${err?.message || err}`, 'err');
    }
  });

  $('selLearningMode').addEventListener('change', (e) => saveSharedPartial({ learning_mode: e.target.value }));
  $('selHighlightColor').addEventListener('change', (e) => saveSharedPartial({ highlight_color: e.target.value }));
  $('selTranslationColor').addEventListener('change', (e) => saveSharedPartial({ translation_color: e.target.value }));
  $('selBgColor').addEventListener('change', (e) => saveSharedPartial({ subtitle_bg_color: e.target.value }));
  $('inSetOpacity').addEventListener('input', (e) => { $('setOpacityVal').textContent = `${e.target.value}%`; });
  $('inSetOpacity').addEventListener('change', (e) => saveSharedPartial({ subtitle_bg_opacity: Number(e.target.value) }));

  $('setEnabled').addEventListener('change', (e) => saveSharedPartial({ enabled: e.target.checked }));
  $('setInlineGloss').addEventListener('change', (e) => saveSharedPartial({ inline_gloss_enabled: e.target.checked }));
  $('setTapLookup').addEventListener('change', (e) => saveSharedPartial({ tap_lookup_enabled: e.target.checked }));
  $('setAutoPause').addEventListener('change', (e) => saveSharedPartial({ auto_pause_on_lookup: e.target.checked }));
  $('setIncludeMastered').addEventListener('change', (e) => saveSharedPartial({ include_mastered_highlights: e.target.checked }));
  $('setWordStats').addEventListener('change', (e) => saveSharedPartial({ word_stats_recording_enabled: e.target.checked }));

  // Keyboard shortcuts for Review & Test & Modal
  document.addEventListener('keydown', (ev) => {
    const tag = (ev.target?.tagName || '').toLowerCase();
    if (tag === 'input' || tag === 'textarea' || tag === 'select') return;
    if (!$('modalBackdrop').classList.contains('hidden')) {
      if (ev.key === 'Escape') closeModal();
      return;
    }
    if (activeTab === 'review' && reviewQueue.length > 0 && reviewIdx < reviewQueue.length) {
      if (ev.key === ' ') {
        ev.preventDefault();
        reviewRevealed = !reviewRevealed;
        renderReviewTab();
      } else if (ev.key === '1') submitFlashcardRating(Rating.AGAIN);
      else if (ev.key === '2') submitFlashcardRating(Rating.HARD);
      else if (ev.key === '3') submitFlashcardRating(Rating.GOOD);
      else if (ev.key === '4') submitFlashcardRating(Rating.MASTERED);
    } else if (activeTab === 'test' && testSession && testQuestion) {
      if (['1', '2', '3', '4'].includes(ev.key)) handleTestAnswer(Number(ev.key) - 1);
      else if (ev.key === '0' || ev.key === ' ') {
        ev.preventDefault();
        handleTestAnswer(-1);
      }
    }
  });
}

(async function bootstrap() {
  bindAllEvents();
  chrome.runtime.onMessage.addListener((msg) => {
    if (msg?.type === 'EXTENSION_STATE_UPDATED') {
      // Refresh UI seamlessly when background auto-sync or YouTube tab updates storage
      reloadState({ render: activeTab !== 'test' || !testSession }).catch(() => {});
    }
  });
  await reloadState({ render: false });
  renderSidebar();
  const initialHash = (location.hash || '#vocab').replace(/^#/, '');
  const validTabs = ['vocab', 'review', 'test', 'stats', 'settings'];
  switchTab(validTabs.includes(initialHash) ? initialHash : 'vocab');
  sendBg({ type: 'TRIGGER_AUTO_SYNC_IF_DUE' }).catch(() => {});
})();
