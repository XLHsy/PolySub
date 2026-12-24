/**
 * Built-in lexicon loader (single-source-of-truth assets shared with Android PolySub):
 * - 《雅思词汇真经》 3,628 words across 22 thematic chapters (`assets/ielts_zhenjing.tsv`)
 * - Graded IELTS 3,575 words (`assets/ielts_vocab.tsv`)
 * - IELTS Band 7+ synonym upgrades (`assets/ielts_synonyms.tsv`)
 * - 6-Band adaptive vocab test bank (`assets/vocab_test_bank.tsv`)
 * - 34 TV show script word-frequency packs (`assets/tv_packs_builtin.json`)
 */

import { candidates, normalizeWord } from './lemmatizer.js';

export const STOP_WORDS = new Set([
  'a', 'an', 'the', 'and', 'or', 'but', 'if', 'so', 'as', 'at', 'by', 'for', 'from', 'in',
  'into', 'of', 'on', 'onto', 'out', 'over', 'to', 'up', 'with', 'about', 'after', 'before',
  'between', 'under', 'again', 'there', 'here', 'when', 'where', 'why', 'how', 'all', 'any',
  'both', 'each', 'few', 'more', 'most', 'other', 'some', 'such', 'no', 'nor', 'not', 'only',
  'own', 'same', 'than', 'too', 'very', 'can', 'will', 'just', 'should', 'now', 'i', 'you',
  'he', 'she', 'it', 'we', 'they', 'me', 'him', 'her', 'us', 'them', 'my', 'your', 'his',
  'its', 'our', 'their', 'this', 'that', 'these', 'those', 'am', 'is', 'are', 'was', 'were',
  'be', 'been', 'being', 'have', 'has', 'had', 'do', 'does', 'did', 'done', 'would', 'could',
  'might', 'must', 'shall', 'may', 'what', 'which', 'who', 'whom', 'whose', 'because', 'while',
  'until', 'also', 'back', 'even', 'still', 'way', 'well', 'new', 'good', 'first', 'last',
  'long', 'great', 'little', 'old', 'right', 'big', 'high', 'small', 'large', 'next', 'early',
  'young', 'work', 'know', 'take', 'see', 'come', 'think', 'look', 'want', 'give', 'use',
  'find', 'tell', 'ask', 'seem', 'feel', 'try', 'leave', 'call', 'make', 'go', 'get', 'say',
  'time', 'year', 'people', 'day', 'man', 'thing', 'woman', 'life', 'child', 'world', 'hand',
  'part', 'place', 'week', 'case', 'point', 'number', 'group', 'home', 'water', 'room', 'area',
  'money', 'story', 'fact', 'month', 'lot', 'study', 'book', 'eye', 'job', 'word', 'side',
  'kind', 'head', 'house', 'friend', 'hour', 'game', 'line', 'end', 'city', 'name', 'team',
  'minute', 'idea', 'kid', 'body', 'parent', 'face', 'level', 'door', 'health', 'person',
  'art', 'war', 'party', 'result', 'change', 'morning', 'reason', 'girl', 'guy', 'moment',
  'air', 'teacher', 'force', 'really', 'actually', 'literally', 'basically', 'like', 'going',
  'gonna', 'wanna', 'gotta', 'yeah', 'okay', 'alright', 'then', 'else', 'maybe', 'please',
  'thank', 'thanks', 'sorry', 'hey', 'whoa', 'anyway', 'whatever', 'without',
  'myself', 'yourself', 'himself', 'herself', 'ourselves', 'themselves',
  'something', 'nothing', 'everything', 'anything', 'someone', 'everyone', 'anyone',
  'somebody', 'everybody', 'anybody', 'nobody', 'today', 'video', 'youtube',
]);

