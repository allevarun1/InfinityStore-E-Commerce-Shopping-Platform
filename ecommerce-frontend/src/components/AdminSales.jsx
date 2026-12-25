import React, { useEffect, useState } from 'react';
import { ApiService } from '../services/api';
import { useToast } from '../contexts/ToastContext';
import { inr } from '../lib/format';

/** Today, or some days ago, on the Indian calendar, as yyyy-mm-dd. */
const indianDay = (daysAgo = 0) =>
  new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Kolkata' }).format(new Date(Date.now() - daysAgo * 24 * 60 * 60 * 1000));
const PERIODS = [['Today', 0], ['Last 7 days', 6], ['Last 30 days', 29], ['Last 90 days', 89]];

function Table({ caption, first, rows, units, note }) {
  return (
    <div>
      <table>
        <caption>{caption}</caption>
        <thead><tr><th scope="col">{first}</th><th scope="col">Orders</th>{units && <th scope="col">Sarees</th>}<th scope="col">Revenue</th></tr></thead>
        <tbody>
          {rows.map(r => (
            <tr key={r.label}><td>{r.label}</td><td>{r.orders}</td>{units && <td>{r.units}</td>}<td>{inr(r.revenue)}</td></tr>
          ))}
        </tbody>
      </table>
      {note && <p className="admin-hint">{note}</p>}
    </div>
  );
}

function PixelSetting() {
  const toast = useToast();
  const [id, setId] = useState('');
  const [busy, setBusy] = useState(false);
  useEffect(() => { ApiService.analyticsSettings().then(s => setId(s.metaPixelId || '')).catch(() => {}); }, []);
  const save = (e) => {
    e.preventDefault();
    setBusy(true);
    ApiService.saveAnalyticsSettings(id.trim())
      .then(s => { setId(s.metaPixelId || ''); toast.success(s.metaPixelId ? 'Meta Pixel saved. It loads for shoppers who accept cookies.' : 'Meta Pixel is off.'); })
      .catch(err => toast.error(err.response?.data?.message || 'Could not save the Pixel ID'))
      .finally(() => setBusy(false));
  };
  return (
    <form className="admin-card" onSubmit={save} style={{ maxWidth: 520, marginTop: 28 }}>
      <h3>Meta Pixel ID</h3>
      <p className="admin-hint">Copy the number from Meta Events Manager. Leave it empty to turn the pixel off.</p>
      <label htmlFor="px-id" style={{ display: 'block' }}>Pixel ID</label>
      <input id="px-id" inputMode="numeric" maxLength={20} value={id} onChange={e => setId(e.target.value.replace(/\D/g, ''))} />
      <div style={{ marginTop: 12 }}><button type="submit" className="btn btn-primary" disabled={busy}>Save</button></div>
    </form>
  );
}

/** Which ads, places and sarees bring paid orders. Totals only: no customer is named. */
export function AdminSales() {
  const [from, setFrom] = useState(indianDay(29));
  const [to, setTo] = useState(indianDay());
  const [report, setReport] = useState(null);
  const [error, setError] = useState('');

  useEffect(() => {
    if (!from || !to) return undefined;
    let current = true;
    setError('');
    ApiService.salesReport(from, to)
      .then(r => { if (current) setReport(r); })
      .catch(err => { if (current) { setReport(null); setError(err.response?.data?.message || 'Could not load the report. Try again in a moment.'); } });
    return () => { current = false; };
  }, [from, to]);

  return (
    <div className="tab-content">
      <p className="admin-hint">Paid orders only. Unpaid, cancelled, refunded and test orders are left out. Days are Indian days.</p>
      <div className="chips" role="group" aria-label="Period">
        {PERIODS.map(([label, ago]) => {
          const on = from === indianDay(ago) && to === indianDay();
          return <button key={label} type="button" className={on ? 'on' : ''} aria-pressed={on} onClick={() => { setFrom(indianDay(ago)); setTo(indianDay()); }}>{label}</button>;
        })}
      </div>
      <div className="sales-dates">
        <label>From <input type="date" value={from} max={to} onChange={e => setFrom(e.target.value)} /></label>
        <label>To <input type="date" value={to} min={from} max={indianDay()} onChange={e => setTo(e.target.value)} /></label>
      </div>

      {error && <p className="admin-warn" role="alert">{error}</p>}
      {report && (
        <>
          <p role="status"><strong>{report.orders} paid {report.orders === 1 ? 'order' : 'orders'}</strong> · {inr(report.revenue)} received, including delivery</p>
          {report.orders > 0 && (
            <div className="sales-tables">
              <Table caption="By source" first="Source / campaign" rows={report.bySource}
                note="Unknown means the link had no tag, or the shopper did not accept cookies." />
              <Table caption="By saree" first="Saree" rows={report.byProduct} units note="Saree revenue leaves out delivery." />
              <Table caption="By city" first="City" rows={report.byCity} />
              <Table caption="By PIN code" first="PIN code" rows={report.byPincode} />
            </div>
          )}
        </>
      )}
      <PixelSetting />
    </div>
  );
}
