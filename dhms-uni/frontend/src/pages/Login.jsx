import { useState } from 'react';
import { useNavigate, useLocation } from 'react-router-dom';
import { api, auth } from '../api.js';

// Login screen.
//
// We do NOT use server-side sessions or tokens. The user types their
// username + password, we build "Authorization: Basic base64(user:pass)",
// hit GET /api/auth/me to validate, and on 200 stash {username, roles,
// authorization} in localStorage. Every subsequent request reads that
// header back. This is exactly the contract: plain user + bcrypt, no
// tokens, no sign-up.
export default function Login() {
  const nav = useNavigate();
  const loc = useLocation();
  const redirectTo = loc.state?.from || '/dashboard';

  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  async function onSubmit(e) {
    e.preventDefault();
    setError('');
    setBusy(true);
    try {
      const authorization = auth.basicHeader(username, password);
      // Hit /me with the proposed credentials. If they're wrong, server
      // returns 401 and api.js will throw + clear nothing (we haven't
      // saved yet). If 200, we save and route to wherever they came from.
      const me = await api.get('/api/auth/me', { Authorization: authorization });
      auth.save({
        username: me.username,
        roles: me.roles,
        authorization,
      });
      nav(redirectTo, { replace: true });
    } catch (err) {
      setError(err.message.includes('401') ? 'Invalid username or password.' : err.message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="min-h-screen flex items-center justify-center bg-slate-50">
      <form onSubmit={onSubmit} className="w-96 bg-white rounded-lg shadow p-6 space-y-4">
        <div>
          <h1 className="text-xl font-semibold">DHMS-Uni</h1>
          <p className="text-sm text-slate-500">Sign in to continue</p>
        </div>

        <label className="block">
          <span className="text-sm text-slate-700">Username</span>
          <input
            type="text"
            autoComplete="username"
            value={username}
            onChange={(e) => setUsername(e.target.value)}
            required
            className="mt-1 block w-full rounded border border-slate-300 px-3 py-2 focus:outline-none focus:ring-2 focus:ring-slate-400"
          />
        </label>

        <label className="block">
          <span className="text-sm text-slate-700">Password</span>
          <input
            type="password"
            autoComplete="current-password"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            required
            className="mt-1 block w-full rounded border border-slate-300 px-3 py-2 focus:outline-none focus:ring-2 focus:ring-slate-400"
          />
        </label>

        {error && (
          <div className="rounded bg-red-50 border border-red-200 px-3 py-2 text-sm text-red-700">
            {error}
          </div>
        )}

        <button
          type="submit"
          disabled={busy}
          className="w-full rounded bg-slate-900 text-white px-3 py-2 font-medium hover:bg-slate-800 disabled:opacity-60"
        >
          {busy ? 'Signing in...' : 'Sign in'}
        </button>

        <div className="text-xs text-slate-500 pt-2 border-t border-slate-100">
          Demo accounts: <code>admin / admin123</code> &middot; <code>cashier / cashier123</code>
        </div>
      </form>
    </div>
  );
}
