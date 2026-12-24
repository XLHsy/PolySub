import { isDue } from '../shared/srs.js';
import {
  loadState,
  resolveHighlightColor,
  resolveSubtitleBgCss,
  resolveTranslationColor,
} from '../shared/vocab-store.js';

let currentConfig = null;
let blindRevealed = false;
let activeYouTubeTabId = null;
let toastTimer = null;

const $ = (id) => document.getElementById(id);

function showToast(text, kind = '') {
  const el = $('popToast');
  el.textContent = text;
  el.className = `pop-toast show ${kind}`;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => {
    el.className = 'pop-toast';
  }, 3200);
}

function sendBg(msg) {
  return new Promise((resolve) => {
    chrome.runtime.sendMessage(msg, (resp) => {
      if (chrome.runtime.lastError) resolve({ ok: false, error: chrome.runtime.lastError.message });
      else resolve(resp || { ok: false });
    });
  });
}

function renderPreview() {
  const cfg = currentConfig;
  if (!cfg) return;

  const caption = $('previewCaption');
  const origEl = $('previewOrig');
  const transEl = $('previewTrans');
  const hintEl = $('previewHint');

  const hlColor = resolveHighlightColor(cfg);
  const trColor = resolveTranslationColor(cfg);
  const bgCss = resolveSubtitleBgCss(cfg);
  const mode = cfg.learning_mode || 'bilingual_highlight';
  const gloss = Boolean(cfg.inline_gloss_enabled);

  caption.style.backgroundColor = bgCss;
  transEl.style.color = trColor;

  if (!cfg.enabled) {
    origEl.innerHTML = '<span style="color:#7c7c8a">双语字幕已暂停</span>';
    transEl.textContent = '';
    hintEl.textContent = '开启下方「启用 YouTube 双语字幕」即可恢复';
    return;
  }

  const hlHtml = (w, g) =>
    `<span class="preview-hl" style="color:${hlColor}">${w}</span>${gloss ? `<span class="preview-gloss" style="color:${hlColor}">(${g})</span>` : ''}`;

  const sampleOrigHighlighted = `This ${hlHtml('paradigm', '范式')} shift was ${hlHtml('unprecedented', '史无前例')}.`;
  const sampleOrigPlain = 'This paradigm shift was unprecedented.';
  const sampleTrans = '这场范式转移是史无前例的。';

  if (mode === 'blind_listening' && !blindRevealed) {
    origEl.innerHTML = '<span style="color:#a1a1b0">盲听精听模式 · 点击此处偷看字幕</span>';
    transEl.textContent = '';
    hintEl.textContent = '盲听中：观影时按 S 重听，点击字幕区域即可揭晓';
    return;
  }

  if (mode === 'semi_immersive') {
    origEl.innerHTML = sampleOrigHighlighted;
    transEl.textContent = '';
    hintEl.textContent = '半沉浸模式：隐藏整句中文，生词照常高亮';
  } else if (mode === 'bilingual_plain') {
    origEl.textContent = sampleOrigPlain;
    transEl.textContent = sampleTrans;
    hintEl.textContent = '纯双语模式：干净对照，不标生词';
  } else if (mode === 'blind_listening') {
    origEl.innerHTML = sampleOrigHighlighted;
    transEl.textContent = sampleTrans;
    hintEl.textContent = '已揭晓 · 再次点击恢复盲听隐藏';
  } else {
    origEl.innerHTML = sampleOrigHighlighted;
    transEl.textContent = sampleTrans;
    hintEl.textContent = '双语高亮：生词实时标亮，点击即可查词收藏';
  }
}

