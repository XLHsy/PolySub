/**
 * PolySub Chrome MV3 Background Service Worker.
 * Centralizes storage mutations, Google Auth + Drive/WebDAV/Gist sync, translation,
 * dictionary lookups, and broadcasts live state updates to open YouTube tabs.
 */

import { explainWordInContext, lookupWordRich, translateBatch, translateText } from '../shared/dictionary.js';
import { normalizeWord, primaryLemma } from '../shared/lemmatizer.js';
import {
  buildIeltsVocabPack,
  buildStarterVocabPack,
  buildZhenjingVocabPack,
  getZhenjingChapters,
  lookupBuiltIn,
  STOP_WORDS,
} from '../shared/lexicon.js';
import { applyReview } from '../shared/srs.js';
import { runCloudSync, signInGoogleOneTap, signOutGoogle } from '../shared/sync.js';
import {
  findActiveWord,
  loadState,
  mergeTags,
  mergeVocabMaps,
  saveConfig,
  saveVocabMap,
  saveWordStats,
  sanitizeVocabEntry,
} from '../shared/vocab-store.js';

async function notifyYouTubeTabs() {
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
}

async function handleUpsertWord(payload) {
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
      : (existing.mastered && payload.mastered === false ? Math.min(80, existing.proficiency >= 100 ? 60 : existing.proficiency) : existing.proficiency);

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
  await notifyYouTubeTabs();
  return nextEntry;
}

async function handleDeleteWord(word) {
  const state = await loadState();
  const key = normalizeWord(word);
  const existing = state.vocabMap[key];
  if (!existing || existing.deleted) return false;
  state.vocabMap[key] = { ...existing, deleted: true, updatedAt: Date.now() };
  await saveVocabMap(state.vocabMap);
  await notifyYouTubeTabs();
  return true;
}

async function handleRecordEncounters(headwords) {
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

async function handleRecordWordStats({ text, videoId = '', videoTitle = '' }) {
  const state = await loadState();
  if (!state.config.word_stats_recording_enabled) return;
  const matches = String(text || '').match(/[A-Za-z]{3,}(?:'[A-Za-z]+)?/g) || [];
  if (matches.length === 0) return;

  const ws = state.wordStats;
  ws.youtubeTotalTokens = (ws.youtubeTotalTokens || 0) + matches.length;
  for (const raw of matches) {
    const lemma = primaryLemma(raw);
    if (!lemma || lemma.length < 3 || STOP_WORDS.has(lemma)) continue;
    ws.youtubeWordCounts[lemma] = (ws.youtubeWordCounts[lemma] || 0) + 1;
  }
  if (videoId) {
    const existingIdx = ws.watchedVideos.findIndex((v) => v.videoId === videoId);
    const record = { videoId, title: videoTitle || videoId, lastWatchedAt: Date.now() };
    if (existingIdx >= 0) ws.watchedVideos[existingIdx] = record;
    else ws.watchedVideos.unshift(record);
    ws.watchedVideos = ws.watchedVideos.slice(0, 60);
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
        const next = await saveConfig(msg.partial || {}, { touchSharedTimestamp: Boolean(msg.touchSharedTimestamp) });
        await notifyYouTubeTabs();
        return { ok: true, config: next };
      }

      case 'UPSERT_WORD': {
        const entry = await handleUpsertWord(msg.payload || {});
        return { ok: true, entry };
      }

      case 'DELETE_WORD': {
        const removed = await handleDeleteWord(msg.word);
        return { ok: true, removed };
      }

      case 'CLEAR_ALL_VOCAB': {
        const state = await loadState();
        const now = Date.now();
        let removed = 0;
        for (const [k, e] of Object.entries(state.vocabMap)) {
          if (!e.deleted) {
            state.vocabMap[k] = { ...e, deleted: true, updatedAt: now };
            removed++;
          }
        }
        await saveVocabMap(state.vocabMap);
        await notifyYouTubeTabs();
        return { ok: true, removed };
      }

      case 'RECORD_REVIEW': {
        const state = await loadState();
        const key = normalizeWord(msg.word);
        const existing = state.vocabMap[key];
        if (!existing || existing.deleted) return { ok: false, error: '未找到词条' };
        const updated = applyReview(existing, msg.rating);
        state.vocabMap[key] = updated;
        await saveVocabMap(state.vocabMap);
        await notifyYouTubeTabs();
        return { ok: true, entry: updated };
      }

      case 'MERGE_VOCAB': {
        const state = await loadState();
        const stats = mergeVocabMaps(state.vocabMap, msg.entries || [], {
          preferIncomingFieldsWhenBlankOnly: msg.preferIncomingFieldsWhenBlankOnly !== false,
        });
        await saveVocabMap(state.vocabMap);
        await notifyYouTubeTabs();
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
        const state = await loadState();
        const stats = mergeVocabMaps(state.vocabMap, pack, { preferIncomingFieldsWhenBlankOnly: true });
        await saveVocabMap(state.vocabMap);
        await notifyYouTubeTabs();
        return { ok: true, stats };
      }

      case 'GET_ZHENJING_CHAPTERS': {
        const chapters = await getZhenjingChapters();
        return { ok: true, chapters };
      }

      case 'RECORD_ENCOUNTERS': {
        await handleRecordEncounters(msg.headwords);
        return { ok: true };
      }

      case 'RECORD_WORD_STATS': {
        await handleRecordWordStats(msg.payload || {});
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
        const res = await signInGoogleOneTap();
        return { ok: true, ...res };
      }

      case 'GOOGLE_SIGN_OUT': {
        const res = await signOutGoogle();
        return { ok: true, ...res };
      }

      case 'CLOUD_SYNC': {
        const outcome = await runCloudSync(msg.mode || 'BIDIRECTIONAL_MERGE');
        await notifyYouTubeTabs();
        return { ok: true, outcome };
      }

      case 'OPEN_DASHBOARD': {
        const url = chrome.runtime.getURL(`src/dashboard/dashboard.html${msg.hash || ''}`);
        await chrome.tabs.create({ url });
        return { ok: true };
      }

      case 'NOTIFY_TABS': {
        await notifyYouTubeTabs();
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
