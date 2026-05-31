// Thin wrapper around fetch with three responsibilities:
//   1. Prepend VITE_API_BASE so the same React build can run on any node.
//      Defaults to '' (relative), which lets the Vite dev proxy in
//      vite.config.js forward /api/* to the backend on 8080.
//   2. Inject the HTTP Basic Authorization header from localStorage if the
//      user is logged in. The contract requires plain user+bcrypt with no
//      tokens, so we just resend the credentials on every request.
//   3. On 401, clear stored credentials and bounce the user to /login so
//      the React app can never get stuck on a stale auth state.

const API_BASE = import.meta.env.VITE_API_BASE || '';

const STORAGE_KEY = 'dhms.auth';

export const auth = {
  // Build "Basic base64(user:pass)" without using btoa(unicodeMess) traps.
  basicHeader(username, password) {
    const utf8 = new TextEncoder().encode(`${username}:${password}`);
    let bin = '';
    utf8.forEach((b) => { bin += String.fromCharCode(b); });
    return `Basic ${btoa(bin)}`;
  },

  load() {
    try {
      const raw = localStorage.getItem(STORAGE_KEY);
      return raw ? JSON.parse(raw) : null;
    } catch {
      return null;
    }
  },

  save(record) {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(record));
  },

  clear() {
    localStorage.removeItem(STORAGE_KEY);
  },

  isLoggedIn() {
    return this.load() != null;
  },
};

async function request(path, options = {}) {
  const headers = { 'Content-Type': 'application/json', ...(options.headers || {}) };
  const stored = auth.load();
  if (stored && stored.authorization && !headers.Authorization) {
    headers.Authorization = stored.authorization;
  }

  const res = await fetch(`${API_BASE}${path}`, { ...options, headers });

  if (res.status === 401) {
    // Stale or missing credentials. Drop them and bounce to login.
    auth.clear();
    if (typeof window !== 'undefined' && window.location.pathname !== '/login') {
      window.location.assign('/login');
    }
    throw new Error('401 Unauthorized');
  }
  if (!res.ok) {
    const text = await res.text().catch(() => '');
    throw new Error(`${res.status} ${res.statusText}: ${text}`);
  }
  if (res.status === 204) return null;
  return res.json();
}

export const api = {
  base: API_BASE,
  get: (path, headers) => request(path, { headers }),
  post: (path, body, headers) => request(path, { method: 'POST', body: JSON.stringify(body), headers }),
  put: (path, body, headers) => request(path, { method: 'PUT', body: JSON.stringify(body), headers }),
  del: (path, headers) => request(path, { method: 'DELETE', headers }),
};
