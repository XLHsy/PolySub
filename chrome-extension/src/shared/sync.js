/**
 * Cloud sync engine matching Android `CloudSyncManager.kt` 1:1 (`polysub_sync.json`):
 * - Google Drive `appDataFolder` via Chrome native `chrome.identity.getAuthToken`
 *   (shares the exact same `PolySub Drive Sync` hidden `appDataFolder` with Android PolySub!)
 * - WebDAV (GET / MKCOL / PUT)
 * - GitHub Gist (with >1 MB truncated `raw_url` fallback and 404 self-healing)
 */

import {
  exportSharedConfig,
  isExpiredTombstone,
  loadState,
  mergeSharedConfig,
  mergeTestHistory,
  mergeVocabMaps,
  mergeWordStats,
  saveConfig,
  saveTestHistory,
  saveVocabMap,
  saveWordStats,
} from './vocab-store.js';

const SYNC_FILENAME = 'polysub_sync.json';
const DRIVE_FILES_API = 'https://www.googleapis.com/drive/v3/files';
const DRIVE_UPLOAD_API = 'https://www.googleapis.com/upload/drive/v3/files';
const USERINFO_API = 'https://www.googleapis.com/oauth2/v3/userinfo';
const GOOGLE_AUTH_URL = 'https://accounts.google.com/o/oauth2/v2/auth';
const GOOGLE_SCOPES = [
  'https://www.googleapis.com/auth/drive.appdata',
  'https://www.googleapis.com/auth/userinfo.email',
  'https://www.googleapis.com/auth/userinfo.profile',
].join(' ');

// Optional Web Application OAuth Client ID inside PolySub Drive Sync for Edge / Brave / Arc
// (`chrome.identity.launchWebAuthFlow` -> `https://<ext-id>.chromiumapp.org/oauth2`).
export const WEB_AUTH_CLIENT_ID = '';

function isEdgeBrowser() {
  return typeof navigator !== 'undefined' && /\bEdg\//.test(navigator.userAgent || '');
}

export function parseOAuthHashToken(redirectUrl) {
  if (!redirectUrl || typeof redirectUrl !== 'string') return null;
  const hashIdx = redirectUrl.indexOf('#');
  const queryIdx = redirectUrl.indexOf('?');
  const raw = hashIdx >= 0 ? redirectUrl.slice(hashIdx + 1) : (queryIdx >= 0 ? redirectUrl.slice(queryIdx + 1) : '');
  if (!raw) return null;
  const params = new URLSearchParams(raw);
  const error = params.get('error');
  if (error) throw new Error(`Google 授权失败：${error}`);
  const token = params.get('access_token');
  if (!token) return null;
  const expiresIn = Math.max(60, Number(params.get('expires_in')) || 3500);
  return { accessToken: token, expiresInSec: expiresIn };
}

function launchWebAuthFlowAsync(url, interactive) {
  return new Promise((resolve, reject) => {
    if (!chrome?.identity?.launchWebAuthFlow) {
      reject(new Error('当前浏览器不支持扩展 OAuth 登录'));
      return;
    }
    chrome.identity.launchWebAuthFlow({ url, interactive }, (responseUrl) => {
      if (chrome.runtime.lastError) {
        reject(new Error(chrome.runtime.lastError.message || 'Google 登录已取消'));
        return;
      }
      if (!responseUrl) {
        reject(new Error('未收到 Google 授权回调'));
        return;
      }
      resolve(responseUrl);
    });
  });
}

async function getTokenViaWebAuthFlow(interactive, { forceRefresh = false } = {}) {
  const state = await loadState();
  const cached = (state.config.google_web_access_token || '').trim();
  const expiresAt = Number(state.config.google_web_token_expires_at) || 0;
  if (!forceRefresh && cached && expiresAt > Date.now() + 60_000) {
    return cached;
  }

  const clientId = (WEB_AUTH_CLIENT_ID || chrome.runtime.getManifest?.()?.oauth2?.web_client_id || '').trim();
  if (!clientId) {
    throw new Error('当前浏览器（如 Edge）需使用 WebAuth 通道登录 Google，请升级至包含 Edge OAuth 客户端的版本，或改用 WebDAV / GitHub Gist 同步');
  }
  const redirectUri = chrome.identity.getRedirectURL('oauth2');
  const baseParams = new URLSearchParams({
    client_id: clientId,
    redirect_uri: redirectUri,
    response_type: 'token',
    scope: GOOGLE_SCOPES,
    include_granted_scopes: 'true',
  });
  if (state.config.google_account_email) {
    baseParams.set('login_hint', state.config.google_account_email);
  }

  // Try silent refresh first if non-interactive
  if (!interactive) {
    baseParams.set('prompt', 'none');
  }
  const authUrl = `${GOOGLE_AUTH_URL}?${baseParams.toString()}`;
  const respUrl = await launchWebAuthFlowAsync(authUrl, interactive);
  const parsed = parseOAuthHashToken(respUrl);
  if (!parsed?.accessToken) {
    throw new Error('未能从 Google 授权回调解析访问令牌');
  }
  await saveConfig({
    google_web_access_token: parsed.accessToken,
    google_web_token_expires_at: Date.now() + parsed.expiresInSec * 1000,
  });
  return parsed.accessToken;
}

