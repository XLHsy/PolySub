import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import test from 'node:test';

import { analyzeSubtitleText, exportAnkiTsv, exportVocabCsv, parseVocabImport } from '../src/shared/importer.js';
import { candidates, normalizeWord, primaryLemma } from '../src/shared/lemmatizer.js';
import {
  parseLexiconTsv,
  parseSynonymsTsv,
  parseTvBundleJson,
  parseVocabTestBankTsv,
} from '../src/shared/lexicon.js';
import { applyReview, buildReviewQueue, previewIntervalLabel, Rating } from '../src/shared/srs.js';
import { buildSyncPayloadFromState, extractDriveFileIds, extractGistContent, isAutoSyncConfigured, parseOAuthHashToken } from '../src/shared/sync.js';
import {
  DEFAULT_CONFIG,
  exportSharedConfig,
  mergeSharedConfig,
  mergeTestHistory,
  mergeVocabMaps,
  mergeWordStats,
  needsAutoFill,
  normalizeConfigEnums,
  sortActiveEntries,
  videoJumpUrl,
} from '../src/shared/vocab-store.js';
import { AdaptiveVocabSession, TEST_MODES } from '../src/shared/vocab-test.js';

const ASSETS_DIR = resolve(import.meta.dirname, '..', 'assets');

test('lemmatizer handles irregulars, plurals, gerunds, and protected words', () => {
  assert.equal(primaryLemma('Children'), 'child');
  assert.equal(primaryLemma('mitigating'), 'mitigate');
  assert.equal(primaryLemma('criteria'), 'criterion');
  assert.equal(primaryLemma('studies'), 'study');
  assert.equal(primaryLemma('focus'), 'focus');
  assert.equal(primaryLemma('analysis'), 'analysis');
  assert.equal(normalizeWord("  “Resilient!” "), 'resilient');
  assert.ok(candidates('running').includes('run'));
  assert.ok(candidates('went').includes('go'));
});

test('SRS SM-2 progression and previewIntervalLabel match applyReview', () => {
  let e = {
    word: 'paradigm',
    mastered: false,
    proficiency: 0,
    reviewCount: 0,
    lapseCount: 0,
    easeFactor: 2.5,
    intervalDays: 0,
    nextReviewAt: 0,
    lastReviewedAt: 0,
  };
  assert.equal(previewIntervalLabel(e, Rating.AGAIN), '10分钟后');
  assert.equal(previewIntervalLabel(e, Rating.GOOD), '1天后');

  // Repeated GOOD reviews eventually reach auto-mastery and preview matches
  const now = 1_700_000_000_000;
  for (let i = 0; i < 6; i++) {
    const label = previewIntervalLabel(e, Rating.GOOD);
    const next = applyReview(e, Rating.GOOD, now + i * 86_400_000);
    if (next.mastered) {
      assert.equal(label, '自动掌握');
      assert.equal(next.proficiency, 100);
      assert.equal(next.nextReviewAt, 0);
      break;
    } else {
      assert.equal(label, `${next.intervalDays}天后`);
    }
    e = next;
  }
  assert.equal(e.mastered || applyReview(e, Rating.GOOD, now + 999_999_999).mastered, true);

  // Queue excludes mastered entries
  const q = buildReviewQueue([
    { word: 'a', mastered: true, deleted: false, proficiency: 100 },
    { word: 'b', mastered: false, deleted: false, proficiency: 10, nextReviewAt: 0 },
  ], 'DUE', { nowMs: now });
  assert.deepEqual(q.map((x) => x.word), ['b']);
});

