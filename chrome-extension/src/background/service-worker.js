/**
 * PolySub Chrome MV3 Background Service Worker.
 * Serializes all storage mutations via a write-lock mutex so concurrent YouTube encounter ticks,
 * word lookups, pack imports, and cloud syncs never overwrite each other, and coordinates
 * debounced background auto-sync across tabs.
 */

import { explainWordInContext, lookupWordRich, translateBatch, translateText } from '../shared/dictionary.js';
import { normalizeWord, primaryLemma } from '../shared/lemmatizer.js';
import {
  buildIeltsVocabPack,
  buildStarterVocabPack,
  buildZhenjingVocabPack,
  getBuiltinTvPacks,
  getZhenjingChapters,
  lookupBuiltIn,
  STOP_WORDS,
} from '../shared/lexicon.js';
import { applyReview } from '../shared/srs.js';
import { isAutoSyncConfigured, runCloudSync, signInGoogleOneTap, signOutGoogle } from '../shared/sync.js';
import {
  findActiveWord,
  loadState,
  mergeTags,
  mergeTestHistory,
  mergeVocabMaps,
  mergeWordStats,
  needsAutoFill,
  saveConfig,
  saveTestHistory,
  saveVocabMap,
  saveWordStats,
  sanitizeVocabEntry,
  sortActiveEntries,
} from '../shared/vocab-store.js';

const AUTO_SYNC_ALARM = 'polysub_auto_sync';
const AUTO_SYNC_STARTUP_INTERVAL_MS = 5 * 60 * 1000;

let writeChain = Promise.resolve();
let syncInFlight = false;
let autoSyncTimer = null;
let lastRollingStatsVideoId = '';
let lastRollingStatsCue = '';

function withWriteLock(fn) {
  const next = writeChain.then(fn, fn);
  writeChain = next.catch(() => {});
  return next;
}

async function notifyAllExtensionViews() {
  try {
    const tabs = await chrome.tabs.query({ url: 'https://www.youtube.com/*' });
    for (const tab of tabs) {
      if (tab.id != null) {
        chrome.tabs.sendMessage(tab.id, { type: 'STATE_CHANGED' }).catch(() => {});
      }
    }
  } catch {
    // Ignore if no YouTube tabs open
  }
  chrome.runtime.sendMessage({ type: 'EXTENSION_STATE_UPDATED' }).catch(() => {});
}

async function enrichEntriesFromBuiltIn(entries) {
  if (!Array.isArray(entries) || entries.length === 0) return [];
  const out = [];
  for (const raw of entries) {
    if (!raw || !raw.word) continue;
    const key = normalizeWord(raw.word);
    if (!key) continue;
    if (!raw.meaning || (!raw.phonetic && !key.includes(' '))) {
      const builtIn = await lookupBuiltIn(key);
      if (builtIn) {
        out.push({
          ...raw,
          phonetic: raw.phonetic || builtIn.phonetic || '',
          meaning: raw.meaning || builtIn.meaning || '',
        });
        continue;
      }
    }
    out.push(raw);
  }
  return out;
}

function scheduleAutoSyncDebounced(delayMs = 15000) {
  clearTimeout(autoSyncTimer);
  autoSyncTimer = setTimeout(() => {
    triggerSilentAutoSync({ minIntervalMs: 0 }).catch(() => {});
  }, delayMs);
  if (chrome?.alarms?.create) {
    chrome.alarms.create(AUTO_SYNC_ALARM, { delayInMinutes: Math.max(0.25, delayMs / 60000) });
  }
}