function getChromeNativeAuthToken(interactive) {
  return new Promise((resolve, reject) => {
    if (!chrome?.identity?.getAuthToken) {
      reject(new Error('NO_GET_AUTH_TOKEN'));
      return;
    }
    chrome.identity.getAuthToken({ interactive }, (result) => {
      if (chrome.runtime.lastError) {
        reject(new Error(chrome.runtime.lastError.message || 'Google 登录已取消'));
        return;
      }
      const token = typeof result === 'string' ? result : result?.token;
      if (!token) {
        reject(new Error('未能获取 Google 访问令牌'));
        return;
      }
      resolve(token);
    });
  });
}

async function getAuthTokenAsync(interactive, { forceRefresh = false } = {}) {
  if (isEdgeBrowser()) {
    return getTokenViaWebAuthFlow(interactive, { forceRefresh });
  }
  try {
    return await getChromeNativeAuthToken(interactive);
  } catch (err) {
    const msg = String(err?.message || '');
    const unsupported = msg === 'NO_GET_AUTH_TOKEN' ||
      /not supported|not available|edge|OAuth2 not granted/i.test(msg);
    if (unsupported && chrome?.identity?.launchWebAuthFlow) {
      return getTokenViaWebAuthFlow(interactive, { forceRefresh });
    }
    throw err;
  }
}

async function removeCachedTokenAsync(token) {
  if (token && chrome?.identity?.removeCachedAuthToken && !isEdgeBrowser()) {
    await new Promise((resolve) => chrome.identity.removeCachedAuthToken({ token }, () => resolve()));
  }
  await saveConfig({ google_web_access_token: '', google_web_token_expires_at: 0 });
}

async function fetchGoogleProfile(accessToken) {
  try {
    const resp = await fetch(USERINFO_API, {
      headers: { Authorization: `Bearer ${accessToken}` },
    });
    if (!resp.ok) return { email: '', name: '' };
    const obj = await resp.json();
    return {
      email: String(obj.email || '').trim(),
      name: String(obj.name || '').trim(),
    };
  } catch {
    return { email: '', name: '' };
  }
}

export async function signInGoogleOneTap() {
  const token = await getAuthTokenAsync(true);
  const profile = await fetchGoogleProfile(token);
  const state = await loadState();
  const prevEmail = state.config.google_account_email || '';
  const email = profile.email || prevEmail;
  const name = profile.name || state.config.google_account_name || '';
  const nextCfg = await saveConfig({
    sync_provider: 'gdrive_oauth',
    google_account_email: email,
    google_account_name: name,
    google_drive_file_id: email !== prevEmail ? '' : state.config.google_drive_file_id,
  });
  return {
    success: true,
    email: nextCfg.google_account_email,
    name: nextCfg.google_account_name,
    message: `已登录 Google 账号：${name ? `${name} (${email})` : (email || 'Google 账号')}`,
  };
}

export async function signOutGoogle() {
  try {
    const state = await loadState();
    const cached = state.config.google_web_access_token || await getAuthTokenAsync(false).catch(() => '');
    if (cached) {
      await fetch(`https://oauth2.googleapis.com/revoke?token=${encodeURIComponent(cached)}`, { method: 'POST' }).catch(() => {});
      await removeCachedTokenAsync(cached);
    }
    if (chrome?.identity?.clearAllCachedAuthTokens && !isEdgeBrowser()) {
      await new Promise((r) => chrome.identity.clearAllCachedAuthTokens(() => r()));
    }
  } catch {
    // Best-effort revoke
  }
  await saveConfig({
    google_account_email: '',
    google_account_name: '',
    google_drive_file_id: '',
    google_web_access_token: '',
    google_web_token_expires_at: 0,
  });
  return { success: true, message: '已退出 Google 账号' };
}