test('shared Android assets parse cleanly with zero missing meanings/IPAs in Zhenjing', () => {
  const zjRaw = readFileSync(resolve(ASSETS_DIR, 'ielts_zhenjing.tsv'), 'utf8');
  const zjMap = parseLexiconTsv(zjRaw, '自然地理');
  assert.equal(zjMap.size, 3628);

  const chapters = new Set();
  for (const item of zjMap.values()) {
    if (!item.word.includes(' ')) {
      assert.ok(item.phonetic.length > 0, `missing phonetic for ${item.word}`);
    }
    assert.ok(item.meaning.length > 0, `missing meaning for ${item.word}`);
    chapters.add(item.tag);
  }
  assert.equal(chapters.size, 22);
  assert.equal(zjMap.keys().next().value, 'atmosphere');

  const ieltsRaw = readFileSync(resolve(ASSETS_DIR, 'ielts_vocab.tsv'), 'utf8');
  const ieltsMap = parseLexiconTsv(ieltsRaw);
  assert.ok(ieltsMap.size >= 3500);

  const synRaw = readFileSync(resolve(ASSETS_DIR, 'ielts_synonyms.tsv'), 'utf8');
  const { forward, reverse } = parseSynonymsTsv(synRaw);
  assert.ok(forward.size >= 50);
  assert.ok(reverse.size >= 100);

  const bankRaw = readFileSync(resolve(ASSETS_DIR, 'vocab_test_bank.tsv'), 'utf8');
  const bank = parseVocabTestBankTsv(bankRaw);
  assert.equal(bank.size, 6);

  const tvRaw = readFileSync(resolve(ASSETS_DIR, 'tv_packs_builtin.json'), 'utf8');
  const tvMap = parseTvBundleJson(tvRaw);
  assert.ok(tvMap.size >= 34, `expected >=34 shows, got ${tvMap.size}`);
});

test('vocab-store LWW merge matches Android behavior and preserves Zhenjing Ch.01→Ch.22 order', () => {
  const map = {};
  const t0 = 1_700_000_000_000;
  // Import Ch.01 word before Ch.22 word using same updatedAt and descending addedAt
  mergeVocabMaps(map, [
    { word: 'atmosphere', phonetic: '/ˈætməsfɪə/', meaning: 'n. 大气', tags: '雅思, 词汇真经, 自然地理', addedAt: t0, updatedAt: t0 },
    { word: 'zodiac', phonetic: '/ˈzəʊdiæk/', meaning: 'n. 黄道带', tags: '雅思, 词汇真经, 杂类词汇', addedAt: t0 - 1, updatedAt: t0 },
  ], { preferIncomingFieldsWhenBlankOnly: true, nowMs: t0 });

  const sorted = sortActiveEntries(map);
  assert.deepEqual(sorted.map((x) => x.word), ['atmosphere', 'zodiac']);

  // LWW sync preserves videoTimestampMs when remote has newer edit without timestamp
  map.atmosphere.videoId = 'dQw4w9WgXcQ';
  map.atmosphere.videoTimestampMs = 222_000;
  mergeVocabMaps(map, [
    { word: 'atmosphere', meaning: 'n. 大气；气氛', videoId: 'dQw4w9WgXcQ', videoTimestampMs: 0, updatedAt: t0 + 5000 },
  ], { preferIncomingFieldsWhenBlankOnly: false, nowMs: t0 + 5000 });
  assert.equal(map.atmosphere.videoTimestampMs, 222_000);
  assert.equal(videoJumpUrl(map.atmosphere), 'https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=222s');
  assert.equal(needsAutoFill(map.atmosphere), false);
});

test('importer/exporter round-trips CSV video_url &t=3m42s, full archive JSON, and SRT frequency', () => {
  const csv = [
    'word,phonetic,meaning,tags,mastered,video_url',
    'resilient,/rɪˈzɪliənt/,adj. 有韧性的,YouTube,true,https://www.youtube.com/watch?v=abc123XYZ01&t=3m42s',
  ].join('\n');
  const parsed = parseVocabImport(csv);
  assert.equal(parsed.entries.length, 1);
  assert.equal(parsed.entries[0].videoId, 'abc123XYZ01');
  assert.equal(parsed.entries[0].videoTimestampMs, 222_000);
  assert.equal(parsed.entries[0].mastered, true);

  const exportedCsv = exportVocabCsv(parsed.entries);
  assert.ok(exportedCsv.includes('https://www.youtube.com/watch?v=abc123XYZ01&t=222s'));
  const anki = exportAnkiTsv(parsed.entries);
  assert.ok(anki.includes('resilient  /rɪˈzɪliənt/\t'));

  const srt = `1\n00:00:01,000 --> 00:00:03,000\nThe paradigm shift was unprecedented.\n\n2\n00:00:04,000 --> 00:00:06,000\nParadigms shift constantly.\n`;
  const show = analyzeSubtitleText(srt, 'Test_Show.S01E01.srt');
  assert.equal(show.title, 'Test Show S01E01');
  assert.equal(show.wordCounts.paradigm, 2);
  assert.equal(show.wordCounts.unprecedented, 1);
});