async function triggerSilentAutoSync({ minIntervalMs = AUTO_SYNC_STARTUP_INTERVAL_MS } = {}) {
  if (syncInFlight) return { skipped: true };
  const state = await loadState();
  if (!isAutoSyncConfigured(state.config)) return { skipped: true };
  if (minIntervalMs > 0 && Date.now() - (state.config.last_sync_time_ms || 0) < minIntervalMs) {
    return { skipped: true };
  }
  clearTimeout(autoSyncTimer);
  if (chrome?.alarms?.clear) {
    chrome.alarms.clear(AUTO_SYNC_ALARM).catch(() => {});
  }
  return withWriteLock(async () => {
    if (syncInFlight) return { skipped: true };
    syncInFlight = true;
    try {
      const outcome = await runCloudSync('BIDIRECTIONAL_MERGE', { silentAuto: true });
      if (outcome.success) {
        await notifyAllExtensionViews();
      }
      return outcome;
    } finally {
      syncInFlight = false;
    }
  });
}

if (chrome?.alarms?.onAlarm) {
  chrome.alarms.onAlarm.addListener((alarm) => {
    if (alarm?.name === AUTO_SYNC_ALARM) {
      triggerSilentAutoSync({ minIntervalMs: 0 }).catch(() => {});
    }
  });
}

async function handleUpsertWordLocked(payload) {
  const state = await loadState();
  const key = normalizeWord(payload.word);
  if (!key) throw new Error('无效单词');

  const now = Date.now();
  const existing = state.vocabMap[key];
  const wasDeleted = Boolean(existing?.deleted);
  const builtIn = await lookupBuiltIn(key);

  const allowClear = Boolean(payload.allowClearFields);
  const resolvedMastered = payload.mastered !== undefined
    ? Boolean(payload.mastered)
    : (wasDeleted ? false : Boolean(existing?.mastered));
  const resolvedProf = resolvedMastered
    ? 100
    : (!existing || wasDeleted)
      ? 0
      : (existing.mastered && payload.mastered === false
        ? Math.min(80, existing.proficiency >= 100 ? 60 : existing.proficiency)
        : existing.proficiency);

  const nextEntry = sanitizeVocabEntry({
    word: key,
    phonetic: allowClear ? (payload.phonetic ?? '') : (payload.phonetic || (wasDeleted ? '' : existing?.phonetic) || builtIn?.phonetic || ''),
    meaning: allowClear ? (payload.meaning ?? '') : (payload.meaning || (wasDeleted ? '' : existing?.meaning) || builtIn?.meaning || ''),
    contextSentence: payload.contextSentence || (wasDeleted ? '' : existing?.contextSentence) || '',
    contextTranslation: payload.contextTranslation || (wasDeleted ? '' : existing?.contextTranslation) || '',
    tags: allowClear
      ? (payload.tags ?? '')
      : (wasDeleted ? (payload.tags || '') : mergeTags(existing?.tags || '', payload.tags || '')),
    mastered: resolvedMastered,
    encounters: wasDeleted ? 1 : Math.max(existing?.encounters || 0, payload.encounters || 0),
    proficiency: resolvedProf,
    reviewCount: wasDeleted ? 0 : (existing?.reviewCount || 0),
    lapseCount: wasDeleted ? 0 : (existing?.lapseCount || 0),
    easeFactor: wasDeleted ? 2.5 : (existing?.easeFactor || 2.5),
    intervalDays: wasDeleted ? 0 : (existing?.intervalDays || 0),
    nextReviewAt: resolvedMastered || wasDeleted ? 0 : (existing?.nextReviewAt || 0),
    lastReviewedAt: wasDeleted ? 0 : (existing?.lastReviewedAt || 0),
    videoId: payload.videoId || (wasDeleted ? '' : existing?.videoId) || '',
    videoTitle: payload.videoTitle || (wasDeleted ? '' : existing?.videoTitle) || '',
    videoTimestampMs: (payload.videoTimestampMs > 0 ? payload.videoTimestampMs : (wasDeleted ? 0 : existing?.videoTimestampMs || 0)),
    addedAt: (!existing || wasDeleted) ? now : existing.addedAt,
    updatedAt: now,
    deleted: false,
  }, now);

  state.vocabMap[key] = nextEntry;
  await saveVocabMap(state.vocabMap);
  await notifyAllExtensionViews();
  scheduleAutoSyncDebounced();
  return nextEntry;
}

