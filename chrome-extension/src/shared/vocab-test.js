/**
 * Adaptive 6-band vocabulary size & IELTS diagnostic engine
 * matching Android `VocabTestEngine.kt` 1:1.
 */

const BAND_METAS = [
  { band: 1, label: '基础核心 (2k)', weight: 2000 },
  { band: 2, label: '大学四级 (4k)', weight: 2000 },
  { band: 3, label: '大学六级 (5.5k)', weight: 1500 },
  { band: 4, label: '雅思核心 (7.5k)', weight: 2000 },
  { band: 5, label: '雅思高分 (10k)', weight: 2500 },
  { band: 6, label: '学术高阶 (14k)', weight: 4000 },
];

export const TEST_MODES = {
  QUICK: { id: 'QUICK', label: '极速测试', questionCount: 24, durationHint: '约 2 分钟 · 24 题' },
  STANDARD: { id: 'STANDARD', label: '精准测试', questionCount: 42, durationHint: '约 4–5 分钟 · 42 题' },
};

function shuffle(arr) {
  const copy = [...arr];
  for (let i = copy.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [copy[i], copy[j]] = [copy[j], copy[i]];
  }
  return copy;
}

function shortOption(meaning) {
  const cleaned = String(meaning || '').replace(/\s*\([a-zA-Z.]+\)/g, '').trim();
  if (cleaned.length <= 24) return cleaned;
  const parts = cleaned.split(/[；;，,]/).map((s) => s.trim()).filter(Boolean);
  let out = '';
  for (const part of parts) {
    if (out && out.length + part.length + 1 > 24) break;
    out = out ? `${out}；${part}` : part;
  }
  return out || `${cleaned.slice(0, 22)}…`;
}

export class AdaptiveVocabSession {
  constructor(mode, bankMap) {
    this.mode = mode;
    this.bank = bankMap;
    this.pools = new Map();
    this.allWords = [];
    for (const [b, list] of bankMap.entries()) {
      this.pools.set(b, shuffle(list));
      this.allWords.push(...list);
    }
    this.askedCount = 0;
    this.currentBand = 3;
    this.consecutiveCorrect = 0;
    this.consecutiveMiss = 0;
    this.bandCorrect = new Array(7).fill(0);
    this.bandWrongGuess = new Array(7).fill(0);
    this.bandUnknown = new Array(7).fill(0);
    this.bandTotal = new Array(7).fill(0);
    this.unknownWords = [];
    this.knownWords = [];
    this.currentQuestion = null;
  }

  isFinished() {
    return this.askedCount >= this.mode.questionCount;
  }

  nextQuestion() {
    if (this.isFinished()) return null;
    const band = this._pickNextBand();
    const target = this._drawWord(band);
    if (!target) return null;
    const distractors = this._pickDistractors(target);
    const pairs = shuffle([
      { text: shortOption(target.meaning), correct: true },
      ...distractors.map((d) => ({ text: shortOption(d), correct: false })),
    ]);
    const q = {
      index: this.askedCount,
      totalQuestions: this.mode.questionCount,
      target,
      options: pairs.map((p) => p.text),
      correctIndex: pairs.findIndex((p) => p.correct),
    };
    this.currentQuestion = q;
    return q;
  }

  submitAnswer(selectedIndex) {
    const q = this.currentQuestion;
    if (!q) return false;
    this.currentQuestion = null;
    const b = Math.max(1, Math.min(6, q.target.band));
    this.bandTotal[b]++;
    this.askedCount++;

    const isCorrect = selectedIndex === q.correctIndex;
    if (isCorrect) {
      this.bandCorrect[b]++;
      this.knownWords.push(q.target);
      this.consecutiveCorrect++;
      this.consecutiveMiss = 0;
      const stepUp = this.askedCount <= 6 ? 1 : 2;
      if (this.consecutiveCorrect >= stepUp && this.currentBand < 6) {
        this.currentBand++;
        this.consecutiveCorrect = 0;
      }
    } else {
      if (selectedIndex < 0) this.bandUnknown[b]++;
      else this.bandWrongGuess[b]++;
      this.unknownWords.push(q.target);
      this.consecutiveMiss++;
      this.consecutiveCorrect = 0;
      if (this.consecutiveMiss >= 1 && this.currentBand > 1) {
        this.currentBand--;
        this.consecutiveMiss = 0;
      }
    }
    return isCorrect;
  }