test('adaptive 6-band vocab test runs 24 questions and produces valid diagnostic report', () => {
  const bankRaw = readFileSync(resolve(ASSETS_DIR, 'vocab_test_bank.tsv'), 'utf8');
  const bank = parseVocabTestBankTsv(bankRaw);
  const session = new AdaptiveVocabSession(TEST_MODES.QUICK, bank);

  let asked = 0;
  while (!session.isFinished()) {
    const q = session.nextQuestion();
    assert.ok(q);
    assert.equal(q.options.length, 4);
    // Simulate a Band 7 learner who knows bands 1-4 well
    const pick = q.target.band <= 4 ? q.correctIndex : -1;
    session.submitAnswer(pick);
    asked++;
  }
  assert.equal(asked, 24);
  const report = session.buildReport(1_700_000_000_000);
  assert.equal(report.totalQuestions, 24);
  assert.equal(report.bandStats.length, 6);
  assert.ok(report.estimatedVocabSize >= 3000 && report.estimatedVocabSize <= 14000);
  assert.ok(report.ieltsBandEstimate.startsWith('雅思'));
});

test('sync payload matches Android schemaVersion 1 and handles >1MB truncated Gist fallback', async () => {
  const state = {
    config: { ...DEFAULT_CONFIG, highlight_color: 'cyan', openai_api_key: 'sk-secret-must-not-sync', config_updated_at: 1000 },
    vocabMap: {
      mitigate: {
        word: 'mitigate', phonetic: '/ˈmɪtɪɡeɪt/', meaning: 'v. 缓解',
        contextSentence: '', contextTranslation: '', tags: '雅思',
        mastered: false, encounters: 2, proficiency: 28, reviewCount: 1,
        lapseCount: 0, easeFactor: 2.55, intervalDays: 1, nextReviewAt: 0,
        lastReviewedAt: 1000, videoId: '', videoTitle: '', videoTimestampMs: 0,
        addedAt: 1000, updatedAt: 1000, deleted: false,
      },
    },
    vocabTestHistory: [{ timestamp: 1000, estimatedVocabSize: 7500, totalQuestions: 24, correctCount: 18, ieltsBandEstimate: '雅思 7.0', cefrLevel: 'C1' }],
    wordStats: { youtubeTotalTokens: 120, youtubeWordCounts: { mitigate: 3 }, watchedVideos: [], tvShows: [] },
  };
  const payloadStr = buildSyncPayloadFromState(state);
  const parsed = JSON.parse(payloadStr);
  assert.equal(parsed.schemaVersion, 1);
  assert.equal(parsed.config.highlight_color, 'cyan');
  assert.equal('openai_api_key' in parsed.config, false);
  assert.equal('gist_token' in parsed.config, false);
  assert.equal(parsed.vocab.length, 1);
  assert.equal(parsed.vocabTestHistory.length, 1);
  assert.equal(parsed.wordStats.youtubeWordCounts.mitigate, 3);

  // Merge helpers
  const shared = exportSharedConfig(state.config);
  const mergedCfg = mergeSharedConfig({ ...DEFAULT_CONFIG, config_updated_at: 500 }, { ...shared, config_updated_at: 2000 });
  assert.equal(mergedCfg.highlight_color, 'cyan');
  const mergedHist = mergeTestHistory(state.vocabTestHistory, state.vocabTestHistory);
  assert.equal(mergedHist.length, 1);
  const mergedWs = mergeWordStats(state.wordStats, { youtubeTotalTokens: 200, youtubeWordCounts: { mitigate: 5, paradigm: 2 }, tvShows: [] });
  assert.equal(mergedWs.youtubeWordCounts.mitigate, 5);
  assert.equal(mergedWs.youtubeWordCounts.paradigm, 2);

  // Truncated >1MB Gist fallback
  let fetchedUrl = '';
  const content = await extractGistContent({
    files: {
      'polysub_sync.json': {
        truncated: true,
        content: '{"partial',
        raw_url: 'https://gist.githubusercontent.com/user/123/raw/polysub_sync.json',
      },
    },
  }, async (url) => {
    fetchedUrl = url;
    return payloadStr;
  });
  assert.equal(fetchedUrl, 'https://gist.githubusercontent.com/user/123/raw/polysub_sync.json');
  assert.equal(content, payloadStr);
});

