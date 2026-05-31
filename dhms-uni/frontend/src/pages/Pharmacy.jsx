import { useEffect, useState } from 'react';
import { api } from '../api.js';

// Pharmacy page (Milestone 5).
//
// Lists THIS node's pharmacy_inventory rows joined with medicine names and
// unit prices. Each row has a "Sell" button that fires
// POST /api/inventory/sell (server-side: SELECT FOR UPDATE + UPDATE +
// INSERT audit_log inside one transaction).
//
// The Stress Test panel fires N concurrent sells of one unit against the
// chosen row to prove the row lock + CHECK (stock >= 0) keep the system
// honest under contention. The summary shows successes vs rejections vs
// final stock so the invariant
//
//     successes <= initial_stock,  final_stock = initial_stock - successes
//
// is visible at a glance.
//
// Transfer (deadlock prevention + 2PC) lands in Milestones 6-7 and will be
// added to this same page.
export default function Pharmacy() {
  const [items, setItems] = useState([]);
  const [error, setError] = useState('');
  const [busyRow, setBusyRow] = useState(null);    // medicineId currently selling
  const [lastSell, setLastSell] = useState(null);

  async function reload() {
    setError('');
    try {
      setItems(await api.get('/api/inventory'));
    } catch (e) {
      setError(e.message);
    }
  }

  useEffect(() => { reload(); }, []);

  async function sell(medicineId, quantity) {
    setBusyRow(medicineId);
    setError('');
    try {
      const r = await api.post('/api/inventory/sell', { medicineId, quantity });
      setLastSell(r);
      await reload();
    } catch (e) {
      setError(e.message);
    } finally {
      setBusyRow(null);
    }
  }

  return (
    <div className="p-8 space-y-6">
      <div className="flex items-baseline justify-between">
        <div>
          <h1 className="text-2xl font-semibold">Pharmacy</h1>
          <p className="text-sm text-slate-500">
            Local inventory for this branch. Sell uses{' '}
            <code>SELECT ... FOR UPDATE</code> inside a transaction
            (criterion #2: concurrency control).
          </p>
        </div>
        <button
          type="button"
          onClick={reload}
          className="text-xs text-slate-500 hover:text-slate-700"
        >
          Refresh
        </button>
      </div>

      {error && (
        <div className="rounded bg-red-50 border border-red-200 px-3 py-2 text-sm text-red-700">
          {error}
        </div>
      )}

      {lastSell && (
        <div className="rounded bg-emerald-50 border border-emerald-200 px-3 py-2 text-sm text-emerald-800">
          Sold <b>{lastSell.quantity}</b> unit(s) of medicine #{lastSell.medicineId}.
          New stock: <b>{lastSell.newStock}</b>. audit_log id: {lastSell.auditId}.
        </div>
      )}

      <section className="rounded border border-slate-200 bg-white">
        <table className="w-full text-sm">
          <thead>
            <tr className="text-left text-slate-500 border-b border-slate-200">
              <th className="py-2 px-4">#</th>
              <th className="px-4">Medicine</th>
              <th className="px-4">Manufacturer</th>
              <th className="px-4">Unit price</th>
              <th className="px-4">Stock</th>
              <th className="px-4 text-right">Action</th>
            </tr>
          </thead>
          <tbody>
            {items.map((it) => (
              <tr key={it.medicineId} className="border-b border-slate-100 last:border-b-0">
                <td className="py-2 px-4 text-slate-500">{it.medicineId}</td>
                <td className="px-4 font-medium">{it.medicineName}</td>
                <td className="px-4 text-slate-600">{it.manufacturer}</td>
                <td className="px-4 tabular-nums">Rs. {it.unitPrice}</td>
                <td className="px-4">
                  <span
                    className={
                      'inline-block min-w-[3rem] tabular-nums ' +
                      (it.stock <= 10 ? 'text-amber-700 font-semibold' : 'text-slate-700')
                    }
                  >
                    {it.stock}
                  </span>
                </td>
                <td className="px-4 py-2 text-right">
                  <button
                    type="button"
                    onClick={() => sell(it.medicineId, 1)}
                    disabled={busyRow === it.medicineId || it.stock <= 0}
                    className="rounded bg-slate-900 text-white text-xs px-3 py-1.5 hover:bg-slate-800 disabled:opacity-40"
                  >
                    {busyRow === it.medicineId ? '...' : 'Sell 1'}
                  </button>
                </td>
              </tr>
            ))}
            {items.length === 0 && (
              <tr><td colSpan={6} className="px-4 py-6 text-center text-slate-500">No inventory.</td></tr>
            )}
          </tbody>
        </table>
      </section>

      <StressTestPanel items={items} onAfter={reload} />
      <TransferPanel items={items} onAfter={reload} />
      <DeadlockStressPanel items={items} onAfter={reload} />
      <RemoteTransferPanel items={items} onAfter={reload} />
    </div>
  );
}

function TransferPanel({ items, onAfter }) {
  const [fromId, setFromId] = useState(null);
  const [toId, setToId] = useState(null);
  const [qty, setQty] = useState(1);
  const [busy, setBusy] = useState(false);
  const [result, setResult] = useState(null);
  const [error, setError] = useState('');

  useEffect(() => {
    if (items.length >= 2) {
      if (fromId == null) setFromId(items[0].medicineId);
      if (toId == null)   setToId(items[1].medicineId);
    }
  }, [items]); // eslint-disable-line react-hooks/exhaustive-deps

  async function run(e) {
    e.preventDefault();
    setBusy(true); setError(''); setResult(null);
    try {
      const r = await api.post('/api/inventory/local-transfer', {
        fromMedicineId: Number(fromId),
        toMedicineId:   Number(toId),
        quantity:       Number(qty),
      });
      setResult(r);
      await onAfter();
    } catch (e) { setError(e.message); } finally { setBusy(false); }
  }

  return (
    <section className="rounded border border-slate-200 bg-white p-4">
      <div className="flex items-center justify-between">
        <h2 className="font-medium">Local transfer (deadlock prevention)</h2>
        <span className="text-xs text-slate-500">
          criterion #3: locks acquired in canonical (medicine_id ASC) order
        </span>
      </div>
      <form onSubmit={run} className="mt-3 grid grid-cols-1 sm:grid-cols-4 gap-3 max-w-3xl">
        <label className="block">
          <span className="text-xs text-slate-500">From medicine</span>
          <select value={fromId ?? ''} onChange={(e) => setFromId(Number(e.target.value))}
                  className="mt-1 block w-full rounded border border-slate-300 px-2 py-1.5 text-sm">
            {items.map((it) => (
              <option key={it.medicineId} value={it.medicineId}>
                #{it.medicineId} {it.medicineName} (stock {it.stock})
              </option>
            ))}
          </select>
        </label>
        <label className="block">
          <span className="text-xs text-slate-500">To medicine</span>
          <select value={toId ?? ''} onChange={(e) => setToId(Number(e.target.value))}
                  className="mt-1 block w-full rounded border border-slate-300 px-2 py-1.5 text-sm">
            {items.map((it) => (
              <option key={it.medicineId} value={it.medicineId}>
                #{it.medicineId} {it.medicineName} (stock {it.stock})
              </option>
            ))}
          </select>
        </label>
        <label className="block">
          <span className="text-xs text-slate-500">Quantity</span>
          <input type="number" min={1} value={qty} onChange={(e) => setQty(e.target.value)}
                 className="mt-1 block w-full rounded border border-slate-300 px-2 py-1.5 text-sm" />
        </label>
        <div className="flex items-end">
          <button type="submit" disabled={busy || fromId == null || toId == null || fromId === toId}
                  className="w-full rounded bg-slate-900 text-white text-sm px-3 py-2 hover:bg-slate-800 disabled:opacity-50">
            {busy ? 'Transferring...' : 'Transfer'}
          </button>
        </div>
      </form>
      {error && (
        <div className="mt-3 rounded bg-red-50 border border-red-200 px-3 py-2 text-sm text-red-700">{error}</div>
      )}
      {result && (
        <div className="mt-3 rounded bg-emerald-50 border border-emerald-200 px-3 py-2 text-sm text-emerald-800">
          Moved <b>{result.quantity}</b> units #{result.fromMedicineId} -> #{result.toMedicineId}.
          New stocks: <b>{result.fromStockAfter}</b> / <b>{result.toStockAfter}</b>. audit_log id: {result.auditId}.
        </div>
      )}
    </section>
  );
}

function DeadlockStressPanel({ items, onAfter }) {
  const [idA, setIdA] = useState(null);
  const [idB, setIdB] = useState(null);
  const [attempts, setAttempts] = useState(500);
  const [parallelism, setParallelism] = useState(64);
  const [busy, setBusy] = useState(false);
  const [result, setResult] = useState(null);
  const [error, setError] = useState('');

  useEffect(() => {
    if (items.length >= 2) {
      if (idA == null) setIdA(items[0].medicineId);
      if (idB == null) setIdB(items[1].medicineId);
    }
  }, [items]); // eslint-disable-line react-hooks/exhaustive-deps

  async function run() {
    setBusy(true); setError(''); setResult(null);
    try {
      const r = await api.post('/api/inventory/deadlock-stress', {
        medicineIdA: Number(idA),
        medicineIdB: Number(idB),
        attempts:    Number(attempts),
        parallelism: Number(parallelism),
      });
      setResult(r);
      await onAfter();
    } catch (e) { setError(e.message); } finally { setBusy(false); }
  }

  const massHolds = result && (result.initialStockA + result.initialStockB === result.finalStockA + result.finalStockB);
  const passed = result && result.deadlocks === 0 && result.errors === 0 && massHolds;

  return (
    <section className="rounded border border-slate-200 bg-white p-4">
      <div className="flex items-center justify-between">
        <h2 className="font-medium">Deadlock stress test</h2>
        <span className="text-xs text-slate-500">
          N parallel A&lt;-&gt;B transfers, random direction; deadlocks MUST be 0
        </span>
      </div>
      <div className="mt-3 grid grid-cols-1 sm:grid-cols-5 gap-3 max-w-4xl">
        <label className="block">
          <span className="text-xs text-slate-500">Medicine A</span>
          <select value={idA ?? ''} onChange={(e) => setIdA(Number(e.target.value))}
                  className="mt-1 block w-full rounded border border-slate-300 px-2 py-1.5 text-sm">
            {items.map((it) => (
              <option key={it.medicineId} value={it.medicineId}>
                #{it.medicineId} {it.medicineName}
              </option>
            ))}
          </select>
        </label>
        <label className="block">
          <span className="text-xs text-slate-500">Medicine B</span>
          <select value={idB ?? ''} onChange={(e) => setIdB(Number(e.target.value))}
                  className="mt-1 block w-full rounded border border-slate-300 px-2 py-1.5 text-sm">
            {items.map((it) => (
              <option key={it.medicineId} value={it.medicineId}>
                #{it.medicineId} {it.medicineName}
              </option>
            ))}
          </select>
        </label>
        <label className="block">
          <span className="text-xs text-slate-500">Attempts</span>
          <input type="number" min={1} max={1000} value={attempts}
                 onChange={(e) => setAttempts(e.target.value)}
                 className="mt-1 block w-full rounded border border-slate-300 px-2 py-1.5 text-sm" />
        </label>
        <label className="block">
          <span className="text-xs text-slate-500">Parallelism</span>
          <input type="number" min={1} max={64} value={parallelism}
                 onChange={(e) => setParallelism(e.target.value)}
                 className="mt-1 block w-full rounded border border-slate-300 px-2 py-1.5 text-sm" />
        </label>
        <div className="flex items-end">
          <button type="button" onClick={run}
                  disabled={busy || idA == null || idB == null || idA === idB}
                  className="w-full rounded bg-amber-500 text-white text-sm px-3 py-2 hover:bg-amber-600 disabled:opacity-50">
            {busy ? 'Running...' : 'Run stress'}
          </button>
        </div>
      </div>
      {error && (
        <div className="mt-3 rounded bg-red-50 border border-red-200 px-3 py-2 text-sm text-red-700">{error}</div>
      )}
      {result && (
        <div className="mt-4 rounded bg-slate-50 border border-slate-200 p-4 text-sm">
          <dl className="grid grid-cols-2 sm:grid-cols-4 gap-x-6 gap-y-2 text-slate-700">
            <div><dt className="text-slate-500 text-xs">Attempts</dt><dd className="tabular-nums">{result.attempts}</dd></div>
            <div><dt className="text-slate-500 text-xs">Parallelism</dt><dd className="tabular-nums">{result.parallelism}</dd></div>
            <div><dt className="text-slate-500 text-xs">Successes</dt><dd className="tabular-nums text-emerald-700">{result.successes}</dd></div>
            <div><dt className="text-slate-500 text-xs">Rejections</dt><dd className="tabular-nums text-amber-700">{result.rejections}</dd></div>
            <div><dt className="text-slate-500 text-xs">Deadlocks</dt><dd className={'tabular-nums ' + (result.deadlocks === 0 ? 'text-emerald-700' : 'text-red-700 font-semibold')}>{result.deadlocks}</dd></div>
            <div><dt className="text-slate-500 text-xs">Errors</dt><dd className="tabular-nums text-red-700">{result.errors}</dd></div>
            <div><dt className="text-slate-500 text-xs">Initial A + B</dt><dd className="tabular-nums">{result.initialStockA} + {result.initialStockB} = {result.initialStockA + result.initialStockB}</dd></div>
            <div><dt className="text-slate-500 text-xs">Final A + B</dt><dd className="tabular-nums">{result.finalStockA} + {result.finalStockB} = {result.finalStockA + result.finalStockB}</dd></div>
            <div><dt className="text-slate-500 text-xs">Duration</dt><dd className="tabular-nums">{result.durationMs} ms</dd></div>
            <div className="col-span-2 sm:col-span-3">
              <dt className="text-slate-500 text-xs">Invariants</dt>
              <dd className={passed ? 'text-emerald-700 font-medium' : 'text-red-700 font-medium'}>
                {passed
                  ? 'deadlocks=0  &  stockA+stockB conserved : PASS'
                  : `deadlocks=${result.deadlocks}, mass conserved=${massHolds} : FAIL`}
              </dd>
            </div>
          </dl>
        </div>
      )}
    </section>
  );
}

function StressTestPanel({ items, onAfter }) {
  const defaultId = items[0]?.medicineId ?? 1;
  const [medicineId, setMedicineId] = useState(defaultId);
  const [attempts, setAttempts] = useState(50);
  const [parallelism, setParallelism] = useState(16);
  const [busy, setBusy] = useState(false);
  const [result, setResult] = useState(null);
  const [error, setError] = useState('');

  // keep medicineId in sync once items load
  useEffect(() => {
    if (items.length && !items.find((i) => i.medicineId === medicineId)) {
      setMedicineId(items[0].medicineId);
    }
  }, [items]); // eslint-disable-line react-hooks/exhaustive-deps

  const target = items.find((i) => i.medicineId === medicineId);

  async function run() {
    setBusy(true);
    setError('');
    setResult(null);
    try {
      const r = await api.post('/api/inventory/stress-test', {
        medicineId,
        attempts: Number(attempts),
        parallelism: Number(parallelism),
      });
      setResult(r);
      await onAfter();
    } catch (e) {
      setError(e.message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="rounded border border-slate-200 bg-white p-4">
      <div className="flex items-center justify-between">
        <h2 className="font-medium">Stress test (concurrency proof)</h2>
        <span className="text-xs text-slate-500">
          fires N parallel sells of 1 unit; rejections are EXPECTED once stock hits zero
        </span>
      </div>

      <div className="mt-3 grid grid-cols-1 sm:grid-cols-4 gap-3 max-w-3xl">
        <label className="block">
          <span className="text-xs text-slate-500">Medicine</span>
          <select
            value={medicineId}
            onChange={(e) => setMedicineId(Number(e.target.value))}
            className="mt-1 block w-full rounded border border-slate-300 px-2 py-1.5 text-sm"
          >
            {items.map((it) => (
              <option key={it.medicineId} value={it.medicineId}>
                #{it.medicineId} {it.medicineName} (stock {it.stock})
              </option>
            ))}
          </select>
        </label>

        <label className="block">
          <span className="text-xs text-slate-500">Attempts</span>
          <input
            type="number" min={1} max={1000}
            value={attempts}
            onChange={(e) => setAttempts(e.target.value)}
            className="mt-1 block w-full rounded border border-slate-300 px-2 py-1.5 text-sm"
          />
        </label>

        <label className="block">
          <span className="text-xs text-slate-500">Parallelism</span>
          <input
            type="number" min={1} max={64}
            value={parallelism}
            onChange={(e) => setParallelism(e.target.value)}
            className="mt-1 block w-full rounded border border-slate-300 px-2 py-1.5 text-sm"
          />
        </label>

        <div className="flex items-end">
          <button
            type="button"
            onClick={run}
            disabled={busy || !target}
            className="w-full rounded bg-amber-500 text-white text-sm px-3 py-2 hover:bg-amber-600 disabled:opacity-60"
          >
            {busy ? 'Running...' : 'Run stress test'}
          </button>
        </div>
      </div>

      {error && (
        <div className="mt-3 rounded bg-red-50 border border-red-200 px-3 py-2 text-sm text-red-700">
          {error}
        </div>
      )}

      {result && (
        <div className="mt-4 rounded bg-slate-50 border border-slate-200 p-4 text-sm">
          <dl className="grid grid-cols-2 sm:grid-cols-4 gap-x-6 gap-y-2 text-slate-700">
            <div><dt className="text-slate-500 text-xs">Attempts</dt><dd className="tabular-nums">{result.attempts}</dd></div>
            <div><dt className="text-slate-500 text-xs">Parallelism</dt><dd className="tabular-nums">{result.parallelism}</dd></div>
            <div><dt className="text-slate-500 text-xs">Successes</dt><dd className="tabular-nums text-emerald-700">{result.successes}</dd></div>
            <div><dt className="text-slate-500 text-xs">Rejections</dt><dd className="tabular-nums text-amber-700">{result.rejections}</dd></div>
            <div><dt className="text-slate-500 text-xs">Errors</dt><dd className="tabular-nums text-red-700">{result.errors}</dd></div>
            <div><dt className="text-slate-500 text-xs">Final stock</dt><dd className="tabular-nums font-semibold">{result.finalStock}</dd></div>
            <div><dt className="text-slate-500 text-xs">Duration</dt><dd className="tabular-nums">{result.durationMs} ms</dd></div>
            <div>
              <dt className="text-slate-500 text-xs">Invariant</dt>
              <dd className={result.finalStock >= 0 ? 'text-emerald-700' : 'text-red-700'}>
                stock &gt;= 0 : {result.finalStock >= 0 ? 'HOLDS' : 'VIOLATED'}
              </dd>
            </div>
          </dl>
        </div>
      )}
    </section>
  );
}

function RemoteTransferPanel({ items, onAfter }) {
  const [branches, setBranches] = useState([]);
  const [targetBranch, setTargetBranch] = useState('');
  const [medicineId, setMedicineId] = useState(null);
  const [qty, setQty] = useState(10);
  const [failAfterPrepare, setFailAfterPrepare] = useState(false);
  const [busy, setBusy] = useState(false);
  const [result, setResult] = useState(null);
  const [error, setError] = useState('');

  useEffect(() => {
    api.get('/api/branches')
      .then((b) => setBranches(b))
      .catch(() => {});
  }, []);

  useEffect(() => {
    if (items.length && medicineId == null) {
      setMedicineId(items[0].medicineId);
    }
  }, [items]); // eslint-disable-line react-hooks/exhaustive-deps

  async function run(e) {
    e.preventDefault();
    setBusy(true); setError(''); setResult(null);
    try {
      const url = '/api/inventory/remote-transfer'
        + (failAfterPrepare ? '?failAfterPrepare=true' : '');
      const r = await api.post(url, {
        targetBranchId: Number(targetBranch),
        medicineId: Number(medicineId),
        quantity: Number(qty),
      });
      setResult(r);
      await onAfter();
    } catch (e) {
      setError(e.message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="rounded border border-indigo-200 bg-white p-4">
      <div className="flex items-center justify-between">
        <h2 className="font-medium text-indigo-900">Remote transfer (2PC)</h2>
        <span className="text-xs text-slate-500">
          criterion #4: PREPARE TRANSACTION / COMMIT PREPARED across two nodes
        </span>
      </div>
      <form onSubmit={run} className="mt-3 grid grid-cols-1 sm:grid-cols-5 gap-3 max-w-4xl">
        <label className="block">
          <span className="text-xs text-slate-500">Target branch</span>
          <select value={targetBranch} onChange={(e) => setTargetBranch(e.target.value)}
                  className="mt-1 block w-full rounded border border-slate-300 px-2 py-1.5 text-sm">
            <option value="">-- select --</option>
            {branches.map((b) => (
              <option key={b.branchId} value={b.branchId}>
                {b.code} (branch {b.branchId})
              </option>
            ))}
          </select>
        </label>
        <label className="block">
          <span className="text-xs text-slate-500">Medicine</span>
          <select value={medicineId ?? ''} onChange={(e) => setMedicineId(Number(e.target.value))}
                  className="mt-1 block w-full rounded border border-slate-300 px-2 py-1.5 text-sm">
            {items.map((it) => (
              <option key={it.medicineId} value={it.medicineId}>
                #{it.medicineId} {it.medicineName} (stock {it.stock})
              </option>
            ))}
          </select>
        </label>
        <label className="block">
          <span className="text-xs text-slate-500">Quantity</span>
          <input type="number" min={1} value={qty} onChange={(e) => setQty(e.target.value)}
                 className="mt-1 block w-full rounded border border-slate-300 px-2 py-1.5 text-sm" />
        </label>
        <label className="block">
          <span className="text-xs text-slate-500">Simulate failure</span>
          <div className="mt-2 flex items-center gap-2">
            <input type="checkbox" checked={failAfterPrepare}
                   onChange={(e) => setFailAfterPrepare(e.target.checked)}
                   className="rounded border-slate-300" />
            <span className="text-xs text-slate-600">Crash after PREPARE</span>
          </div>
        </label>
        <div className="flex items-end">
          <button type="submit" disabled={busy || !targetBranch || medicineId == null}
                  className="w-full rounded bg-indigo-600 text-white text-sm px-3 py-2 hover:bg-indigo-700 disabled:opacity-50">
            {busy ? 'Transferring...' : 'Transfer (2PC)'}
          </button>
        </div>
      </form>
      {error && (
        <div className="mt-3 rounded bg-red-50 border border-red-200 px-3 py-2 text-sm text-red-700">{error}</div>
      )}
      {result && (
        <div className="mt-4 rounded bg-indigo-50 border border-indigo-200 p-4 text-sm">
          <dl className="grid grid-cols-2 sm:grid-cols-4 gap-x-6 gap-y-2 text-slate-700">
            <div><dt className="text-slate-500 text-xs">GID</dt><dd className="font-mono text-xs">{result.gid}</dd></div>
            <div><dt className="text-slate-500 text-xs">Medicine</dt><dd>#{result.medicineId}</dd></div>
            <div><dt className="text-slate-500 text-xs">Quantity</dt><dd>{result.quantity}</dd></div>
            <div><dt className="text-slate-500 text-xs">Direction</dt><dd>branch {result.sourceBranchId} &rarr; branch {result.targetBranchId}</dd></div>
            <div><dt className="text-slate-500 text-xs">Source stock after</dt><dd className="tabular-nums font-semibold">{result.sourceStockAfter}</dd></div>
            <div><dt className="text-slate-500 text-xs">Target stock after</dt><dd className="tabular-nums font-semibold">{result.targetStockAfter}</dd></div>
            <div><dt className="text-slate-500 text-xs">Source audit</dt><dd>#{result.sourceAuditId}</dd></div>
            <div><dt className="text-slate-500 text-xs">Target audit</dt><dd>#{result.targetAuditId}</dd></div>
          </dl>
          <p className="mt-2 text-xs text-emerald-700 font-medium">
            Both nodes committed atomically via PREPARE TRANSACTION / COMMIT PREPARED.
          </p>
        </div>
      )}
    </section>
  );
}

