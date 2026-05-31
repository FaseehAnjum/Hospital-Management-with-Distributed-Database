import { useEffect, useState } from 'react';
import { Navigate, NavLink, Outlet, Route, Routes, useLocation, useNavigate } from 'react-router-dom';
import { api, auth } from './api.js';
import Login from './pages/Login.jsx';
import Dashboard from './pages/Dashboard.jsx';
import Patients from './pages/Patients.jsx';
import Pharmacy from './pages/Pharmacy.jsx';
import Cluster from './pages/Cluster.jsx';

const navItems = [
  { to: '/dashboard', label: 'Dashboard' },
  { to: '/patients',  label: 'Patients'  },
  { to: '/pharmacy',  label: 'Pharmacy'  },
  { to: '/cluster',   label: 'Cluster'   },
];

// Wraps authenticated routes. If no credentials are stored, redirect to
// /login and remember where the user wanted to go so we can bounce back
// after a successful sign-in.
function RequireAuth({ children }) {
  const loc = useLocation();
  if (!auth.isLoggedIn()) {
    return <Navigate to="/login" replace state={{ from: loc.pathname }} />;
  }
  return children;
}

// Top-level shell shown ONLY to authenticated users: sidebar with nav links,
// node identity badge, sign-out button, plus an <Outlet/> for the page.
function AppShell() {
  const nav = useNavigate();
  const me = auth.load();
  const [health, setHealth] = useState(null);

  useEffect(() => {
    api.get('/api/cluster/health')
       .then(setHealth)
       .catch(() => setHealth(null));
  }, []);

  function signOut() {
    auth.clear();
    nav('/login', { replace: true });
  }

  return (
    <div className="min-h-screen flex bg-slate-50">
      <aside className="w-56 bg-slate-900 text-slate-100 p-4 flex flex-col">
        <div>
          <div className="text-lg font-semibold">DHMS-Uni</div>
          <div className="text-xs text-slate-400">
            {health ? `${health.nodeId} / ${health.branch}` : 'connecting...'}
          </div>
        </div>

        <nav className="flex flex-col gap-1 mt-6">
          {navItems.map((item) => (
            <NavLink
              key={item.to}
              to={item.to}
              className={({ isActive }) =>
                `px-3 py-2 rounded text-sm ${isActive ? 'bg-slate-700' : 'hover:bg-slate-800'}`
              }
            >
              {item.label}
            </NavLink>
          ))}
        </nav>

        <div className="mt-auto pt-4 border-t border-slate-800">
          <div className="text-xs text-slate-400 mb-2">
            {me?.username ?? 'unknown'} ({(me?.roles ?? []).join(', ').replace(/ROLE_/g, '')})
          </div>
          <button
            type="button"
            onClick={signOut}
            className="w-full text-sm px-3 py-1.5 rounded bg-slate-700 hover:bg-slate-600"
          >
            Sign out
          </button>
        </div>
      </aside>

      <main className="flex-1 overflow-x-hidden">
        <Outlet />
      </main>
    </div>
  );
}

export default function App() {
  return (
    <Routes>
      <Route path="/login" element={<Login />} />
      <Route
        element={
          <RequireAuth>
            <AppShell />
          </RequireAuth>
        }
      >
        <Route path="/"          element={<Navigate to="/dashboard" replace />} />
        <Route path="/dashboard" element={<Dashboard />} />
        <Route path="/patients"  element={<Patients  />} />
        <Route path="/pharmacy"  element={<Pharmacy  />} />
        <Route path="/cluster"   element={<Cluster   />} />
      </Route>
      <Route path="*" element={<Navigate to="/dashboard" replace />} />
    </Routes>
  );
}
