/**
 * Lightweight English lemmatizer matching Android `EnglishLemmatizer.kt` 1:1.
 */

const IRREGULAR_MAP = Object.freeze({
  am: 'be', is: 'be', are: 'be', was: 'be', were: 'be', been: 'be', being: 'be',
  has: 'have', had: 'have', having: 'have',
  does: 'do', did: 'do', done: 'do', doing: 'do',
  goes: 'go', went: 'go', gone: 'go', going: 'go',
  took: 'take', taken: 'take', taking: 'take', takes: 'take',
  made: 'make', making: 'make', makes: 'make',
  got: 'get', gotten: 'get', getting: 'get',
  gave: 'give', given: 'give', giving: 'give',
  came: 'come', coming: 'come',
  saw: 'see', seen: 'see', seeing: 'see',
  knew: 'know', known: 'know',
  thought: 'think', found: 'find', told: 'tell',
  became: 'become', becoming: 'become',
  showed: 'show', shown: 'show',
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
  underwent: 'undergo', undergone: 'undergo',
  undertook: 'undertake', undertaken: 'undertake',
  withdrew: 'withdraw', withdrawn: 'withdraw', withstood: 'withstand',
  arose: 'arise', arisen: 'arise',
  // Irregular plurals & comparatives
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
});

const INVARIANT_BASE_WORDS = new Set([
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

export function normalizeWord(raw) {
  return String(raw || '')
    .trim()
    .toLowerCase()
    .replace(/[’‘]/g, "'")
    .replace(/\s+/g, ' ')
    .replace(/^['"“”.,;:!?()[\]{}]+|['"“”.,;:!?()[\]{}]+$/g, '');
}

function stripContraction(word) {
  if (word === "won't") return 'will';
  if (word === "can't") return 'can';
  if (word.endsWith("'s")) return word.slice(0, -2);
  if (word.endsWith("s'")) return word.slice(0, -1);
  if (word.endsWith("n't")) return word.slice(0, -3);
  if (word.endsWith("'re")) return word.slice(0, -3);
  if (word.endsWith("'ve")) return word.slice(0, -3);
  if (word.endsWith("'ll")) return word.slice(0, -3);
  if (word.endsWith("'d")) return word.slice(0, -2);
  return word;
}

function hasDoubledConsonant(stem) {
  if (stem.length < 3) return false;
  const last = stem[stem.length - 1];
  const prev = stem[stem.length - 2];
  return last === prev && !'aeiouwxy'.includes(last);
}

const SILENT_E_SUFFIXES = [
  'at', 'iz', 'is', 'ut', 'iv', 'uc', 'ud', 'ir', 'ur', 'ag', 'ng', 'rg',
  'lv', 'rv', 'nc', 'rc', 'bl', 'pl', 'tl', 'dl', 'gl', 'kl', 'eas', 'os',
  'as', 'aus', 'ais', 'fus', 'mus', 'bus',
];

function prefersSilentE(stem) {
  if (stem.length < 2) return false;
  if (SILENT_E_SUFFIXES.some((sfx) => stem.endsWith(sfx))) return true;
  const n = stem.length;
  if (
    n >= 3 &&
    !'aeiouwxy'.includes(stem[n - 1]) &&
    'aeiou'.includes(stem[n - 2]) &&
    !'aeiou'.includes(stem[n - 3]) &&
    'cgkvz'.includes(stem[n - 1])
  ) {
    return true;
  }
  return false;
}

function morphologicalReductions(word) {
  const out = new Set();

  // 1. Plurals / 3rd-person singular
  if (word.endsWith('ies') && word.length > 4) {
    out.add(word.slice(0, -3) + 'y');
  } else if (word.endsWith('ves') && word.length > 4) {
    out.add(word.slice(0, -3) + 'f');
    out.add(word.slice(0, -3) + 'fe');
  } else if (word.endsWith('es') && word.length > 4) {
    const stem2 = word.slice(0, -2);
    if (/(?:s|x|z|ch|sh|o)$/.test(stem2)) {
      out.add(stem2);
      out.add(word.slice(0, -1));
    } else {
      out.add(word.slice(0, -1));
      out.add(stem2);
    }
  } else if (word.endsWith('s') && !word.endsWith('ss') && !word.endsWith('us') && !word.endsWith('is')) {
    const stem1 = word.slice(0, -1);
    if (IRREGULAR_MAP[stem1]) out.add(IRREGULAR_MAP[stem1]);
    out.add(stem1);
  }

  // 2. Past / participle
  if (word.endsWith('ied') && word.length > 4) {
    out.add(word.slice(0, -3) + 'y');
  } else if (word.endsWith('ed') && !word.endsWith('eed') && word.length > 4) {
    const stem = word.slice(0, -2);
    if (hasDoubledConsonant(stem)) {
      out.add(stem.slice(0, -1));
      out.add(stem);
    } else if (prefersSilentE(stem)) {
      out.add(stem + 'e');
      out.add(stem);
    } else {
      out.add(stem);
      out.add(stem + 'e');
    }
  }

  // 3. Gerund / participle
  if (word.endsWith('ying') && word.length > 5) {
    out.add(word.slice(0, -4) + 'ie');
  } else if (word.endsWith('ing') && word.length > 5) {
    const stem = word.slice(0, -3);
    if (hasDoubledConsonant(stem) && !'lsz'.includes(stem[stem.length - 1])) {
      out.add(stem.slice(0, -1));
      out.add(stem);
    } else if (prefersSilentE(stem)) {
      out.add(stem + 'e');
      out.add(stem);
    } else {
      out.add(stem);
      out.add(stem + 'e');
      if (hasDoubledConsonant(stem)) out.add(stem.slice(0, -1));
    }
  }

  // 4. Comparatives / superlatives
  if (word.endsWith('ier') && word.length > 4) out.add(word.slice(0, -3) + 'y');
  else if (word.endsWith('iest') && word.length > 5) out.add(word.slice(0, -4) + 'y');

  return Array.from(out).filter((w) => w.length >= 2);
}

export function primaryLemma(rawWord) {
  const word = stripContraction(normalizeWord(rawWord));
  if (!word) return '';
  if (word.includes(' ')) return word;
  if (IRREGULAR_MAP[word]) return IRREGULAR_MAP[word];
  if (INVARIANT_BASE_WORDS.has(word) || word.length <= 3) return word;
  const reduced = morphologicalReductions(word);
  return reduced[0] || word;
}

export function candidates(rawWord) {
  const normalized = normalizeWord(rawWord);
  if (!normalized) return [];
  const stripped = stripContraction(normalized);
  const result = new Set();
  if (IRREGULAR_MAP[stripped]) result.add(IRREGULAR_MAP[stripped]);
  if (IRREGULAR_MAP[normalized]) result.add(IRREGULAR_MAP[normalized]);
  if (!INVARIANT_BASE_WORDS.has(stripped) && stripped.length > 3 && !stripped.includes(' ')) {
    for (const r of morphologicalReductions(stripped)) result.add(r);
  }
  result.add(stripped);
  result.add(normalized);
  return Array.from(result).filter((w) => w.length >= 2);
}