function renderControls(state) {
  const cfg = state.config;
  currentConfig = cfg;

  // Account pill
  const dot = $('acctDot');
  const label = $('acctLabel');
  if (cfg.sync_provider === 'gdrive_oauth') {
    if (cfg.google_account_email) {
      dot.classList.add('connected');
      label.textContent = cfg.google_account_email;
    } else {
      dot.classList.remove('connected');
      label.textContent = 'Google 登录';
    }
  } else if (cfg.sync_provider === 'webdav') {
    const ok = Boolean(cfg.webdav_username && cfg.webdav_password);
    dot.classList.toggle('connected', ok);
    label.textContent = ok ? 'WebDAV 已配置' : '配置 WebDAV';
  } else {
    const ok = Boolean(cfg.gist_token);
    dot.classList.toggle('connected', ok);
    label.textContent = ok ? 'Gist 已配置' : '配置 Gist';
  }

  // Stats
  const active = Object.values(state.vocabMap || {}).filter((e) => !e.deleted);
  const mastered = active.filter((e) => e.mastered).length;
  const due = active.filter((e) => isDue(e)).length;
  $('statTotal').textContent = String(active.length);
  $('statDue').textContent = String(due);
  $('statMastered').textContent = String(mastered);

  // Mode
  document.querySelectorAll('#modeSegment button').forEach((btn) => {
    btn.classList.toggle('active', btn.dataset.mode === (cfg.learning_mode || 'bilingual_highlight'));
  });

  // Swatches
  document.querySelectorAll('#hlSwatches .swatch').forEach((btn) => {
    btn.classList.toggle('active', btn.dataset.hl === (cfg.highlight_color || 'gold'));
  });
  document.querySelectorAll('#trSwatches .swatch').forEach((btn) => {
    btn.classList.toggle('active', btn.dataset.tr === (cfg.translation_color || 'auto'));
  });
  document.querySelectorAll('#bgChips .mini-chip').forEach((btn) => {
    btn.classList.toggle('active', btn.dataset.bg === (cfg.subtitle_bg_color || 'default'));
  });

  const op = Number(cfg.subtitle_bg_opacity ?? 75);
  $('bgOpacitySlider').value = String(op);
  $('bgOpacityVal').textContent = `${op}%`;
  const showOpacity = cfg.subtitle_bg_color && cfg.subtitle_bg_color !== 'default' && cfg.subtitle_bg_color !== 'none';
  $('opacityRow').style.opacity = showOpacity ? '1' : '0.45';

  $('swEnabled').checked = Boolean(cfg.enabled);
  $('swInlineGloss').checked = Boolean(cfg.inline_gloss_enabled);
  $('swTapLookup').checked = Boolean(cfg.tap_lookup_enabled);
  $('swAutoPause').checked = Boolean(cfg.auto_pause_on_lookup);
  $('swWordStats').checked = Boolean(cfg.word_stats_recording_enabled);

  renderPreview();
}

async function updateSharedConfig(partial) {
  currentConfig = { ...currentConfig, ...partial };
  renderPreview();
  const res = await sendBg({ type: 'SAVE_CONFIG', partial, touchSharedTimestamp: true });
  if (res.ok && res.config) {
    currentConfig = res.config;
  }
}

async function detectYouTubeTab() {
  try {
    const tabs = await chrome.tabs.query({ active: true, currentWindow: true });
    const tab = tabs?.[0];
    if (tab?.id != null && typeof tab.url === 'string' && tab.url.startsWith('https://www.youtube.com/watch')) {
      activeYouTubeTabId = tab.id;
      $('btnToggleTranscript').classList.remove('hidden');
    }
  } catch {
    // Ignore
  }
}

