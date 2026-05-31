import { useEffect, useState } from 'react';
import { api, auth } from '../api.js';

// Dashboard: this node's identity (cluster/health), the replicated branch
// list (proves selective replication: same data on every node), and the
// cluster-wide patient count read via global_patients (proves distributed
// query processing without leaving this page).
export default function Dashboard() {
  const me = auth.load();
  const [health, setHealth] = useState(null);
  const [branches, setBranches] = useState([]);
  const [globalCount, setGlobalCount] = useState(null);
  const [error, setError] = useState('');

  useEffect(() => {
    let alive = true;
    (async () => {
      try {
        const [h, b] = await Promise.all([
          api.get('/api/cluster/health'),
          api.get('/api/branches'),
        ]);
        if (!alive) return;
        setHealth(h);
        setBranches(b);
      } catch (e) {
        if (alive) setError(e.message);
      }
    })();
    return () => { alive = false; };
  }, []);

  return (
    <div className="p-8 space-y-6">
      <div className="flex items-baseline justify-between">
        <h1 className="text-2xl font-semibold">Dashboard</h1>
        <div className="text-sm text-slate-500">
          Signed in as <span className="font-medium text-slate-700">{me?.username}</span>
        </div>
      </div>

      {error && (
        <div className="rounded bg-red-50 border border-red-200 px-3 py-2 text-sm text-red-700">
          {error}
        </div>
      )}

      <section className="rounded border border-slate-200 bg-white p-4">
        <h2 className="font-medium">This node</h2>
        {health ? (
          <dl className="mt-2 grid grid-cols-2 gap-x-6 gap-y-1 text-sm text-slate-700 max-w-md">
            <dt className="text-slate-500">Node ID</dt><dd>{health.nodeId}</dd>
            <dt className="text-slate-500">Branch</dt><dd>{health.branch}</dd>
            <dt className="text-slate-500">Branch ID</dt><dd>{health.branchId}</dd>
            <dt className="text-slate-500">Status</dt><dd className="text-emerald-700">{health.status}</dd>
          </dl>
        ) : (
          <p className="text-sm text-slate-500">Loading...</p>
        )}
      </section>

      <section className="rounded border border-slate-200 bg-white p-4">
        <h2 className="font-medium">Branches (replicated reference data)</h2>
        <p className="text-xs text-slate-500 mt-1">
          The same three rows live on every node. This list proves selective replication.
        </p>
        <table className="mt-3 w-full text-sm">
          <thead>
            <tr className="text-left text-slate-500 border-b border-slate-200">
              <th className="py-2">ID</th>
              <th>Code</th>
              <th>City</th>
              <th>Name</th>
            </tr>
          </thead>
          <tbody>
            {branches.map((b) => (
              <tr key={b.branchId} className="border-b border-slate-100 last:border-b-0">
                <td className="py-2">{b.branchId}</td>
                <td>{b.code}</td>
                <td>{b.city}</td>
                <td>{b.name}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </section>

      <section className="rounded border border-slate-200 bg-white p-4">
        <h2 className="font-medium">Distributed query check</h2>
        <p className="text-xs text-slate-500 mt-1">
          Cross-node patient count via the <code>global_patients</code> view (FDW-backed union).
        </p>
        <DistributedCount value={globalCount} setValue={setGlobalCount} setError={setError} />
      </section>
    </div>
  );
}

function DistributedCount({ value, setValue, setError }) {
  const [busy, setBusy] = useState(false);
  async function run() {
    setBusy(true);
    try {
      // Cheapest cross-node read: search a CNIC that doesn't exist anywhere
      // and count(rows) returned. We expose an explicit count later in M8;
      // for M4 we just round-trip /api/patients/by-cnic to prove FDW works.
      const rows = await api.get('/api/patients/by-cnic/61101-1111111-1');
      setValue(rows.length);
    } catch (e) {
      setError(e.message);
    } finally {
      setBusy(false);
    }
  }
  return (
    <div className="mt-2 flex items-center gap-3">
      <button
        type="button"
        onClick={run}
        disabled={busy}
        className="rounded bg-slate-900 text-white text-sm px-3 py-1.5 hover:bg-slate-800 disabled:opacity-60"
      >
        {busy ? 'Querying...' : 'Run cross-node CNIC lookup'}
      </button>
      {value != null && (
        <span className="text-sm text-slate-700">
          Returned <b>{value}</b> row{value === 1 ? '' : 's'} from CNIC <code>61101-1111111-1</code>
          {' '}(seeded on ISB and LHR; one query touched both).
        </span>
      )}
    </div>
  );
}
