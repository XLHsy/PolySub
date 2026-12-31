/**
 * Unified local store & 100% Android-compatible VocabEntry / Config / WordStats / TestHistory
 * merge engine (matches `VocabRepository.kt`, `ConfigManager.kt`, `WordStatsRepository.kt`).
 */

import { candidates, normalizeWord } from './lemmatizer.js';

export const TOMBSTONE_TTL_MS = 90 * 24 * 60 * 60 * 1000;

export const DEFAULT_CONFIG = Object.freeze({
  enabled: true,
  translator_provider: 'google',
  target_language: 'zh-Hans',
  bilingual_order: 'original_first',
  request_timeout_ms: 45000,
  max_retries: 2,
  microsoft_endpoint: 'https://api.cognitive.microsofttranslator.com/translate',
  microsoft_api_key: '',
  microsoft_region: '',
  openai_endpoint: 'https://api.openai.com/v1/chat/completions',
  openai_api_key: '',
  openai_model: 'gpt-4o-mini',
  learning_mode: 'bilingual_highlight',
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
  config_updated_at: 0,
  // Local-only sync & UI prefs (never exported to shared config)
  sync_provider: 'gdrive_oauth',
  auto_sync_enabled: true,
  google_account_email: '',
  google_account_name: '',
  google_drive_file_id: '',
  google_web_access_token: '',
  google_web_token_expires_at: 0,
  webdav_url: 'https://dav.jianguoyun.com/dav/',
  webdav_username: '',
  webdav_password: '',
  webdav_path: 'PolySub/polysub_sync.json',
  gist_token: '',
  gist_id: '',
  last_sync_time_ms: 0,
  last_sync_summary: '尚未同步',
  tv_pack_catalog_url: '',
});

const SHARED_CONFIG_KEYS = [
  'enabled', 'translator_provider', 'target_language', 'bilingual_order',
  'request_timeout_ms', 'max_retries', 'microsoft_endpoint', 'microsoft_region',
  'openai_endpoint', 'openai_model', 'learning_mode', 'highlight_color',
  'translation_color', 'subtitle_bg_color', 'subtitle_bg_opacity',
  'inline_gloss_enabled', 'tap_lookup_enabled', 'auto_pause_on_lookup',
  'show_floating_lr_bar', 'include_mastered_highlights', 'word_stats_recording_enabled',
  'config_updated_at',
];

export const HIGHLIGHT_COLORS = Object.freeze({
  gold: '#FFD54F',
  cyan: '#38BDF8',
  green: '#4ADE80',
  coral: '#FB923C',
  violet: '#C084FC',
  rose: '#FB7185',
});

export const TRANSLATION_COLORS = Object.freeze({
  white: '#F4F4F6',
  ice: '#BAE6FD',
  cream: '#FDE68A',
  mint: '#A7F3D0',
  lavender: '#DDD6FE',
  rose: '#FECDD3',
});

export function resolveHighlightColor(cfg) {
  return HIGHLIGHT_COLORS[cfg.highlight_color] || HIGHLIGHT_COLORS.gold;
}

export function resolveTranslationColor(cfg) {
  if (cfg.translation_color && cfg.translation_color !== 'auto' && TRANSLATION_COLORS[cfg.translation_color]) {
    return TRANSLATION_COLORS[cfg.translation_color];
  }
  return cfg.highlight_color === 'cyan' || cfg.highlight_color === 'green' ? '#FDE68A' : '#BAE6FD';
}

export function resolveSubtitleBgCss(cfg) {
  const key = cfg.subtitle_bg_color || 'default';
  if (key === 'default') return 'rgba(0, 0, 0, 0.75)';
  if (key === 'none') return 'transparent';
  const rgbMap = {
    black: '0, 0, 0',
    charcoal: '24, 24, 31',
    navy: '15, 23, 42',
    warm: '28, 22, 18',
  };
  const rgb = rgbMap[key] || '0, 0, 0';
  const alpha = Math.max(0, Math.min(100, Number(cfg.subtitle_bg_opacity ?? 75))) / 100;
  return `rgba(${rgb}, ${alpha.toFixed(2)})`;
}