async function handleDeleteWordLocked(word) {
  const state = await loadState();
  const key = normalizeWord(word);
  const existing = state.vocabMap[key];
  if (!existing || existing.deleted) return false;
  state.vocabMap[key] = { ...existing, deleted: true, updatedAt: Date.now() };
  await saveVocabMap(state.vocabMap);
  await notifyAllExtensionViews();
  scheduleAutoSyncDebounced();
  return true;
}

async function handleRecordEncountersLocked(headwords) {
  if (!Array.isArray(headwords) || headwords.length === 0) return;
  const state = await loadState();
  let changed = false;
  for (const raw of headwords) {
    const key = normalizeWord(raw);
    const e = state.vocabMap[key];
    if (e && !e.deleted) {
      state.vocabMap[key] = { ...e, encounters: (e.encounters || 0) + 1 };
      changed = true;
    }
  }
  if (changed) await saveVocabMap(state.vocabMap);
}

async function handleRecordWordStatsLocked({ text, videoId = '', videoTitle = '' }) {
  const state = await loadState();
  if (!state.config.word_stats_recording_enabled) return;
  const normalizedCue = String(text || '').replace(/\s+/g, ' ').trim();
  if (!normalizedCue) return;

  if (videoId !== lastRollingStatsVideoId) {
    lastRollingStatsVideoId = videoId;
    lastRollingStatsCue = '';
  }
  // Extract only newly grown suffix on rolling/karaoke captions so prefix words aren't counted 4-5x
  let deltaText = normalizedCue;
  if (
    lastRollingStatsCue.length >= 4 &&
    normalizedCue.length > lastRollingStatsCue.length &&
    normalizedCue.toLowerCase().startsWith(lastRollingStatsCue.toLowerCase())
  ) {
    deltaText = normalizedCue.slice(lastRollingStatsCue.length).trim();
  }
  lastRollingStatsCue = normalizedCue;

  const matches = deltaText.match(/[A-Za-z]{3,}(?:'[A-Za-z]+)?/g) || [];
  if (matches.length === 0) return;

  const ws = state.wordStats;
  const cueUnique = new Set();
  ws.youtubeTotalTokens = (ws.youtubeTotalTokens || 0) + matches.length;
  for (const raw of matches) {
    const lemma = primaryLemma(raw);
    if (!lemma || lemma.length < 3 || STOP_WORDS.has(lemma)) continue;
    ws.youtubeWordCounts[lemma] = (ws.youtubeWordCounts[lemma] || 0) + 1;
    cueUnique.add(lemma);
  }
  const cleanTitle = (videoTitle || videoId || '').trim();
  if (cleanTitle) {
    const existingIdx = ws.watchedVideos.findIndex((v) =>
      (videoId && v.videoId && v.videoId === videoId) || v.title === cleanTitle,
    );
    const now = Date.now();
    if (existingIdx >= 0) {
      const prev = ws.watchedVideos[existingIdx];
      ws.watchedVideos[existingIdx] = {
        ...(videoId || prev.videoId ? { videoId: videoId || prev.videoId } : {}),
        title: cleanTitle,
        totalTokens: (prev.totalTokens || 0) + matches.length,
        uniqueWords: Math.max(prev.uniqueWords || 0, cueUnique.size),
        lastWatchedAt: now,
      };
    } else {
      ws.watchedVideos.unshift({
        ...(videoId ? { videoId } : {}),
        title: cleanTitle,
        totalTokens: matches.length,
        uniqueWords: cueUnique.size,
        lastWatchedAt: now,
      });
    }
    ws.watchedVideos = ws.watchedVideos.slice(0, 100);
  }
  await saveWordStats(ws);
}

chrome.runtime.onMessage.addListener((msg, _sender, sendResponse) => {
  (async () => {
    switch (msg?.type) {
      case 'GET_STATE': {
        const state = await loadState();
        return { ok: true, state };
      }

      case 'SAVE_CONFIG': {
        const next = await withWriteLock(() =>
          saveConfig(msg.partial || {}, { touchSharedTimestamp: Boolean(msg.touchSharedTimestamp) }),
        );
        await notifyAllExtensionViews();
        if (msg.touchSharedTimestamp) scheduleAutoSyncDebounced();
        return { ok: true, config: next };
      }

      case 'UPSERT_WORD': {
        const entry = await withWriteLock(() => handleUpsertWordLocked(msg.payload || {}));
        return { ok: true, entry };
      }

      case 'DELETE_WORD': {
        const removed = await withWriteLock(() => handleDeleteWordLocked(msg.word));
        return { ok: true, removed };
      }

      case 'CLEAR_ALL_VOCAB': {
        const removed = await withWriteLock(async () => {
          const state = await loadState();
          const now = Date.now();
          let cnt = 0;
          for (const [k, e] of Object.entries(state.vocabMap)) {
            if (!e.deleted) {
              state.vocabMap[k] = { ...e, deleted: true, updatedAt: now };
              cnt++;
            }
          }
          await saveVocabMap(state.vocabMap);
          await notifyAllExtensionViews();
          scheduleAutoSyncDebounced();
          return cnt;
        });
        return { ok: true, removed };
      }

      case 'RECORD_REVIEW': {
        return withWriteLock(async () => {
          const state = await loadState();
          const key = normalizeWord(msg.word);
          const existing = state.vocabMap[key];
          if (!existing || existing.deleted) return { ok: false, error: '未找到词条' };
          const updated = applyReview(existing, msg.rating);
          state.vocabMap[key] = updated;
          await saveVocabMap(state.vocabMap);
          await notifyAllExtensionViews();
          scheduleAutoSyncDebounced();
          return { ok: true, entry: updated };
        });
      }

      case 'MERGE_VOCAB': {
        const enriched = await enrichEntriesFromBuiltIn(msg.entries || []);
        const stats = await withWriteLock(async () => {
          const state = await loadState();
          if (Array.isArray(msg.demoteMasteredWords)) {
            const now = Date.now();
            for (const rawW of msg.demoteMasteredWords) {
              const cur = state.vocabMap[normalizeWord(rawW)];
              if (cur && !cur.deleted && cur.mastered) {
                state.vocabMap[cur.word] = {
                  ...cur,
                  mastered: false,
                  proficiency: Math.min(60, cur.proficiency),
                  updatedAt: now,
                };
              }
            }
          }
          const res = mergeVocabMaps(state.vocabMap, enriched, {
            preferIncomingFieldsWhenBlankOnly: msg.preferIncomingFieldsWhenBlankOnly !== false,
          });
          if (msg.extras?.wordStats) {
            await saveWordStats(mergeWordStats(state.wordStats, msg.extras.wordStats));
          }
          if (msg.extras?.vocabTestHistory) {
            await saveTestHistory(mergeTestHistory(state.vocabTestHistory, msg.extras.vocabTestHistory));
          }
          await saveVocabMap(state.vocabMap);
          await notifyAllExtensionViews();
          scheduleAutoSyncDebounced();
          return res;
        });
        return { ok: true, stats };
      }

      case 'IMPORT_BUILTIN_PACK': {
        let pack = [];
        if (msg.packType === 'zhenjing') {
          const chSet = Array.isArray(msg.chapters) && msg.chapters.length > 0 ? new Set(msg.chapters) : null;
          pack = await buildZhenjingVocabPack(chSet);
        } else if (msg.packType === 'ielts') {
          pack = await buildIeltsVocabPack(msg.tierFilter || 'all');
        } else {
          pack = buildStarterVocabPack();
        }
        const stats = await withWriteLock(async () => {
          const state = await loadState();
          const res = mergeVocabMaps(state.vocabMap, pack, { preferIncomingFieldsWhenBlankOnly: true });
          await saveVocabMap(state.vocabMap);
          await notifyAllExtensionViews();
          scheduleAutoSyncDebounced();
          return res;
        });
        return { ok: true, stats };
      }

      case 'AUTO_FILL_MISSING': {
        // Pass 1: instant offline fill under lock
        let filled = await withWriteLock(async () => {
          const state = await loadState();
          const targets = sortActiveEntries(state.vocabMap).filter(needsAutoFill);
          let cnt = 0;
          for (const e of targets) {
            const hit = await lookupBuiltIn(e.word);
            if (hit && ((hit.meaning && !e.meaning) || (hit.phonetic && !e.phonetic))) {
              state.vocabMap[e.word] = {
                ...e,
                phonetic: e.phonetic || hit.phonetic || '',
                meaning: e.meaning || hit.meaning || '',
                updatedAt: Date.now(),
              };
              cnt++;
            }
          }
          if (cnt > 0) await saveVocabMap(state.vocabMap);
          return cnt;
        });

        // Pass 2: online lookup outside lock, then atomic per-item merge under lock
        const snap = await loadState();
        const remaining = sortActiveEntries(snap.vocabMap).filter(needsAutoFill).slice(0, 25);
        const onlineHits = [];
        for (const e of remaining) {
          const info = await lookupWordRich({ rawWord: e.word, savedEntry: e, config: snap.config }).catch(() => null);
          if (info && ((info.phonetic && !e.phonetic) || (info.chineseMeaning && !e.meaning))) {
            onlineHits.push({ word: e.word, phonetic: info.phonetic || '', meaning: info.chineseMeaning || '' });
          }
        }
        if (onlineHits.length > 0) {
          filled += await withWriteLock(async () => {
            const latest = await loadState();
            let cnt = 0;
            for (const hit of onlineHits) {
              const cur = latest.vocabMap[hit.word];
              if (!cur || cur.deleted) continue;
              const nextPh = cur.phonetic || hit.phonetic;
              const nextMean = cur.meaning || hit.meaning;
              if (nextPh !== cur.phonetic || nextMean !== cur.meaning) {
                latest.vocabMap[hit.word] = { ...cur, phonetic: nextPh, meaning: nextMean, updatedAt: Date.now() };
                cnt++;
              }
            }
            if (cnt > 0) await saveVocabMap(latest.vocabMap);
            return cnt;
          });
        }
        if (filled > 0) {
          await notifyAllExtensionViews();
          scheduleAutoSyncDebounced();
        }
        return { ok: true, filled };
      }

      case 'UPDATE_WORD_STATS': {
        const ws = await withWriteLock(async () => {
          const state = await loadState();
          const cur = state.wordStats;
          if (msg.action === 'TOGGLE_BUILTIN_SHOW') {
            const idx = cur.tvShows.findIndex((x) => x.id === msg.showId);
            if (idx >= 0) {
              cur.tvShows.splice(idx, 1);
            } else {
              const packs = await getBuiltinTvPacks();
              const pack = packs.get(msg.showId);
              if (pack) {
                cur.tvShows.unshift({
                  id: pack.id,
                  title: pack.title,
                  episodeCount: pack.episodeCount,
                  totalTokens: pack.totalTokens,
                  uniqueWordCount: pack.uniqueWordCount,
                  wordCounts: pack.wordCounts,
                  enabled: true,
                  addedAt: Date.now(),
                });
              }
            }
          } else if (msg.action === 'ADD_LOCAL_SHOWS') {
            for (const s of msg.shows || []) {
              if (s && s.uniqueWordCount > 0) cur.tvShows.unshift(s);
            }
          } else if (msg.action === 'REMOVE_SHOW') {
            cur.tvShows = cur.tvShows.filter((s) => s.id !== msg.showId);
          } else if (msg.action === 'CLEAR_YOUTUBE') {
            cur.youtubeWordCounts = {};
            cur.youtubeTotalTokens = 0;
            cur.watchedVideos = [];
          }
          await saveWordStats(cur);
          scheduleAutoSyncDebounced();
          return cur;
        });
        await notifyAllExtensionViews();
        return { ok: true, wordStats: ws };
      }

      case 'ADD_TEST_HISTORY': {
        const history = await withWriteLock(async () => {
          const state = await loadState();
          const merged = mergeTestHistory([msg.summary], state.vocabTestHistory);
          await saveTestHistory(merged);
          scheduleAutoSyncDebounced();
          return merged;
        });
        await notifyAllExtensionViews();
        return { ok: true, vocabTestHistory: history };
      }

      case 'GET_ZHENJING_CHAPTERS': {
        const chapters = await getZhenjingChapters();
        return { ok: true, chapters };
      }

      case 'RECORD_ENCOUNTERS': {
        await withWriteLock(() => handleRecordEncountersLocked(msg.headwords));
        return { ok: true };
      }

      case 'RECORD_WORD_STATS': {
        await withWriteLock(() => handleRecordWordStatsLocked(msg.payload || {}));
        return { ok: true };
      }

      case 'TRANSLATE_BATCH': {
        const state = await loadState();
        const translations = await translateBatch(msg.texts || [], state.config);
        return { ok: true, translations };
      }

      case 'TRANSLATE_SINGLE': {
        const state = await loadState();
        const translation = await translateText(msg.text || '', state.config);
        return { ok: true, translation };
      }

      case 'LOOKUP_WORD': {
        const state = await loadState();
        const savedEntry = findActiveWord(state.vocabMap, msg.rawWord);
        const result = await lookupWordRich({
          rawWord: msg.rawWord,
          contextSentence: msg.contextSentence || '',
          existingTranslation: msg.existingTranslation || '',
          savedEntry,
          config: state.config,
        });
        return { ok: true, result, savedEntry };
      }

      case 'EXPLAIN_IN_CONTEXT': {
        const state = await loadState();
        const explanation = await explainWordInContext({
          word: msg.word,
          sentence: msg.sentence,
          config: state.config,
        });
        return { ok: true, explanation };
      }

      case 'GOOGLE_SIGN_IN': {
        const res = await withWriteLock(() => signInGoogleOneTap());
        await notifyAllExtensionViews();
        triggerSilentAutoSync({ minIntervalMs: 0 }).catch(() => {});
        return { ok: true, ...res };
      }

      case 'GOOGLE_SIGN_OUT': {
        const res = await withWriteLock(() => signOutGoogle());
        await notifyAllExtensionViews();
        return { ok: true, ...res };
      }

      case 'CLOUD_SYNC': {
        const outcome = await withWriteLock(async () => {
          syncInFlight = true;
          try {
            return await runCloudSync(msg.mode || 'BIDIRECTIONAL_MERGE');
          } finally {
            syncInFlight = false;
          }
        });
        await notifyAllExtensionViews();
        return { ok: true, outcome };
      }

      case 'TRIGGER_AUTO_SYNC_IF_DUE': {
        const outcome = await triggerSilentAutoSync({
          minIntervalMs: typeof msg.minIntervalMs === 'number' ? msg.minIntervalMs : AUTO_SYNC_STARTUP_INTERVAL_MS,
        });
        return { ok: true, outcome };
      }

      case 'OPEN_DASHBOARD': {
        const url = chrome.runtime.getURL(`src/dashboard/dashboard.html${msg.hash || ''}`);
        await chrome.tabs.create({ url });
        return { ok: true };
      }

      case 'NOTIFY_TABS': {
        await notifyAllExtensionViews();
        return { ok: true };
      }

      default:
        return { ok: false, error: `Unknown message type: ${msg?.type}` };
    }
  })()
    .then(sendResponse)
    .catch((err) => sendResponse({ ok: false, error: err?.message || String(err) }));
  return true;
});
