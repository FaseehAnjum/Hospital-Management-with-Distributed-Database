import { useEffect, useState } from 'react';
import { api } from '../api.js';

// Cluster page (M8: fault tolerance + cluster introspection).
//
// Shows:
//   1. Per-node health badges (pings each node's DB via the backend)
//   2. EXPLAIN VERBOSE runner on global views (criterion #1 proof)
//   3. pg_locks viewer (criterion #2 proof)
//   4. pg_prepared_xacts viewer (criterion #4 proof)
//   5. Global patients with degraded-mode indicator (criterion #5 proof)
export default function Cluster() {
  return (
    <div className="p-8 space-y-6">
      <div>
        <h1 className="text-2xl font-semibold">Cluster</h1>
        <p className="text-sm text-slate-500">
          Cluster health, EXPLAIN runner, lock inspector, and 2PC monitor.
        </p>
      </div>
      <NodeHealthPanel />
      <ExplainPanel />
      <PreparedXactsPanel />
      <LocksPanel />
      <GlobalPatientsPanel />
    </div>
  );
}

function NodeHealthPanel() {
  const [nodes, setNodes] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  async function reload() {
    setLoading(true); setError('');
    try {
      setNodes(await api.get('/api/cluster/nodes'));
    } catch (e) { setError(e.message); }
    finally { setLoading(false); }
  }

  useEffect(() => { reload(); }, []);

  return (
    <section className="rounded border border-slate-200 bg-white p-4">
      <div className="flex items-center justify-between">
        <h2 className="font-medium">Node health (criterion #5: site autonomy)</h2>
        <button type="button" onClick={reload}
                className="text-xs text-slate-500 hover:text-slate-700">
          {loading ? 'Checking...' : 'Refresh'}
        </button>
      </div>
      {error && (
        <div className="mt-2 rounded bg-red-50 border border-red-200 px-3 py-2 text-sm text-red-700">{error}</div>
      )}
      <div className="mt-3 grid grid-cols-1 sm:grid-cols-3 gap-3">
        {nodes.map((n) => (
          <div key={n.branchId}
               className={'rounded border p-3 ' +
                 (n.status === 'UP'
                   ? 'border-emerald-200 bg-emerald-50'
                   : 'border-red-200 bg-red-50')}>
            <div className="flex items-center gap-2">
              <span className={'inline-block w-2.5 h-2.5 rounded-full ' +
                (n.status === 'UP' ? 'bg-emerald-500' : 'bg-red-500')} />
              <span className="font-medium text-sm">{n.nodeId}</span>
              <span className="text-xs text-slate-500">({n.branch})</span>
              {n.local && <span className="text-xs bg-slate-200 text-slate-600 px-1.5 py-0.5 rounded">local</span>}
            </div>
            <div className="mt-1 text-xs text-slate-600">
              Branch {n.branchId} &mdash; {n.status}
            </div>
            {n.error && (
              <div className="mt-1 text-xs text-red-600 truncate" title={n.error}>{n.error}</div>
            )}
          </div>
        ))}
      </div>
    </section>
  );
}

function ExplainPanel() {
  const [view, setView] = useState('global_patients');
  const [plan, setPlan] = useState(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  async function run() {
    setBusy(true); setError(''); setPlan(null);
    try {
      const r = await api.get(`/api/cluster/explain?view=${view}`);
      setPlan(r.plan);
    } catch (e) { setError(e.message); }
    finally { setBusy(false); }
  }

  return (
    <section className="rounded border border-slate-200 bg-white p-4">
      <div className="flex items-center justify-between">
        <h2 className="font-medium">EXPLAIN VERBOSE (criterion #1: distributed query processing)</h2>
      </div>
      <div className="mt-3 flex gap-3 items-end max-w-xl">
        <label className="block flex-1">
          <span className="text-xs text-slate-500">Global view</span>
          <select value={view} onChange={(e) => setView(e.target.value)}
                  className="mt-1 block w-full rounded border border-slate-300 px-2 py-1.5 text-sm">
            <option value="global_patients">global_patients</option>
            <option value="global_bills">global_bills</option>
            <option value="global_inventory">global_inventory</option>
          </select>
        </label>
        <button type="button" onClick={run} disabled={busy}
                className="rounded bg-slate-900 text-white text-sm px-4 py-2 hover:bg-slate-800 disabled:opacity-50">
          {busy ? 'Running...' : 'Run EXPLAIN'}
        </button>
      </div>
      {error && (
        <div className="mt-3 rounded bg-red-50 border border-red-200 px-3 py-2 text-sm text-red-700">{error}</div>
      )}
      {plan && (
        <pre className="mt-3 rounded bg-slate-900 text-emerald-300 text-xs p-4 overflow-x-auto max-h-80">
          {plan.join('\n')}
        </pre>
      )}
    </section>
  );
}

function PreparedXactsPanel() {
  const [rows, setRows] = useState(null);
  const [busy, setBusy] = useState(false);

  async function reload() {
    setBusy(true);
    try { setRows(await api.get('/api/cluster/prepared')); }
    catch { setRows([]); }
    finally { setBusy(false); }
  }

  useEffect(() => { reload(); }, []);

  return (
    <section className="rounded border border-indigo-200 bg-white p-4">
      <div className="flex items-center justify-between">
        <h2 className="font-medium text-indigo-900">pg_prepared_xacts (criterion #4: 2PC monitor)</h2>
        <button type="button" onClick={reload}
                className="text-xs text-slate-500 hover:text-slate-700">
          {busy ? 'Loading...' : 'Refresh'}
        </button>
      </div>
      {rows !== null && rows.length === 0 && (
        <p className="mt-2 text-sm text-slate-500">No in-flight prepared transactions.</p>
      )}
      {rows !== null && rows.length > 0 && (
        <table className="mt-3 w-full text-sm">
          <thead>
            <tr className="text-left text-slate-500 border-b border-slate-200">
              <th className="py-2 px-2">GID</th>
              <th className="px-2">Prepared at</th>
              <th className="px-2">Owner</th>
              <th className="px-2">Database</th>
            </tr>
          </thead>
          <tbody>
            {rows.map((r, i) => (
              <tr key={i} className="border-b border-slate-100">
                <td className="py-1.5 px-2 font-mono text-xs">{r.gid}</td>
                <td className="px-2 text-xs">{r.prepared}</td>
                <td className="px-2">{r.owner}</td>
                <td className="px-2">{r.database}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}

function LocksPanel() {
  const [rows, setRows] = useState(null);
  const [busy, setBusy] = useState(false);

  async function reload() {
    setBusy(true);
    try { setRows(await api.get('/api/cluster/locks')); }
    catch { setRows([]); }
    finally { setBusy(false); }
  }

  return (
    <section className="rounded border border-slate-200 bg-white p-4">
      <div className="flex items-center justify-between">
        <h2 className="font-medium">pg_locks (criterion #2: concurrency control)</h2>
        <button type="button" onClick={reload}
                className="text-xs text-slate-500 hover:text-slate-700">
          {busy ? 'Loading...' : 'Load locks'}
        </button>
      </div>
      {rows !== null && rows.length === 0 && (
        <p className="mt-2 text-sm text-slate-500">No user-table locks currently held.</p>
      )}
      {rows !== null && rows.length > 0 && (
        <div className="mt-3 overflow-x-auto">
          <table className="w-full text-sm">
            <thead>
              <tr className="text-left text-slate-500 border-b border-slate-200">
                <th className="py-2 px-2">Relation</th>
                <th className="px-2">Mode</th>
                <th className="px-2">Granted</th>
                <th className="px-2">PID</th>
                <th className="px-2">User</th>
                <th className="px-2">State</th>
                <th className="px-2">Query</th>
              </tr>
            </thead>
            <tbody>
              {rows.map((r, i) => (
                <tr key={i} className="border-b border-slate-100">
                  <td className="py-1.5 px-2 font-mono text-xs">{r.relation}</td>
                  <td className="px-2 text-xs">{r.mode}</td>
                  <td className="px-2">{r.granted ? 'yes' : 'no'}</td>
                  <td className="px-2 tabular-nums">{r.pid}</td>
                  <td className="px-2">{r.usename}</td>
                  <td className="px-2 text-xs">{r.state}</td>
                  <td className="px-2 text-xs truncate max-w-[200px]" title={r.query}>{r.query}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}

function GlobalPatientsPanel() {
  const [data, setData] = useState(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  async function reload() {
    setBusy(true); setError('');
    try {
      setData(await api.get('/api/patients/global'));
    } catch (e) { setError(e.message); }
    finally { setBusy(false); }
  }

  return (
    <section className="rounded border border-slate-200 bg-white p-4">
      <div className="flex items-center justify-between">
        <h2 className="font-medium">Global patients (criterion #5: fault tolerance)</h2>
        <button type="button" onClick={reload}
                className="text-xs text-slate-500 hover:text-slate-700">
          {busy ? 'Loading...' : 'Load global patients'}
        </button>
      </div>
      {error && (
        <div className="mt-2 rounded bg-red-50 border border-red-200 px-3 py-2 text-sm text-red-700">{error}</div>
      )}
      {data && (
        <>
          {data.degraded && (
            <div className="mt-2 rounded bg-amber-50 border border-amber-200 px-3 py-2 text-sm text-amber-800">
              Degraded mode: showing local data only.
              Missing branches: {data.missingBranches?.join(', ') || 'unknown'}.
              {data.error && <span className="block text-xs mt-1">{data.error}</span>}
            </div>
          )}
          {!data.degraded && (
            <div className="mt-2 rounded bg-emerald-50 border border-emerald-200 px-3 py-2 text-sm text-emerald-700">
              All nodes responding. Showing {data.patients?.length || 0} patients across all branches.
            </div>
          )}
          {data.patients && data.patients.length > 0 && (
            <table className="mt-3 w-full text-sm">
              <thead>
                <tr className="text-left text-slate-500 border-b border-slate-200">
                  <th className="py-2 px-2">Branch</th>
                  <th className="px-2">ID</th>
                  <th className="px-2">CNIC</th>
                  <th className="px-2">Name</th>
                  <th className="px-2">Gender</th>
                  <th className="px-2">Contact</th>
                </tr>
              </thead>
              <tbody>
                {data.patients.map((p, i) => (
                  <tr key={i} className="border-b border-slate-100">
                    <td className="py-1.5 px-2">{p.branchId}</td>
                    <td className="px-2">{p.id}</td>
                    <td className="px-2 font-mono text-xs">{p.cnic}</td>
                    <td className="px-2">{p.fullName}</td>
                    <td className="px-2">{p.gender}</td>
                    <td className="px-2">{p.contact}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </>
      )}
    </section>
  );
}