export function sanitizeVocabEntry(raw, nowMs = Date.now()) {
  if (!raw || typeof raw !== 'object') return null;
  const word = normalizeWord(raw.word);
  if (!word || !/[a-z]/i.test(word)) return null;
  const mastered = Boolean(raw.mastered);
  const rawEase = Number(raw.easeFactor);
  const addedAt = Number(raw.addedAt) > 0 ? Number(raw.addedAt) : nowMs;
  const updatedAt = Number(raw.updatedAt) > 0 ? Number(raw.updatedAt) : addedAt;
  return {
    word,
    phonetic: String(raw.phonetic || '').trim(),
    meaning: String(raw.meaning || '').trim(),
    contextSentence: String(raw.contextSentence || '').trim(),
    contextTranslation: String(raw.contextTranslation || '').trim(),
    tags: String(raw.tags || '').trim(),
    mastered,
    encounters: Math.max(0, Number(raw.encounters) || 0),
    proficiency: mastered ? 100 : Math.max(0, Math.min(100, Number(raw.proficiency) || 0)),
    reviewCount: Math.max(0, Number(raw.reviewCount) || 0),
    lapseCount: Math.max(0, Number(raw.lapseCount) || 0),
    easeFactor: rawEase >= 1.3 && rawEase <= 3.0 ? rawEase : 2.5,
    intervalDays: Math.max(0, Number(raw.intervalDays) || 0),
    nextReviewAt: mastered ? 0 : Math.max(0, Number(raw.nextReviewAt) || 0),
    lastReviewedAt: Math.max(0, Number(raw.lastReviewedAt) || 0),
    videoId: String(raw.videoId || '').trim(),
    videoTitle: String(raw.videoTitle || '').trim(),
    videoTimestampMs: Math.max(0, Number(raw.videoTimestampMs) || 0),
    addedAt,
    updatedAt,
    deleted: Boolean(raw.deleted),
  };
}

export function needsAutoFill(entry) {
  return !(entry.meaning || '').trim() || (!(entry.phonetic || '').trim() && !(entry.word || '').includes(' '));
}

export function hasVideoSource(entry) {
  return Boolean((entry.videoId || '').trim() || (entry.videoTitle || '').trim());
}

export function formattedTimestamp(ms) {
  const n = Number(ms) || 0;
  if (n <= 0) return '';
  const totalSec = Math.floor(n / 1000);
  const h = Math.floor(totalSec / 3600);
  const m = Math.floor((totalSec % 3600) / 60);
  const s = totalSec % 60;
  const pad = (x) => String(x).padStart(2, '0');
  return h > 0 ? `${h}:${pad(m)}:${pad(s)}` : `${pad(m)}:${pad(s)}`;
}

export function videoJumpUrl(entry) {
  const id = (entry.videoId || '').trim();
  if (id) {
    const sec = Math.max(0, Math.floor((Number(entry.videoTimestampMs) || 0) / 1000));
    return sec > 0 ? `https://www.youtube.com/watch?v=${encodeURIComponent(id)}&t=${sec}s` : `https://www.youtube.com/watch?v=${encodeURIComponent(id)}`;
  }
  const title = (entry.videoTitle || '').trim();
  if (title) {
    return `https://www.youtube.com/results?search_query=${encodeURIComponent(title)}`;
  }
  return '';
}

export function shortMeaning(meaning, maxLen = 12) {
  const raw = String(meaning || '').trim();
  if (!raw) return '';
  const cleaned = raw.replace(/^(?:[a-zA-Z]{1,5}\.\s*)+/, '');
  const first = cleaned.split(/[；;，,\n｜|]/).map((s) => s.trim()).find(Boolean) || '';
  return first.length <= maxLen ? first : first.slice(0, maxLen) + '…';
}

export function mergeTags(a, b) {
  const seen = new Set();
  const out = [];
  for (const src of [a, b]) {
    for (const part of String(src || '').split(/[,，]/)) {
      const t = part.trim();
      if (!t) continue;
      const lower = t.toLowerCase();
      if (!seen.has(lower)) {
        seen.add(lower);
        out.push(t);
      }
    }
  }
  return out.join(', ');
}

export function isExpiredTombstone(entry, nowMs = Date.now()) {
  return Boolean(entry.deleted) && nowMs - (entry.updatedAt || 0) > TOMBSTONE_TTL_MS;
}

/**
 * Pure LWW / pack-import merge matching Android `VocabRepository.mergeEntries()` 1:1.
 * Mutates `vocabMap` (`{ [word]: VocabEntry }`) in place and returns `{ added, updated, totalActive }`.
 */