export const STARTER_ENTRIES = [
  { word: 'unprecedented', phonetic: '/ʌnˈpresɪdentɪd/', meaning: 'adj. 史无前例的；空前的', tag: '雅思高频' },
  { word: 'resilient', phonetic: '/rɪˈzɪliənt/', meaning: 'adj. 有韧性的；能迅速恢复的', tag: '雅思高频' },
  { word: 'ubiquitous', phonetic: '/juːˈbɪkwɪtəs/', meaning: 'adj. 无处不在的；普遍存在的', tag: '学术科技' },
  { word: 'paradigm', phonetic: '/ˈpærədaɪm/', meaning: 'n. 范式；典范；思维模式', tag: '学术科技' },
  { word: 'mitigate', phonetic: '/ˈmɪtɪɡeɪt/', meaning: 'v. 缓解；减轻；缓和', tag: '雅思高频' },
  { word: 'inevitable', phonetic: '/ɪnˈevɪtəbl/', meaning: 'adj. 不可避免的；必然发生的', tag: '核心高频' },
  { word: 'subtle', phonetic: '/ˈsʌtl/', meaning: 'adj. 微妙的；精细的；不易察觉的', tag: '核心高频' },
  { word: 'compelling', phonetic: '/kəmˈpelɪŋ/', meaning: 'adj. 引人入胜的；极具说服力的', tag: '核心高频' },
  { word: 'ambiguous', phonetic: '/æmˈbɪɡjuəs/', meaning: 'adj. 模棱两可的；含糊不清的', tag: '雅思高频' },
  { word: 'pragmatic', phonetic: '/præɡˈmætɪk/', meaning: 'adj. 务实的；实用主义的', tag: '雅思高频' },
  { word: 'leverage', phonetic: '/ˈlevərɪdʒ/', meaning: 'v./n. 充分利用；杠杆作用', tag: '商业科技' },
  { word: 'bottleneck', phonetic: '/ˈbɒtlnek/', meaning: 'n. 瓶颈；阻碍进展的环节', tag: '商业科技' },
  { word: 'trade-off', phonetic: '/ˈtreɪd ɒf/', meaning: 'n. 权衡；取舍；折中', tag: '商业科技' },
  { word: 'intuitive', phonetic: '/ɪnˈtjuːɪtɪv/', meaning: 'adj. 直观的；凭直觉的；易上手的', tag: '商业科技' },
  { word: 'scalable', phonetic: '/ˈskeɪləbl/', meaning: 'adj. 可扩展的；可规模化的', tag: '商业科技' },
  { word: 'obsolete', phonetic: '/ˈɒbsəliːt/', meaning: 'adj. 过时的；被淘汰的', tag: '学术科技' },
  { word: 'profound', phonetic: '/prəˈfaʊnd/', meaning: 'adj. 深远的；深刻的', tag: '核心高频' },
  { word: 'crucial', phonetic: '/ˈkruːʃl/', meaning: 'adj. 至关重要的；决定性的', tag: '核心高频' },
  { word: 'skeptical', phonetic: '/ˈskeptɪkl/', meaning: 'adj. 持怀疑态度的', tag: '核心高频' },
  { word: 'nuance', phonetic: '/ˈnjuːɑːns/', meaning: 'n. 细微差别；微妙之处', tag: '雅思高频' },
  { word: 'elaborate', phonetic: '/ɪˈlæbərət/', meaning: 'v. 详细阐述；adj. 精心制作的', tag: '雅思高频' },
  { word: 'counterintuitive', phonetic: '/ˌkaʊntərɪnˈtjuːɪtɪv/', meaning: 'adj. 反直觉的；与常理相悖的', tag: '学术科技' },
  { word: 'deteriorate', phonetic: '/dɪˈtɪəriəreɪt/', meaning: 'v. 恶化；退化；变坏', tag: '雅思高频' },
  { word: 'fluctuate', phonetic: '/ˈflʌktʃueɪt/', meaning: 'v. 波动；起伏不定', tag: '雅思高频' },
  { word: 'incentive', phonetic: '/ɪnˈsentɪv/', meaning: 'n. 激励；诱因；动机', tag: '商业科技' },
  { word: 'controversial', phonetic: '/ˌkɒntrəˈvɜːʃl/', meaning: 'adj. 有争议的；引起争论的', tag: '核心高频' },
  { word: 'vulnerable', phonetic: '/ˈvʌlnərəbl/', meaning: 'adj. 脆弱的；易受攻击的', tag: '核心高频' },
  { word: 'cognitive', phonetic: '/ˈkɒɡnətɪv/', meaning: 'adj. 认知的；认识能力的', tag: '学术科技' },
  { word: 'empirical', phonetic: '/ɪmˈpɪrɪkl/', meaning: 'adj. 实证的；以经验为依据的', tag: '学术科技' },
  { word: 'arbitrary', phonetic: '/ˈɑːbɪtrəri/', meaning: 'adj. 任意的；武断的', tag: '学术科技' },
  { word: 'substantiate', phonetic: '/səbˈstænʃieɪt/', meaning: 'v. 证实；用事实支持', tag: '雅思高频' },
  { word: 'exacerbate', phonetic: '/ɪɡˈzæsəbeɪt/', meaning: 'v. 加剧；使恶化', tag: '雅思高频' },
  { word: 'alleviate', phonetic: '/əˈliːvieɪt/', meaning: 'v. 减轻；缓和（痛苦或问题）', tag: '雅思高频' },
  { word: 'scrutiny', phonetic: '/ˈskruːtəni/', meaning: 'n. 仔细审查；严密监督', tag: '雅思高频' },
  { word: 'feasible', phonetic: '/ˈfiːzəbl/', meaning: 'adj. 可行的；行得通的', tag: '商业科技' },
  { word: 'redundant', phonetic: '/rɪˈdʌndənt/', meaning: 'adj. 多余的；冗余的', tag: '商业科技' },
  { word: 'seamless', phonetic: '/ˈsiːmləs/', meaning: 'adj. 无缝衔接的；流畅的', tag: '商业科技' },
  { word: 'breakthrough', phonetic: '/ˈbreɪkθruː/', meaning: 'n. 重大突破；进展', tag: '商业科技' },
  { word: 'disruptive', phonetic: '/dɪsˈrʌptɪv/', meaning: 'adj. 颠覆性的；创新变革的', tag: '商业科技' },
  { word: 'meticulous', phonetic: '/məˈtɪkjələs/', meaning: 'adj. 一丝不苟的；极为严谨的', tag: '雅思高频' },
  { word: 'intriguing', phonetic: '/ɪnˈtriːɡɪŋ/', meaning: 'adj. 非常有趣的；引人好奇的', tag: '核心高频' },
  { word: 'overwhelming', phonetic: '/ˌəʊvəˈwelmɪŋ/', meaning: 'adj. 压倒性的；令人不知所措的', tag: '核心高频' },
  { word: 'versatile', phonetic: '/ˈvɜːsətaɪl/', meaning: 'adj. 多功能的；多才多艺的', tag: '核心高频' },
  { word: 'authentic', phonetic: '/ɔːˈθentɪk/', meaning: 'adj. 真实的；正宗的；可靠的', tag: '核心高频' },
  { word: 'immerse', phonetic: '/ɪˈmɜːs/', meaning: 'v. 使沉浸；专心于', tag: '核心高频' },
  { word: 'articulate', phonetic: '/ɑːˈtɪkjuleɪt/', meaning: 'v. 清晰表达；adj. 表达流利的', tag: '雅思高频' },
  { word: 'comprehend', phonetic: '/ˌkɒmprɪˈhend/', meaning: 'v. 理解；领悟', tag: '核心高频' },
  { word: 'phenomenal', phonetic: '/fəˈnɒmɪnl/', meaning: 'adj. 非凡的；惊人的', tag: '核心高频' },
  { word: 'trajectory', phonetic: '/trəˈdʒektəri/', meaning: 'n. 轨迹；发展道路', tag: '学术科技' },
  { word: 'catalyst', phonetic: '/ˈkætəlɪst/', meaning: 'n. 催化剂；促进因素', tag: '雅思高频' },
];

