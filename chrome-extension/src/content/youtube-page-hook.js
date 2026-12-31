/**
 * Runs in YouTube page MAIN world at document_start.
 * Passively captures YouTube's own signed `/api/timedtext` subtitle payloads and can silently
 * wake YouTube's internal caption module when CC is off (so `pot`-protected tracks load automatically).
 */
(() => {
  if (window.__polysubMainHookInstalled) return;
  window.__polysubMainHookInstalled = true;

  let lastCapturedVideoId = '';

  function emitTimedText(url, body) {
    if (!url || !body || typeof body !== 'string' || !body.trim()) return;
    try {
      const parsedUrl = new URL(url, location.origin);
      const videoId = parsedUrl.searchParams.get('v') || '';
      const lang = parsedUrl.searchParams.get('lang') || '';
      const tlang = parsedUrl.searchParams.get('tlang') || '';
      // Ignore YouTube's auto-translated target track when we want the original source track
      if (tlang) return;
      const isAsr = parsedUrl.searchParams.get('kind') === 'asr';
      if (videoId) lastCapturedVideoId = videoId;
      window.postMessage(
        {
          source: 'POLYSUB_MAIN',
          type: 'TIMEDTEXT_DATA',
          videoId,
          lang,
          isAsr,
          url: parsedUrl.toString(),
          body,
        },
        '*',
      );
    } catch {
      // Ignore malformed URLs
    }
  }

  // 1. Hook window.fetch passively
  const origFetch = window.fetch;
  if (typeof origFetch === 'function') {
    window.fetch = function (...args) {
      const url = typeof args[0] === 'string' ? args[0] : args[0]?.url || '';
      const p = origFetch.apply(this, args);
      if (url && url.includes('/api/timedtext')) {
        p.then((resp) => {
          if (resp && resp.ok) {
            resp.clone().text().then((text) => emitTimedText(url, text)).catch(() => {});
          }
        }).catch(() => {});
      }
      return p;
    };
  }

  // 2. Hook XMLHttpRequest passively
  const origOpen = XMLHttpRequest.prototype.open;
  const origSend = XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.open = function (method, url, ...rest) {
    this.__polysubUrl = typeof url === 'string' ? url : String(url || '');
    return origOpen.call(this, method, url, ...rest);
  };
  XMLHttpRequest.prototype.send = function (...args) {
    if (this.__polysubUrl && this.__polysubUrl.includes('/api/timedtext')) {
      this.addEventListener('load', () => {
        try {
          if (this.status >= 200 && this.status < 300 && typeof this.responseText === 'string') {
            emitTimedText(this.__polysubUrl, this.responseText);
          }
        } catch {
          // Ignore non-text responses
        }
      });
    }
    return origSend.apply(this, args);
  };

  function getPlayerEl() {
    return document.getElementById('movie_player');
  }

  function getPlayerResponse() {
    try {
      const player = getPlayerEl();
      if (player && typeof player.getPlayerResponse === 'function') {
        const pr = player.getPlayerResponse();
        if (pr && pr.videoDetails) return pr;
      }
    } catch { /* ignore */ }
    return window.ytInitialPlayerResponse || null;
  }

  /**
   * Silently wakes YouTube's internal caption module so the player itself requests `/api/timedtext`
   * with its session `pot` (Proof-of-Origin Token) even when the user hasn't clicked the CC button.
   * Native caption DOM stays hidden by PolySub's `.polysub-hide-native` rule whenever PolySub is enabled.
   */
  function activatePlayerCaptionsSilently(chosenTrack, expectedVideoId) {
    try {
      const player = getPlayerEl();
      if (!player) return;
      const trackParam = { languageCode: chosenTrack.languageCode || 'en' };
      if (chosenTrack.vssId) trackParam.vss_id = chosenTrack.vssId;
      if (chosenTrack.kind) trackParam.kind = chosenTrack.kind;

      player.loadModule?.('captions');
      player.setOption?.('captions', 'track', trackParam);

      // Retry once after caption module finishes lazy initialization
      setTimeout(() => {
        if (expectedVideoId && lastCapturedVideoId === expectedVideoId) return;
        try {
          const p2 = getPlayerEl();
          p2?.loadModule?.('captions');
          p2?.setOption?.('captions', 'track', { languageCode: chosenTrack.languageCode || 'en' });
        } catch { /* ignore */ }
      }, 480);
    } catch {
      // Ignore if player API not ready yet
    }
  }

  // 3. Respond to track requests from isolated content script
  window.addEventListener('message', async (ev) => {
    if (ev.source !== window || ev.data?.source !== 'POLYSUB_ISO') return;
    if (ev.data.type !== 'REQUEST_TRACKS') return;

    const pr = getPlayerResponse();
    const videoId = pr?.videoDetails?.videoId || new URLSearchParams(location.search).get('v') || '';
    const title = pr?.videoDetails?.title || document.title.replace(/\s*-\s*YouTube$/, '').trim();
    const tracks = pr?.captions?.playerCaptionsTracklistRenderer?.captionTracks || [];

    window.postMessage(
      {
        source: 'POLYSUB_MAIN',
        type: 'VIDEO_META',
        videoId,
        title,
        hasTracks: tracks.length > 0,
      },
      '*',
    );

    if (!tracks.length) return;
    if (videoId && lastCapturedVideoId === videoId && !ev.data.forceReload) return;

    // Pick best English track (prefer manual English over auto-generated English, fallback to first track)
    const manualEn = tracks.find((t) => /^en\b/i.test(t.languageCode || '') && t.kind !== 'asr');
    const asrEn = tracks.find((t) => /^en\b/i.test(t.languageCode || ''));
    const chosen = manualEn || asrEn || tracks[0];
    if (!chosen) return;

    let fetchedDirectly = false;
    if (chosen.baseUrl) {
      try {
        const u = new URL(chosen.baseUrl, location.origin);
        if (!u.searchParams.get('fmt')) u.searchParams.set('fmt', 'json3');
        const resp = await origFetch.call(window, u.toString(), { credentials: 'include' });
        if (resp.ok) {
          const text = await resp.text();
          if (text && text.trim()) {
            fetchedDirectly = true;
            emitTimedText(u.toString(), text);
          }
        }
      } catch {
        // Direct fetch failed or requires player `pot` token; fallback below
      }
    }

    if (!fetchedDirectly && ev.data.autoActivateCaptions !== false) {
      activatePlayerCaptionsSilently(chosen, videoId);
    }
  });
})();
