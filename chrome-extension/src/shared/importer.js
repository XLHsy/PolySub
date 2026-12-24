/**
 * Multi-format vocabulary importer/exporter & subtitle corpus analyzer
 * matching Android `UniversalVocabImporter.kt` and `SubtitleCorpusAnalyzer.kt`.
 */

import { normalizeWord, primaryLemma } from './lemmatizer.js';
import { STOP_WORDS } from './lexicon.js';
import { proficiencyLabel } from './srs.js';
import { sanitizeVocabEntry, videoJumpUrl } from './vocab-store.js';

export function extractYouTubeVideoId(raw) {
  const s = String(raw || '').trim();
  if (!s) return '';
  if (/^[A-Za-z0-9_-]{11}$/.test(s)) return s;
  const m = s.match(/(?:[?&]v=|youtu\.be\/|\/shorts\/|\/embed\/|\/vi(?:_webp)?\/)([A-Za-z0-9_-]{11})/);
  return m ? m[1] : '';
}

export function parseYouTubeTimestampMs(url) {
  const m = String(url || '').match(/[?&#](?:t|start)=([0-9hms]+)/i);
  if (!m) return 0;
  const raw = m[1];
  if (/^\d+$/.test(raw)) return Number(raw) * 1000;
  let totalSec = 0;
  const h = raw.match(/(\d+)h/i);
  const min = raw.match(/(\d+)m/i);
  const sec = raw.match(/(\d+)s/i);
  if (h) totalSec += Number(h[1]) * 3600;
  if (min) totalSec += Number(min[1]) * 60;
  if (sec) totalSec += Number(sec[1]);
  return totalSec * 1000;
}

function parseCsvRow(line) {
  const out = [];
  let cur = '';
  let inQuotes = false;
  for (let i = 0; i < line.length; i++) {
    const ch = line[i];
    if (inQuotes) {
      if (ch === '"' && line[i + 1] === '"') {
        cur += '"';
        i++;
      } else if (ch === '"') {
        inQuotes = false;
      } else {
        cur += ch;
      }
    } else if (ch === '"') {
      inQuotes = true;
    } else if (ch === ',') {
      out.push(cur);
      cur = '';
    } else {
      cur += ch;
    }
  }
  out.push(cur);
  return out;
}

export function parseVocabImport(rawText, { fileNameHint = '', defaultTag = '' } = {}) {
  const text = String(rawText || '').replace(/^\uFEFF/, '').trim();
  if (!text) return { detectedFormat: '空内容', entries: [], extras: null };

  // 1. JSON (PolySub full archive, sync payload, or array of entries)
  if (text.startsWith('{') || text.startsWith('[')) {
    try {
      const parsed = JSON.parse(text);
      const list = Array.isArray(parsed)
        ? parsed
        : Array.isArray(parsed.vocab)
          ? parsed.vocab
          : Array.isArray(parsed.entries)
            ? parsed.entries
            : [];
      const entries = list.map((e) => sanitizeVocabEntry(e)).filter(Boolean);
      const extras = !Array.isArray(parsed) && (parsed.wordStats || parsed.vocabTestHistory)
        ? { wordStats: parsed.wordStats || null, vocabTestHistory: parsed.vocabTestHistory || null }
        : null;
      if (entries.length > 0 || extras) {
        return { detectedFormat: extras ? 'PolySub 完整学习档案 JSON' : 'JSON 词表', entries, extras };
      }
    } catch {
      // Fall through to other formats
    }
  }

  // 2. Youdao / Eudic XML
  if (text.includes('<item>') && text.includes('<word>')) {
    const entries = [];
    const itemRegex = /<item>([\s\S]*?)<\/item>/gi;
    let m;
    while ((m = itemRegex.exec(text)) !== null) {
      const block = m[1];
      const getTag = (tag) => {
        const tm = block.match(new RegExp(`<${tag}>(?:<!\\[CDATA\\[)?([\\s\\S]*?)(?:\\]\\]>)?<\\/${tag}>`, 'i'));
        return tm ? tm[1].trim() : '';
      };
      const w = normalizeWord(getTag('word'));
      if (!w) continue;
      entries.push(sanitizeVocabEntry({
        word: w,
        phonetic: getTag('phonetic'),
        meaning: getTag('trans'),
        tags: getTag('tags') || defaultTag || 'XML导入',
      }));
    }
    if (entries.length > 0) {
      return { detectedFormat: '有道/欧路 XML', entries: entries.filter(Boolean), extras: null };
    }
  }

  const lines = text.split(/\r?\n/).map((l) => l.trim()).filter(Boolean);
  if (lines.length === 0) return { detectedFormat: '空内容', entries: [], extras: null };

  // 3. CSV / TSV table
  const isTsv = lines[0].includes('\t');
  const isCsv = !isTsv && lines[0].includes(',') && /word|单词|spelling/i.test(lines[0]);
  if (isTsv || isCsv) {
    const splitFn = isTsv ? (l) => l.split('\t') : parseCsvRow;
    const header = splitFn(lines[0]).map((h) => h.trim().toLowerCase());
    const hasHeader = header.some((h) => ['word', '单词', 'term', 'front', 'spelling'].includes(h));
    const startIdx = hasHeader ? 1 : 0;
    const idxOf = (...names) => header.findIndex((h) => names.includes(h));
    const iWord = hasHeader ? Math.max(0, idxOf('word', '单词', 'term', 'front', 'spelling')) : 0;
    const iPhon = hasHeader ? idxOf('phonetic', 'ipa', '音标') : -1;
    const iMean = hasHeader ? idxOf('meaning', 'definition', 'trans', 'back', '释义') : 1;
    const iCtx = hasHeader ? idxOf('context_sentence', 'context', 'sentence', '例句') : -1;
    const iCtxTr = hasHeader ? idxOf('context_translation', '例句翻译') : -1;
    const iTags = hasHeader ? idxOf('tags', 'tag', '标签') : -1;
    const iProf = hasHeader ? idxOf('proficiency', '熟练度') : -1;
    const iMaster = hasHeader ? idxOf('mastered', '已掌握') : -1;
    const iEnc = hasHeader ? idxOf('encounters', '偶遇') : -1;
    const iRev = hasHeader ? idxOf('review_count', '复习次数') : -1;
    const iInt = hasHeader ? idxOf('interval_days') : -1;
    const iNext = hasHeader ? idxOf('next_review_at') : -1;
    const iVidId = hasHeader ? idxOf('video_id') : -1;
    const iVidTitle = hasHeader ? idxOf('video_title') : -1;
    const iVidTs = hasHeader ? idxOf('video_timestamp_ms') : -1;
    const iVidUrl = hasHeader ? idxOf('video_url', 'url') : -1;

    const entries = [];
    for (let i = startIdx; i < lines.length; i++) {
      const cols = splitFn(lines[i]);
      const w = normalizeWord(cols[iWord] || '');
      if (!w || !/[a-z]/i.test(w)) continue;
      const vidUrl = iVidUrl >= 0 ? (cols[iVidUrl] || '').trim() : '';
      const vidId = (iVidId >= 0 ? (cols[iVidId] || '').trim() : '') || extractYouTubeVideoId(vidUrl);
      const vidTs = (iVidTs >= 0 ? Number(cols[iVidTs]) || 0 : 0) || parseYouTubeTimestampMs(vidUrl);
      const rawMaster = iMaster >= 0 ? String(cols[iMaster] || '').trim().toLowerCase() : '';
      entries.push(sanitizeVocabEntry({
        word: w,
        phonetic: iPhon >= 0 ? (cols[iPhon] || '').trim() : '',
        meaning: iMean >= 0 ? (cols[iMean] || '').trim() : '',
        contextSentence: iCtx >= 0 ? (cols[iCtx] || '').trim() : '',
        contextTranslation: iCtxTr >= 0 ? (cols[iCtxTr] || '').trim() : '',
        tags: (iTags >= 0 ? (cols[iTags] || '').trim() : '') || defaultTag,
        proficiency: iProf >= 0 ? Number(cols[iProf]) || 0 : 0,
        mastered: rawMaster === 'true' || rawMaster === '1' || rawMaster === 'yes' || rawMaster === '是',
        encounters: iEnc >= 0 ? Number(cols[iEnc]) || 0 : 0,
        reviewCount: iRev >= 0 ? Number(cols[iRev]) || 0 : 0,
        intervalDays: iInt >= 0 ? Number(cols[iInt]) || 0 : 0,
        nextReviewAt: iNext >= 0 ? Number(cols[iNext]) || 0 : 0,
        videoId: vidId,
        videoTitle: iVidTitle >= 0 ? (cols[iVidTitle] || '').trim() : '',
        videoTimestampMs: vidTs,
      }));
    }
    if (entries.length > 0) {
      return { detectedFormat: isTsv ? 'TSV / Anki 词表' : 'CSV 词表', entries: entries.filter(Boolean), extras: null };
    }
  }

  // 4. Plain word list or English paragraph extraction
  const seen = new Set();
  const entries = [];
  const looksLikeList = lines.length > 1 && lines.every((l) => l.split(/\s+/).length <= 12);
  if (looksLikeList) {
    for (const line of lines) {
      const m = line.match(/^([A-Za-z][A-Za-z' -]{0,36}?)(?:\s+([/\[][^/\]\n]+[/\]])|\s*[-:：|]\s*(.+)|\s+([\u4e00-\u9fff].+))?$/);
      if (m) {
        const w = normalizeWord(m[1]);
        if (w && !seen.has(w)) {
          seen.add(w);
          entries.push(sanitizeVocabEntry({
            word: w,
            phonetic: (m[2] || '').trim(),
            meaning: (m[3] || m[4] || '').trim(),
            tags: defaultTag,
          }));
        }
      }
    }
    if (entries.length > 0) {
      return { detectedFormat: '纯文本单词列表', entries: entries.filter(Boolean), extras: null };
    }
  }

  // Fallback: extract unique content words from English article
  const tokens = text.match(/[A-Za-z]{3,}/g) || [];
  for (const tok of tokens) {
    const lemma = primaryLemma(tok);
    if (!lemma || lemma.length < 3 || STOP_WORDS.has(lemma) || seen.has(lemma)) continue;
    seen.add(lemma);
    entries.push(sanitizeVocabEntry({ word: lemma, tags: defaultTag || (fileNameHint ? fileNameHint.replace(/\.[^.]+$/, '') : '文章提取') }));
    if (entries.length >= 2000) break;
  }
  return { detectedFormat: '英文段落提词', entries: entries.filter(Boolean), extras: null };
}

function csvEsc(val) {
  const s = String(val ?? '');
  return /[",\r\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s;
}

export function exportVocabCsv(entries) {
  const header = 'word,phonetic,meaning,context_sentence,context_translation,tags,proficiency,mastered,encounters,review_count,interval_days,next_review_at,video_id,video_title,video_timestamp_ms,video_url';
  const rows = entries.map((e) => [
    e.word, e.phonetic, e.meaning, e.contextSentence, e.contextTranslation, e.tags,
    e.mastered ? 100 : (e.proficiency || 0), Boolean(e.mastered), e.encounters || 0,
    e.reviewCount || 0, e.intervalDays || 0, e.nextReviewAt || 0,
    e.videoId || '', e.videoTitle || '', e.videoTimestampMs || 0, videoJumpUrl(e),
  ].map(csvEsc).join(','));
  return [header, ...rows].join('\n');
}

export function exportAnkiTsv(entries) {
  return entries.map((e) => {
    const front = e.phonetic ? `${e.word}  ${e.phonetic}` : e.word;
    const back = [
      e.meaning || '',
      e.contextSentence ? `<br><small>${e.contextSentence}</small>` : '',
      e.contextTranslation ? `<br><small>${e.contextTranslation}</small>` : '',
      `<br><small>[${proficiencyLabel(e)}]</small>`,
    ].join('');
    const tags = (e.tags || '').replace(/[,，]+/g, ' ').trim();
    return `${front}\t${back}\t${tags}`.replace(/\r?\n/g, ' ');
  }).join('\n');
}

export function analyzeSubtitleText(rawText, fileName = 'Imported Show') {
  let text = String(rawText || '');
  // Strip SRT/VTT timestamps, sequence numbers, ASS tags, HTML tags
  text = text
    .replace(/^\uFEFF/, '')
    .replace(/^WEBVTT.*$/gim, '')
    .replace(/^\d+\s*$/gm, '')
    .replace(/\d{1,2}:\d{2}:\d{2}[.,]\d{1,3}\s*-->\s*\d{1,2}:\d{2}:\d{2}[.,]\d{1,3}.*$/gm, '')
    .replace(/^Dialogue:\s*[^,]*,[^,]*,[^,]*,[^,]*,[^,]*,[^,]*,[^,]*,[^,]*,[^,]*,/gm, '')
    .replace(/\{[^}]*\}/g, ' ')
    .replace(/<[^>]+>/g, ' ')
    .replace(/\\[nNh]/g, ' ');

  const counts = {};
  let totalTokens = 0;
  const matches = text.match(/[A-Za-z]{3,}(?:'[A-Za-z]+)?/g) || [];
  for (const raw of matches) {
    totalTokens++;
    const lemma = primaryLemma(raw);
    if (!lemma || lemma.length < 3 || STOP_WORDS.has(lemma)) continue;
    counts[lemma] = (counts[lemma] || 0) + 1;
  }

  const title = String(fileName || 'Imported Show')
    .replace(/\.[^.]+$/, '')
    .replace(/[._-]+/g, ' ')
    .trim() || 'Imported Show';

  return {
    id: `local_${Date.now()}`,
    title,
    episodeCount: 1,
    totalTokens,
    uniqueWordCount: Object.keys(counts).length,
    wordCounts: counts,
    enabled: true,
    importedAt: Date.now(),
  };
}