const starterMap = new Map(STARTER_ENTRIES.map((e) => [e.word, e]));

export function parseLexiconTsv(rawText, defaultTag = '雅思核心') {
  const map = new Map();
  for (const line of String(rawText || '').split(/\r?\n/)) {
    if (!line.trim()) continue;
    const parts = line.split('\t');
    if (parts.length < 3) continue;
    const word = normalizeWord(parts[0]);
    if (!word || map.has(word)) continue;
    map.set(word, {
      word,
      phonetic: (parts[1] || '').trim(),
      meaning: (parts[2] || '').trim(),
      tag: (parts[3] || '').trim() || defaultTag,
    });
  }
  return map;
}

export function parseSynonymsTsv(rawText) {
  const forward = new Map();
  const reverse = new Map();
  for (const line of String(rawText || '').split(/\r?\n/)) {
    if (!line.trim() || line.startsWith('#')) continue;
    const parts = line.split('\t');
    if (parts.length < 3) continue;
    const baseWord = normalizeWord(parts[0]);
    const category = (parts[1] || '').trim() || '学术通用';
    if (!baseWord) continue;
    const tokens = (parts[2] || '').split('|');
    const upgrades = [];
    for (let i = 0; i + 2 < tokens.length; i += 3) {
      const w = normalizeWord(tokens[i]);
      const meaning = (tokens[i + 1] || '').trim();
      const bandTag = (tokens[i + 2] || '').trim();
      if (!w || !meaning) continue;
      upgrades.push({ word: w, bandTag, meaning });
      if (!reverse.has(w)) reverse.set(w, []);
      if (!reverse.get(w).includes(baseWord)) reverse.get(w).push(baseWord);
    }
    if (upgrades.length > 0) {
      forward.set(baseWord, { baseWord, category, upgrades });
    }
  }
  return { forward, reverse };
}

