/**
 * Runs in YouTube page MAIN world at document_start.
 * Passively captures YouTube's own signed `/api/timedtext` subtitle payloads and exposes
 * player caption tracks via window.postMessage to PolySub's isolated content script.
 */
(() => {
  if (window.__polysubMainHookInstalled) return;
  window.__polysubMainHookInstalled = true;

  function emitTimedText(url, body) {
    if (!url || !body || typeof body !== 'string') return;
    try {
      const parsedUrl = new URL(url, location.origin);
      const videoId = parsedUrl.searchParams.get('v') || '';
      const lang = parsedUrl.searchParams.get('lang') || '';
      const tlang = parsedUrl.searchParams.get('tlang') || '';
      // Ignore YouTube's auto-translated target track when we want the original English track
      if (tlang) return;
      const isAsr = parsedUrl.searchParams.get('kind') === 'asr';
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

  function getPlayerResponse() {
    try {
      const player = document.getElementById('movie_player');
      if (player && typeof player.getPlayerResponse === 'function') {
        const pr = player.getPlayerResponse();
        if (pr && pr.videoDetails) return pr;
      }
    } catch { /* ignore */ }
    return window.ytInitialPlayerResponse || null;
  }

  // 3. Respond to track requests from isolated content script (e.g. when CC wasn't toggled yet)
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
    // Pick best English track (prefer manual English over auto-generated English, fallback to first track)
    const manualEn = tracks.find((t) => /^en\b/i.test(t.languageCode || '') && t.kind !== 'asr');
    const asrEn = tracks.find((t) => /^en\b/i.test(t.languageCode || ''));
    const chosen = manualEn || asrEn || tracks[0];
    if (!chosen?.baseUrl) return;

    try {
      const u = new URL(chosen.baseUrl, location.origin);
      if (!u.searchParams.get('fmt')) u.searchParams.set('fmt', 'json3');
      const resp = await origFetch.call(window, u.toString(), { credentials: 'include' });
      if (resp.ok) {
        const text = await resp.text();
        if (text && text.trim()) {
          emitTimedText(u.toString(), text);
        }
      }
    } catch {
      // Passive hook will still capture when YouTube fetches subtitles natively
    }
  });
})();
