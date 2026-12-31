/**
 * Translation, offline/online dictionary lookup, and OpenAI contextual grammar analysis.
 */

import { candidates, normalizeWord, primaryLemma } from './lemmatizer.js';
import { lookupBuiltIn, lookupSynonymUpgradedFrom, lookupSynonymUpgrades } from './lexicon.js';

const translationCache = new Map();
const MAX_CACHE = 3000;

function cacheSet(key, val) {
  if (translationCache.size >= MAX_CACHE) {
    const firstKey = translationCache.keys().next().value;
    translationCache.delete(firstKey);
  }
  translationCache.set(key, val);
}

function normalizeGoogleLang(lang) {
  const l = String(lang || 'zh-Hans').trim();
  if (l === 'zh-Hans' || l === 'zh-CN') return 'zh-CN';
  if (l === 'zh-Hant' || l === 'zh-TW') return 'zh-TW';
  return l || 'zh-CN';
}

function normalizeMsLang(lang) {
  const l = String(lang || 'zh-Hans').trim();
  if (l === 'zh-CN') return 'zh-Hans';
  if (l === 'zh-TW') return 'zh-Hant';
  return l || 'zh-Hans';
}

export async function translateText(text, config = {}) {
  const clean = String(text || '').trim();
  if (!clean) return '';
  const target = normalizeGoogleLang(config.target_language);
  const provider = config.translator_provider || 'google';
  const cacheKey = `${provider}|${target}|${clean}`;
  if (translationCache.has(cacheKey)) return translationCache.get(cacheKey);

  let translated = '';
  if (provider === 'openai' && config.openai_api_key) {
    translated = await translateWithOpenAi(clean, target, config);
  } else if (provider === 'microsoft' && config.microsoft_api_key) {
    translated = (await translateBatchWithMicrosoft([clean], config.target_language, config))[0] || '';
  } else {
    translated = await translateWithGoogle(clean, target);
  }

  if (translated) cacheSet(cacheKey, translated);
  return translated;
}

export async function translateBatch(texts, config = {}) {
  const results = new Array(texts.length).fill('');
  const pending = [];
  const target = normalizeGoogleLang(config.target_language);
  const provider = config.translator_provider || 'google';

  texts.forEach((raw, idx) => {
    const clean = String(raw || '').trim();
    if (!clean) return;
    const key = `${provider}|${target}|${clean}`;
    if (translationCache.has(key)) {
      results[idx] = translationCache.get(key);
    } else {
      pending.push({ idx, text: clean, key });
    }
  });

  if (pending.length === 0) return results;

  // Batch up to 12 lines joined by unique separator for fast Google Translate
  const SEP = '\n[[[PS]]]\n';
  for (let i = 0; i < pending.length; i += 12) {
    const slice = pending.slice(i, i + 12);
    if (provider === 'openai' && config.openai_api_key) {
      await Promise.all(slice.map(async (item) => {
        try {
          const tr = await translateWithOpenAi(item.text, target, config);
          if (tr) {
            cacheSet(item.key, tr);
            results[item.idx] = tr;
          }
        } catch { /* fallback below */ }
      }));
      continue;
    }

    if (provider === 'microsoft' && config.microsoft_api_key) {
      try {
        const msOut = await translateBatchWithMicrosoft(slice.map((x) => x.text), config.target_language, config);
        if (msOut.length === slice.length) {
          slice.forEach((item, k) => {
            const val = (msOut[k] || '').trim();
            if (val) {
              cacheSet(item.key, val);
              results[item.idx] = val;
            }
          });
          continue;
        }
      } catch {
        // Fall through to Google Translate fallback
      }
    }

    try {
      const joined = slice.map((x) => x.text).join(SEP);
      const out = await translateWithGoogle(joined, target);
      const parts = out.split(/\s*\[\[\[PS\]\]\]\s*/);
      if (parts.length === slice.length) {
        slice.forEach((item, k) => {
          const val = (parts[k] || '').trim();
          if (val) {
            cacheSet(item.key, val);
            results[item.idx] = val;
          }
        });
        continue;
      }
    } catch {
      // Fallback per-line
    }

    await Promise.all(slice.map(async (item) => {
      try {
        const val = await translateWithGoogle(item.text, target);
        if (val) {
          cacheSet(item.key, val);
          results[item.idx] = val;
        }
      } catch { /* ignore individual failure */ }
    }));
  }
  return results;
}

async function translateWithGoogle(text, targetLang) {
  const url = `https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=${encodeURIComponent(targetLang)}&dt=t&q=${encodeURIComponent(text)}`;
  const resp = await fetch(url);
  if (!resp.ok) throw new Error(`Google Translate HTTP ${resp.status}`);
  const data = await resp.json();
  if (!Array.isArray(data?.[0])) return '';
  return data[0].map((seg) => (Array.isArray(seg) ? seg[0] || '' : '')).join('').trim();
}

async function translateBatchWithMicrosoft(texts, rawTargetLang, config) {
  const baseEndpoint = (config.microsoft_endpoint || 'https://api.cognitive.microsofttranslator.com/translate').trim();
  const u = new URL(baseEndpoint);
  if (!u.searchParams.get('api-version')) u.searchParams.set('api-version', '3.0');
  u.searchParams.set('to', normalizeMsLang(rawTargetLang));
  const headers = {
    'Ocp-Apim-Subscription-Key': config.microsoft_api_key.trim(),
    'Content-Type': 'application/json; charset=UTF-8',
  };
  if ((config.microsoft_region || '').trim()) {
    headers['Ocp-Apim-Subscription-Region'] = config.microsoft_region.trim();
  }
  const resp = await fetch(u.toString(), {
    method: 'POST',
    headers,
    body: JSON.stringify(texts.map((t) => ({ Text: t }))),
  });
  if (!resp.ok) throw new Error(`Microsoft Translator HTTP ${resp.status}`);
  const arr = await resp.json();
  if (!Array.isArray(arr)) return [];
  return arr.map((item) => String(item?.translations?.[0]?.text || '').trim());
}

