/**
 * PolySub YouTube Web Content Script (ISOLATED world).
 * Renders bilingual subtitles, clickable word lookups + IELTS 7+ upgrades,
 * single-sentence loop, keyboard shortcuts (A/S/D/R/Q), and the side bilingual transcript drawer.
 */
(() => {
  if (window.__polysubOverlayInstalled) return;
  window.__polysubOverlayInstalled = true;

  // Full 1:1 Android-compatible lemmatizer (content scripts run as classic scripts in MV3)
  const IRREGULAR = {
    am: 'be', is: 'be', are: 'be', was: 'be', were: 'be', been: 'be', being: 'be',
    has: 'have', had: 'have', having: 'have', does: 'do', did: 'do', done: 'do', doing: 'do',
    goes: 'go', went: 'go', gone: 'go', going: 'go',
    took: 'take', taken: 'take', taking: 'take', takes: 'take',
    made: 'make', making: 'make', makes: 'make',
    got: 'get', gotten: 'get', getting: 'get',
    gave: 'give', given: 'give', giving: 'give',
    came: 'come', coming: 'come', saw: 'see', seen: 'see', seeing: 'see',
    knew: 'know', known: 'know', thought: 'think', found: 'find', told: 'tell',
    became: 'become', becoming: 'become', showed: 'show', shown: 'show',
    left: 'leave', leaving: 'leave', felt: 'feel', putting: 'put',
    brought: 'bring', began: 'begin', begun: 'begin', beginning: 'begin',
    kept: 'keep', held: 'hold', wrote: 'write', written: 'write', writing: 'write',
    stood: 'stand', heard: 'hear', meant: 'mean', met: 'meet',
    ran: 'run', running: 'run', paid: 'pay', sat: 'sit', sitting: 'sit',
    spoke: 'speak', spoken: 'speak', lay: 'lie', lain: 'lie', lying: 'lie',
    led: 'lead', reading: 'read', grew: 'grow', grown: 'grow',
    lost: 'lose', losing: 'lose', fell: 'fall', fallen: 'fall',
    sent: 'send', built: 'build', understood: 'understand',
    drew: 'draw', drawn: 'draw', broke: 'break', broken: 'break',
    spent: 'spend', cutting: 'cut', rose: 'rise', risen: 'rise', rising: 'rise',
    drove: 'drive', driven: 'drive', driving: 'drive', bought: 'buy',
    wore: 'wear', worn: 'wear', chose: 'choose', chosen: 'choose', choosing: 'choose',
    sought: 'seek', threw: 'throw', thrown: 'throw', caught: 'catch',
    dealt: 'deal', won: 'win', winning: 'win',
    forgot: 'forget', forgotten: 'forget', forgetting: 'forget',
    sold: 'sell', fought: 'fight', bore: 'bear', borne: 'bear', born: 'bear',
    taught: 'teach', ate: 'eat', eaten: 'eat', sang: 'sing', sung: 'sing',
    struck: 'strike', stricken: 'strike', hung: 'hang',
    shook: 'shake', shaken: 'shake', shaking: 'shake',
    rode: 'ride', ridden: 'ride', riding: 'ride', fed: 'feed',
    shot: 'shoot', drank: 'drink', drunk: 'drink', flew: 'fly', flown: 'fly',
    slept: 'sleep', hid: 'hide', hidden: 'hide', hiding: 'hide',
    stole: 'steal', stolen: 'steal', blew: 'blow', blown: 'blow',
    sank: 'sink', sunk: 'sink', swam: 'swim', swum: 'swim', swimming: 'swim',
    froze: 'freeze', frozen: 'freeze', freezing: 'freeze',
    tore: 'tear', torn: 'tear', woke: 'wake', woken: 'wake', waking: 'wake',
    bit: 'bite', bitten: 'bite', biting: 'bite', lent: 'lend',
    dug: 'dig', digging: 'dig', spun: 'spin', spinning: 'spin',
    stuck: 'stick', shrank: 'shrink', shrunk: 'shrink',
    forgave: 'forgive', forgiven: 'forgive', overcame: 'overcome',
    underwent: 'undergo', undergone: 'undergo', undertook: 'undertake', undertaken: 'undertake',
    withdrew: 'withdraw', withdrawn: 'withdraw', withstood: 'withstand', arose: 'arise', arisen: 'arise',
    children: 'child', people: 'person', men: 'man', women: 'woman',
    feet: 'foot', teeth: 'tooth', mice: 'mouse', geese: 'goose',
    analyses: 'analysis', crises: 'crisis', theses: 'thesis', hypotheses: 'hypothesis',
    bases: 'basis', diagnoses: 'diagnosis', phenomena: 'phenomenon', criteria: 'criterion',
    media: 'medium', data: 'datum', curricula: 'curriculum', stimuli: 'stimulus',
    indices: 'index', indexes: 'index', matrices: 'matrix', vertices: 'vertex', appendices: 'appendix',
    lives: 'life', wives: 'wife', knives: 'knife', leaves: 'leaf', halves: 'half',
    selves: 'self', wolves: 'wolf', thieves: 'thief', shelves: 'shelf',
    movies: 'movie', cookies: 'cookie', rookies: 'rookie', calories: 'calorie',
    zombies: 'zombie', hoodies: 'hoodie', selfies: 'selfie',
    better: 'good', best: 'good', worse: 'bad', worst: 'bad',
    farther: 'far', further: 'far', farthest: 'far', furthest: 'far',
  };

  const INVARIANT_BASE = new Set([
    'series', 'species', 'news', 'always', 'sometimes', 'perhaps', 'towards', 'besides',
    'lens', 'chaos', 'status', 'focus', 'campus', 'virus', 'bonus', 'corpus', 'consensus',
    'bias', 'atlas', 'canvas', 'gas', 'bus', 'plus', 'thus', 'ethics', 'physics', 'politics',
    'economics', 'mathematics', 'statistics', 'analytics', 'logistics', 'dynamics',
    'morning', 'evening', 'ceiling', 'nothing', 'something', 'anything', 'everything',
    'during', 'thing', 'ring', 'king', 'wing', 'spring', 'string', 'swing', 'sibling',
    'offspring', 'underdog', 'water', 'matter', 'letter', 'center', 'member', 'number',
    'order', 'power', 'paper', 'server', 'layer', 'chapter', 'character', 'career', 'corner',
    'danger', 'dinner', 'error', 'factor', 'father', 'mother', 'brother', 'sister', 'finger',
    'flower', 'folder', 'manner', 'master', 'meter', 'mirror', 'monster', 'nature', 'offer',
    'owner', 'partner', 'pattern', 'quarter', 'river', 'shoulder', 'silver', 'summer',
    'winter', 'theater', 'thunder', 'timber', 'tower', 'trigger', 'weather', 'wonder',
    'never', 'ever', 'over', 'under', 'after', 'other', 'another', 'either', 'neither',
    'rather', 'together', 'whether', 'however', 'whatever', 'whenever', 'wherever', 'super',
    'proper', 'clever', 'eager', 'sober', 'tender', 'bitter', 'elder', 'inner', 'outer',
    'upper', 'lower', 'former', 'latter', 'major', 'minor', 'prior', 'senior', 'junior',
    'need', 'seed', 'weed', 'speed', 'bleed', 'breed', 'greed', 'creed', 'deed', 'reed',
    'exceed', 'proceed', 'succeed', 'indeed', 'hundred', 'sacred', 'wicked', 'naked',
    'beloved', 'hatred', 'kindred', 'unprecedented', 'analysis', 'crisis', 'basis', 'thesis',
    'serious', 'various', 'obvious', 'previous', 'curious', 'famous', 'nervous', 'anxious',
    'conscious', 'continuous', 'enormous', 'generous', 'numerous', 'precious', 'religious',
    'ambitious', 'cautious', 'suspicious', 'ubiquitous', 'ambiguous', 'indigenous',
  ]);

  const SILENT_E_SFX = [
    'at', 'iz', 'is', 'ut', 'iv', 'uc', 'ud', 'ir', 'ur', 'ag', 'ng', 'rg',
    'lv', 'rv', 'nc', 'rc', 'bl', 'pl', 'tl', 'dl', 'gl', 'kl', 'eas', 'os',
    'as', 'aus', 'ais', 'fus', 'mus', 'bus',
  ];

  function normWord(raw) {
    return String(raw || '').trim().toLowerCase().replace(/[’‘]/g, "'").replace(/\s+/g, ' ')
      .replace(/^['"“”.,;:!?()[\]{}]+|['"“”.,;:!?()[\]{}]+$/g, '');
  }

  function stripContraction(w) {
    if (w === "won't") return 'will';
    if (w === "can't") return 'can';
    if (w.endsWith("'s")) return w.slice(0, -2);
    if (w.endsWith("s'")) return w.slice(0, -1);
    if (w.endsWith("n't") || w.endsWith("'re") || w.endsWith("'ve") || w.endsWith("'ll")) return w.slice(0, -3);
    if (w.endsWith("'d")) return w.slice(0, -2);
    return w;
  }

  function hasDoubledConsonant(stem) {
    if (stem.length < 3) return false;
    const last = stem[stem.length - 1];
    return last === stem[stem.length - 2] && !'aeiouwxy'.includes(last);
  }

  function prefersSilentE(stem) {
    if (stem.length < 2) return false;
    if (SILENT_E_SFX.some((s) => stem.endsWith(s))) return true;
    const n = stem.length;
    return n >= 3 && !'aeiouwxy'.includes(stem[n - 1]) && 'aeiou'.includes(stem[n - 2]) &&
      !'aeiou'.includes(stem[n - 3]) && 'cgkvz'.includes(stem[n - 1]);
  }

  function morphReductions(w) {
    const out = new Set();
    if (w.endsWith('ies') && w.length > 4) out.add(w.slice(0, -3) + 'y');
    else if (w.endsWith('ves') && w.length > 4) { out.add(w.slice(0, -3) + 'f'); out.add(w.slice(0, -3) + 'fe'); }
    else if (w.endsWith('es') && w.length > 4) {
      const s2 = w.slice(0, -2);
      if (/(?:s|x|z|ch|sh|o)$/.test(s2)) { out.add(s2); out.add(w.slice(0, -1)); }
      else { out.add(w.slice(0, -1)); out.add(s2); }
    } else if (w.endsWith('s') && !w.endsWith('ss') && !w.endsWith('us') && !w.endsWith('is')) {
      const s1 = w.slice(0, -1);
      if (IRREGULAR[s1]) out.add(IRREGULAR[s1]);
      out.add(s1);
    }

    if (w.endsWith('ied') && w.length > 4) out.add(w.slice(0, -3) + 'y');
    else if (w.endsWith('ed') && !w.endsWith('eed') && w.length > 4) {
      const s = w.slice(0, -2);
      if (hasDoubledConsonant(s)) { out.add(s.slice(0, -1)); out.add(s); }
      else if (prefersSilentE(s)) { out.add(s + 'e'); out.add(s); }
      else { out.add(s); out.add(s + 'e'); }
    }

    if (w.endsWith('ying') && w.length > 5) out.add(w.slice(0, -4) + 'ie');
    else if (w.endsWith('ing') && w.length > 5) {
      const s = w.slice(0, -3);
      if (hasDoubledConsonant(s) && !'lsz'.includes(s[s.length - 1])) { out.add(s.slice(0, -1)); out.add(s); }
      else if (prefersSilentE(s)) { out.add(s + 'e'); out.add(s); }
      else { out.add(s); out.add(s + 'e'); if (hasDoubledConsonant(s)) out.add(s.slice(0, -1)); }
    }

    if (w.endsWith('ier') && w.length > 4) out.add(w.slice(0, -3) + 'y');
    else if (w.endsWith('iest') && w.length > 5) out.add(w.slice(0, -4) + 'y');
    return Array.from(out).filter((x) => x.length >= 2);
  }

  function lemmaCandidates(raw) {
    const normalized = normWord(raw);
    if (!normalized) return [];
    const stripped = stripContraction(normalized);
    const out = new Set();
    if (IRREGULAR[stripped]) out.add(IRREGULAR[stripped]);
    if (IRREGULAR[normalized]) out.add(IRREGULAR[normalized]);
    if (!INVARIANT_BASE.has(stripped) && stripped.length > 3 && !stripped.includes(' ')) {
      for (const r of morphReductions(stripped)) out.add(r);
    }
    out.add(stripped);
    out.add(normalized);
    return Array.from(out).filter((x) => x.length >= 2);
  }

  function shortMeaning(meaning, maxLen = 10) {
    const raw = String(meaning || '').trim();
    if (!raw) return '';
    const cleaned = raw.replace(/^(?:[a-zA-Z]{1,5}\.\s*)+/, '');
    const first = cleaned.split(/[；;，,\n｜|]/).map((s) => s.trim()).find(Boolean) || '';
    return first.length <= maxLen ? first : first.slice(0, maxLen) + '…';
  }

  function formatMs(ms) {
    const total = Math.max(0, Math.floor((ms || 0) / 1000));
    const h = Math.floor(total / 3600);
    const m = Math.floor((total % 3600) / 60);
    const s = total % 60;
    const pad = (x) => String(x).padStart(2, '0');
    return h > 0 ? `${h}:${pad(m)}:${pad(s)}` : `${pad(m)}:${pad(s)}`;
  }

  function escapeHtml(s) {
    return String(s || '')
      .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;');
  }

  function resolveHighlightColor(cfg) {
    const map = { gold: '#FFD54F', cyan: '#38BDF8', green: '#4ADE80', coral: '#FB923C', violet: '#C084FC', rose: '#FB7185' };
    return map[cfg.highlight_color] || '#FFD54F';
  }

  function resolveTranslationColor(cfg) {
    const map = { white: '#F4F4F6', ice: '#BAE6FD', cream: '#FDE68A', mint: '#A7F3D0', lavender: '#DDD6FE', rose: '#FECDD3' };
    if (cfg.translation_color && cfg.translation_color !== 'auto' && map[cfg.translation_color]) return map[cfg.translation_color];
    return cfg.highlight_color === 'cyan' || cfg.highlight_color === 'green' ? '#FDE68A' : '#BAE6FD';
  }

  function resolveBgCss(cfg) {
    const key = cfg.subtitle_bg_color || 'default';
    if (key === 'default') return 'rgba(0, 0, 0, 0.78)';
    if (key === 'none') return 'transparent';
    const rgb = { black: '0,0,0', charcoal: '24,24,31', navy: '15,23,42', warm: '28,22,18' }[key] || '0,0,0';
    const alpha = Math.max(0, Math.min(100, Number(cfg.subtitle_bg_opacity ?? 75))) / 100;
    return `rgba(${rgb}, ${alpha.toFixed(2)})`;
  }

  function sendBg(msg) {
    return new Promise((resolve) => {
      try {
        chrome.runtime.sendMessage(msg, (resp) => {
          if (chrome.runtime.lastError) resolve({ ok: false, error: chrome.runtime.lastError.message });
          else resolve(resp || { ok: false });
        });
      } catch (e) {
        resolve({ ok: false, error: String(e) });
      }
    });
  }

  // Runtime state
  let config = {
    enabled: true,
    learning_mode: 'bilingual_highlight',
    bilingual_order: 'original_first',
    highlight_color: 'gold',
    translation_color: 'auto',
    subtitle_bg_color: 'default',
    subtitle_bg_opacity: 75,
    inline_gloss_enabled: false,
    tap_lookup_enabled: true,
    auto_pause_on_lookup: true,
    show_floating_lr_bar: true,
    include_mastered_highlights: false,
    word_stats_recording_enabled: false,
  };
  let vocabMap = {};
  let activePhrases = [];

  let currentVideoId = '';
  let currentVideoTitle = '';
  let cues = []; // { startMs, endMs, text }
  const translations = new Map(); // normalized text -> zh (bounded LRU)
  const MAX_TRANSLATION_CACHE = 1500;
  const pendingTrans = new Set();
  const revealedMasks = new Set();
  const recordedCueEncounters = new Set();

  function setTranslationCached(key, val) {
    if (!key || !val) return;
    if (translations.has(key)) translations.delete(key);
    else if (translations.size >= MAX_TRANSLATION_CACHE) {
      const oldestKey = translations.keys().next().value;
      translations.delete(oldestKey);
    }
    translations.set(key, val);
  }
  let lastRenderedCueKey = '';
  let lastDomFallbackText = '';
  let activeCueIndex = -1;
  let loopCue = null;
  let transcriptOpen = false;
  let transcriptQuery = '';
  let transcriptOnlyVocab = false;
  let resumeVideoOnCardClose = false;
  let activeAudio = null;

  // DOM refs
  let stageEl = null;
  let loopBadgeEl = null;
  let wordCardEl = null;
  let transcriptDrawerEl = null;
  let translateBtnEl = null;
  let transcriptBtnEl = null;

  async function refreshStateFromBg() {
    const resp = await sendBg({ type: 'GET_STATE' });
    if (!resp?.ok || !resp.state) return;
    config = { ...config, ...(resp.state.config || {}) };
    vocabMap = resp.state.vocabMap || {};
    activePhrases = Object.values(vocabMap)
      .filter((e) => !e.deleted && e.word.includes(' ') && (config.include_mastered_highlights || !e.mastered))
      .sort((a, b) => b.word.length - a.word.length);
    updateControlButtonStyles();
    lastRenderedCueKey = '';
    renderCurrentSubtitle(true);
    if (transcriptOpen) renderTranscriptList();
  }

  function findHighlightEntry(rawToken) {
    for (const cand of lemmaCandidates(rawToken)) {
      const e = vocabMap[cand];
      if (e && !e.deleted && (config.include_mastered_highlights || !e.mastered)) return e;
    }
    return null;
  }

  function parseTimedTextBody(body) {
    const trimmed = String(body || '').trim();
    if (!trimmed) return [];
    const out = [];

    // 1. json3 format
    if (trimmed.startsWith('{')) {
      try {
        const obj = JSON.parse(trimmed);
        for (const ev of obj.events || []) {
          if (!Array.isArray(ev.segs)) continue;
          const raw = ev.segs.map((s) => s.utf8 || '').join('');
          const text = raw.replace(/\s+/g, ' ').trim();
          if (!text || text === '\n') continue;
          const startMs = Number(ev.tStartMs) || 0;
          const durMs = Math.max(600, Number(ev.dDurationMs) || 2800);
          out.push({ startMs, endMs: startMs + durMs, text });
        }
      } catch { /* fall through */ }
    } else if (trimmed.startsWith('WEBVTT')) {
      const blocks = trimmed.split(/\r?\n\r?\n+/);
      for (const b of blocks) {
        const lines = b.split(/\r?\n/).filter(Boolean);
        const tsLine = lines.find((l) => l.includes('-->'));
        if (!tsLine) continue;
        const m = tsLine.match(/(\d{1,2}:)?(\d{2}):(\d{2})[.,](\d{3})\s*-->\s*(\d{1,2}:)?(\d{2}):(\d{2})[.,](\d{3})/);
        if (!m) continue;
        const toMs = (h, min, s, ms) => ((parseInt(h || '0', 10) * 3600 + parseInt(min, 10) * 60 + parseInt(s, 10)) * 1000 + parseInt(ms, 10));
        const startMs = toMs(m[1], m[2], m[3], m[4]);
        const endMs = toMs(m[5], m[6], m[7], m[8]);
        const text = lines.slice(lines.indexOf(tsLine) + 1).join(' ').replace(/<[^>]+>/g, '').replace(/\s+/g, ' ').trim();
        if (text) out.push({ startMs, endMs: Math.max(startMs + 600, endMs), text });
      }
    } else if (trimmed.includes('<text') || trimmed.includes('<p ')) {
      try {
        const doc = new DOMParser().parseFromString(trimmed, 'text/xml');
        const nodes = [...doc.querySelectorAll('text'), ...doc.querySelectorAll('p')];
        for (const n of nodes) {
          const text = (n.textContent || '').replace(/\s+/g, ' ').trim();
          if (!text) continue;
          const startMs = n.hasAttribute('t')
            ? Number(n.getAttribute('t'))
            : Math.round(Number(n.getAttribute('start') || 0) * 1000);
          const durMs = n.hasAttribute('d')
            ? Number(n.getAttribute('d'))
            : Math.round(Number(n.getAttribute('dur') || 2.8) * 1000);
          out.push({ startMs, endMs: startMs + Math.max(600, durMs), text });
        }
      } catch { /* ignore */ }
    }

    // Sort & coalesce consecutive duplicate/overlapping cues cleanly
    out.sort((a, b) => a.startMs - b.startMs);
    const cleaned = [];
    for (const c of out) {
      const prev = cleaned[cleaned.length - 1];
      if (prev && prev.text === c.text && c.startMs - prev.startMs < 600) {
        prev.endMs = Math.max(prev.endMs, c.endMs);
        continue;
      }
      if (prev && prev.endMs > c.startMs) {
        prev.endMs = Math.max(prev.startMs + 400, c.startMs);
      }
      cleaned.push(c);
    }
    return cleaned;
  }

  function ensurePlayerElements() {
    const player = document.getElementById('movie_player');
    if (!player) return null;

    if (!stageEl || !player.contains(stageEl)) {
      stageEl = document.createElement('div');
      stageEl.id = 'polysub-subtitle-stage';
      player.appendChild(stageEl);
    }

    if (!loopBadgeEl || !player.contains(loopBadgeEl)) {
      loopBadgeEl = document.createElement('button');
      loopBadgeEl.id = 'polysub-loop-badge';
      loopBadgeEl.type = 'button';
      loopBadgeEl.title = '点击关闭单句循环 (R)';
      loopBadgeEl.innerHTML = '<span>⇄ 单句循环中 · 点此关闭</span>';
      loopBadgeEl.addEventListener('click', (e) => {
        e.stopPropagation();
        setLoopCue(null);
      });
      player.appendChild(loopBadgeEl);
    }

    const rightControls = player.querySelector('.ytp-right-controls');
    if (rightControls) {
      if (!translateBtnEl || !rightControls.contains(translateBtnEl)) {
        translateBtnEl = document.createElement('button');
        translateBtnEl.className = 'ytp-button polysub-yt-btn';
        translateBtnEl.title = 'PolySub 双语字幕开关（右键打开台词本）';
        translateBtnEl.innerHTML = `<svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M5 8l6 6"/><path d="M4 14l6-6 2-3"/><path d="M2 5h12"/><path d="M7 2h1"/><path d="M22 22l-5-10-5 10"/><path d="M14 18h6"/></svg>`;
        translateBtnEl.addEventListener('click', async (e) => {
          e.stopPropagation();
          config.enabled = !config.enabled;
          await sendBg({ type: 'SAVE_CONFIG', partial: { enabled: config.enabled }, touchSharedTimestamp: true });
          updateControlButtonStyles();
          renderCurrentSubtitle(true);
        });
        rightControls.insertBefore(translateBtnEl, rightControls.firstChild);
      }

      if (!transcriptBtnEl || !rightControls.contains(transcriptBtnEl)) {
        transcriptBtnEl = document.createElement('button');
        transcriptBtnEl.className = 'ytp-button polysub-yt-btn';
        transcriptBtnEl.title = 'PolySub 双语台词本 (Q)';
        transcriptBtnEl.innerHTML = `<svg width="21" height="21" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><line x1="4" y1="6" x2="20" y2="6"/><line x1="4" y1="12" x2="16" y2="12"/><line x1="4" y1="18" x2="13" y2="18"/><circle cx="18.5" cy="17.5" r="2.5"/></svg>`;
        transcriptBtnEl.addEventListener('click', (e) => {
          e.stopPropagation();
          toggleTranscriptDrawer();
        });
        rightControls.insertBefore(transcriptBtnEl, translateBtnEl.nextSibling);
      }
      updateControlButtonStyles();
    }

    return player;
  }

  function updateControlButtonStyles() {
    if (translateBtnEl) {
      translateBtnEl.classList.toggle('is-active', config.enabled);
      translateBtnEl.classList.toggle('is-off', !config.enabled);
    }
    if (transcriptBtnEl) {
      transcriptBtnEl.classList.toggle('is-active', transcriptOpen);
    }
  }

  function setLoopCue(cue) {
    loopCue = cue;
    if (loopBadgeEl) {
      loopBadgeEl.classList.toggle('visible', Boolean(loopCue));
    }
    if (transcriptOpen) renderTranscriptList();
  }

  function annotateHtml(text, highlightWords = true) {
    const hiColor = resolveHighlightColor(config);
    const matchedEntries = [];
    const seenHeadwords = new Set();

    // Phrase detection first
    const lower = text.toLowerCase();
    const phraseRanges = [];
    if (highlightWords && activePhrases.length > 0) {
      for (const ph of activePhrases) {
        let idx = lower.indexOf(ph.word);
        while (idx !== -1) {
          const beforeOk = idx === 0 || !/[a-z]/i.test(lower[idx - 1]);
          const end = idx + ph.word.length;
          const afterOk = end >= lower.length || !/[a-z]/i.test(lower[end]);
          if (beforeOk && afterOk && !phraseRanges.some((r) => idx < r.end && end > r.start)) {
            phraseRanges.push({ start: idx, end, entry: ph });
          }
          idx = lower.indexOf(ph.word, idx + 1);
        }
      }
    }

    const tokenRegex = /[A-Za-z]+(?:['’-][A-Za-z]+)*/g;
    let html = '';
    let lastIndex = 0;

    // Build unified token spans combining phrase ranges and individual words
    const allSpans = [];
    for (const pr of phraseRanges) {
      allSpans.push({ start: pr.start, end: pr.end, word: pr.entry.word, entry: pr.entry });
    }
    let m;
    while ((m = tokenRegex.exec(text)) !== null) {
      const s = m.index;
      const e = s + m[0].length;
      if (phraseRanges.some((r) => s < r.end && e > r.start)) continue;
      const entry = highlightWords ? findHighlightEntry(m[0]) : null;
      allSpans.push({ start: s, end: e, word: m[0], entry });
    }
    allSpans.sort((a, b) => a.start - b.start);

    for (const sp of allSpans) {
      if (sp.start > lastIndex) html += escapeHtml(text.slice(lastIndex, sp.start));
      const rawSlice = text.slice(sp.start, sp.end);
      if (sp.entry) {
        if (!seenHeadwords.has(sp.entry.word)) {
          seenHeadwords.add(sp.entry.word);
          matchedEntries.push(sp.entry);
        }
        html += `<span class="polysub-word is-vocab" style="color:${hiColor}" data-word="${escapeHtml(sp.entry.word)}">${escapeHtml(rawSlice)}</span>`;
      } else {
        html += `<span class="polysub-word" data-word="${escapeHtml(rawSlice)}">${escapeHtml(rawSlice)}</span>`;
      }
      lastIndex = sp.end;
    }
    if (lastIndex < text.length) html += escapeHtml(text.slice(lastIndex));

    return { html, matchedEntries };
  }

  function requestTranslationFor(text) {
    const clean = String(text || '').trim();
    if (!clean || translations.has(clean) || pendingTrans.has(clean)) return;
    pendingTrans.add(clean);
    sendBg({ type: 'TRANSLATE_SINGLE', text: clean }).then((resp) => {
      pendingTrans.delete(clean);
      if (resp?.ok && resp.translation) {
        setTranslationCached(clean, resp.translation);
        lastRenderedCueKey = '';
        renderCurrentSubtitle(true);
        if (transcriptOpen) renderTranscriptList();
      }
    });
  }

  function pretranslateWindow(centerIdx) {
    if (cues.length === 0) return;
    const start = Math.max(0, centerIdx);
    const end = Math.min(cues.length, centerIdx + 12);
    const toFetch = [];
    for (let i = start; i < end; i++) {
      const t = cues[i].text;
      if (t && !translations.has(t) && !pendingTrans.has(t)) {
        pendingTrans.add(t);
        toFetch.push(t);
      }
    }
    if (toFetch.length === 0) return;
    sendBg({ type: 'TRANSLATE_BATCH', texts: toFetch }).then((resp) => {
      toFetch.forEach((t, idx) => {
        pendingTrans.delete(t);
        const tr = resp?.translations?.[idx];
        if (tr) setTranslationCached(t, tr);
      });
      lastRenderedCueKey = '';
      renderCurrentSubtitle(true);
      if (transcriptOpen) renderTranscriptList();
    });
  }

  function currentVideoEl() {
    return document.querySelector('#movie_player video.html5-main-video') || document.querySelector('video');
  }

  function findActiveCueIndex(nowMs) {
    if (cues.length === 0) return -1;
    let lo = 0;
    let hi = cues.length - 1;
    let best = -1;
    while (lo <= hi) {
      const mid = (lo + hi) >> 1;
      if (cues[mid].startMs <= nowMs) {
        best = mid;
        lo = mid + 1;
      } else {
        hi = mid - 1;
      }
    }
    if (best >= 0 && nowMs <= cues[best].endMs + 250) return best;
    return -1;
  }

  function readDomFallbackCaption() {
    const segs = document.querySelectorAll('#movie_player .ytp-caption-segment');
    if (!segs.length) return '';
    return Array.from(segs).map((el) => el.textContent || '').join(' ').replace(/\s+/g, ' ').trim();
  }

  function renderCurrentSubtitle(force = false) {
    const player = ensurePlayerElements();
    if (!player || !stageEl) return;

    if (!config.enabled) {
      player.classList.remove('polysub-hide-native');
      stageEl.innerHTML = '';
      lastRenderedCueKey = '';
      return;
    }

    const video = currentVideoEl();
    const nowMs = video ? Math.floor(video.currentTime * 1000) : 0;

    // Single-sentence loop enforcement
    if (loopCue && video && !video.paused && nowMs >= loopCue.endMs) {
      video.currentTime = Math.max(0, loopCue.startMs / 1000);
      return;
    }

    let cueText = '';
    let cueStartMs = nowMs;
    const idx = findActiveCueIndex(nowMs);
    if (idx >= 0) {
      cueText = cues[idx].text;
      cueStartMs = cues[idx].startMs;
      if (idx !== activeCueIndex) {
        activeCueIndex = idx;
        pretranslateWindow(idx);
        if (transcriptOpen) highlightActiveTranscriptRow();
      }
    } else if (cues.length === 0) {
      const domText = readDomFallbackCaption();
      if (domText) {
        cueText = domText;
        lastDomFallbackText = domText;
        requestTranslationFor(domText);
      }
    }

    if (!cueText) {
      player.classList.toggle('polysub-hide-native', cues.length > 0);
      if (lastRenderedCueKey !== '') {
        stageEl.innerHTML = '';
        lastRenderedCueKey = '';
      }
      return;
    }

    player.classList.add('polysub-hide-native');

    const mode = config.learning_mode || 'bilingual_highlight';
    const order = config.bilingual_order || 'original_first';
    const trans = translations.get(cueText) || '';
    if (!trans && mode !== 'semi_immersive') {
      requestTranslationFor(cueText);
    }
    const maskRevealed = revealedMasks.has(cueText);
    const renderKey = `${cueText}|${trans}|${mode}|${order}|${maskRevealed}|${config.highlight_color}|${config.translation_color}|${config.subtitle_bg_color}|${config.subtitle_bg_opacity}|${config.inline_gloss_enabled}`;
    if (!force && renderKey === lastRenderedCueKey) return;
    lastRenderedCueKey = renderKey;

    const highlightWords = mode !== 'classic_translate';
    const { html: origHtml, matchedEntries } = annotateHtml(cueText, highlightWords);

    // Record encounters & opt-in word stats once per cue
    const cueKey = `${currentVideoId}|${cueStartMs}|${cueText}`;
    if (!recordedCueEncounters.has(cueKey)) {
      recordedCueEncounters.add(cueKey);
      if (matchedEntries.length > 0) {
        sendBg({ type: 'RECORD_ENCOUNTERS', headwords: matchedEntries.map((e) => e.word) });
      }
      if (config.word_stats_recording_enabled) {
        sendBg({ type: 'RECORD_WORD_STATS', payload: { text: cueText, videoId: currentVideoId, videoTitle: currentVideoTitle } });
      }
    }

    const showGloss = (mode === 'semi_immersive' || config.inline_gloss_enabled) && matchedEntries.length > 0 && mode !== 'classic_translate';
    const glossHtml = showGloss
      ? `<div class="polysub-gloss-line">${matchedEntries.slice(0, 4).map((e) => `${escapeHtml(e.word)} ${escapeHtml(shortMeaning(e.meaning))}`).join('  ·  ')}</div>`
      : '';

    const trColor = resolveTranslationColor(config);
    let transHtml = '';
    if (mode === 'masked_translation') {
      transHtml = maskRevealed
        ? `<div class="polysub-trans-line" style="color:${trColor}">${escapeHtml(trans || '…')}</div>`
        : `<div class="polysub-mask-pill" data-reveal-mask="1">· 轻点显示译文 ·</div>`;
    } else if (mode !== 'semi_immersive' && trans) {
      transHtml = `<div class="polysub-trans-line" style="color:${trColor}">${escapeHtml(trans)}</div>`;
    }

    const origBlock = `<div class="polysub-orig-line">${origHtml}</div>${glossHtml}`;
    let inner = '';
    if (order === 'translation_only' && mode !== 'semi_immersive' && mode !== 'masked_translation') {
      inner = transHtml || origBlock;
    } else if (order === 'translation_first' && mode !== 'semi_immersive' && mode !== 'masked_translation') {
      inner = `${transHtml}${origBlock}`;
    } else {
      inner = `${origBlock}${transHtml}`;
    }

    const bgCss = resolveBgCss(config);
    stageEl.innerHTML = `<div class="polysub-caption-pill" style="background:${bgCss}">${inner}</div>`;

    const pill = stageEl.querySelector('.polysub-caption-pill');
    pill?.addEventListener('click', (ev) => {
      ev.stopPropagation();
      const maskEl = ev.target.closest('[data-reveal-mask]');
      if (maskEl) {
        revealedMasks.add(cueText);
        renderCurrentSubtitle(true);
        return;
      }
      const wordEl = ev.target.closest('.polysub-word');
      if (wordEl && config.tap_lookup_enabled) {
        const w = wordEl.getAttribute('data-word') || wordEl.textContent || '';
        openWordCard({
          rawWord: w,
          contextSentence: cueText,
          existingTranslation: trans,
          timestampMs: cueStartMs,
          anchorRect: wordEl.getBoundingClientRect(),
        });
      }
    });
  }

  function playPronunciation(word, audioUrl) {
    if (activeAudio) {
      try { activeAudio.pause(); } catch { /* ignore */ }
      activeAudio = null;
    }
    if (audioUrl) {
      try {
        const a = new Audio(audioUrl);
        activeAudio = a;
        a.play().catch(() => speakTts(word));
        return;
      } catch { /* fallback */ }
    }
    speakTts(word);
  }

  function speakTts(word) {
    try {
      window.speechSynthesis?.cancel();
      const u = new SpeechSynthesisUtterance(word);
      u.lang = 'en-US';
      window.speechSynthesis?.speak(u);
    } catch { /* ignore */ }
  }

  function ensureWordCardEl() {
    if (wordCardEl && document.body.contains(wordCardEl)) return wordCardEl;
    wordCardEl = document.createElement('div');
    wordCardEl.id = 'polysub-wordcard';
    document.body.appendChild(wordCardEl);

    document.addEventListener('mousedown', (ev) => {
      if (wordCardEl.classList.contains('open') && !wordCardEl.contains(ev.target) && !ev.target.closest('.polysub-word')) {
        closeWordCard();
      }
    });
    return wordCardEl;
  }

  function closeWordCard() {
    if (!wordCardEl || !wordCardEl.classList.contains('open')) return;
    wordCardEl.classList.remove('open');
    if (resumeVideoOnCardClose) {
      resumeVideoOnCardClose = false;
      currentVideoEl()?.play?.().catch(() => {});
    }
  }

  async function openWordCard({ rawWord, contextSentence, existingTranslation, timestampMs, anchorRect }) {
    const card = ensureWordCardEl();
    const video = currentVideoEl();
    if (config.auto_pause_on_lookup && video && !video.paused) {
      video.pause();
      resumeVideoOnCardClose = true;
    } else if (!card.classList.contains('open')) {
      resumeVideoOnCardClose = false;
    }

    const cleaned = normWord(rawWord);
    card.innerHTML = `
      <div class="ps-wc-header">
        <div>
          <div class="ps-wc-word-row">
            <span class="ps-wc-word">${escapeHtml(cleaned)}</span>
          </div>
          <div class="ps-wc-sub">正在查询释义与音标…</div>
        </div>
        <button class="ps-wc-close" type="button" title="关闭 (Esc)">✕</button>
      </div>
    `;
    card.querySelector('.ps-wc-close')?.addEventListener('click', closeWordCard);

    // Anchor nicely above or near the clicked word without going off-screen
    card.classList.add('open');
    const vw = window.innerWidth;
    const vh = window.innerHeight;
    const cw = Math.min(390, vw - 28);
    let left = anchorRect ? anchorRect.left + anchorRect.width / 2 - cw / 2 : (vw - cw) / 2;
    left = Math.max(14, Math.min(vw - cw - 14, left));
    let top = anchorRect ? anchorRect.top - 290 : vh - 340;
    if (top < 64) top = Math.min(vh - 340, (anchorRect?.bottom || 120) + 12);
    card.style.left = `${Math.round(left)}px`;
    card.style.top = `${Math.max(16, Math.round(top))}px`;

    const resp = await sendBg({
      type: 'LOOKUP_WORD',
      rawWord: cleaned,
      contextSentence,
      existingTranslation,
    });
    if (!card.classList.contains('open') || !resp?.ok || !resp.result) return;

    const r = resp.result;
    let saved = resp.savedEntry || null;
    const currentVideo = currentVideoId || new URLSearchParams(location.search).get('v') || '';
    const currentTitle = currentVideoTitle || document.title.replace(/\s*-\s*YouTube$/, '').trim();
    const tsMs = timestampMs > 0 ? timestampMs : Math.floor((video?.currentTime || 0) * 1000);

    function renderCardContent() {
      const subParts = [];
      if (r.phonetic) subParts.push(r.phonetic);
      if (r.lemma && r.lemma !== cleaned) subParts.push(`原型: ${r.lemma}`);
      if (subParts.length === 0) subParts.push('英文词汇');

      const regex = new RegExp(`\\b(${cleaned.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')})\\b`, 'gi');
      const highlightedQuote = escapeHtml(r.contextSentence || '').replace(regex, '<mark>$1</mark>');

      let synHtml = '';
      if (r.upgrades?.upgrades?.length) {
        synHtml = `
          <div class="ps-wc-synonyms">
            <div class="ps-wc-syn-title">✨ 雅思 7+ ${escapeHtml(r.upgrades.category)}高分替换</div>
            ${r.upgrades.upgrades.map((u) => {
              const inLib = Boolean(vocabMap[u.word] && !vocabMap[u.word].deleted);
              return `
                <div class="ps-wc-syn-item">
                  <div>
                    <div><span class="ps-wc-syn-word">${escapeHtml(u.word)}</span><span class="ps-wc-syn-band">${escapeHtml(u.bandTag)}</span></div>
                    <div class="ps-wc-syn-mean">${escapeHtml(u.meaning)}</div>
                  </div>
                  <button class="ps-wc-pill-btn ${inLib ? 'saved' : ''}" data-add-syn="${escapeHtml(u.word)}" data-syn-mean="${escapeHtml(u.meaning)}">${inLib ? '已收' : '+ 收藏'}</button>
                </div>
              `;
            }).join('')}
          </div>
        `;
      } else if (r.upgradedFrom?.length) {
        synHtml = `
          <div class="ps-wc-synonyms" style="background:rgba(74,222,128,0.1);border-color:rgba(74,222,128,0.3);color:#4ade80;font-size:12px;font-weight:700;">
            ✨ 雅思 7+ 高分表达 · 写作/口语可替代：${escapeHtml(r.upgradedFrom.join(' / '))}
          </div>
        `;
      }

      const footerHtml = !saved
        ? `<button class="ps-btn-primary" data-action="add">+ 加入生词本</button>`
        : `
          <button class="ps-btn-secondary ${saved.mastered ? 'mastered' : ''}" data-action="master">${saved.mastered ? '已掌握 · 恢复高亮' : '标为已掌握'}</button>
          <button class="ps-btn-danger" data-action="delete">移出</button>
        `;

      card.innerHTML = `
        <div class="ps-wc-header">
          <div>
            <div class="ps-wc-word-row" data-action="speak">
              <span class="ps-wc-word">${escapeHtml(cleaned)}</span>
              <button class="ps-wc-speak" type="button" title="朗读发音">🔊</button>
            </div>
            <div class="ps-wc-sub">${escapeHtml(subParts.join('  ·  '))}</div>
          </div>
          <button class="ps-wc-close" type="button" title="${resumeVideoOnCardClose ? '继续播放 (Esc)' : '关闭 (Esc)'}">${resumeVideoOnCardClose ? '▶' : '✕'}</button>
        </div>
        <div class="ps-wc-box">
          <div class="ps-wc-meaning">${escapeHtml(r.chineseMeaning || '暂未获取到中文释义')}</div>
          ${r.englishDefinitions?.length ? `<div class="ps-wc-engdefs">${escapeHtml(r.englishDefinitions.join('\n'))}</div>` : ''}
        </div>
        ${synHtml}
        ${r.contextSentence ? `
          <div class="ps-wc-quote">
            <div class="ps-wc-quote-en">${highlightedQuote}</div>
            ${r.contextTranslation ? `<div class="ps-wc-quote-zh">${escapeHtml(r.contextTranslation)}</div>` : ''}
          </div>
          <button class="ps-wc-ai-btn" type="button" data-action="ai">✨ AI 语境解析</button>
          <div class="ps-wc-ai-out" data-ai-out></div>
        ` : ''}
        <div class="ps-wc-footer">${footerHtml}</div>
      `;

      card.querySelector('.ps-wc-close')?.addEventListener('click', closeWordCard);
      card.querySelector('[data-action="speak"]')?.addEventListener('click', () => playPronunciation(r.lemma || cleaned, r.audioUrl));

      card.querySelectorAll('[data-add-syn]').forEach((btn) => {
        btn.addEventListener('click', async () => {
          const synWord = btn.getAttribute('data-add-syn');
          const synMean = btn.getAttribute('data-syn-mean');
          if (!synWord || btn.classList.contains('saved')) return;
          const res = await sendBg({
            type: 'UPSERT_WORD',
            payload: {
              word: synWord,
              meaning: synMean,
              contextSentence: r.contextSentence,
              contextTranslation: r.contextTranslation,
              tags: '雅思, 写作替换',
              mastered: false,
              videoId: currentVideo,
              videoTitle: currentTitle,
              videoTimestampMs: tsMs,
            },
          });
          if (res?.ok && res.entry) {
            vocabMap[res.entry.word] = res.entry;
            btn.classList.add('saved');
            btn.textContent = '已收';
          }
        });
      });

      card.querySelector('[data-action="ai"]')?.addEventListener('click', async () => {
        const outEl = card.querySelector('[data-ai-out]');
        if (!outEl) return;
        outEl.style.display = 'block';
        outEl.textContent = '正在结合当前台词拆解用法…';
        const aiResp = await sendBg({ type: 'EXPLAIN_IN_CONTEXT', word: cleaned, sentence: r.contextSentence });
        outEl.textContent = aiResp?.ok ? aiResp.explanation : `解析失败：${aiResp?.error || '未知错误'}`;
      });

      card.querySelector('[data-action="add"]')?.addEventListener('click', async () => {
        const res = await sendBg({
          type: 'UPSERT_WORD',
          payload: {
            word: r.lemma || cleaned,
            phonetic: r.phonetic,
            meaning: r.chineseMeaning,
            contextSentence: r.contextSentence,
            contextTranslation: r.contextTranslation,
            tags: 'YouTube收藏',
            mastered: false,
            videoId: currentVideo,
            videoTitle: currentTitle,
            videoTimestampMs: tsMs,
          },
        });
        if (res?.ok && res.entry) {
          saved = res.entry;
          vocabMap[saved.word] = saved;
          renderCardContent();
          renderCurrentSubtitle(true);
        }
      });

      card.querySelector('[data-action="master"]')?.addEventListener('click', async () => {
        if (!saved) return;
        const res = await sendBg({
          type: 'UPSERT_WORD',
          payload: {
            word: saved.word,
            mastered: !saved.mastered,
            videoId: currentVideo,
            videoTitle: currentTitle,
            videoTimestampMs: tsMs,
          },
        });
        if (res?.ok && res.entry) {
          saved = res.entry;
          vocabMap[saved.word] = saved;
          renderCardContent();
          renderCurrentSubtitle(true);
        }
      });

      card.querySelector('[data-action="delete"]')?.addEventListener('click', async () => {
        if (!saved) return;
        const res = await sendBg({ type: 'DELETE_WORD', word: saved.word });
        if (res?.ok) {
          if (vocabMap[saved.word]) vocabMap[saved.word].deleted = true;
          saved = null;
          renderCardContent();
          renderCurrentSubtitle(true);
        }
      });
    }

    renderCardContent();
  }

  function ensureTranscriptDrawer() {
    if (transcriptDrawerEl && document.body.contains(transcriptDrawerEl)) return transcriptDrawerEl;
    transcriptDrawerEl = document.createElement('aside');
    transcriptDrawerEl.id = 'polysub-transcript-drawer';
    transcriptDrawerEl.innerHTML = `
      <div class="ps-tr-head">
        <div class="ps-tr-top">
          <div class="ps-tr-title">双语台词本 <span class="ps-tr-count" data-tr-count>0 句</span></div>
          <button class="ps-wc-close" type="button" data-tr-close title="关闭 (Q)">✕</button>
        </div>
        <div class="ps-tr-controls">
          <button class="ps-tr-ctl-btn" type="button" data-ctl="prev" title="上一句 (A)">|◀ 上一句</button>
          <button class="ps-tr-ctl-btn" type="button" data-ctl="replay" title="重播 (S)">↻ 重播</button>
          <button class="ps-tr-ctl-btn" type="button" data-ctl="loop" title="单句循环 (R)">⇄ 循环</button>
          <button class="ps-tr-ctl-btn" type="button" data-ctl="next" title="下一句 (D)">下一句 ▶|</button>
        </div>
        <div class="ps-tr-filter-row">
          <input class="ps-tr-search" type="search" placeholder="搜索台词或单词…" data-tr-search />
          <button class="ps-tr-vocab-toggle" type="button" data-tr-vocab>仅看生词</button>
        </div>
        <div class="ps-tr-hint">轻点整行跳转播放 · 点击单词直接查词 · 快捷键 A/S/D/R/Q</div>
      </div>
      <div class="ps-tr-list" data-tr-list></div>
    `;
    document.body.appendChild(transcriptDrawerEl);

    transcriptDrawerEl.querySelector('[data-tr-close]').addEventListener('click', () => toggleTranscriptDrawer(false));
    transcriptDrawerEl.querySelector('[data-ctl="prev"]').addEventListener('click', () => jumpRelativeCue(-1));
    transcriptDrawerEl.querySelector('[data-ctl="replay"]').addEventListener('click', () => jumpRelativeCue(0));
    transcriptDrawerEl.querySelector('[data-ctl="next"]').addEventListener('click', () => jumpRelativeCue(1));
    transcriptDrawerEl.querySelector('[data-ctl="loop"]').addEventListener('click', () => toggleLoopCurrentCue());

    transcriptDrawerEl.querySelector('[data-tr-search]').addEventListener('input', (e) => {
      transcriptQuery = e.target.value || '';
      renderTranscriptList();
    });
    const vocabToggle = transcriptDrawerEl.querySelector('[data-tr-vocab]');
    vocabToggle.addEventListener('click', () => {
      transcriptOnlyVocab = !transcriptOnlyVocab;
      vocabToggle.classList.toggle('active', transcriptOnlyVocab);
      renderTranscriptList();
    });
    return transcriptDrawerEl;
  }

  function toggleTranscriptDrawer(force) {
    const drawer = ensureTranscriptDrawer();
    transcriptOpen = force !== undefined ? Boolean(force) : !transcriptOpen;
    drawer.classList.toggle('open', transcriptOpen);
    updateControlButtonStyles();
    if (transcriptOpen) {
      if (cues.length === 0) requestTracksFromMain();
      renderTranscriptList();
      highlightActiveTranscriptRow(true);
    }
  }

  function renderTranscriptList() {
    if (!transcriptDrawerEl) return;
    const listEl = transcriptDrawerEl.querySelector('[data-tr-list]');
    const countEl = transcriptDrawerEl.querySelector('[data-tr-count]');
    const loopBtn = transcriptDrawerEl.querySelector('[data-ctl="loop"]');
    loopBtn?.classList.toggle('active', Boolean(loopCue));

    if (cues.length === 0) {
      countEl.textContent = '0 句';
      listEl.innerHTML = `<div class="ps-tr-empty">当前视频尚未加载字幕时间轴。<br>请先打开视频右下角 <b>CC</b> 字幕按钮，PolySub 会自动捕获全片双语台词。</div>`;
      return;
    }

    const q = transcriptQuery.trim().toLowerCase();
    const visible = [];
    for (let i = 0; i < cues.length; i++) {
      const c = cues[i];
      const { html, matchedEntries } = annotateHtml(c.text, true);
      if (transcriptOnlyVocab && matchedEntries.length === 0) continue;
      const tr = translations.get(c.text) || '';
      if (q && !c.text.toLowerCase().includes(q) && !tr.toLowerCase().includes(q)) continue;
      visible.push({ idx: i, cue: c, html, tr });
    }

    countEl.textContent = visible.length === cues.length ? `${cues.length} 句` : `${visible.length}/${cues.length} 句`;
    if (visible.length === 0) {
      listEl.innerHTML = `<div class="ps-tr-empty">没有匹配的台词</div>`;
      return;
    }

    // Batch translate visible untranslated items around current view
    const missing = visible.slice(0, 24).filter((v) => !v.tr && !pendingTrans.has(v.cue.text)).map((v) => v.cue.text);
    if (missing.length > 0) {
      missing.forEach((t) => pendingTrans.add(t));
      sendBg({ type: 'TRANSLATE_BATCH', texts: missing }).then((resp) => {
        missing.forEach((t, k) => {
          pendingTrans.delete(t);
          const val = resp?.translations?.[k];
          if (val) setTranslationCached(t, val);
        });
        if (transcriptOpen) renderTranscriptList();
      });
    }

    listEl.innerHTML = visible.map((v) => {
      const isActive = v.idx === activeCueIndex;
      const isLooping = loopCue && loopCue.startMs === v.cue.startMs;
      return `
        <div class="ps-tr-row ${isActive ? 'is-active' : ''}" data-cue-idx="${v.idx}">
          <div class="ps-tr-row-meta">
            <span class="ps-tr-time">${isActive ? '▶ ' : ''}${formatMs(v.cue.startMs)}</span>
            <button class="ps-tr-loop-mini ${isLooping ? 'active' : ''}" type="button" data-loop-idx="${v.idx}" title="单句循环">⇄</button>
          </div>
          <div class="ps-tr-orig">${v.html}</div>
          ${v.tr ? `<div class="ps-tr-zh">${escapeHtml(v.tr)}</div>` : ''}
        </div>
      `;
    }).join('');

    listEl.onclick = (ev) => {
      const loopTrigger = ev.target.closest('[data-loop-idx]');
      if (loopTrigger) {
        ev.stopPropagation();
        const i = Number(loopTrigger.getAttribute('data-loop-idx'));
        const target = cues[i];
        if (!target) return;
        if (loopCue && loopCue.startMs === target.startMs) setLoopCue(null);
        else {
          setLoopCue(target);
          seekToMs(target.startMs);
        }
        return;
      }

      const wordEl = ev.target.closest('.polysub-word');
      const rowEl = ev.target.closest('[data-cue-idx]');
      if (wordEl && rowEl) {
        ev.stopPropagation();
        const i = Number(rowEl.getAttribute('data-cue-idx'));
        const c = cues[i];
        openWordCard({
          rawWord: wordEl.getAttribute('data-word') || wordEl.textContent || '',
          contextSentence: c?.text || '',
          existingTranslation: translations.get(c?.text) || '',
          timestampMs: c?.startMs || 0,
          anchorRect: wordEl.getBoundingClientRect(),
        });
        return;
      }

      if (rowEl) {
        const i = Number(rowEl.getAttribute('data-cue-idx'));
        const c = cues[i];
        if (c) seekToMs(c.startMs);
      }
    };
  }

  function highlightActiveTranscriptRow(scrollNow = false) {
    if (!transcriptDrawerEl) return;
    const rows = transcriptDrawerEl.querySelectorAll('.ps-tr-row');
    let activeEl = null;
    rows.forEach((el) => {
      const idx = Number(el.getAttribute('data-cue-idx'));
      const on = idx === activeCueIndex;
      el.classList.toggle('is-active', on);
      if (on) activeEl = el;
    });
    if (activeEl && scrollNow) {
      activeEl.scrollIntoView({ block: 'center', behavior: 'smooth' });
    }
  }

  function seekToMs(ms) {
    const v = currentVideoEl();
    if (!v) return;
    v.currentTime = Math.max(0, ms / 1000);
    v.play?.().catch(() => {});
  }

  function jumpRelativeCue(delta) {
    if (cues.length === 0) return;
    const v = currentVideoEl();
    const nowMs = v ? Math.floor(v.currentTime * 1000) : 0;
    const cur = activeCueIndex >= 0 ? activeCueIndex : Math.max(0, cues.findIndex((c) => c.startMs >= nowMs) - 1);
    const targetIdx = Math.max(0, Math.min(cues.length - 1, cur + delta));
    const target = cues[targetIdx];
    if (!target) return;
    if (loopCue) setLoopCue(target);
    seekToMs(target.startMs);
  }

  function toggleLoopCurrentCue() {
    if (loopCue) {
      setLoopCue(null);
      return;
    }
    const idx = activeCueIndex >= 0 ? activeCueIndex : 0;
    if (cues[idx]) setLoopCue(cues[idx]);
  }

  function requestTracksFromMain(forceReload = false) {
    window.postMessage(
      {
        source: 'POLYSUB_ISO',
        type: 'REQUEST_TRACKS',
        autoActivateCaptions: Boolean(config.enabled),
        forceReload,
      },
      '*',
    );
  }

  function resetForNewVideo(newVid) {
    currentVideoId = newVid || '';
    currentVideoTitle = document.title.replace(/\s*-\s*YouTube$/, '').trim();
    cues = [];
    activeCueIndex = -1;
    loopCue = null;
    lastRenderedCueKey = '';
    lastDomFallbackText = '';
    revealedMasks.clear();
    recordedCueEncounters.clear();
    if (loopBadgeEl) loopBadgeEl.classList.remove('visible');
    if (stageEl) stageEl.innerHTML = '';
    bindActiveVideoEvents();
    setTimeout(() => requestTracksFromMain(false), 500);
    setTimeout(() => {
      if (cues.length === 0 && location.pathname.startsWith('/watch')) requestTracksFromMain(false);
    }, 2000);
    sendBg({ type: 'TRIGGER_AUTO_SYNC_IF_DUE' }).catch(() => {});
  }

  // Listen to MAIN world timedtext & metadata messages
  window.addEventListener('message', (ev) => {
    if (ev.source !== window || ev.data?.source !== 'POLYSUB_MAIN') return;
    if (ev.data.type === 'VIDEO_META') {
      if (ev.data.videoId) currentVideoId = ev.data.videoId;
      if (ev.data.title) currentVideoTitle = ev.data.title;
      return;
    }
    if (ev.data.type === 'TIMEDTEXT_DATA') {
      const parsed = parseTimedTextBody(ev.data.body);
      if (parsed.length === 0) return;
      const vid = ev.data.videoId || new URLSearchParams(location.search).get('v') || '';
      if (vid && vid !== currentVideoId) {
        currentVideoId = vid;
        currentVideoTitle = document.title.replace(/\s*-\s*YouTube$/, '').trim();
      }
      // Prefer manual captions over ASR if we already have manual cues for this video
      if (cues.length > 0 && ev.data.isAsr && !cues.__isAsr) return;
      parsed.__isAsr = Boolean(ev.data.isAsr);
      cues = parsed;
      activeCueIndex = -1;
      lastRenderedCueKey = '';
      pretranslateWindow(0);
      renderCurrentSubtitle(true);
      if (transcriptOpen) renderTranscriptList();
    }
  });

  // Listen to background state broadcasts
  chrome.runtime.onMessage.addListener((msg) => {
    if (msg?.type === 'STATE_CHANGED') {
      refreshStateFromBg();
    } else if (msg?.type === 'TOGGLE_TRANSCRIPT') {
      toggleTranscriptDrawer();
    }
  });

  // Keyboard shortcuts when watching YouTube (ignore inputs/textareas/contentEditable)
  document.addEventListener('keydown', (ev) => {
    if (ev.metaKey || ev.ctrlKey || ev.altKey) return;
    const tag = (ev.target?.tagName || '').toLowerCase();
    if (tag === 'input' || tag === 'textarea' || ev.target?.isContentEditable) return;
    if (!location.pathname.startsWith('/watch')) return;

    const k = ev.key.toLowerCase();
    if (k === 'escape') {
      if (wordCardEl?.classList.contains('open')) closeWordCard();
      else if (transcriptOpen) toggleTranscriptDrawer(false);
    } else if (k === 'q') {
      ev.preventDefault();
      toggleTranscriptDrawer();
    } else if (k === 'a' && cues.length > 0) {
      ev.preventDefault();
      jumpRelativeCue(-1);
    } else if (k === 's' && cues.length > 0) {
      ev.preventDefault();
      jumpRelativeCue(0);
    } else if (k === 'd' && cues.length > 0) {
      ev.preventDefault();
      jumpRelativeCue(1);
    } else if (k === 'r' && cues.length > 0) {
      ev.preventDefault();
      toggleLoopCurrentCue();
    }
  });

  // Energy-saving event-driven playback sync:
  // High-precision 110ms ticker runs ONLY while a /watch video is actively playing;
  // paused videos, Home, and Search tabs consume 0% background polling CPU.
  let playbackTickTimer = null;
  let boundVideo = null;
  let lastUrl = '';

  function startPlaybackTicker() {
    if (playbackTickTimer != null) return;
    playbackTickTimer = setInterval(() => {
      if (!location.pathname.startsWith('/watch')) {
        stopPlaybackTicker();
        return;
      }
      const v = currentVideoEl();
      if (!v || v.paused || v.ended) {
        renderCurrentSubtitle(false);
        stopPlaybackTicker();
        return;
      }
      renderCurrentSubtitle(false);
    }, 110);
  }

  function stopPlaybackTicker() {
    if (playbackTickTimer != null) {
      clearInterval(playbackTickTimer);
      playbackTickTimer = null;
    }
  }

  function onVideoEvent() {
    if (!location.pathname.startsWith('/watch')) {
      stopPlaybackTicker();
      return;
    }
    renderCurrentSubtitle(false);
    const v = currentVideoEl();
    if (v && !v.paused && !v.ended) startPlaybackTicker();
    else stopPlaybackTicker();
  }

  function bindActiveVideoEvents() {
    const v = currentVideoEl();
    if (!v || v === boundVideo) {
      if (v && !v.paused && !v.ended && location.pathname.startsWith('/watch')) startPlaybackTicker();
      return;
    }
    if (boundVideo) {
      ['play', 'playing', 'pause', 'ended', 'seeking', 'seeked', 'timeupdate', 'loadeddata'].forEach((evName) => {
        boundVideo.removeEventListener(evName, onVideoEvent);
      });
    }
    boundVideo = v;
    ['play', 'playing', 'pause', 'ended', 'seeking', 'seeked', 'timeupdate', 'loadeddata'].forEach((evName) => {
      v.addEventListener(evName, onVideoEvent, { passive: true });
    });
    onVideoEvent();
  }

  function checkRouteAndVideo() {
    if (location.href !== lastUrl) {
      lastUrl = location.href;
      const vid = new URLSearchParams(location.search).get('v') || '';
      if (location.pathname.startsWith('/watch') && vid && vid !== currentVideoId) {
        resetForNewVideo(vid);
      } else if (!location.pathname.startsWith('/watch')) {
        stopPlaybackTicker();
        if (stageEl) stageEl.innerHTML = '';
        if (transcriptOpen) toggleTranscriptDrawer(false);
      }
    }
    if (location.pathname.startsWith('/watch')) {
      bindActiveVideoEvents();
    }
  }

  // Lightweight 1.5s SPA route & video-node replacement watchdog (zero DOM rendering when idle)
  setInterval(checkRouteAndVideo, 1500);
  window.addEventListener('popstate', checkRouteAndVideo);
  document.addEventListener('yt-navigate-finish', () => {
    checkRouteAndVideo();
    const vid = new URLSearchParams(location.search).get('v') || '';
    if (vid && vid !== currentVideoId) resetForNewVideo(vid);
  });

  refreshStateFromBg().then(() => {
    checkRouteAndVideo();
    if (location.pathname.startsWith('/watch')) {
      const vid = new URLSearchParams(location.search).get('v') || '';
      if (vid && vid !== currentVideoId) resetForNewVideo(vid);
    }
  });
})();