test('v1.1.1 audit fixes: enum normalization, Drive duplicate-file extraction, wordStats addedAt/watchedVideos, and auto-sync readiness', () => {
  // 1. Legacy v1.1.0 Chrome UI enums normalize cleanly to Android/Overlay canonical enums
  const norm = normalizeConfigEnums({
    learning_mode: 'blind_listening',
    bilingual_order: 'translated_first',
  });
  assert.equal(norm.learning_mode, 'masked_translation');
  assert.equal(norm.bilingual_order, 'translation_first');
  assert.equal(normalizeConfigEnums({ learning_mode: 'bilingual_plain' }).learning_mode, 'classic_translate');

  // 2. Drive appDataFolder multi-file listing deduplicates in newest-first order
  const ids = extractDriveFileIds({
    files: [
      { id: 'newest_1', name: 'polysub_sync.json' },
      { id: 'older_dup_2', name: 'polysub_sync.json' },
      { id: 'newest_1', name: 'polysub_sync.json' },
    ],
  });
  assert.deepEqual(ids, ['newest_1', 'older_dup_2']);
  assert.deepEqual(extractDriveFileIds({}), []);

  // 3. wordStats aligns Android addedAt + legacy importedAt and merges watchedVideos
  const ws = mergeWordStats(
    {
      youtubeTotalTokens: 100,
      youtubeWordCounts: { paradigm: 2 },
      watchedVideos: [{ title: 'Talk A', totalTokens: 50, uniqueWords: 12, lastWatchedAt: 1000 }],
      tvShows: [{ id: 'dark', title: 'Dark', wordCounts: { cycle: 10 }, importedAt: 1000 }],
    },
    {
      youtubeTotalTokens: 150,
      youtubeWordCounts: { paradigm: 4 },
      watchedVideos: [
        { title: 'Talk A', totalTokens: 90, uniqueWords: 20, lastWatchedAt: 2000 },
        { title: 'Talk B', totalTokens: 40, uniqueWords: 8, lastWatchedAt: 3000 },
      ],
      tvShows: [{ id: 'dark', title: 'Dark (Updated)', wordCounts: { cycle: 25 }, addedAt: 2000 }],
    },
  );
  assert.equal(ws.watchedVideos.length, 2);
  assert.equal(ws.watchedVideos[0].title, 'Talk B');
  assert.equal(ws.watchedVideos[1].totalTokens, 90);
  assert.equal(ws.tvShows[0].title, 'Dark (Updated)');
  assert.equal(ws.tvShows[0].addedAt, 2000);

  // 4. Auto-sync readiness check
  assert.equal(isAutoSyncConfigured({ ...DEFAULT_CONFIG, auto_sync_enabled: true, google_account_email: '' }), false);
  assert.equal(isAutoSyncConfigured({ ...DEFAULT_CONFIG, auto_sync_enabled: true, google_account_email: 'u@gmail.com' }), true);
  assert.equal(isAutoSyncConfigured({ ...DEFAULT_CONFIG, auto_sync_enabled: false, google_account_email: 'u@gmail.com' }), false);

  // 5. Edge/Chromium launchWebAuthFlow hash token parsing
  const tok = parseOAuthHashToken('https://abcdef.chromiumapp.org/oauth2#access_token=ya29.test_tok&expires_in=3599&token_type=Bearer');
  assert.equal(tok.accessToken, 'ya29.test_tok');
  assert.equal(tok.expiresInSec, 3599);
  assert.throws(() => parseOAuthHashToken('https://abcdef.chromiumapp.org/oauth2#error=access_denied'));
});