async function translateWithOpenAi(text, targetLang, config) {
  const endpoint = (config.openai_endpoint || 'https://api.openai.com/v1/chat/completions').trim();
  const model = (config.openai_model || 'gpt-4o-mini').trim();
  const resp = await fetch(endpoint, {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${config.openai_api_key.trim()}`,
      'Content-Type': 'application/json',
    },
    body: JSON.stringify({
      model,
      temperature: 0.2,
      messages: [
        { role: 'system', content: 'You are a concise subtitle translator. Output only the translation with no notes.' },
        { role: 'user', content: `Translate to ${targetLang}:\n\n${text}` },
      ],
    }),
  });
  if (!resp.ok) throw new Error(`OpenAI HTTP ${resp.status}`);
  const data = await resp.json();
  return String(data?.choices?.[0]?.message?.content || '').trim();
}

async function fetchFreeDictionary(word) {
  try {
    const resp = await fetch(`https://api.dictionaryapi.dev/api/v2/entries/en/${encodeURIComponent(word)}`);
    if (!resp.ok) return null;
    const arr = await resp.json();
    if (!Array.isArray(arr) || arr.length === 0) return null;
    const first = arr[0];
    let phonetic = String(first.phonetic || '').trim();
    let audioUrl = '';
    for (const ph of first.phonetics || []) {
      if (!phonetic && ph.text) phonetic = String(ph.text).trim();
      if (!audioUrl && typeof ph.audio === 'string' && ph.audio.startsWith('http')) {
        audioUrl = ph.audio;
      }
    }
    const definitions = [];
    for (const m of first.meanings || []) {
      const pos = String(m.partOfSpeech || '').trim();
      for (const d of (m.definitions || []).slice(0, 2)) {
        if (d.definition && definitions.length < 4) {
          definitions.push(pos ? `[${pos}] ${d.definition}` : d.definition);
        }
      }
    }
    return { phonetic, audioUrl, definitions };
  } catch {
    return null;
  }
}

export async function lookupWordRich({ rawWord, contextSentence = '', existingTranslation = '', savedEntry = null, config = {} }) {
  const cleaned = normalizeWord(rawWord);
  if (!cleaned) return null;
  const candidateLemma = primaryLemma(cleaned);
  const altCands = Array.from(new Set([candidateLemma, ...candidates(cleaned).slice(0, 2), cleaned])).filter(Boolean);

  const preBuiltIn = (await lookupBuiltIn(candidateLemma)) || (await lookupBuiltIn(cleaned));

  const [dictHit, wordTrans, sentTrans] = await Promise.all([
    (async () => {
      for (const c of altCands) {
        if (c.includes(' ')) continue;
        const info = await fetchFreeDictionary(c);
        if (info) return { lemma: c, info };
      }
      return null;
    })(),
    (!savedEntry?.meaning && !preBuiltIn?.meaning)
      ? translateText(candidateLemma, config).catch(() => '')
      : Promise.resolve(''),
    (!existingTranslation && contextSentence)
      ? translateText(contextSentence, config).catch(() => '')
      : Promise.resolve(existingTranslation),
  ]);

  const lemma = savedEntry?.word || dictHit?.lemma || candidateLemma;
  const builtIn = (await lookupBuiltIn(lemma)) || preBuiltIn;
  const upgrades = (await lookupSynonymUpgrades(lemma)) || (await lookupSynonymUpgrades(cleaned));
  const upgradedFrom = (await lookupSynonymUpgradedFrom(lemma)).length > 0
    ? await lookupSynonymUpgradedFrom(lemma)
    : await lookupSynonymUpgradedFrom(cleaned);

  return {
    tappedWord: cleaned,
    lemma,
    phonetic: savedEntry?.phonetic || dictHit?.info?.phonetic || builtIn?.phonetic || '',
    audioUrl: dictHit?.info?.audioUrl || '',
    chineseMeaning: savedEntry?.meaning || builtIn?.meaning || wordTrans || '',
    englishDefinitions: dictHit?.info?.definitions || [],
    contextSentence,
    contextTranslation: existingTranslation || sentTrans || '',
    upgrades,
    upgradedFrom,
  };
}

export async function explainWordInContext({ word, sentence, config = {} }) {
  if (config.openai_api_key) {
    const endpoint = (config.openai_endpoint || 'https://api.openai.com/v1/chat/completions').trim();
    const model = (config.openai_model || 'gpt-4o-mini').trim();
    const resp = await fetch(endpoint, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${config.openai_api_key.trim()}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({
        model,
        temperature: 0.3,
        messages: [
          { role: 'system', content: '你是一位地道、简明的英语精听与词汇教练。请直接给出解释，不要多余寒暄。' },
          { role: 'user', content: `用简明中文（不超过90字）解释单词 "${word}" 在下面这句英文台词中的具体含义、词性与地道搭配用法：\n"${sentence}"` },
        ],
      }),
    });
    if (!resp.ok) throw new Error(`OpenAI HTTP ${resp.status}`);
    const data = await resp.json();
    return String(data?.choices?.[0]?.message?.content || '').trim();
  }

  const [wTr, sTr] = await Promise.all([
    translateText(word, config).catch(() => ''),
    sentence ? translateText(sentence, config).catch(() => '') : Promise.resolve(''),
  ]);
  return `【词义】${wTr || '暂未获取'}\n${sTr ? `【整句】${sTr}\n` : ''}（提示：在设置中填入 OpenAI 兼容 API Key 可解锁大模型深度语法与语境拆解）`;
}