export function mergeVocabMaps(vocabMap, incomingList, { preferIncomingFieldsWhenBlankOnly = false, nowMs = Date.now() } = {}) {
  let added = 0;
  let updated = 0;

  for (const raw of incomingList || []) {
    const normalizedItem = sanitizeVocabEntry(raw, nowMs);
    if (!normalizedItem) continue;
    const key = normalizedItem.word;
    const local = vocabMap[key];

    if (!local) {
      if (isExpiredTombstone(normalizedItem, nowMs)) continue;
      vocabMap[key] = preferIncomingFieldsWhenBlankOnly && !normalizedItem.deleted
        ? { ...normalizedItem, updatedAt: Math.max(nowMs, normalizedItem.updatedAt) }
        : normalizedItem;
      if (!normalizedItem.deleted) added++;
      continue;
    }

    if (preferIncomingFieldsWhenBlankOnly && !normalizedItem.deleted) {
      const wasDeleted = Boolean(local.deleted);
      const importHasProgress = normalizedItem.reviewCount > local.reviewCount ||
        normalizedItem.proficiency > local.proficiency ||
        normalizedItem.mastered;
      const resolvedMastered = wasDeleted ? normalizedItem.mastered : (local.mastered || normalizedItem.mastered);
      const resolvedProficiency = resolvedMastered
        ? 100
        : wasDeleted
          ? normalizedItem.proficiency
          : Math.max(local.proficiency, normalizedItem.proficiency);
      const useImportedSrs = wasDeleted || importHasProgress;

      const merged = {
        ...local,
        phonetic: wasDeleted ? (normalizedItem.phonetic || local.phonetic) : (local.phonetic || normalizedItem.phonetic),
        meaning: wasDeleted ? (normalizedItem.meaning || local.meaning) : (local.meaning || normalizedItem.meaning),
        contextSentence: local.contextSentence || normalizedItem.contextSentence,
        contextTranslation: local.contextTranslation || normalizedItem.contextTranslation,
        tags: wasDeleted ? (normalizedItem.tags || local.tags) : mergeTags(local.tags, normalizedItem.tags),
        mastered: resolvedMastered,
        encounters: Math.max(local.encounters, normalizedItem.encounters),
        proficiency: resolvedProficiency,
        reviewCount: wasDeleted ? normalizedItem.reviewCount : Math.max(local.reviewCount, normalizedItem.reviewCount),
        lapseCount: wasDeleted ? normalizedItem.lapseCount : Math.max(local.lapseCount, normalizedItem.lapseCount),
        easeFactor: useImportedSrs ? normalizedItem.easeFactor : local.easeFactor,
        intervalDays: useImportedSrs ? Math.max(local.intervalDays, normalizedItem.intervalDays) : local.intervalDays,
        nextReviewAt: resolvedMastered ? 0 : (useImportedSrs && normalizedItem.nextReviewAt > 0 ? normalizedItem.nextReviewAt : local.nextReviewAt),
        lastReviewedAt: Math.max(local.lastReviewedAt, normalizedItem.lastReviewedAt),
        videoId: local.videoId || normalizedItem.videoId,
        videoTitle: local.videoTitle || normalizedItem.videoTitle,
        videoTimestampMs: local.videoTimestampMs > 0 ? local.videoTimestampMs : normalizedItem.videoTimestampMs,
        addedAt: wasDeleted ? normalizedItem.addedAt : local.addedAt,
        updatedAt: wasDeleted ? Math.max(nowMs, normalizedItem.updatedAt) : Math.max(local.updatedAt, normalizedItem.updatedAt),
        deleted: false,
      };
      if (JSON.stringify(merged) !== JSON.stringify(local)) {
        vocabMap[key] = merged;
        if (wasDeleted) added++; else updated++;
      }
      continue;
    }

    const winner = normalizedItem.updatedAt >= local.updatedAt ? normalizedItem : local;
    const loser = winner === normalizedItem ? local : normalizedItem;
    const reviewWinner = normalizedItem.lastReviewedAt > local.lastReviewedAt
      ? normalizedItem
      : local.lastReviewedAt > normalizedItem.lastReviewedAt
        ? local
        : winner;

    const merged = {
      ...winner,
      phonetic: winner.phonetic || loser.phonetic,
      meaning: winner.meaning || loser.meaning,
      contextSentence: winner.contextSentence || loser.contextSentence,
      contextTranslation: winner.contextTranslation || loser.contextTranslation,
      tags: mergeTags(winner.tags, loser.tags),
      encounters: Math.max(local.encounters, normalizedItem.encounters),
      proficiency: winner.mastered ? 100 : reviewWinner.proficiency,
      reviewCount: Math.max(local.reviewCount, normalizedItem.reviewCount),
      lapseCount: Math.max(local.lapseCount, normalizedItem.lapseCount),
      easeFactor: reviewWinner.easeFactor,
      intervalDays: reviewWinner.intervalDays,
      nextReviewAt: winner.mastered ? 0 : reviewWinner.nextReviewAt,
      lastReviewedAt: Math.max(local.lastReviewedAt, normalizedItem.lastReviewedAt),
      videoId: winner.videoId || loser.videoId,
      videoTitle: winner.videoTitle || loser.videoTitle,
      videoTimestampMs: winner.videoId && winner.videoTimestampMs > 0
        ? winner.videoTimestampMs
        : (!winner.videoId || winner.videoId === loser.videoId)
          ? loser.videoTimestampMs
          : winner.videoTimestampMs,
    };

    if (JSON.stringify(merged) !== JSON.stringify(local)) {
      const wasActive = !local.deleted;
      vocabMap[key] = merged;
      if (!wasActive && !merged.deleted) added++; else updated++;
    }
  }

  let totalActive = 0;
  for (const e of Object.values(vocabMap)) {
    if (!e.deleted) totalActive++;
  }
  return { added, updated, totalActive };
}