export function parseVocabTestBankTsv(rawText) {
  const bank = new Map();
  for (const line of String(rawText || '').split(/\r?\n/)) {
    if (!line.trim()) continue;
    const parts = line.split('\t');
    if (parts.length < 4) continue;
    const band = parseInt(parts[0].trim(), 10);
    const word = normalizeWord(parts[1]);
    const phonetic = (parts[2] || '').trim();
    const meaning = (parts[3] || '').trim();
    if (!band || !word || !meaning) continue;
    if (!bank.has(band)) bank.set(band, []);
    bank.get(band).push({ band, word, phonetic, meaning });
  }
  return bank;
}

export function parseTvBundleJson(rawJson) {
  const obj = typeof rawJson === 'string' ? JSON.parse(rawJson) : rawJson;
  const shows = Array.isArray(obj?.shows) ? obj.shows : [];
  const map = new Map();
  for (const s of shows) {
    if (!s || !s.id) continue;
    map.set(s.id, {
      id: String(s.id),
      title: String(s.title || s.id),
      subtitle: String(s.subtitle || ''),
      difficulty: String(s.difficulty || ''),
      episodeCount: Number(s.episodeCount) || 1,
      totalTokens: Number(s.totalTokens) || 0,
      uniqueWordCount: Number(s.uniqueWordCount) || Object.keys(s.wordCounts || {}).length,
      ieltsWordCount: Number(s.ieltsWordCount) || 0,
      topPreview: Array.isArray(s.topPreview) ? s.topPreview : [],
      wordCounts: s.wordCounts && typeof s.wordCounts === 'object' ? s.wordCounts : {},
    });
  }
  return map;
}

async function fetchExtensionAsset(relPath) {
  const url = chrome.runtime.getURL(`assets/${relPath}`);
  const resp = await fetch(url);
  if (!resp.ok) throw new Error(`Failed to load asset ${relPath}: ${resp.status}`);
  return resp.text();
}

let zhenjingPromise = null;
let ieltsPromise = null;
let synonymsPromise = null;
let testBankPromise = null;
let tvPacksPromise = null;

export function getZhenjingMap() {
  if (!zhenjingPromise) {
    zhenjingPromise = fetchExtensionAsset('ielts_zhenjing.tsv').then((t) => parseLexiconTsv(t, '自然地理'));
  }
  return zhenjingPromise;
}