async function withGoogleTokenRetry(fn) {
  let token = await getAuthTokenAsync(false).catch(async () => getAuthTokenAsync(true));
  try {
    return await fn(token);
  } catch (err) {
    if (err && err.status === 401) {
      await removeCachedTokenAsync(token);
      token = await getAuthTokenAsync(false, { forceRefresh: true }).catch(() =>
        getAuthTokenAsync(true, { forceRefresh: true }),
      );
      return await fn(token);
    }
    throw err;
  }
}

export function buildSyncPayloadFromState(state) {
  const now = Date.now();
  const prunedVocab = Object.values(state.vocabMap).filter((e) => !isExpiredTombstone(e, now));
  const payload = {
    schemaVersion: 1,
    exportedAt: now,
    config: exportSharedConfig(state.config),
    vocab: prunedVocab,
    vocabTestHistory: state.vocabTestHistory || [],
  };
  const hasStats = Object.keys(state.wordStats?.youtubeWordCounts || {}).length > 0 ||
    (state.wordStats?.tvShows || []).length > 0;
  if (hasStats) {
    payload.wordStats = state.wordStats;
  }
  return JSON.stringify(payload);
}

export async function applyRemoteSyncPayload(remoteText, { forceConfigOverwrite = false } = {}) {
  const root = JSON.parse(remoteText);
  const state = await loadState();

  const nextConfig = mergeSharedConfig(state.config, root.config, { forceOverwrite: forceConfigOverwrite });
  const vocabMap = { ...state.vocabMap };
  const incomingVocab = Array.isArray(root.vocab) ? root.vocab : [];
  const mergeStats = mergeVocabMaps(vocabMap, incomingVocab, { preferIncomingFieldsWhenBlankOnly: false });

  const nextHistory = Array.isArray(root.vocabTestHistory)
    ? mergeTestHistory(state.vocabTestHistory, root.vocabTestHistory)
    : state.vocabTestHistory;
  const nextWordStats = root.wordStats && typeof root.wordStats === 'object'
    ? mergeWordStats(state.wordStats, root.wordStats)
    : state.wordStats;

  await chrome.storage.local.set({
    config: nextConfig,
    vocabMap,
    vocabTestHistory: nextHistory,
    wordStats: nextWordStats,
  });

  return mergeStats;
}

export function isAutoSyncConfigured(cfg) {
  if (!cfg || !cfg.auto_sync_enabled) return false;
  const provider = cfg.sync_provider || 'gdrive_oauth';
  if (provider === 'gdrive_oauth') return Boolean(cfg.google_account_email);
  if (provider === 'webdav') return Boolean(cfg.webdav_username && cfg.webdav_password);
  if (provider === 'gist') return Boolean(cfg.gist_token);
  return false;
}

export function extractDriveFileIds(driveListObj) {
  const files = Array.isArray(driveListObj?.files) ? driveListObj.files : [];
  const seen = new Set();
  const out = [];
  for (const f of files) {
    const id = typeof f?.id === 'string' ? f.id.trim() : '';
    if (id && !seen.has(id)) {
      seen.add(id);
      out.push(id);
    }
  }
  return out;
}

async function driveListAppDataFileIds(token) {
  const q = encodeURIComponent(`name='${SYNC_FILENAME}' and trashed=false`);
  const orderBy = encodeURIComponent('modifiedTime desc');
  const resp = await fetch(
    `${DRIVE_FILES_API}?spaces=appDataFolder&q=${q}&orderBy=${orderBy}&fields=files(id,name,modifiedTime)&pageSize=10`,
    { headers: { Authorization: `Bearer ${token}` } },
  );
  if (resp.status === 401) throw Object.assign(new Error('HTTP 401'), { status: 401 });
  if (!resp.ok) throw new Error(`查询 Google 云盘失败 (HTTP ${resp.status})`);
  const data = await resp.json();
  return extractDriveFileIds(data);
}

async function driveDeleteFileQuietly(token, fileId) {
  const resp = await fetch(`${DRIVE_FILES_API}/${encodeURIComponent(fileId)}`, {
    method: 'DELETE',
    headers: { Authorization: `Bearer ${token}` },
  });
  if (resp.status === 401) throw Object.assign(new Error('HTTP 401'), { status: 401 });
}