export function sortActiveEntries(vocabMap) {
  return Object.values(vocabMap)
    .filter((e) => !e.deleted)
    .sort((a, b) => (b.updatedAt - a.updatedAt) || (b.addedAt - a.addedAt));
}

export function findActiveWord(vocabMap, rawWord) {
  const norm = normalizeWord(rawWord);
  if (!norm) return null;
  if (vocabMap[norm] && !vocabMap[norm].deleted) return vocabMap[norm];
  for (const cand of candidates(norm)) {
    if (vocabMap[cand] && !vocabMap[cand].deleted) return vocabMap[cand];
  }
  return null;
}

export function normalizeConfigEnums(rawCfg) {
  if (!rawCfg || typeof rawCfg !== 'object') return {};
  const next = { ...rawCfg };
  if (next.learning_mode === 'blind_listening') next.learning_mode = 'masked_translation';
  else if (next.learning_mode === 'bilingual_plain') next.learning_mode = 'classic_translate';

  if (next.bilingual_order === 'translated_first') next.bilingual_order = 'translation_first';
  return next;
}

export function exportSharedConfig(cfg) {
  const normalized = normalizeConfigEnums(cfg);
  const out = {};
  for (const key of SHARED_CONFIG_KEYS) {
    if (key in normalized) out[key] = normalized[key];
  }
  return out;
}

export function mergeSharedConfig(localCfg, remoteCfg, { forceOverwrite = false } = {}) {
  if (!remoteCfg || typeof remoteCfg !== 'object') return normalizeConfigEnums(localCfg);
  const cleanRemote = normalizeConfigEnums(remoteCfg);
  const remoteUpdated = Number(cleanRemote.config_updated_at) || 0;
  const localUpdated = Number(localCfg.config_updated_at) || 0;
  if (!forceOverwrite && remoteUpdated <= localUpdated && localUpdated > 0) {
    return normalizeConfigEnums(localCfg);
  }
  const next = normalizeConfigEnums(localCfg);
  for (const key of SHARED_CONFIG_KEYS) {
    if (key in cleanRemote && cleanRemote[key] !== null && cleanRemote[key] !== undefined) {
      next[key] = cleanRemote[key];
    }
  }
  next.config_updated_at = forceOverwrite || remoteUpdated <= 0
    ? Math.max(remoteUpdated, Date.now())
    : remoteUpdated;
  return next;
}

function normalizeTvShowRecord(s) {
  if (!s || !s.id || !s.wordCounts || typeof s.wordCounts !== 'object') return null;
  const addedAt = Number(s.addedAt || s.importedAt) || Date.now();
  return {
    id: String(s.id),
    title: String(s.title || s.id).trim() || '英文剧集',
    episodeCount: Math.max(1, Number(s.episodeCount) || 1),
    totalTokens: Math.max(1, Number(s.totalTokens) || Object.values(s.wordCounts).reduce((a, b) => a + (Number(b) || 0), 0)),
    uniqueWordCount: Math.max(Object.keys(s.wordCounts).length, Number(s.uniqueWordCount) || 0),
    wordCounts: s.wordCounts,
    enabled: s.enabled !== false,
    addedAt,
  };
}

function normalizeWatchedVideoRecord(v) {
  if (!v || typeof v !== 'object') return null;
  const title = String(v.title || v.videoId || '').trim();
  if (!title) return null;
  return {
    ...(v.videoId ? { videoId: String(v.videoId).trim() } : {}),
    title,
    totalTokens: Math.max(0, Number(v.totalTokens) || 0),
    uniqueWords: Math.max(0, Number(v.uniqueWords) || 0),
    lastWatchedAt: Math.max(0, Number(v.lastWatchedAt) || 0),
  };
}