export function getIeltsMap() {
  if (!ieltsPromise) {
    ieltsPromise = fetchExtensionAsset('ielts_vocab.tsv').then((t) => parseLexiconTsv(t, '雅思核心'));
  }
  return ieltsPromise;
}

export function getSynonymsBank() {
  if (!synonymsPromise) {
    synonymsPromise = fetchExtensionAsset('ielts_synonyms.tsv').then(parseSynonymsTsv);
  }
  return synonymsPromise;
}

export function getVocabTestBank() {
  if (!testBankPromise) {
    testBankPromise = fetchExtensionAsset('vocab_test_bank.tsv').then(parseVocabTestBankTsv);
  }
  return testBankPromise;
}

export function getBuiltinTvPacks() {
  if (!tvPacksPromise) {
    tvPacksPromise = fetchExtensionAsset('tv_packs_builtin.json').then(parseTvBundleJson);
  }
  return tvPacksPromise;
}

export async function lookupBuiltIn(rawWord) {
  const [zhenjing, ielts] = await Promise.all([getZhenjingMap(), getIeltsMap()]);
  for (const cand of candidates(rawWord)) {
    if (starterMap.has(cand)) return starterMap.get(cand);
    if (zhenjing.has(cand)) return zhenjing.get(cand);
    if (ielts.has(cand)) return ielts.get(cand);
  }
  return null;
}

export async function ieltsTier(rawWord) {
  const [ielts, zhenjing] = await Promise.all([getIeltsMap(), getZhenjingMap()]);
  for (const cand of candidates(rawWord)) {
    if (ielts.has(cand)) return ielts.get(cand).tag;
    if (zhenjing.has(cand)) return '词汇真经';
  }
  return null;
}

export async function lookupSynonymUpgrades(rawWord) {
  const { forward } = await getSynonymsBank();
  for (const cand of candidates(rawWord)) {
    if (forward.has(cand)) return forward.get(cand);
  }
  return null;
}

export async function lookupSynonymUpgradedFrom(rawWord) {
  const { reverse } = await getSynonymsBank();
  for (const cand of candidates(rawWord)) {
    if (reverse.has(cand)) return reverse.get(cand);
  }
  return [];
}

export async function getZhenjingChapters() {
  const map = await getZhenjingMap();
  const counts = new Map();
  for (const item of map.values()) {
    counts.set(item.tag, (counts.get(item.tag) || 0) + 1);
  }
  return Array.from(counts.entries()).map(([name, count]) => ({ name, count }));
}

export async function buildZhenjingVocabPack(chapterSet = null) {
  const map = await getZhenjingMap();
  const now = Date.now();
  const list = [];
  let idx = 0;
  for (const item of map.values()) {
    if (chapterSet && chapterSet.size > 0 && !chapterSet.has(item.tag)) continue;
    list.push({
      word: item.word,
      phonetic: item.phonetic,
      meaning: item.meaning,
      tags: `雅思, 词汇真经, ${item.tag}`,
      addedAt: now - idx,
      updatedAt: now,
    });
    idx++;
  }
  return list;
}

export async function buildIeltsVocabPack(tierFilter = 'all') {
  const map = await getIeltsMap();
  const now = Date.now();
  const list = [];
  let idx = 0;
  for (const item of map.values()) {
    if (tierFilter === 'advanced' && item.tag !== '雅思高阶') continue;
    if (tierFilter === 'core_plus' && item.tag !== '雅思核心' && item.tag !== '雅思高阶') continue;
    if (tierFilter === 'basic' && item.tag !== '雅思基础') continue;
    list.push({
      word: item.word,
      phonetic: item.phonetic,
      meaning: item.meaning,
      tags: `雅思, ${item.tag}`,
      addedAt: now - idx,
      updatedAt: now,
    });
    idx++;
  }
  return list;
}

export function buildStarterVocabPack() {
  const now = Date.now();
  return STARTER_ENTRIES.map((item, idx) => ({
    word: item.word,
    phonetic: item.phonetic,
    meaning: item.meaning,
    tags: item.tag,
    addedAt: now - idx,
    updatedAt: now,
  }));
}
