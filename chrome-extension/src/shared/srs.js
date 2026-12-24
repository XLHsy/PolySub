/**
 * SM-2 spaced repetition + proficiency scheduler matching Android `SrsScheduler.kt` 1:1.
 */

export const DAY_MS = 24 * 60 * 60 * 1000;
export const RELEARN_MS = 10 * 60 * 1000;

export const Rating = Object.freeze({
  AGAIN: 'AGAIN',
  HARD: 'HARD',
  GOOD: 'GOOD',
  MASTERED: 'MASTERED',
});

export const ReviewScope = Object.freeze({
  DUE: { id: 'DUE', label: '今日待复习' },
  IELTS: { id: 'IELTS', label: '雅思词库' },
  YOUTUBE: { id: 'YOUTUBE', label: '视频收藏' },
  LOW_PROFICIENCY: { id: 'LOW_PROFICIENCY', label: '薄弱生词' },
});

export function effectiveProficiency(entry) {
  if (entry.mastered) return 100;
  return Math.max(0, Math.min(100, Number(entry.proficiency) || 0));
}

export function proficiencyLabel(entry) {
  const score = effectiveProficiency(entry);
  if (entry.mastered || score >= 100) return '已掌握';
  if (score >= 75) return `熟悉 ${score}%`;
  if (score >= 40) return `印象 ${score}%`;
  if (score > 0) return `初学 ${score}%`;
  return '新词';
}

export function isDue(entry, nowMs = Date.now()) {
  if (entry.deleted || entry.mastered) return false;
  return (entry.nextReviewAt || 0) <= 0 || entry.nextReviewAt <= nowMs;
}

export function applyReview(entry, rating, nowMs = Date.now()) {
  const rawEase = Number(entry.easeFactor);
  const currentEase = rawEase >= 1.3 && rawEase <= 3.0 ? rawEase : 2.5;
  const currentProf = effectiveProficiency(entry);
  const currentInterval = Math.max(0, Number(entry.intervalDays) || 0);
  const nextReviews = (Number(entry.reviewCount) || 0) + 1;

  if (rating === Rating.AGAIN) {
    return {
      ...entry,
      mastered: false,
      proficiency: Math.max(0, currentProf - 25),
      reviewCount: nextReviews,
      lapseCount: (Number(entry.lapseCount) || 0) + 1,
      easeFactor: Math.max(1.3, Number((currentEase - 0.2).toFixed(2))),
      intervalDays: 0,
      nextReviewAt: nowMs + RELEARN_MS,
      lastReviewedAt: nowMs,
      updatedAt: nowMs,
    };
  }

  if (rating === Rating.HARD) {
    const nextDays = currentInterval <= 0 ? 1 : Math.max(1, Math.round(currentInterval * 1.2));
    return {
      ...entry,
      mastered: false,
      proficiency: Math.min(90, currentProf + 15),
      reviewCount: nextReviews,
      easeFactor: Math.max(1.3, Number((currentEase - 0.1).toFixed(2))),
      intervalDays: nextDays,
      nextReviewAt: nowMs + nextDays * DAY_MS,
      lastReviewedAt: nowMs,
      updatedAt: nowMs,
    };
  }

  if (rating === Rating.GOOD) {
    const rawDays = currentInterval <= 0
      ? 1
      : currentInterval === 1
        ? 3
        : Math.max(currentInterval + 1, Math.round(currentInterval * currentEase));
    const nextDays = Math.min(180, rawDays);
    const nextProf = Math.min(100, currentProf + 28);
    const autoMaster = nextProf >= 100 && nextDays >= 21;
    return {
      ...entry,
      mastered: autoMaster,
      proficiency: autoMaster ? 100 : nextProf,
      reviewCount: nextReviews,
      easeFactor: Math.min(3.0, Number((currentEase + 0.05).toFixed(2))),
      intervalDays: nextDays,
      nextReviewAt: autoMaster ? 0 : nowMs + nextDays * DAY_MS,
      lastReviewedAt: nowMs,
      updatedAt: nowMs,
    };
  }

  // MASTERED
  return {
    ...entry,
    mastered: true,
    proficiency: 100,
    reviewCount: nextReviews,
    easeFactor: Math.min(3.0, Number((currentEase + 0.1).toFixed(2))),
    intervalDays: Math.max(30, currentInterval),
    nextReviewAt: 0,
    lastReviewedAt: nowMs,
    updatedAt: nowMs,
  };
}

export function previewIntervalLabel(entry, rating) {
  const currentInterval = Math.max(0, Number(entry.intervalDays) || 0);
  const rawEase = Number(entry.easeFactor);
  const currentEase = rawEase >= 1.3 && rawEase <= 3.0 ? rawEase : 2.5;

  if (rating === Rating.AGAIN) return '10分钟后';
  if (rating === Rating.HARD) {
    const days = currentInterval <= 0 ? 1 : Math.max(1, Math.round(currentInterval * 1.2));
    return `${days}天后`;
  }
  if (rating === Rating.GOOD) {
    const rawDays = currentInterval <= 0
      ? 1
      : currentInterval === 1
        ? 3
        : Math.max(currentInterval + 1, Math.round(currentInterval * currentEase));
    const days = Math.min(180, rawDays);
    const nextProf = Math.min(100, effectiveProficiency(entry) + 28);
    return nextProf >= 100 && days >= 21 ? '自动掌握' : `${days}天后`;
  }
  return '不再提示';
}

export function buildReviewQueue(entries, scopeId, { limit = 25, nowMs = Date.now(), isIeltsFn = () => false } = {}) {
  const candidates = entries.filter((e) => {
    if (e.deleted || e.mastered) return false;
    if (scopeId === 'DUE') return isDue(e, nowMs);
    if (scopeId === 'IELTS') {
      const t = (e.tags || '').toLowerCase();
      return t.includes('雅思') || t.includes('ielts') || isIeltsFn(e.word);
    }
    if (scopeId === 'YOUTUBE') {
      return (e.tags || '').toLowerCase().includes('youtube') ||
        Boolean((e.contextSentence || '').trim()) ||
        Boolean((e.videoId || '').trim() || (e.videoTitle || '').trim());
    }
    if (scopeId === 'LOW_PROFICIENCY') return effectiveProficiency(e) < 60;
    return true;
  });

  candidates.sort((a, b) => {
    const dueDiff = (isDue(b, nowMs) ? 1 : 0) - (isDue(a, nowMs) ? 1 : 0);
    if (dueDiff !== 0) return dueDiff;
    const nextA = (a.nextReviewAt || 0) > 0 ? a.nextReviewAt : Number.MAX_SAFE_INTEGER;
    const nextB = (b.nextReviewAt || 0) > 0 ? b.nextReviewAt : Number.MAX_SAFE_INTEGER;
    if (nextA !== nextB) return nextA - nextB;
    const profDiff = effectiveProficiency(a) - effectiveProficiency(b);
    if (profDiff !== 0) return profDiff;
    const encDiff = (b.encounters || 0) - (a.encounters || 0);
    if (encDiff !== 0) return encDiff;
    return (b.addedAt || 0) - (a.addedAt || 0);
  });

  return candidates.slice(0, limit);
}