export function mergeWordStats(localStats, remoteStats) {
  const base = {
    youtubeTotalTokens: Number(localStats?.youtubeTotalTokens) || 0,
    youtubeWordCounts: { ...(localStats?.youtubeWordCounts || {}) },
    watchedVideos: Array.isArray(localStats?.watchedVideos)
      ? localStats.watchedVideos.map(normalizeWatchedVideoRecord).filter(Boolean)
      : [],
    tvShows: Array.isArray(localStats?.tvShows)
      ? localStats.tvShows.map(normalizeTvShowRecord).filter(Boolean)
      : [],
  };
  if (!remoteStats || typeof remoteStats !== 'object') return base;

  const incomingCounts = remoteStats.youtubeWordCounts || {};
  for (const [k, v] of Object.entries(incomingCounts)) {
    const w = normalizeWord(k);
    const n = Number(v) || 0;
    if (w.length < 3 || n <= 0) continue;
    base.youtubeWordCounts[w] = Math.max(base.youtubeWordCounts[w] || 0, n);
  }
  base.youtubeTotalTokens = Math.max(base.youtubeTotalTokens, Number(remoteStats.youtubeTotalTokens) || 0);

  if (Array.isArray(remoteStats.watchedVideos)) {
    for (const rawVid of remoteStats.watchedVideos) {
      const vid = normalizeWatchedVideoRecord(rawVid);
      if (!vid) continue;
      const idx = base.watchedVideos.findIndex((x) =>
        (vid.videoId && x.videoId && x.videoId === vid.videoId) || x.title === vid.title,
      );
      if (idx >= 0) {
        const cur = base.watchedVideos[idx];
        base.watchedVideos[idx] = {
          ...(cur.videoId || vid.videoId ? { videoId: cur.videoId || vid.videoId } : {}),
          title: cur.title || vid.title,
          totalTokens: Math.max(cur.totalTokens, vid.totalTokens),
          uniqueWords: Math.max(cur.uniqueWords, vid.uniqueWords),
          lastWatchedAt: Math.max(cur.lastWatchedAt, vid.lastWatchedAt),
        };
      } else {
        base.watchedVideos.push(vid);
      }
    }
    base.watchedVideos.sort((a, b) => (b.lastWatchedAt || 0) - (a.lastWatchedAt || 0));
    base.watchedVideos = base.watchedVideos.slice(0, 100);
  }

  const byShowId = new Map(base.tvShows.map((s) => [s.id, s]));
  for (const rawShow of remoteStats.tvShows || []) {
    const s = normalizeTvShowRecord(rawShow);
    if (!s) continue;
    const prev = byShowId.get(s.id);
    if (!prev || s.addedAt >= prev.addedAt) {
      byShowId.set(s.id, s);
    }
  }
  base.tvShows = Array.from(byShowId.values());
  return base;
}

export function mergeTestHistory(localList, remoteList, limit = 30) {
  const seen = new Set();
  const merged = [];
  for (const item of [...(localList || []), ...(remoteList || [])]) {
    if (!item || (Number(item.totalQuestions) || 0) <= 0 || (Number(item.estimatedVocabSize) || 0) <= 0) continue;
    const k = `${item.timestamp}_${item.estimatedVocabSize}_${item.totalQuestions}`;
    if (seen.has(k)) continue;
    seen.add(k);
    merged.push(item);
  }
  merged.sort((a, b) => (b.timestamp || 0) - (a.timestamp || 0));
  return merged.slice(0, limit);
}

// Chrome storage wrapper (used in extension runtime; pure functions above are also Node-testable!)
export async function loadState() {
  const data = await chrome.storage.local.get(['config', 'vocabMap', 'wordStats', 'vocabTestHistory']);
  return {
    config: normalizeConfigEnums({ ...DEFAULT_CONFIG, ...(data.config || {}) }),
    vocabMap: data.vocabMap && typeof data.vocabMap === 'object' ? data.vocabMap : {},
    wordStats: mergeWordStats(data.wordStats, null),
    vocabTestHistory: Array.isArray(data.vocabTestHistory) ? data.vocabTestHistory : [],
  };
}

export async function saveConfig(partial, { touchSharedTimestamp = false } = {}) {
  const state = await loadState();
  const next = normalizeConfigEnums({ ...state.config, ...partial });
  if (touchSharedTimestamp) {
    next.config_updated_at = Date.now();
  }
  await chrome.storage.local.set({ config: next });
  return next;
}

export async function saveVocabMap(vocabMap) {
  await chrome.storage.local.set({ vocabMap });
  return vocabMap;
}

export async function saveWordStats(wordStats) {
  await chrome.storage.local.set({ wordStats });
  return wordStats;
}

export async function saveTestHistory(vocabTestHistory) {
  await chrome.storage.local.set({ vocabTestHistory });
  return vocabTestHistory;
}