async function bindEvents() {
  $('previewStage').addEventListener('click', () => {
    if (currentConfig?.learning_mode === 'blind_listening') {
      blindRevealed = !blindRevealed;
      renderPreview();
    }
  });

  $('modeSegment').addEventListener('click', async (ev) => {
    const btn = ev.target.closest('button[data-mode]');
    if (!btn) return;
    blindRevealed = false;
    document.querySelectorAll('#modeSegment button').forEach((b) => b.classList.toggle('active', b === btn));
    await updateSharedConfig({ learning_mode: btn.dataset.mode });
  });

  $('hlSwatches').addEventListener('click', async (ev) => {
    const btn = ev.target.closest('button[data-hl]');
    if (!btn) return;
    document.querySelectorAll('#hlSwatches .swatch').forEach((b) => b.classList.toggle('active', b === btn));
    await updateSharedConfig({ highlight_color: btn.dataset.hl });
  });

  $('trSwatches').addEventListener('click', async (ev) => {
    const btn = ev.target.closest('button[data-tr]');
    if (!btn) return;
    document.querySelectorAll('#trSwatches .swatch').forEach((b) => b.classList.toggle('active', b === btn));
    await updateSharedConfig({ translation_color: btn.dataset.tr });
  });

  $('bgChips').addEventListener('click', async (ev) => {
    const btn = ev.target.closest('button[data-bg]');
    if (!btn) return;
    document.querySelectorAll('#bgChips .mini-chip').forEach((b) => b.classList.toggle('active', b === btn));
    const showOpacity = btn.dataset.bg !== 'default' && btn.dataset.bg !== 'none';
    $('opacityRow').style.opacity = showOpacity ? '1' : '0.45';
    await updateSharedConfig({ subtitle_bg_color: btn.dataset.bg });
  });

  $('bgOpacitySlider').addEventListener('input', (ev) => {
    const val = Number(ev.target.value);
    $('bgOpacityVal').textContent = `${val}%`;
    currentConfig = { ...currentConfig, subtitle_bg_opacity: val };
    if (currentConfig.subtitle_bg_color === 'default' || currentConfig.subtitle_bg_color === 'none') {
      currentConfig.subtitle_bg_color = 'black';
      document.querySelectorAll('#bgChips .mini-chip').forEach((b) => b.classList.toggle('active', b.dataset.bg === 'black'));
      $('opacityRow').style.opacity = '1';
    }
    renderPreview();
  });

  $('bgOpacitySlider').addEventListener('change', async (ev) => {
    const val = Number(ev.target.value);
    const partial = { subtitle_bg_opacity: val };
    if (currentConfig.subtitle_bg_color === 'default' || currentConfig.subtitle_bg_color === 'none') {
      partial.subtitle_bg_color = 'black';
    }
    await updateSharedConfig(partial);
  });

  $('swEnabled').addEventListener('change', (e) => updateSharedConfig({ enabled: e.target.checked }));
  $('swInlineGloss').addEventListener('change', (e) => updateSharedConfig({ inline_gloss_enabled: e.target.checked }));
  $('swTapLookup').addEventListener('change', (e) => updateSharedConfig({ tap_lookup_enabled: e.target.checked }));
  $('swAutoPause').addEventListener('change', (e) => updateSharedConfig({ auto_pause_on_lookup: e.target.checked }));
  $('swWordStats').addEventListener('change', (e) => updateSharedConfig({ word_stats_recording_enabled: e.target.checked }));

  $('btnGoogleQuick').addEventListener('click', async () => {
    if (currentConfig?.sync_provider === 'gdrive_oauth' && !currentConfig.google_account_email) {
      showToast('正在唤起 Google 账号一键授权…');
      const res = await sendBg({ type: 'GOOGLE_SIGN_IN' });
      if (res.ok && res.success) {
        showToast(res.message, 'ok');
        const state = await loadState();
        renderControls(state);
      } else {
        showToast(res.error || '登录未完成', 'err');
      }
    } else {
      await sendBg({ type: 'OPEN_DASHBOARD', hash: '#settings' });
      window.close();
    }
  });

  $('btnSyncNow').addEventListener('click', async () => {
    const btn = $('btnSyncNow');
    if (btn.classList.contains('spinning')) return;
    btn.classList.add('spinning');
    showToast('正在与云端双向同步…');
    try {
      const res = await sendBg({ type: 'CLOUD_SYNC', mode: 'BIDIRECTIONAL_MERGE' });
      if (res.ok && res.outcome?.success) {
        showToast(res.outcome.message, 'ok');
        const state = await loadState();
        renderControls(state);
      } else {
        showToast(res.outcome?.message || res.error || '同步失败', 'err');
      }
    } finally {
      btn.classList.remove('spinning');
    }
  });

  $('btnToggleTranscript').addEventListener('click', async () => {
    if (activeYouTubeTabId != null) {
      await chrome.tabs.sendMessage(activeYouTubeTabId, { type: 'TOGGLE_TRANSCRIPT' }).catch(() => {});
      window.close();
    }
  });

  $('btnOpenDashboard').addEventListener('click', async () => {
    await sendBg({ type: 'OPEN_DASHBOARD', hash: '#vocab' });
    window.close();
  });
}

(async function init() {
  const [state] = await Promise.all([loadState(), detectYouTubeTab()]);
  renderControls(state);
  bindEvents();
})();