async function driveDownloadFileOrNull(token, fileId) {
  const resp = await fetch(`${DRIVE_FILES_API}/${encodeURIComponent(fileId)}?alt=media`, {
    headers: { Authorization: `Bearer ${token}` },
  });
  if (resp.status === 401) throw Object.assign(new Error('HTTP 401'), { status: 401 });
  if (resp.status === 404) return null;
  if (!resp.ok) throw new Error(`下载 Google 云盘备份失败 (HTTP ${resp.status})`);
  return resp.text();
}

async function driveCreateAppDataFile(token, payloadJson) {
  const boundary = `polysub_boundary_${Date.now()}`;
  const metadata = JSON.stringify({ name: SYNC_FILENAME, parents: ['appDataFolder'] });
  const body =
    `--${boundary}\r\n` +
    'Content-Type: application/json; charset=UTF-8\r\n\r\n' +
    `${metadata}\r\n` +
    `--${boundary}\r\n` +
    'Content-Type: application/json; charset=UTF-8\r\n\r\n' +
    `${payloadJson}\r\n` +
    `--${boundary}--\r\n`;

  const resp = await fetch(`${DRIVE_UPLOAD_API}?uploadType=multipart&fields=id`, {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${token}`,
      'Content-Type': `multipart/related; boundary=${boundary}`,
    },
    body,
  });
  if (resp.status === 401) throw Object.assign(new Error('HTTP 401'), { status: 401 });
  if (!resp.ok) throw new Error(`创建 Google 云盘备份失败 (HTTP ${resp.status})`);
  const data = await resp.json();
  return data.id || '';
}

async function driveUpdateFile(token, fileId, payloadJson) {
  const resp = await fetch(`${DRIVE_UPLOAD_API}/${encodeURIComponent(fileId)}?uploadType=media`, {
    method: 'PATCH',
    headers: {
      Authorization: `Bearer ${token}`,
      'Content-Type': 'application/json; charset=UTF-8',
    },
    body: payloadJson,
  });
  if (resp.status === 401) throw Object.assign(new Error('HTTP 401'), { status: 401 });
  if (resp.status === 404) throw Object.assign(new Error('HTTP 404'), { status: 404 });
  if (!resp.ok) throw new Error(`更新 Google 云盘备份失败 (HTTP ${resp.status})`);
}

async function syncGoogleDrive(mode) {
  let state = await loadState();
  if (!state.config.google_account_email) {
    const profile = await withGoogleTokenRetry((t) => fetchGoogleProfile(t));
    if (profile.email || profile.name) {
      await saveConfig({
        google_account_email: profile.email,
        google_account_name: profile.name,
      });
      state = await loadState();
    }
  }

  // Always list newest-first across appDataFolder so concurrent first-time syncs on two devices
  // automatically self-heal into one canonical polysub_sync.json without split-brain.
  const remoteIds = await withGoogleTokenRetry((t) => driveListAppDataFileIds(t));
  let primaryId = remoteIds[0] || '';
  const duplicateIds = remoteIds.length > 1 ? remoteIds.slice(1) : [];
  await saveConfig({ google_drive_file_id: primaryId });

  let added = 0;
  let updated = 0;
  if (remoteIds.length > 0 && mode !== 'PUSH_OVERWRITE') {
    const orderedOldestFirst = [...remoteIds].reverse();
    for (let i = 0; i < orderedOldestFirst.length; i++) {
      const id = orderedOldestFirst[i];
      const remote = await withGoogleTokenRetry((t) => driveDownloadFileOrNull(t, id));
      if (remote && remote.trim()) {
        const isNewest = i === orderedOldestFirst.length - 1;
        const res = await applyRemoteSyncPayload(remote, { forceConfigOverwrite: mode === 'PULL_MERGE' && isNewest });
        added += res.added;
        updated += res.updated;
      }
    }
  } else if (remoteIds.length === 0 && mode === 'PULL_MERGE') {
    return { success: false, message: 'Google 云盘尚未找到备份文件，请先执行一次「立即双向同步」' };
  }

  if (mode !== 'PULL_MERGE') {
    state = await loadState();
    const payload = buildSyncPayloadFromState(state);
    if (!primaryId) {
      primaryId = await withGoogleTokenRetry((t) => driveCreateAppDataFile(t, payload));
      await saveConfig({ google_drive_file_id: primaryId });
    } else {
      try {
        await withGoogleTokenRetry((t) => driveUpdateFile(t, primaryId, payload));
      } catch (err) {
        if (err?.status === 404) {
          primaryId = await withGoogleTokenRetry((t) => driveCreateAppDataFile(t, payload));
          await saveConfig({ google_drive_file_id: primaryId });
        } else {
          throw err;
        }
      }
    }
    for (const dupId of duplicateIds) {
      await withGoogleTokenRetry((t) => driveDeleteFileQuietly(t, dupId)).catch(() => {});
    }
  }

  state = await loadState();
  const total = Object.values(state.vocabMap).filter((e) => !e.deleted).length;
  const acct = state.config.google_account_email || 'Google 云盘';
  const message = mode === 'PUSH_OVERWRITE'
    ? `已覆盖上传至 ${acct}（共 ${total} 词）`
    : mode === 'PULL_MERGE'
      ? `已从 ${acct} 拉取合并（新增 ${added}，更新 ${updated}，共 ${total} 词）`
      : `${acct} 双向同步完成（新增 ${added}，更新 ${updated}，共 ${total} 词）`;
  return { success: true, message };
}

async function syncWebDav(mode) {
  let state = await loadState();
  const baseUrl = (state.config.webdav_url || '').trim().replace(/\/+$/, '');
  const username = (state.config.webdav_username || '').trim();
  const password = state.config.webdav_password || '';
  const relPath = (state.config.webdav_path || 'PolySub/polysub_sync.json').trim().replace(/^\/+/, '');

  if (!/^https?:\/\//i.test(baseUrl)) throw new Error('请填写有效的 WebDAV 服务器地址');
  if (!username || !password) throw new Error('请填写 WebDAV 账号与应用专用密码');

  const authHeader = 'Basic ' + btoa(unescape(encodeURIComponent(`${username}:${password}`)));
  const targetUrl = `${baseUrl}/${relPath}`;

  let added = 0;
  let updated = 0;
  if (mode !== 'PUSH_OVERWRITE') {
    const resp = await fetch(targetUrl, { headers: { Authorization: authHeader } });
    if (resp.status === 401 || resp.status === 403) {
      throw new Error(`WebDAV 认证失败 (HTTP ${resp.status})`);
    }
    if (resp.ok) {
      const text = await resp.text();
      if (text.trim()) {
        const res = await applyRemoteSyncPayload(text, { forceConfigOverwrite: mode === 'PULL_MERGE' });
        added = res.added;
        updated = res.updated;
      }
    } else if (resp.status === 404 && mode === 'PULL_MERGE') {
      return { success: false, message: `云端尚未找到备份文件：${relPath}` };
    } else if (resp.status !== 404) {
      throw new Error(`WebDAV 读取失败 (HTTP ${resp.status})`);
    }
  }

  if (mode !== 'PULL_MERGE') {
    const segs = relPath.split('/').slice(0, -1).filter(Boolean);
    let dir = baseUrl;
    for (const seg of segs) {
      dir = `${dir}/${seg}`;
      await fetch(dir, { method: 'MKCOL', headers: { Authorization: authHeader } }).catch(() => {});
    }
    state = await loadState();
    const payload = buildSyncPayloadFromState(state);
    const putResp = await fetch(targetUrl, {
      method: 'PUT',
      headers: {
        Authorization: authHeader,
        'Content-Type': 'application/json; charset=UTF-8',
      },
      body: payload,
    });
    if (!putResp.ok) throw new Error(`WebDAV 写入失败 (HTTP ${putResp.status})`);
  }

  state = await loadState();
  const total = Object.values(state.vocabMap).filter((e) => !e.deleted).length;
  return {
    success: true,
    message: `WebDAV 同步完成（新增 ${added}，更新 ${updated}，共 ${total} 词）`,
  };
}

export async function extractGistContent(gistObj, rawFetcher) {
  const files = gistObj?.files || {};
  const fileObj = files[SYNC_FILENAME] || Object.values(files).find((f) => f && typeof f === 'object');
  if (!fileObj) return null;
  if ((fileObj.truncated || fileObj.content == null) && typeof fileObj.raw_url === 'string' && fileObj.raw_url.startsWith('https://')) {
    return rawFetcher(fileObj.raw_url);
  }
  return fileObj.content || null;
}

async function syncGitHubGist(mode) {
  let state = await loadState();
  const token = (state.config.gist_token || '').trim();
  if (!token) throw new Error('请先填写 GitHub Personal Access Token（需勾选 gist 权限）');
  let gistId = (state.config.gist_id || '').trim();

  const headers = {
    Authorization: `Bearer ${token}`,
    Accept: 'application/vnd.github+json',
    'Content-Type': 'application/json; charset=UTF-8',
  };

  let added = 0;
  let updated = 0;

  if (gistId && mode !== 'PUSH_OVERWRITE') {
    const resp = await fetch(`https://api.github.com/gists/${encodeURIComponent(gistId)}`, { headers });
    if (resp.status === 404) {
      if (mode === 'PULL_MERGE') {
        return { success: false, message: '未找到该 Gist (HTTP 404)，请检查 Gist ID 或先双向同步重建' };
      }
      gistId = '';
      await saveConfig({ gist_id: '' });
    } else if (!resp.ok) {
      throw new Error(`Gist 读取失败 (HTTP ${resp.status})`);
    } else {
      const obj = await resp.json();
      const content = await extractGistContent(obj, async (rawUrl) => {
        const r = await fetch(rawUrl, { headers: { Authorization: `Bearer ${token}` } });
        if (!r.ok) throw new Error(`下载完整 Gist 失败 (HTTP ${r.status})`);
        return r.text();
      });
      if (content && content.trim()) {
        const res = await applyRemoteSyncPayload(content, { forceConfigOverwrite: mode === 'PULL_MERGE' });
        added = res.added;
        updated = res.updated;
      }
    }
  } else if (!gistId && mode === 'PULL_MERGE') {
    return { success: false, message: '请先填写 Gist ID 或执行一次双向同步自动创建' };
  }

  if (mode !== 'PULL_MERGE') {
    state = await loadState();
    const payload = buildSyncPayloadFromState(state);
    const body = JSON.stringify({
      description: 'PolySub Vocabulary & Learning Settings Sync',
      public: false,
      files: { [SYNC_FILENAME]: { content: payload } },
    });
    if (!gistId) {
      const resp = await fetch('https://api.github.com/gists', { method: 'POST', headers, body });
      if (!resp.ok) throw new Error(`创建 Gist 失败 (HTTP ${resp.status})`);
      const created = await resp.json();
      gistId = created.id || '';
      await saveConfig({ gist_id: gistId });
    } else {
      const resp = await fetch(`https://api.github.com/gists/${encodeURIComponent(gistId)}`, {
        method: 'PATCH',
        headers,
        body,
      });
      if (resp.status === 404) {
        const createResp = await fetch('https://api.github.com/gists', { method: 'POST', headers, body });
        if (!createResp.ok) throw new Error(`重建 Gist 失败 (HTTP ${createResp.status})`);
        const created = await createResp.json();
        gistId = created.id || '';
        await saveConfig({ gist_id: gistId });
      } else if (!resp.ok) {
        throw new Error(`更新 Gist 失败 (HTTP ${resp.status})`);
      }
    }
  }

  state = await loadState();
  const total = Object.values(state.vocabMap).filter((e) => !e.deleted).length;
  return {
    success: true,
    message: `GitHub Gist 同步成功 (${gistId.slice(0, 8)}…，新增 ${added}，更新 ${updated}，共 ${total} 词)`,
  };
}

export async function runCloudSync(mode = 'BIDIRECTIONAL_MERGE', { silentAuto = false } = {}) {
  const state = await loadState();
  const provider = state.config.sync_provider || 'gdrive_oauth';
  let outcome;
  try {
    if (provider === 'webdav') {
      outcome = await syncWebDav(mode);
    } else if (provider === 'gist') {
      outcome = await syncGitHubGist(mode);
    } else {
      outcome = await syncGoogleDrive(mode);
    }
  } catch (err) {
    outcome = { success: false, message: `同步失败：${err?.message || String(err)}` };
  }

  if (silentAuto && !outcome.success) {
    return outcome;
  }

  const now = Date.now();
  const d = new Date(now);
  const pad = (n) => String(n).padStart(2, '0');
  const timeStr = `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
  await saveConfig({
    last_sync_time_ms: outcome.success ? now : state.config.last_sync_time_ms,
    last_sync_summary: outcome.success ? `${timeStr} · ${outcome.message}` : outcome.message,
  });
  return outcome;
}