  buildReport(nowMs = Date.now()) {
    const rawRates = new Array(7).fill(-1);
    for (let b = 1; b <= 6; b++) {
      if (this.bandTotal[b] > 0) {
        const adj = Math.max(0, this.bandCorrect[b] - this.bandWrongGuess[b] / 3);
        rawRates[b] = Math.max(0, Math.min(1, adj / this.bandTotal[b]));
      }
    }
    const estRates = new Array(7).fill(0);
    for (let b = 1; b <= 6; b++) {
      estRates[b] = rawRates[b] >= 0 ? rawRates[b] : this._interpolate(b, rawRates);
    }

    let totalVocab = 0;
    const bandStats = BAND_METAS.map((meta) => {
      const rate = Math.max(0, Math.min(1, estRates[meta.band]));
      totalVocab += meta.weight * rate;
      return {
        band: meta.band,
        label: meta.label,
        correct: this.bandCorrect[meta.band],
        total: this.bandTotal[meta.band],
        estimatedRate: rate,
      };
    });

    const estimatedVocabSize = Math.max(200, Math.min(14000, Math.round(totalVocab / 50) * 50));
    const correctCount = this.bandCorrect.reduce((a, b) => a + b, 0);
    const ieltsScore = estimatedVocabSize + ((estRates[4] * 600 + estRates[5] * 400) - 500);
    const ieltsBandEstimate =
      ieltsScore >= 9800 ? '雅思 8.0+' :
      ieltsScore >= 8200 ? '雅思 7.5' :
      ieltsScore >= 6800 ? '雅思 7.0' :
      ieltsScore >= 5500 ? '雅思 6.5' :
      ieltsScore >= 4300 ? '雅思 6.0' :
      ieltsScore >= 3000 ? '雅思 5.5' : '雅思 5.0 及以下';
    const cefrLevel =
      estimatedVocabSize >= 9500 ? 'C2' :
      estimatedVocabSize >= 7000 ? 'C1' :
      estimatedVocabSize >= 4800 ? 'B2' :
      estimatedVocabSize >= 2800 ? 'B1' : 'A2';

    return {
      timestamp: nowMs,
      modeLabel: this.mode.label,
      totalQuestions: this.askedCount,
      correctCount,
      unknownClickCount: this.bandUnknown.reduce((a, b) => a + b, 0),
      wrongGuessCount: this.bandWrongGuess.reduce((a, b) => a + b, 0),
      estimatedVocabSize,
      ieltsBandEstimate,
      cefrLevel,
      bandStats,
      unknownWords: [...this.unknownWords].sort((a, b) => a.band - b.band),
      knownWords: [...this.knownWords].sort((a, b) => a.band - b.band),
    };
  }

  _pickNextBand() {
    if (this.askedCount < 6) return Math.max(1, Math.min(6, this.currentBand));
    const near = Array.from(new Set([
      this.currentBand,
      Math.max(1, this.currentBand - 1),
      Math.min(6, this.currentBand + 1),
    ]));
    const under = near.find((b) => this.bandTotal[b] < 2 && (this.pools.get(b)?.length || 0) > 0);
    if (under) return under;
    if (this.bandTotal[4] < 3 && this.askedCount % 5 === 0 && (this.pools.get(4)?.length || 0) > 0) return 4;
    return Math.max(1, Math.min(6, this.currentBand));
  }

  _drawWord(band) {
    if ((this.pools.get(band)?.length || 0) > 0) return this.pools.get(band).pop();
    for (let d = 1; d <= 5; d++) {
      if ((this.pools.get(band + d)?.length || 0) > 0) return this.pools.get(band + d).pop();
      if ((this.pools.get(band - d)?.length || 0) > 0) return this.pools.get(band - d).pop();
    }
    return null;
  }

  _pickDistractors(target) {
    const targetShort = shortOption(target.meaning);
    const near = [
      ...(this.bank.get(target.band) || []),
      ...(this.bank.get(target.band - 1) || []),
      ...(this.bank.get(target.band + 1) || []),
    ];
    const source = near.length >= 10 ? near : this.allWords;
    const used = new Set([targetShort]);
    const chosen = [];
    for (const c of shuffle(source)) {
      if (c.word === target.word) continue;
      const s = shortOption(c.meaning);
      if (!s || used.has(s)) continue;
      used.add(s);
      chosen.push(c.meaning);
      if (chosen.length === 3) break;
    }
    return chosen;
  }

  _interpolate(band, rawRates) {
    let lower = -1;
    for (let b = band - 1; b >= 1; b--) {
      if (rawRates[b] >= 0) { lower = b; break; }
    }
    let upper = -1;
    for (let b = band + 1; b <= 6; b++) {
      if (rawRates[b] >= 0) { upper = b; break; }
    }
    if (lower > 0 && upper > 0) {
      return rawRates[lower] + (rawRates[upper] - rawRates[lower]) * ((band - lower) / (upper - lower));
    }
    if (upper > 0) return Math.max(0.15, Math.min(0.96, rawRates[upper] + 0.16 * (upper - band)));
    if (lower > 0) return Math.max(0.02, Math.min(0.85, rawRates[lower] - 0.24 * (band - lower)));
    return 0;
  }
}
