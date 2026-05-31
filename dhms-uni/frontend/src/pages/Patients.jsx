import { useEffect, useState } from 'react';
import { api } from '../api.js';

// Patients page.
//
// Two tables:
//   1. THIS NODE: GET /api/patients   (local fragment only)
//   2. GLOBAL  : GET /api/patients/by-cnic/{cnic}  (queries global_patients,
//      so the FDW union runs and rows from all 3 nodes can come back)
//
// The branch_id column on each row reveals where the row physically lives.
// During the demo the professor can search a duplicated CNIC and watch one
// query return rows tagged with two different branch_ids.
export default function Patients() {
  const [local, setLocal] = useState([]);
  const [localErr, setLocalErr] = useState('');

  const [cnic, setCnic] = useState('61101-1111111-1');
  const [global, setGlobal] = useState(null);
  const [globalErr, setGlobalErr] = useState('');
  const [busy, setBusy] = useState(false);

  async function reloadLocal() {
    setLocalErr('');
    try {
      setLocal(await api.get('/api/patients'));
    } catch (e) {
      setLocalErr(e.message);
    }
  }

  useEffect(() => { reloadLocal(); }, []);

  async function search(e) {
    e.preventDefault();
    setBusy(true);
    setGlobalErr('');
    try {
      const rows = await api.get(`/api/patients/by-cnic/${encodeURIComponent(cnic)}`);
      setGlobal(rows);
    } catch (e) {
      setGlobalErr(e.message);
      setGlobal(null);
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="p-8 space-y-8">
      <div>
        <h1 className="text-2xl font-semibold">Patients</h1>
        <p className="text-sm text-slate-500">
          Local CRUD lives on this node only. Cross-branch CNIC lookup goes through
          the <code>global_patients</code> view (postgres_fdw fan-out).
        </p>
      </div>

      <section className="rounded border border-slate-200 bg-white p-4">
        <div className="flex items-center justify-between">
          <h2 className="font-medium">Cross-branch CNIC lookup (distributed)</h2>
          <span className="text-xs text-slate-500">criterion #1: distributed query processing</span>
        </div>

        <form onSubmit={search} className="mt-3 flex gap-2">
          <input
            type="text"
            value={cnic}
            onChange={(e) => setCnic(e.target.value)}
            placeholder="CNIC e.g. 61101-1111111-1"
            className="flex-1 max-w-md rounded border border-slate-300 px-3 py-2 text-sm"
          />
          <button
            type="submit"
            disabled={busy}
            className="rounded bg-slate-900 text-white text-sm px-3 py-2 hover:bg-slate-800 disabled:opacity-60"
          >
            {busy ? 'Searching...' : 'Search all branches'}
          </button>
        </form>

        {globalErr && (
          <div className="mt-3 rounded bg-red-50 border border-red-200 px-3 py-2 text-sm text-red-700">
            {globalErr}
          </div>
        )}

        {global && (
          <PatientsTable
            rows={global}
            empty={`No patient with CNIC ${cnic} found on any node.`}
            highlightBranch
          />
        )}
      </section>

      <section className="rounded border border-slate-200 bg-white p-4">
        <div className="flex items-center justify-between">
          <h2 className="font-medium">This node's patients (local)</h2>
          <button
            type="button"
            onClick={reloadLocal}
            className="text-xs text-slate-500 hover:text-slate-700"
          >
            Refresh
          </button>
        </div>
        {localErr && (
          <div className="mt-3 rounded bg-red-50 border border-red-200 px-3 py-2 text-sm text-red-700">
            {localErr}
          </div>
        )}
        <PatientsTable rows={local} empty="No patients on this node yet." />
      </section>
    </div>
  );
}

function PatientsTable({ rows, empty, highlightBranch }) {
  if (!rows || rows.length === 0) {
    return <p className="mt-3 text-sm text-slate-500">{empty}</p>;
  }
  return (
    <div className="mt-3 overflow-x-auto">
      <table className="min-w-full text-sm">
        <thead>
          <tr className="text-left text-slate-500 border-b border-slate-200">
            <th className="py-2 pr-4">Branch</th>
            <th className="pr-4">ID</th>
            <th className="pr-4">CNIC</th>
            <th className="pr-4">Full name</th>
            <th className="pr-4">DOB</th>
            <th className="pr-4">Gender</th>
            <th className="pr-4">Contact</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((p) => (
            <tr key={`${p.branchId}-${p.id}`} className="border-b border-slate-100 last:border-b-0">
              <td className="py-2 pr-4">
                <span
                  className={
                    highlightBranch
                      ? 'inline-block rounded bg-slate-100 px-2 py-0.5 text-xs font-mono'
                      : 'text-slate-600'
                  }
                >
                  {p.branchId}
                </span>
              </td>
              <td className="pr-4">{p.id}</td>
              <td className="pr-4 font-mono text-xs">{p.cnic}</td>
              <td className="pr-4">{p.fullName}</td>
              <td className="pr-4">{p.dob ?? ''}</td>
              <td className="pr-4">{p.gender ?? ''}</td>
              <td className="pr-4">{p.contact ?? ''}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
