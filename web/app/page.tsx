'use client';

import { useCallback, useEffect, useMemo, useState } from 'react';
import type { Session } from '@supabase/supabase-js';
import { supabaseBrowser } from '@/lib/supabase';

type Tx = {
  id: string;
  amount: number;
  merchant: string | null;
  upi_id?: string | null;
  category: string;
  source: string;
  app_name?: string | null;
  payment_method?: string | null;
  occurred_at: string;
  note: string | null;
  status: string;
};

const CATEGORIES = [
  'Food & Groceries',
  'Dining',
  'Transport',
  'Fuel',
  'Shopping',
  'Bills',
  'Medical',
  'Entertainment',
  'Transfers',
  'Other',
];

const CATEGORY_COLORS: Record<string, string> = {
  'Food & Groceries': '#16a34a',
  Dining: '#ea580c',
  Transport: '#2563eb',
  Fuel: '#dc2626',
  Shopping: '#9333ea',
  Bills: '#0891b2',
  Medical: '#e11d48',
  Entertainment: '#d97706',
  Transfers: '#4f46e5',
  Other: '#64748b',
};

const db = supabaseBrowser();

export default function Home() {
  const [session, setSession] = useState<Session | null>(null);
  const [rows, setRows] = useState<Tx[]>([]);
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState('');

  const [amount, setAmount] = useState('');
  const [merchant, setMerchant] = useState('');
  const [category, setCategory] = useState('Other');
  const [note, setNote] = useState('');

  const [period, setPeriod] = useState<'month' | '30d' | 'week' | 'all'>('month');
  const [filterCategory, setFilterCategory] = useState('All');
  const [onlyReview, setOnlyReview] = useState(false);
  const [search, setSearch] = useState('');

  useEffect(() => {
    db.auth.getSession().then(({ data }) => setSession(data.session));
    const {
      data: { subscription },
    } = db.auth.onAuthStateChange((_e, s) => setSession(s));
    return () => subscription.unsubscribe();
  }, []);

  const load = useCallback(async () => {
    if (!session) return;
    const { data, error } = await db
      .from('transactions')
      .select('*')
      .order('occurred_at', { ascending: false })
      .limit(500);
    if (error) setMessage(error.message);
    else setRows((data as Tx[]) || []);
  }, [session]);

  useEffect(() => {
    load();
  }, [load]);

  const periodRows = useMemo(() => {
    const now = new Date();
    let cutoff = 0;
    if (period === 'month') {
      cutoff = new Date(now.getFullYear(), now.getMonth(), 1).getTime();
    } else if (period === '30d') {
      cutoff = now.getTime() - 30 * 24 * 60 * 60 * 1000;
    } else if (period === 'week') {
      const d = new Date(now);
      d.setHours(0, 0, 0, 0);
      d.setDate(d.getDate() - d.getDay());
      cutoff = d.getTime();
    }
    return cutoff === 0
      ? rows
      : rows.filter((r) => new Date(r.occurred_at).getTime() >= cutoff);
  }, [rows, period]);

  const total = useMemo(
    () => periodRows.reduce((s, r) => s + Number(r.amount), 0),
    [periodRows]
  );

  const categorySummary = useMemo(() => {
    const map = new Map<string, { total: number; count: number }>();
    for (const r of periodRows) {
      const cur = map.get(r.category) || { total: 0, count: 0 };
      cur.total += Number(r.amount);
      cur.count += 1;
      map.set(r.category, cur);
    }
    return Array.from(map.entries())
      .map(([cat, stats]) => ({ category: cat, ...stats }))
      .sort((a, b) => b.total - a.total);
  }, [periodRows]);

  const topMerchants = useMemo(() => {
    const map = new Map<string, { total: number; count: number }>();
    for (const r of periodRows) {
      const name = (r.merchant || 'Payment').trim();
      const cur = map.get(name) || { total: 0, count: 0 };
      cur.total += Number(r.amount);
      cur.count += 1;
      map.set(name, cur);
    }
    return Array.from(map.entries())
      .map(([name, stats]) => ({ name, ...stats }))
      .sort((a, b) => b.total - a.total)
      .slice(0, 5);
  }, [periodRows]);

  const filteredRows = useMemo(() => {
    const q = search.trim().toLowerCase();
    return periodRows.filter((r) => {
      if (filterCategory !== 'All' && r.category !== filterCategory) return false;
      if (onlyReview && r.status !== 'needs_review') return false;
      if (q) {
        const hay = `${r.merchant || ''} ${r.upi_id || ''} ${r.category} ${r.app_name || ''} ${r.note || ''}`.toLowerCase();
        if (!hay.includes(q)) return false;
      }
      return true;
    });
  }, [periodRows, filterCategory, onlyReview, search]);

  async function auth(kind: 'signIn' | 'signUp') {
    setBusy(true);
    setMessage('');
    const result =
      kind === 'signIn'
        ? await db.auth.signInWithPassword({ email, password })
        : await db.auth.signUp({ email, password });
    setBusy(false);
    if (result.error) setMessage(result.error.message);
    else
      setMessage(
        kind === 'signUp'
          ? 'Account created. Check your email if confirmation is enabled.'
          : 'Signed in.'
      );
  }

  async function add(e: React.FormEvent) {
    e.preventDefault();
    if (!session) return;
    setBusy(true);
    const { error } = await db.from('transactions').insert({
      amount: Number(amount),
      merchant: merchant || 'Cash expense',
      category,
      source: 'manual',
      note: note || null,
      status: 'confirmed',
      occurred_at: new Date().toISOString(),
      fingerprint: crypto.randomUUID(),
    });
    setBusy(false);
    if (error) setMessage(error.message);
    else {
      setAmount('');
      setMerchant('');
      setNote('');
      setMessage('Expense saved.');
      load();
    }
  }

  async function updateCategory(tx: Tx, newCategory: string) {
    const { error } = await db
      .from('transactions')
      .update({ category: newCategory, status: 'confirmed' })
      .eq('id', tx.id);
    if (error) {
      setMessage(error.message);
      return;
    }
    const pattern = (tx.upi_id || tx.merchant || '').trim().toLowerCase();
    if (pattern.length >= 2 && newCategory !== 'Other') {
      await db
        .from('merchant_rules')
        .upsert(
          { pattern, category: newCategory, updated_at: new Date().toISOString() },
          { onConflict: 'user_id,pattern' }
        );
    }
    load();
  }

  async function remove(id: string) {
    const { error } = await db.from('transactions').delete().eq('id', id);
    if (error) setMessage(error.message);
    else load();
  }

  if (!session) {
    return (
      <main className="auth">
        <section className="panel">
          <div className="eyebrow">PERSONAL FINANCE</div>
          <h1>Expense Tracker</h1>
          <p className="muted">
            Sign in or create an account to sync expenses across your Android app and web dashboard.
          </p>
          <label>
            Email
            <input
              type="email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              placeholder="you@example.com"
            />
          </label>
          <label>
            Password
            <input
              type="password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder="At least 6 characters"
            />
          </label>
          <div className="actions">
            <button disabled={busy} onClick={() => auth('signIn')}>
              Sign in
            </button>
            <button
              className="secondary"
              disabled={busy}
              onClick={() => auth('signUp')}
            >
              Create account
            </button>
          </div>
          {message && <p className="notice">{message}</p>}
        </section>
      </main>
    );
  }

  const reviewCount = periodRows.filter((r) => r.status === 'needs_review').length;

  return (
    <main className="wrap">
      <header>
        <div>
          <div className="eyebrow">YOUR MONEY, IN ONE PLACE</div>
          <h1>Expense overview</h1>
        </div>
        <div className="headerActions">
          <select
            className="periodSelect"
            value={period}
            onChange={(e) => setPeriod(e.target.value as 'month' | '30d' | 'week' | 'all')}
          >
            <option value="month">This Month</option>
            <option value="week">This Week</option>
            <option value="30d">Last 30 Days</option>
            <option value="all">All Time</option>
          </select>
          <button className="secondary" onClick={() => db.auth.signOut()}>
            Sign out
          </button>
        </div>
      </header>

      <section className="stats">
        <article>
          <span>Total spent</span>
          <strong>
            ₹{total.toLocaleString('en-IN', { maximumFractionDigits: 2 })}
          </strong>
          <small>{periodRows.length} transactions in selected period</small>
        </article>
        <article>
          <span>Top category</span>
          <strong>{categorySummary[0]?.category || '—'}</strong>
          <small>
            {categorySummary[0]
              ? `₹${categorySummary[0].total.toLocaleString('en-IN', { maximumFractionDigits: 0 })}`
              : 'No data yet'}
          </small>
        </article>
        <article>
          <span>Needs review</span>
          <strong>{reviewCount}</strong>
          <small>
            {reviewCount > 0
              ? 'Assign category in the table below'
              : 'All expenses categorized'}
          </small>
        </article>
      </section>

      <section className="gridTwo">
        <div className="panel">
          <h2>Where you spent it</h2>
          {categorySummary.length === 0 ? (
            <p className="muted">No spending recorded in this period.</p>
          ) : (
            <div className="breakdownList">
              {categorySummary.map((item) => {
                const pct = total > 0 ? Math.round((item.total / total) * 100) : 0;
                const color = CATEGORY_COLORS[item.category] || '#64748b';
                return (
                  <button
                    type="button"
                    key={item.category}
                    className={`breakdownItem ${filterCategory === item.category ? 'active' : ''}`}
                    onClick={() =>
                      setFilterCategory(
                        filterCategory === item.category ? 'All' : item.category
                      )
                    }
                  >
                    <div className="breakdownTop">
                      <span>
                        <i className="dot" style={{ background: color }} />
                        <strong>{item.category}</strong> ({item.count})
                      </span>
                      <span>
                        ₹{item.total.toLocaleString('en-IN', { maximumFractionDigits: 0 })} · {pct}%
                      </span>
                    </div>
                    <div className="barTrack">
                      <div
                        className="barFill"
                        style={{ width: `${pct}%`, background: color }}
                      />
                    </div>
                  </button>
                );
              })}
            </div>
          )}
        </div>

        <div className="panel">
          <h2>Top merchants</h2>
          {topMerchants.length === 0 ? (
            <p className="muted">No merchant data yet.</p>
          ) : (
            <div className="merchantList">
              {topMerchants.map((m) => (
                <div className="merchantRow" key={m.name}>
                  <div>
                    <strong>{m.name}</strong>
                    <small className="muted">
                      {m.count} payment{m.count === 1 ? '' : 's'}
                    </small>
                  </div>
                  <strong>
                    ₹{m.total.toLocaleString('en-IN', { maximumFractionDigits: 0 })}
                  </strong>
                </div>
              ))}
            </div>
          )}
        </div>
      </section>

      <section className="panel">
        <h2>Add an expense</h2>
        <form onSubmit={add} className="expenseForm">
          <label>
            Amount (₹)
            <input
              required
              type="number"
              min="0.01"
              step="0.01"
              value={amount}
              onChange={(e) => setAmount(e.target.value)}
              placeholder="500"
            />
          </label>
          <label>
            Merchant / description
            <input
              value={merchant}
              onChange={(e) => setMerchant(e.target.value)}
              placeholder="Mutton shop"
            />
          </label>
          <label>
            Category
            <select
              value={category}
              onChange={(e) => setCategory(e.target.value)}
            >
              {CATEGORIES.map((x) => (
                <option key={x}>{x}</option>
              ))}
            </select>
          </label>
          <label>
            Note
            <input
              value={note}
              onChange={(e) => setNote(e.target.value)}
              placeholder="Optional"
            />
          </label>
          <button disabled={busy}>Save expense</button>
        </form>
        {message && <p className="notice">{message}</p>}
      </section>

      <section className="panel">
        <div className="sectionHead">
          <h2>Transactions ({filteredRows.length})</h2>
          <div className="filterBar">
            <input
              className="searchInput"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="Search merchant or UPI..."
            />
            <select
              value={filterCategory}
              onChange={(e) => setFilterCategory(e.target.value)}
            >
              <option value="All">All categories</option>
              {CATEGORIES.map((c) => (
                <option key={c} value={c}>
                  {c}
                </option>
              ))}
            </select>
            <button
              type="button"
              className={onlyReview ? '' : 'secondary'}
              onClick={() => setOnlyReview(!onlyReview)}
            >
              Needs review ({reviewCount})
            </button>
            <button type="button" className="secondary" onClick={load}>
              Refresh
            </button>
          </div>
        </div>

        {filteredRows.length === 0 ? (
          <p className="muted">
            No matching expenses. Pay via GPay/PhonePe/Paytm on Android or add one above.
          </p>
        ) : (
          <div className="tableWrap">
            <table>
              <thead>
                <tr>
                  <th>Date</th>
                  <th>Merchant</th>
                  <th>Category</th>
                  <th>App / Source</th>
                  <th>Status</th>
                  <th className="right">Amount</th>
                  <th></th>
                </tr>
              </thead>
              <tbody>
                {filteredRows.map((r) => (
                  <tr key={r.id}>
                    <td>{new Date(r.occurred_at).toLocaleString('en-IN')}</td>
                    <td>
                      <div>{r.merchant || r.note || 'Payment'}</div>
                      {r.upi_id && <small className="muted">{r.upi_id}</small>}
                    </td>
                    <td>
                      <select
                        className="inlineSelect"
                        value={r.category}
                        onChange={(e) => updateCategory(r, e.target.value)}
                      >
                        {CATEGORIES.map((c) => (
                          <option key={c} value={c}>
                            {c}
                          </option>
                        ))}
                      </select>
                    </td>
                    <td>
                      {r.app_name || r.source}
                      {r.payment_method ? ` · ${r.payment_method}` : ''}
                    </td>
                    <td>
                      <span
                        className={
                          r.status === 'needs_review' ? 'pill review' : 'pill'
                        }
                      >
                        {r.status}
                      </span>
                    </td>
                    <td className="right">
                      ₹{Number(r.amount).toLocaleString('en-IN')}
                    </td>
                    <td>
                      <button
                        className="delete"
                        onClick={() => remove(r.id)}
                      >
                        Delete
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>

      <p className="foot">
        Private by account · Synced with Supabase · Auto-classified expenses
      </p>
    </main>
  );
}
