/* =========================================================
   API helper (вынесено из app.js для удобства поддержки)
   ========================================================= */
let API_PREFIX = '';
let API_PREFIX_READY = null;

async function detectApiPrefix() {
  // Detect by checking a JSON endpoint and validating content-type.
  // In Docker/nginx, non-/api routes often return index.html with HTTP 200 (text/html),
  // so "status OK" is not enough.
  const tryProbeJson = async (url) => {
    try {
      const res = await fetch(url, {
        method: 'GET',
        headers: { 'Content-Type': 'application/json' },
        cache: 'no-store',
      });
      if (!res || !res.ok) return false;
      const ct = (res.headers && res.headers.get) ? (res.headers.get('content-type') || '') : '';
      return ct.toLowerCase().includes('application/json');
    } catch (_) {
      return false;
    }
  };

  // Endpoint exists in backend as /dict/infra-types. In docker it is exposed via /api/dict/infra-types.
  if (await tryProbeJson('/dict/infra-types')) {
    API_PREFIX = '';
    return API_PREFIX;
  }
  if (await tryProbeJson('/api/dict/infra-types')) {
    API_PREFIX = '/api';
    return API_PREFIX;
  }
  // fallback: keep old default
  API_PREFIX = '/api';
  return API_PREFIX;
}

function ensureApiPrefix() {
  if (!API_PREFIX_READY) {
    API_PREFIX_READY = detectApiPrefix();
  }
  return API_PREFIX_READY;
}

async function fetchApi(path, fetchOpts = {}, extra = {}) {
  const { signal: userSignal, timeoutMs: optTimeoutMs, jsonContentType } = extra || {};
  const timeoutMs = optTimeoutMs != null ? optTimeoutMs : 30000;
  const controller = new AbortController();
  const t = setTimeout(() => controller.abort(new Error('timeout')), timeoutMs);
  let onUserAbort;
  if (userSignal) {
    if (userSignal.aborted) {
      clearTimeout(t);
      throw new DOMException('Aborted', 'AbortError');
    }
    onUserAbort = () => controller.abort(new DOMException('Aborted', 'AbortError'));
    userSignal.addEventListener('abort', onUserAbort);
  }
  try {
    await ensureApiPrefix();
    const headers = { ...(fetchOpts.headers || {}) };
    if (jsonContentType) {
      headers['Content-Type'] = headers['Content-Type'] || 'application/json';
    }
    return await fetch((API_PREFIX || '') + path, {
      ...fetchOpts,
      headers,
      signal: controller.signal,
    });
  } finally {
    clearTimeout(t);
    if (userSignal && onUserAbort) userSignal.removeEventListener('abort', onUserAbort);
  }
}

async function api(path, opts = {}) {
  const { signal: userSignal, timeoutMs: optTimeoutMs, ...fetchOpts } = opts;
  const res = await fetchApi(path, fetchOpts, { signal: userSignal, timeoutMs: optTimeoutMs, jsonContentType: true });
  if (!res.ok) {
    const txt = await res.text().catch(() => res.statusText);
    let msg = txt;
    try {
      const j = JSON.parse(txt);
      if (j.detail) msg = typeof j.detail === 'string' ? j.detail : JSON.stringify(j.detail);
      else if (j.message) msg = j.message;
    } catch (_) {
      /* не JSON */
    }
    const err = new Error(msg || res.statusText);
    err.status = res.status;
    throw err;
  }
  if (res.status === 204 || res.status === 205) return null;
  const bodyText = await res.text();
  if (bodyText == null || String(bodyText).trim() === '') {
    return null;
  }
  try {
    return JSON.parse(bodyText);
  } catch (_) {
    return null;
  }
}

const get  = (path) => api(path);
const getText = async (path, opts = {}) => {
  const res = await fetchApi(path, { method: 'GET', cache: 'no-store', ...(opts || {}) }, { jsonContentType: false });
  if (!res.ok) {
    const txt = await res.text().catch(() => res.statusText);
    const err = new Error(txt || res.statusText);
    err.status = res.status;
    throw err;
  }
  return await res.text();
};
/** @param {object} [extra] — например { signal, timeoutMs } для отмены длинных запросов */
const post = (path, body, extra = {}) => api(path, { method: 'POST', body: JSON.stringify(body), ...extra });
const put  = (path, body) => api(path, { method: 'PUT',  body: JSON.stringify(body) });
const patch = (path, body) => api(path, { method: 'PATCH', body: JSON.stringify(body) });
const del  = (path) => api(path, { method: 'DELETE' });

/** POST multipart (без Content-Type: json — граница для FormData выставит браузер). */
async function postFormData(path, formData, opts = {}) {
  const res = await fetchApi(
    path,
    { method: 'POST', body: formData },
    { timeoutMs: opts.timeoutMs != null ? opts.timeoutMs : 120000, jsonContentType: false }
  );
  if (!res.ok) {
    const txt = await res.text().catch(() => res.statusText);
    let msg = txt;
    try {
      const j = JSON.parse(txt);
      if (j.detail) msg = typeof j.detail === 'string' ? j.detail : JSON.stringify(j.detail);
      else if (j.message) msg = j.message;
    } catch (_) {
      /* не JSON */
    }
    const err = new Error(msg || res.statusText);
    err.status = res.status;
    throw err;
  }
  const bodyText = await res.text();
  if (bodyText == null || String(bodyText).trim() === '') {
    return null;
  }
  try {
    return JSON.parse(bodyText);
  } catch (_) {
    return null;
  }
}

