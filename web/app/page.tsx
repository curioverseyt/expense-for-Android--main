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
  trashed?: boolean | null;
  trashed_at?: string | null;
};

type StorageStats = {
  my_transactions_count: number;
  my_rules_count: number;
  my_estimated_bytes: number;
  db_total_bytes: number;
  db_quota_bytes: number;
};

type PeriodKey = 'week' | 'month' | '30d' | 'all';
type WalletFilter = 'all' | 'upi' | 'card' | 'cash';
type NavSection = 'overview' | 'transactions' | 'trash' | 'storage';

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

const CATEGORY_META: Record<string, { color: string; bg: string }> = {
  'Food & Groceries': { color: '#12C48B', bg: 'rgba(18, 196, 139, 0.14)' },
  Dining: { color: '#FF7A45', bg: 'rgba(255, 122, 69, 0.14)' },
  Transport: { color: '#3B82F6', bg: 'rgba(59, 130, 246, 0.14)' },
  Fuel: { color: '#EF4444', bg: 'rgba(239, 68, 68, 0.14)' },
  Shopping: { color: '#A855F7', bg: 'rgba(168, 85, 247, 0.14)' },
  Bills: { color: '#06B6D4', bg: 'rgba(6, 182, 212, 0.14)' },
  Medical: { color: '#EC4899', bg: 'rgba(236, 72, 153, 0.14)' },
  Entertainment: { color: '#F59E0B', bg: 'rgba(245, 158, 11, 0.14)' },
  Transfers: { color: '#6366F1', bg: 'rgba(99, 102, 241, 0.14)' },
  Other: { color: '#64748B', bg: 'rgba(100, 116, 139, 0.14)' },
};

const db = supabaseBrowser();

function formatInr(val: number, maxDecimals = 0): string {
  return `₹${val.toLocaleString('en-IN', { maximumFractionDigits: maxDecimals })}`;
}

function formatBytes(bytes: number): string {
  if (bytes <= 0) return '0 KB';
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

function formatDbError(msg: string): string {
  if (msg.toLowerCase().includes('permission denied')) {
    return `${msg} — Run the updated web/supabase/schema.sql (including GRANT statements) in your Supabase SQL Editor.`;
  }
  return msg;
}

function getWalletBucket(tx: Tx): WalletFilter {
  const method = (tx.payment_method || '').toLowerCase();
  const src = (tx.source || '').toLowerCase();
  if (src === 'cash' || src === 'manual' || method === 'cash') return 'cash';
  if (
    method.includes('card') ||
    method === 'net banking' ||
    method === 'bank' ||
    src === 'card_alert' ||
    src === 'net_banking'
  ) {
    return 'card';
  }
  if (method.includes('upi') || method === 'wallet' || src === 'notification') return 'upi';
  return 'card';
}

function getLocalDateString(d = new Date()): string {
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, '0');
  const day = String(d.getDate()).padStart(2, '0');
  return `${y}-${m}-${day}`;
}

function buildIsoFromDateInput(dateStr: string, refIso?: string): string {
  const todayStr = getLocalDateString();
  if (!refIso && dateStr === todayStr) return new Date().toISOString();
  const parts = dateStr.split('-').map(Number);
  if (parts.length !== 3 || parts.some(Number.isNaN)) return new Date().toISOString();
  const base = refIso ? new Date(refIso) : new Date();
  const target = new Date(
    parts[0],
    parts[1] - 1,
    parts[2],
    base.getHours(),
    base.getMinutes(),
    base.getSeconds()
  );
  return target.toISOString();
}

function formatDayHeading(iso: string): string {
  const d = new Date(iso);
  const now = new Date();
  const todayKey = now.toDateString();
  const yest = new Date(now);
  yest.setDate(now.getDate() - 1);
  const weekday = d.toLocaleDateString('en-IN', { weekday: 'long' });
  if (d.toDateString() === todayKey) return `Today · ${weekday}`;
  if (d.toDateString() === yest.toDateString()) return `Yesterday · ${weekday}`;
  return d.toLocaleDateString('en-IN', {
    weekday: 'short',
    day: '2-digit',
    month: 'short',
    year: 'numeric',
  });
}

function CategoryGlyph({ category }: { category: string }) {
  const props = {
    width: 18,
    height: 18,
    viewBox: '0 0 24 24',
    fill: 'none',
    stroke: 'currentColor',
    strokeWidth: 2,
    strokeLinecap: 'round' as const,
    strokeLinejoin: 'round' as const,
  };
  switch (category) {
    case 'Food & Groceries':
      return (
        <svg {...props}>
          <path d="M6 2L3 6v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2V6l-3-4z" />
          <line x1="3" y1="6" x2="21" y2="6" />
          <path d="M16 10a4 4 0 0 1-8 0" />
        </svg>
      );
    case 'Dining':
      return (
        <svg {...props}>
          <path d="M3 2v7c0 1.1.9 2 2 2h4a2 2 0 0 0 2-2V2" />
          <path d="M7 2v20" />
          <path d="M21 15V2v0a5 5 0 0 0-5 5v6c0 1.1.9 2 2 2h3Zm0 0v7" />
        </svg>
      );
    case 'Transport':
      return (
        <svg {...props}>
          <path d="M19 17h2c.6 0 1-.4 1-1v-3c0-.9-.7-1.7-1.5-1.9C18.7 10.6 16 10 16 10s-1.3-1.4-2.2-2.3c-.5-.4-1.1-.7-1.8-.7H5c-.6 0-1.1.4-1.4.9l-1.4 2.9A3.7 3.7 0 0 0 2 12v4c0 .6.4 1 1 1h2" />
          <circle cx="7" cy="17" r="2" />
          <circle cx="17" cy="17" r="2" />
        </svg>
      );
    case 'Fuel':
      return (
        <svg {...props}>
          <path d="M3 22V4a2 2 0 0 1 2-2h6a2 2 0 0 1 2 2v18" />
          <path d="M13 10h4a2 2 0 0 1 2 2v6a2 2 0 0 0 2 2h0" />
          <line x1="6" y1="7" x2="10" y2="7" />
        </svg>
      );
    case 'Shopping':
      return (
        <svg {...props}>
          <circle cx="9" cy="21" r="1" />
          <circle cx="20" cy="21" r="1" />
          <path d="M1 1h4l2.68 13.39a2 2 0 0 0 2 1.61h9.72a2 2 0 0 0 2-1.61L23 6H6" />
        </svg>
      );
    case 'Bills':
      return (
        <svg {...props}>
          <polygon points="13 2 3 14 12 14 11 22 21 10 12 10 13 2" />
        </svg>
      );
    case 'Medical':
      return (
        <svg {...props}>
          <path d="M12 6v12" />
          <path d="M6 12h12" />
          <rect x="3" y="3" width="18" height="18" rx="4" />
        </svg>
      );
    case 'Entertainment':
      return (
        <svg {...props}>
          <polygon points="5 3 19 12 5 21 5 3" />
        </svg>
      );
    case 'Transfers':
      return (
        <svg {...props}>
          <polyline points="17 1 21 5 17 9" />
          <path d="M3 11V9a4 4 0 0 1 4-4h14" />
          <polyline points="7 23 3 19 7 15" />
          <path d="M21 13v2a4 4 0 0 1-4 4H3" />
        </svg>
      );
    default:
      return (
        <svg {...props}>
          <circle cx="12" cy="12" r="9" />
          <line x1="12" y1="8" x2="12" y2="12" />
          <line x1="12" y1="16" x2="12.01" y2="16" />
        </svg>
      );
  }
}

export default function Home() {
  const [session, setSession] = useState<Session | null>(null);
  const [allRows, setAllRows] = useState<Tx[]>([]);
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState('');
  const [undoTxId, setUndoTxId] = useState<string | null>(null);

  const [dark, setDark] = useState(false);
  const [navSection, setNavSection] = useState<NavSection>('overview');
  const [mobileMenuOpen, setMobileMenuOpen] = useState(false);
  const [showAddModal, setShowAddModal] = useState(false);
  const [amount, setAmount] = useState('');
  const [merchant, setMerchant] = useState('');
  const [category, setCategory] = useState('Food & Groceries');
  const [note, setNote] = useState('');
  const [addMethod, setAddMethod] = useState<'Cash' | 'UPI' | 'Credit Card'>('Cash');
  const [addDate, setAddDate] = useState(() => getLocalDateString());

  const [editingTx, setEditingTx] = useState<Tx | null>(null);
  const [editAmount, setEditAmount] = useState('');
  const [editMerchant, setEditMerchant] = useState('');
  const [editCategory, setEditCategory] = useState('Other');
  const [editNote, setEditNote] = useState('');
  const [editDate, setEditDate] = useState(() => getLocalDateString());

  const [period, setPeriod] = useState<PeriodKey>('month');
  const [wallet, setWallet] = useState<WalletFilter>('all');
  const [filterCategory, setFilterCategory] = useState('All');
  const [filterMethod, setFilterMethod] = useState('All');
  const [filterApp, setFilterApp] = useState('All');
  const [selectedDayKey, setSelectedDayKey] = useState<string | null>(null);
  const [onlyReview, setOnlyReview] = useState(false);
  const [search, setSearch] = useState('');
  const [hoveredCat, setHoveredCat] = useState<string | null>(null);

  const [storageStats, setStorageStats] = useState<StorageStats | null>(null);
  const [storageError, setStorageError] = useState('');
  const [storageLoading, setStorageLoading] = useState(false);

  useEffect(() => {
    if ('serviceWorker' in navigator) {
      navigator.serviceWorker.register('/sw.js').catch(() => {});
    }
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
    if (error) setMessage(formatDbError(error.message));
    else setAllRows((data as Tx[]) || []);
  }, [session]);

  const loadStorageStats = useCallback(async () => {
    if (!session) return;
    setStorageLoading(true);
    setStorageError('');
    const { data, error } = await db.rpc('get_storage_stats');
    setStorageLoading(false);
    if (error) {
      setStorageError(
        'Run the updated web/supabase/schema.sql in Supabase SQL Editor to see live database size.'
      );
      setStorageStats(null);
    } else if (data) {
      setStorageStats(data as StorageStats);
    }
  }, [session]);

  useEffect(() => {
    load();
  }, [load]);

  useEffect(() => {
    if (navSection === 'storage') {
      loadStorageStats();
    }
  }, [navSection, loadStorageStats]);

  const rows = useMemo(() => allRows.filter((r) => !r.trashed), [allRows]);
  const trashedRows = useMemo(() => allRows.filter((r) => Boolean(r.trashed)), [allRows]);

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

  const walletTotals = useMemo(() => {
    let all = 0;
    let upi = 0;
    let card = 0;
    let creditCard = 0;
    let debitCard = 0;
    let cash = 0;
    let upiCount = 0;
    let cardCount = 0;
    let cashCount = 0;
    for (const r of periodRows) {
      const amt = Number(r.amount);
      all += amt;
      const b = getWalletBucket(r);
      const m = (r.payment_method || '').toLowerCase();
      if (b === 'upi') {
        upi += amt;
        upiCount++;
      } else if (b === 'cash') {
        cash += amt;
        cashCount++;
      } else {
        card += amt;
        cardCount++;
        if (m.includes('credit')) creditCard += amt;
        else if (m.includes('debit')) debitCard += amt;
      }
    }
    return {
      all,
      upi,
      card,
      creditCard,
      debitCard,
      cash,
      allCount: periodRows.length,
      upiCount,
      cardCount,
      cashCount,
    };
  }, [periodRows]);

  const walletRows = useMemo(() => {
    if (wallet === 'all') return periodRows;
    return periodRows.filter((r) => getWalletBucket(r) === wallet);
  }, [periodRows, wallet]);

  const totalSpent = useMemo(
    () => walletRows.reduce((s, r) => s + Number(r.amount), 0),
    [walletRows]
  );

  const categorySummary = useMemo(() => {
    const map = new Map<string, { total: number; count: number }>();
    for (const r of walletRows) {
      const cur = map.get(r.category) || { total: 0, count: 0 };
      cur.total += Number(r.amount);
      cur.count += 1;
      map.set(r.category, cur);
    }
    return Array.from(map.entries())
      .map(([cat, stats]) => ({
        category: cat,
        total: stats.total,
        count: stats.count,
        pct: totalSpent > 0 ? (stats.total / totalSpent) * 100 : 0,
      }))
      .sort((a, b) => b.total - a.total);
  }, [walletRows, totalSpent]);

  const appSummary = useMemo(() => {
    const map = new Map<string, { total: number; count: number; method: string }>();
    for (const r of walletRows) {
      const name = (r.app_name || r.source || 'Other').trim();
      const cur = map.get(name) || { total: 0, count: 0, method: r.payment_method || '' };
      cur.total += Number(r.amount);
      cur.count += 1;
      map.set(name, cur);
    }
    return Array.from(map.entries())
      .map(([app, stats]) => ({ app, ...stats }))
      .sort((a, b) => b.total - a.total);
  }, [walletRows]);

  const availableApps = useMemo(
    () => appSummary.map((a) => a.app),
    [appSummary]
  );

  const dailyBars = useMemo(() => {
    const map = new Map<string, number>();
    const days: { key: string; label: string; fullLabel: string; total: number }[] = [];
    const now = new Date();
    for (let i = 6; i >= 0; i--) {
      const d = new Date(now);
      d.setDate(now.getDate() - i);
      const key = d.toDateString();
      const label = d.toLocaleDateString('en-IN', { weekday: 'short' });
      const fullLabel = d.toLocaleDateString('en-IN', {
        weekday: 'long',
        day: '2-digit',
        month: 'short',
      });
      map.set(key, 0);
      days.push({ key, label, fullLabel, total: 0 });
    }
    for (const r of walletRows) {
      const key = new Date(r.occurred_at).toDateString();
      if (map.has(key)) {
        map.set(key, (map.get(key) || 0) + Number(r.amount));
      }
    }
    return days.map((d) => ({ ...d, total: map.get(d.key) || 0 }));
  }, [walletRows]);

  const maxDaily = useMemo(
    () => Math.max(1, ...dailyBars.map((d) => d.total)),
    [dailyBars]
  );

  const topMerchants = useMemo(() => {
    const map = new Map<string, { total: number; count: number; category: string }>();
    for (const r of walletRows) {
      const name = (r.merchant || 'Payment').trim();
      const cur = map.get(name) || { total: 0, count: 0, category: r.category };
      cur.total += Number(r.amount);
      cur.count += 1;
      map.set(name, cur);
    }
    return Array.from(map.entries())
      .map(([name, stats]) => ({ name, ...stats }))
      .sort((a, b) => b.total - a.total)
      .slice(0, 5);
  }, [walletRows]);

  const filteredRows = useMemo(() => {
    const q = search.trim().toLowerCase();
    return walletRows.filter((r) => {
      if (filterCategory !== 'All' && r.category !== filterCategory) return false;
      if (filterApp !== 'All' && (r.app_name || r.source || '').trim() !== filterApp) return false;
      if (selectedDayKey && new Date(r.occurred_at).toDateString() !== selectedDayKey) return false;
      if (filterMethod !== 'All') {
        const pm = (r.payment_method || '').toLowerCase();
        if (filterMethod === 'Card' && !pm.includes('card')) return false;
        else if (filterMethod !== 'Card' && pm !== filterMethod.toLowerCase()) return false;
      }
      if (onlyReview && r.status !== 'needs_review') return false;
      if (q) {
        const hay = `${r.merchant || ''} ${r.upi_id || ''} ${r.category} ${r.app_name || ''} ${r.payment_method || ''} ${r.note || ''}`.toLowerCase();
        if (!hay.includes(q)) return false;
      }
      return true;
    });
  }, [walletRows, filterCategory, filterApp, selectedDayKey, filterMethod, onlyReview, search]);

  const groupedByDay = useMemo(() => {
    const groups = new Map<string, { heading: string; total: number; items: Tx[] }>();
    for (const tx of filteredRows) {
      const dayKey = new Date(tx.occurred_at).toDateString();
      const existing = groups.get(dayKey) || {
        heading: formatDayHeading(tx.occurred_at),
        total: 0,
        items: [],
      };
      existing.total += Number(tx.amount);
      existing.items.push(tx);
      groups.set(dayKey, existing);
    }
    return Array.from(groups.entries()).map(([key, g]) => ({ key, ...g }));
  }, [filteredRows]);

  const donutSegments = useMemo(() => {
    const radius = 72;
    const circumference = 2 * Math.PI * radius;
    let offset = 0;
    return categorySummary.map((item) => {
      const len = totalSpent > 0 ? (item.total / totalSpent) * circumference : 0;
      const seg = {
        ...item,
        color: (CATEGORY_META[item.category] || CATEGORY_META.Other).color,
        dashArray: `${Math.max(0, len - 2)} ${circumference}`,
        dashOffset: -offset,
      };
      offset += len;
      return seg;
    });
  }, [categorySummary, totalSpent]);

  const activeCategoryData = useMemo(() => {
    const target = hoveredCat || (filterCategory !== 'All' ? filterCategory : null);
    if (!target) return null;
    return categorySummary.find((c) => c.category === target) || null;
  }, [hoveredCat, filterCategory, categorySummary]);

  const approxLocalBytes = useMemo(
    () => allRows.reduce((sum, r) => sum + JSON.stringify(r).length + 64, 0),
    [allRows]
  );

  const recentMerchants = useMemo(() => {
    const uniq: string[] = [];
    for (const r of rows) {
      const m = (r.merchant || '').trim();
      if (m && m !== 'Expense' && m !== 'Cash expense' && !uniq.includes(m)) {
        uniq.push(m);
        if (uniq.length >= 6) break;
      }
    }
    return uniq.length > 0
      ? uniq
      : ['Tea / Snacks', 'Groceries', 'Auto / Cab', 'Lunch', 'Medical Store'];
  }, [rows]);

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

  async function addExpense(e: React.FormEvent) {
    e.preventDefault();
    if (!session) return;
    setBusy(true);
    const { error } = await db.from('transactions').insert({
      amount: Number(amount),
      merchant: merchant.trim() || `${addMethod} expense`,
      category,
      source: addMethod === 'Cash' ? 'cash' : 'manual',
      payment_method: addMethod,
      app_name: addMethod,
      note: note.trim() || null,
      status: 'confirmed',
      occurred_at: buildIsoFromDateInput(addDate),
      fingerprint: crypto.randomUUID(),
    });
    setBusy(false);
    if (error) setMessage(formatDbError(error.message));
    else {
      setAmount('');
      setMerchant('');
      setNote('');
      setCategory('Food & Groceries');
      setAddDate(getLocalDateString());
      setShowAddModal(false);
      setUndoTxId(null);
      setMessage('Expense saved.');
      load();
    }
  }

  function openEditModal(tx: Tx) {
    setEditingTx(tx);
    setEditAmount(String(tx.amount));
    setEditMerchant(tx.merchant || '');
    setEditCategory(tx.category || 'Other');
    setEditNote(tx.note || '');
    setEditDate(getLocalDateString(new Date(tx.occurred_at)));
  }

  async function saveEditedExpense(e: React.FormEvent) {
    e.preventDefault();
    if (!editingTx) return;
    const numAmt = Number(editAmount);
    if (!numAmt || numAmt <= 0) {
      setMessage('Enter a valid amount greater than 0.');
      return;
    }
    setBusy(true);
    const { error } = await db
      .from('transactions')
      .update({
        amount: numAmt,
        merchant: editMerchant.trim() || 'Expense',
        category: editCategory,
        note: editNote.trim() || null,
        occurred_at: buildIsoFromDateInput(editDate, editingTx.occurred_at),
        status: 'confirmed',
      })
      .eq('id', editingTx.id);
    setBusy(false);
    if (error) {
      setMessage(formatDbError(error.message));
      return;
    }
    const pattern = (editingTx.upi_id || editMerchant || '').trim().toLowerCase();
    if (pattern.length >= 2 && editCategory !== 'Other') {
      await db
        .from('merchant_rules')
        .upsert(
          { pattern, category: editCategory, updated_at: new Date().toISOString() },
          { onConflict: 'user_id,pattern' }
        );
    }
    setEditingTx(null);
    setMessage('Expense updated.');
    load();
  }

  async function updateCategory(tx: Tx, newCategory: string) {
    const { error } = await db
      .from('transactions')
      .update({ category: newCategory, status: 'confirmed' })
      .eq('id', tx.id);
    if (error) {
      setMessage(formatDbError(error.message));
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

  async function moveToTrash(id: string) {
    const { error } = await db
      .from('transactions')
      .update({ trashed: true, trashed_at: new Date().toISOString() })
      .eq('id', id);
    if (error) {
      if (error.message.toLowerCase().includes('trashed')) {
        setMessage('Run updated web/supabase/schema.sql to enable Trash recovery.');
      } else {
        setMessage(formatDbError(error.message));
      }
      return;
    }
    setUndoTxId(id);
    setMessage('Transaction moved to Trash.');
    load();
  }

  async function restoreFromTrash(id: string) {
    const { error } = await db
      .from('transactions')
      .update({ trashed: false, trashed_at: null })
      .eq('id', id);
    if (error) setMessage(formatDbError(error.message));
    else {
      setUndoTxId(null);
      setMessage('Transaction restored.');
      load();
    }
  }

  async function deleteForever(id: string) {
    const { error } = await db.from('transactions').delete().eq('id', id);
    if (error) setMessage(formatDbError(error.message));
    else load();
  }

  async function emptyTrash() {
    if (trashedRows.length === 0) return;
    const ids = trashedRows.map((t) => t.id);
    const { error } = await db.from('transactions').delete().in('id', ids);
    if (error) setMessage(formatDbError(error.message));
    else {
      setMessage('Trash emptied.');
      load();
    }
  }

  function exportJsonBackup() {
    const payload = JSON.stringify(
      { app: 'SpendFlow', exported_at: new Date().toISOString(), transactions: allRows },
      null,
      2
    );
    const blob = new Blob([payload], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `SpendFlow_backup_${new Date().toISOString().slice(0, 10)}.json`;
    a.click();
    URL.revokeObjectURL(url);
  }

  if (!session) {
    return (
      <div className={dark ? 'appRoot dark' : 'appRoot'}>
        <main className="authShell">
          <section className="authCard">
            <div className="authLogoWrap">
              <img src="/logo-full.png" alt="Expense Tracker" className="fullLogoImg" />
            </div>
            <h1>Welcome back</h1>
            <p className="mutedText">
              Track GPay, PhonePe, Paytm, Amazon Pay &amp; credit/debit card payments automatically in your private account.
            </p>
            <label className="field">
              <span>Email</span>
              <input
                type="email"
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                placeholder="you@example.com"
              />
            </label>
            <label className="field">
              <span>Password</span>
              <input
                type="password"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                placeholder="At least 6 characters"
              />
            </label>
            <div className="authActions">
              <button className="btnPrimary" disabled={busy} onClick={() => auth('signIn')}>
                Sign in
              </button>
              <button className="btnGhost" disabled={busy} onClick={() => auth('signUp')}>
                Create account
              </button>
            </div>
            {message && <p className="bannerMsg">{message}</p>}
          </section>
        </main>
      </div>
    );
  }

  const reviewCount = walletRows.filter((r) => r.status === 'needs_review').length;
  const selectedDayInfo = dailyBars.find((d) => d.key === selectedDayKey);

  const timelineSection = (
    <section className="card">
      <div className="timelineHeader">
        <div>
          <h2>Transactions ({filteredRows.length})</h2>
          <p className="mutedText">
            Divided by date &amp; day of the week · Shows app &amp; card issuer
          </p>
        </div>
        <div className="toolbarControls">
          {selectedDayInfo && (
            <button
              type="button"
              className="btnSmallGhost"
              onClick={() => setSelectedDayKey(null)}
            >
              Day: {selectedDayInfo.fullLabel} ✕
            </button>
          )}
          <input
            className="searchField"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            placeholder="Search merchant, app, card, UPI..."
          />
          <select
            className="selectField"
            value={filterApp}
            onChange={(e) => setFilterApp(e.target.value)}
          >
            <option value="All">All apps</option>
            {availableApps.map((app) => (
              <option key={app} value={app}>
                {app}
              </option>
            ))}
          </select>
          <select
            className="selectField"
            value={filterMethod}
            onChange={(e) => setFilterMethod(e.target.value)}
          >
            <option value="All">All methods</option>
            <option value="UPI">UPI</option>
            <option value="UPI Lite">UPI Lite</option>
            <option value="Credit Card">Credit Card</option>
            <option value="Debit Card">Debit Card</option>
            <option value="Card">All Cards</option>
            <option value="Cash">Cash</option>
          </select>
          <select
            className="selectField"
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
            className={`pillBtn ${onlyReview ? 'activeAmber' : ''}`}
            onClick={() => setOnlyReview(!onlyReview)}
          >
            To Check ({reviewCount})
          </button>
          <button type="button" className="btnGhost" onClick={load}>
            Refresh
          </button>
        </div>
      </div>

      {/* Vibrant Category Tiles */}
      <div className="catTileGridTimeline">
        <button
          type="button"
          className={`catTileCard ${filterCategory === 'All' ? 'active' : ''}`}
          onClick={() => setFilterCategory('All')}
        >
          <span
            className="catTileIcon"
            style={{ background: 'rgba(18, 196, 139, 0.14)', color: '#12c48b' }}
          >
            ✦
          </span>
          <span className="catTileLabel">All</span>
        </button>
        {CATEGORIES.map((cat) => {
          const meta = CATEGORY_META[cat] || CATEGORY_META.Other;
          const active = filterCategory === cat;
          return (
            <button
              type="button"
              key={cat}
              className={`catTileCard ${active ? 'active' : ''}`}
              onClick={() => setFilterCategory(active ? 'All' : cat)}
            >
              <span
                className="catTileIcon"
                style={{ background: meta.bg, color: meta.color }}
              >
                <CategoryGlyph category={cat} />
              </span>
              <span className="catTileLabel">{cat}</span>
            </button>
          );
        })}
      </div>

      {groupedByDay.length === 0 ? (
        <div className="emptyState">
          No transactions match your current filters.
        </div>
      ) : (
        <div className="dayGroups">
          {groupedByDay.map((group) => (
            <div className="dayGroup" key={group.key}>
              <div className="dayHeading">
                <span>{group.heading}</span>
                <strong className="dayTotal">
                  -{formatInr(group.total, 2)}
                </strong>
              </div>
              <div className="txList">
                {group.items.map((r) => {
                  const meta = CATEGORY_META[r.category] || CATEGORY_META.Other;
                  const methodLower = (r.payment_method || '').toLowerCase();
                  const methodBadgeClass = methodLower.includes('credit')
                    ? 'methodBadge credit'
                    : methodLower.includes('debit')
                    ? 'methodBadge debit'
                    : methodLower === 'upi'
                    ? 'methodBadge upi'
                    : 'methodBadge';
                  return (
                    <div className="txRow" key={r.id}>
                      <div className="txMain">
                        <span
                          className="catIconCircle"
                          style={{
                            color: meta.color,
                            background: meta.bg,
                          }}
                        >
                          <CategoryGlyph category={r.category} />
                        </span>
                        <div className="txDetails">
                          <div className="txTitleRow">
                            <strong>{r.merchant || r.note || 'Payment'}</strong>
                            {r.payment_method && (
                              <span className={methodBadgeClass}>
                                {r.payment_method}
                              </span>
                            )}
                            {r.status === 'needs_review' && (
                              <span className="reviewBadge">Needs review</span>
                            )}
                          </div>
                          <div className="txSub">
                            <span>{r.app_name || r.source}</span>
                            {r.upi_id && <span>· {r.upi_id}</span>}
                            <span>
                              ·{' '}
                              {new Date(r.occurred_at).toLocaleTimeString('en-IN', {
                                hour: '2-digit',
                                minute: '2-digit',
                              })}
                            </span>
                          </div>
                        </div>
                      </div>

                      <div className="txControls">
                        <select
                          className="inlineCatSelect"
                          value={r.category}
                          onChange={(e) => updateCategory(r, e.target.value)}
                          style={{
                            color: meta.color,
                            borderColor: meta.bg,
                          }}
                        >
                          {CATEGORIES.map((c) => (
                            <option key={c} value={c}>
                              {c}
                            </option>
                          ))}
                        </select>
                        <strong className="expenseAmt txAmount">
                          -{formatInr(Number(r.amount), 2)}
                        </strong>
                        <button
                          type="button"
                          className="editIconBtn"
                          onClick={() => openEditModal(r)}
                          title="Edit amount, shop, category, or date"
                        >
                          ✎
                        </button>
                        <button
                          type="button"
                          className="deleteIconBtn"
                          onClick={() => moveToTrash(r.id)}
                          title="Move to Trash"
                        >
                          ✕
                        </button>
                      </div>
                    </div>
                  );
                })}
              </div>
            </div>
          ))}
        </div>
      )}
    </section>
  );

  return (
    <div className={dark ? 'appRoot dark' : 'appRoot'}>
      <div className="shellLayout">
        <aside className={`sidebar ${mobileMenuOpen ? 'open' : ''}`}>
          <div className="sidebarBrand">
            <div className="brandRow">
              <img src="/logo-full.png" alt="Expense Tracker" className="sidebarLogoImg" />
              <div>
                <div className="brandTitle">Expense Tracker</div>
                <div className="brandSub">Smart UPI &amp; Cards</div>
              </div>
            </div>
            <button
              type="button"
              className="mobileCloseBtn"
              onClick={() => setMobileMenuOpen(false)}
            >
              ✕
            </button>
          </div>

          <div className="sidebarNav">
            <button
              type="button"
              className={`sideNavItem ${navSection === 'overview' ? 'active' : ''}`}
              onClick={() => {
                setNavSection('overview');
                setMobileMenuOpen(false);
              }}
            >
              <span>◔</span>
              <span>Overview</span>
            </button>
            <button
              type="button"
              className={`sideNavItem ${navSection === 'transactions' ? 'active' : ''}`}
              onClick={() => {
                setNavSection('transactions');
                setMobileMenuOpen(false);
              }}
            >
              <span>☰</span>
              <span>Transactions</span>
              <span className="sideCount">{rows.length}</span>
            </button>
            <button
              type="button"
              className={`sideNavItem ${navSection === 'trash' ? 'active' : ''}`}
              onClick={() => {
                setNavSection('trash');
                setMobileMenuOpen(false);
              }}
            >
              <span>🗑</span>
              <span>Trash</span>
              <span className="sideCount">{trashedRows.length}</span>
            </button>
            <button
              type="button"
              className={`sideNavItem ${navSection === 'storage' ? 'active' : ''}`}
              onClick={() => {
                setNavSection('storage');
                setMobileMenuOpen(false);
              }}
            >
              <span>⛁</span>
              <span>Storage &amp; Backup</span>
            </button>
          </div>

          <div className="sidebarFooter">
            <div className="userCard">
              <div className="userLabel">Your Private Account</div>
              <div className="userEmail">{session.user.email}</div>
            </div>
            <button
              type="button"
              className="btnGhost fullBtn"
              onClick={() => db.auth.signOut()}
            >
              Sign out
            </button>
          </div>
        </aside>

        <div className="mainArea">
          <nav className="topNav">
            <div className="topNavInner">
              <div className="navLeft">
                <button
                  type="button"
                  className="btnGhost hamburgerBtn"
                  onClick={() => setMobileMenuOpen(true)}
                >
                  ☰ Menu
                </button>
                <div className="periodPills">
                  {(
                    [
                      ['week', 'This Week'],
                      ['month', 'This Month'],
                      ['30d', '30 Days'],
                      ['all', 'All Time'],
                    ] as [PeriodKey, string][]
                  ).map(([key, label]) => (
                    <button
                      key={key}
                      type="button"
                      className={`pillBtn ${period === key ? 'active' : ''}`}
                      onClick={() => setPeriod(key)}
                    >
                      {label}
                    </button>
                  ))}
                </div>
              </div>

              <div className="navRight">
                <button
                  type="button"
                  className="btnGhost"
                  onClick={() => setDark(!dark)}
                  title="Toggle theme"
                >
                  {dark ? '☀ Light' : '☾ Dark'}
                </button>
                <button
                  type="button"
                  className="btnPrimary"
                  onClick={() => setShowAddModal(true)}
                >
                  + Add Expense
                </button>
              </div>
            </div>
          </nav>

          <main className="pageWrap">
            {message && (
              <div className="toastBanner">
                <span>{message}</span>
                <div className="toastActions">
                  {undoTxId && (
                    <button
                      type="button"
                      className="undoBtn"
                      onClick={() => restoreFromTrash(undoTxId)}
                    >
                      Undo
                    </button>
                  )}
                  <button
                    type="button"
                    onClick={() => {
                      setMessage('');
                      setUndoTxId(null);
                    }}
                  >
                    ✕
                  </button>
                </div>
              </div>
            )}

            {navSection === 'trash' ? (
              <section className="card">
                <div className="cardHead">
                  <div>
                    <h2>Trash ({trashedRows.length})</h2>
                    <p className="mutedText">
                      Recover accidentally deleted transactions or delete them permanently
                    </p>
                  </div>
                  {trashedRows.length > 0 && (
                    <button
                      type="button"
                      className="btnGhost"
                      onClick={emptyTrash}
                    >
                      Empty Trash
                    </button>
                  )}
                </div>
                {trashedRows.length === 0 ? (
                  <div className="emptyState">Trash is empty.</div>
                ) : (
                  <div className="txList">
                    {trashedRows.map((r) => {
                      const meta = CATEGORY_META[r.category] || CATEGORY_META.Other;
                      return (
                        <div className="txRow" key={r.id}>
                          <div className="txMain">
                            <span
                              className="catIconCircle"
                              style={{ color: meta.color, background: meta.bg }}
                            >
                              <CategoryGlyph category={r.category} />
                            </span>
                            <div className="txDetails">
                              <strong>{r.merchant || 'Payment'}</strong>
                              <div className="txSub">
                                <span>{r.category}</span>
                                <span>· {r.app_name || r.source}</span>
                                <span>· {new Date(r.occurred_at).toLocaleString('en-IN')}</span>
                              </div>
                            </div>
                          </div>
                          <div className="txControls">
                            <strong className="expenseAmt">
                              -{formatInr(Number(r.amount), 2)}
                            </strong>
                            <button
                              type="button"
                              className="btnPrimary"
                              onClick={() => restoreFromTrash(r.id)}
                            >
                              Restore
                            </button>
                            <button
                              type="button"
                              className="btnGhost"
                              onClick={() => deleteForever(r.id)}
                            >
                              Delete Forever
                            </button>
                          </div>
                        </div>
                      );
                    })}
                  </div>
                )}
              </section>
            ) : navSection === 'storage' ? (
              <section className="storageGrid">
                <div className="card">
                  <div className="cardHead">
                    <div>
                      <h2>Storage &amp; Backup</h2>
                      <p className="mutedText">
                        Online space used &amp; save a backup copy
                      </p>
                    </div>
                    <div className="headerBtns">
                      <button
                        type="button"
                        className="btnGhost"
                        onClick={exportJsonBackup}
                      >
                        Download Backup
                      </button>
                      <button
                        type="button"
                        className="btnGhost"
                        onClick={loadStorageStats}
                        disabled={storageLoading}
                      >
                        {storageLoading ? 'Refreshing...' : 'Refresh'}
                      </button>
                    </div>
                  </div>

                  {storageError && (
                    <p className="bannerMsg amberNote">{storageError}</p>
                  )}

                  {(() => {
                    const totalDb = storageStats?.db_total_bytes ?? 0;
                    const quota = storageStats?.db_quota_bytes ?? 524_288_000;
                    const pct =
                      totalDb > 0
                        ? Math.min(100, Math.max(1, (totalDb / quota) * 100))
                        : 0;
                    const myCount = storageStats?.my_transactions_count ?? allRows.length;
                    const myRules = storageStats?.my_rules_count ?? 0;
                    const myBytes =
                      storageStats?.my_estimated_bytes ?? approxLocalBytes;
                    return (
                      <div className="storageBody">
                        <div className="quotaBox">
                          <div className="quotaTop">
                            <strong>
                              {totalDb > 0
                                ? `${formatBytes(totalDb)} used of ${formatBytes(quota)}`
                                : 'Online storage ready'}
                            </strong>
                            <span>
                              {totalDb > 0 ? `${pct.toFixed(2)}%` : '500 MB Free Space'}
                            </span>
                          </div>
                          <div className="quotaTrack">
                            <div
                              className="quotaFill"
                              style={{ width: `${pct}%` }}
                            />
                          </div>
                        </div>

                        <div className="storageStatsRow">
                          <div className="statMini">
                            <span>Saved Expenses</span>
                            <strong>{myCount}</strong>
                          </div>
                          <div className="statMini">
                            <span>Remembered Shops</span>
                            <strong>{myRules}</strong>
                          </div>
                          <div className="statMini">
                            <span>Your Space Used</span>
                            <strong>{formatBytes(myBytes)}</strong>
                          </div>
                        </div>
                      </div>
                    );
                  })()}
                </div>

                <div className="card">
                  <div className="cardHead">
                    <div>
                      <h2>Is My Data Private?</h2>
                      <p className="mutedText">
                        What happens when you share this app with others
                      </p>
                    </div>
                  </div>
                  <div className="privacyList">
                    <div className="privacyItem">
                      <strong>Private for every person</strong>
                      <p className="mutedText">
                        Signed in as <strong>{session.user.email}</strong> — if
                        a friend installs the app and makes their own login,
                        they only see their own expenses, never yours. Raw SMS
                        messages, card digits, account numbers, and bank
                        balances stay masked on your phone and are not stored in
                        cloud sync.
                      </p>
                    </div>
                    <div className="privacyItem">
                      <strong>Phone-only mode on Android</strong>
                      <p className="mutedText">
                        People who do not want online sync can turn on{' '}
                        <strong>Keep Only on Phone (Offline)</strong> in the
                        Android app&apos;s Storage tab and save backup files
                        anytime.
                      </p>
                    </div>
                  </div>
                </div>
              </section>
            ) : navSection === 'transactions' ? (
              timelineSection
            ) : (
              <>
                <section className="walletsGrid">
                  <button
                    type="button"
                    className={`walletCard hero ${wallet === 'all' ? 'selected' : ''}`}
                    onClick={() => setWallet('all')}
                  >
                    <div className="walletTop">
                      <span className="walletLabel">All Wallets</span>
                      <span className="walletBadge">{walletTotals.allCount} txns</span>
                    </div>
                    <strong className="walletAmount">{formatInr(walletTotals.all, 2)}</strong>
                    <span className="walletHint">Combined spending</span>
                  </button>

                  <button
                    type="button"
                    className={`walletCard ${wallet === 'upi' ? 'selected' : ''}`}
                    onClick={() => setWallet(wallet === 'upi' ? 'all' : 'upi')}
                  >
                    <div className="walletTop">
                      <span className="walletLabel">UPI &amp; Apps</span>
                      <span className="walletBadge mint">{walletTotals.upiCount} txns</span>
                    </div>
                    <strong className="walletAmount">{formatInr(walletTotals.upi, 2)}</strong>
                    <span className="walletHint">GPay · PhonePe · Amazon Pay</span>
                  </button>

                  <button
                    type="button"
                    className={`walletCard ${wallet === 'card' ? 'selected' : ''}`}
                    onClick={() => setWallet(wallet === 'card' ? 'all' : 'card')}
                  >
                    <div className="walletTop">
                      <span className="walletLabel">Cards &amp; Bank</span>
                      <span className="walletBadge blue">{walletTotals.cardCount} txns</span>
                    </div>
                    <strong className="walletAmount">{formatInr(walletTotals.card, 2)}</strong>
                    <span className="walletHint">
                      CC {formatInr(walletTotals.creditCard)} · DC {formatInr(walletTotals.debitCard)}
                    </span>
                  </button>

                  <button
                    type="button"
                    className={`walletCard ${wallet === 'cash' ? 'selected' : ''}`}
                    onClick={() => setWallet(wallet === 'cash' ? 'all' : 'cash')}
                  >
                    <div className="walletTop">
                      <span className="walletLabel">Cash &amp; Manual</span>
                      <span className="walletBadge amber">{walletTotals.cashCount} txns</span>
                    </div>
                    <strong className="walletAmount">{formatInr(walletTotals.cash, 2)}</strong>
                    <span className="walletHint">Voice &amp; manual entries</span>
                  </button>
                </section>

                <section className="analyticsGrid">
                  <div className="card">
                    <div className="cardHead">
                      <div>
                        <h2>Spending by Category</h2>
                        <p className="mutedText">Tap any slice or category to filter</p>
                      </div>
                      {filterCategory !== 'All' && (
                        <button
                          type="button"
                          className="btnSmallGhost"
                          onClick={() => setFilterCategory('All')}
                        >
                          Clear filter ({filterCategory})
                        </button>
                      )}
                    </div>

                    {categorySummary.length === 0 ? (
                      <div className="emptyState">
                        No expenses recorded for this wallet &amp; period yet.
                      </div>
                    ) : (
                      <div className="donutLayout">
                        <div className="donutBox">
                          <svg viewBox="0 0 180 180" className="donutSvg">
                            <circle
                              cx="90"
                              cy="90"
                              r="72"
                              fill="none"
                              stroke="var(--ring-track)"
                              strokeWidth="22"
                            />
                            {donutSegments.map((seg) => {
                              const isDimmed =
                                (hoveredCat && hoveredCat !== seg.category) ||
                                (filterCategory !== 'All' &&
                                  !hoveredCat &&
                                  filterCategory !== seg.category);
                              return (
                                <circle
                                  key={seg.category}
                                  cx="90"
                                  cy="90"
                                  r="72"
                                  fill="none"
                                  stroke={seg.color}
                                  strokeWidth={
                                    hoveredCat === seg.category ||
                                    filterCategory === seg.category
                                      ? '26'
                                      : '22'
                                  }
                                  strokeDasharray={seg.dashArray}
                                  strokeDashoffset={seg.dashOffset}
                                  strokeLinecap="round"
                                  transform="rotate(-90 90 90)"
                                  style={{
                                    opacity: isDimmed ? 0.3 : 1,
                                    cursor: 'pointer',
                                    transition: 'all 0.2s ease',
                                  }}
                                  onMouseEnter={() => setHoveredCat(seg.category)}
                                  onMouseLeave={() => setHoveredCat(null)}
                                  onClick={() =>
                                    setFilterCategory(
                                      filterCategory === seg.category
                                        ? 'All'
                                        : seg.category
                                    )
                                  }
                                />
                              );
                            })}
                          </svg>
                          <div className="donutCenter">
                            <span className="donutCenterLabel">
                              {activeCategoryData
                                ? activeCategoryData.category
                                : 'Total Spent'}
                            </span>
                            <strong className="donutCenterValue">
                              {formatInr(
                                activeCategoryData
                                  ? activeCategoryData.total
                                  : totalSpent
                              )}
                            </strong>
                            {activeCategoryData && (
                              <span className="donutCenterPct">
                                {Math.round(activeCategoryData.pct)}% of total
                              </span>
                            )}
                          </div>
                        </div>

                        <div className="catLegend">
                          {categorySummary.map((item) => {
                            const meta =
                              CATEGORY_META[item.category] || CATEGORY_META.Other;
                            const active = filterCategory === item.category;
                            return (
                              <button
                                type="button"
                                key={item.category}
                                className={`catRow ${active ? 'active' : ''}`}
                                onMouseEnter={() => setHoveredCat(item.category)}
                                onMouseLeave={() => setHoveredCat(null)}
                                onClick={() =>
                                  setFilterCategory(active ? 'All' : item.category)
                                }
                              >
                                <div className="catLeft">
                                  <span
                                    className="catIconCircle"
                                    style={{ color: meta.color, background: meta.bg }}
                                  >
                                    <CategoryGlyph category={item.category} />
                                  </span>
                                  <div>
                                    <div className="catName">{item.category}</div>
                                    <div className="catMeta">
                                      {item.count} payment{item.count === 1 ? '' : 's'}
                                    </div>
                                  </div>
                                </div>
                                <div className="catRight">
                                  <strong>{formatInr(item.total)}</strong>
                                  <span>{Math.round(item.pct)}%</span>
                                </div>
                              </button>
                            );
                          })}
                        </div>
                      </div>
                    )}
                  </div>

                  <div className="sideColumn">
                    <div className="card">
                      <div className="cardHead">
                        <div>
                          <h2>Last 7 Days</h2>
                          <p className="mutedText">Click any bar to filter that day</p>
                        </div>
                        {selectedDayKey && (
                          <button
                            type="button"
                            className="btnSmallGhost"
                            onClick={() => setSelectedDayKey(null)}
                          >
                            Clear day
                          </button>
                        )}
                      </div>
                      <div className="barChart">
                        {dailyBars.map((d) => {
                          const heightPct = Math.max(
                            8,
                            Math.round((d.total / maxDaily) * 100)
                          );
                          const isSelected = selectedDayKey === d.key;
                          return (
                            <button
                              type="button"
                              className={`barCol ${isSelected ? 'selected' : ''}`}
                              key={d.key}
                              onClick={() =>
                                setSelectedDayKey(isSelected ? null : d.key)
                              }
                            >
                              <span className="barVal">
                                {d.total > 0 ? formatInr(d.total) : ''}
                              </span>
                              <div className="barSlot">
                                <div
                                  className={`barStick ${d.total > 0 ? 'filled' : ''} ${isSelected ? 'selected' : ''}`}
                                  style={{ height: `${heightPct}%` }}
                                />
                              </div>
                              <span className="barLbl">{d.label}</span>
                            </button>
                          );
                        })}
                      </div>
                    </div>

                    <div className="card">
                      <div className="cardHead">
                        <div>
                          <h2>Spending by App / Card</h2>
                          <p className="mutedText">GPay, PhonePe, Amazon Pay &amp; Cards</p>
                        </div>
                      </div>
                      {appSummary.length === 0 ? (
                        <p className="mutedText">No payments yet.</p>
                      ) : (
                        <div className="merchantStack">
                          {appSummary.slice(0, 5).map((a) => (
                            <button
                              type="button"
                              className="appLineBtn"
                              key={a.app}
                              onClick={() =>
                                setFilterApp(filterApp === a.app ? 'All' : a.app)
                              }
                            >
                              <div>
                                <div className="catName">{a.app}</div>
                                <div className="catMeta">
                                  {a.count} txn{a.count === 1 ? '' : 's'}
                                  {a.method ? ` · ${a.method}` : ''}
                                </div>
                              </div>
                              <strong className="expenseAmt">
                                -{formatInr(a.total)}
                              </strong>
                            </button>
                          ))}
                        </div>
                      )}
                    </div>

                    <div className="card">
                      <div className="cardHead">
                        <div>
                          <h2>Top Merchants</h2>
                          <p className="mutedText">Where your money goes most</p>
                        </div>
                      </div>
                      {topMerchants.length === 0 ? (
                        <p className="mutedText">No merchants yet.</p>
                      ) : (
                        <div className="merchantStack">
                          {topMerchants.map((m) => {
                            const meta =
                              CATEGORY_META[m.category] || CATEGORY_META.Other;
                            return (
                              <div className="merchantLine" key={m.name}>
                                <div className="catLeft">
                                  <span
                                    className="catIconCircle sm"
                                    style={{ color: meta.color, background: meta.bg }}
                                  >
                                    <CategoryGlyph category={m.category} />
                                  </span>
                                  <div>
                                    <div className="catName">{m.name}</div>
                                    <div className="catMeta">
                                      {m.count} txn{m.count === 1 ? '' : 's'} ·{' '}
                                      {m.category}
                                    </div>
                                  </div>
                                </div>
                                <strong className="expenseAmt">
                                  -{formatInr(m.total)}
                                </strong>
                              </div>
                            );
                          })}
                        </div>
                      )}
                    </div>
                  </div>
                </section>

                {timelineSection}
              </>
            )}
          </main>
        </div>
      </div>

      {showAddModal && (
        <div
          className="modalBackdrop"
          onClick={() => setShowAddModal(false)}
        >
          <div className="modalCard" onClick={(e) => e.stopPropagation()}>
            <div className="cardHead">
              <div>
                <h2>New Expense</h2>
                <p className="mutedText">
                  Just 4 steps: Amount, Category, Paid to, and Note.
                </p>
              </div>
              <button
                type="button"
                className="deleteIconBtn"
                onClick={() => setShowAddModal(false)}
              >
                ✕
              </button>
            </div>
            <form onSubmit={addExpense} className="modalForm">
              <div className="contextChipsRow">
                {(['Cash', 'UPI', 'Credit Card'] as const).map((m) => (
                  <button
                    type="button"
                    key={m}
                    className={`contextChipBtn ${addMethod === m ? 'active' : ''}`}
                    onClick={() => setAddMethod(m)}
                  >
                    {m === 'Cash' ? '💵 Cash' : m === 'UPI' ? '📲 UPI' : '💳 Card'}
                  </button>
                ))}
                <input
                  type="date"
                  className="contextDateInput"
                  value={addDate}
                  max={getLocalDateString()}
                  onChange={(e) => setAddDate(e.target.value || getLocalDateString())}
                  aria-label="Expense date"
                />
              </div>

              <div className="amountHeroCard">
                <span className="amountHeroCaption">1. AMOUNT SPENT (INR)</span>
                <div className="amountHeroInputWrap">
                  <span className="amountHeroPrefix">- ₹</span>
                  <input
                    required
                    type="number"
                    min="0.01"
                    step="0.01"
                    className="amountHeroInput"
                    value={amount}
                    onChange={(e) => setAmount(e.target.value)}
                    placeholder="0"
                  />
                </div>
              </div>

              <div className="field">
                <div className="stepLabelRow">
                  <span>2. Category *</span>
                  <span className="stepSelectedMint">{category}</span>
                </div>
                <div className="catTileGrid">
                  {CATEGORIES.map((x) => {
                    const meta = CATEGORY_META[x] || CATEGORY_META.Other;
                    const active = category === x;
                    return (
                      <button
                        type="button"
                        key={x}
                        className={`catTileCard ${active ? 'active' : ''}`}
                        onClick={() => setCategory(x)}
                      >
                        <span
                          className="catTileIcon"
                          style={{ background: meta.bg, color: meta.color }}
                        >
                          <CategoryGlyph category={x} />
                        </span>
                        <span className="catTileLabel">{x}</span>
                      </button>
                    );
                  })}
                </div>
              </div>

              <label className="field">
                <span>3. Paid to *</span>
                <input
                  value={merchant}
                  onChange={(e) => setMerchant(e.target.value)}
                  placeholder="Shop or person (e.g. Swiggy, Tea stall)"
                />
                <div className="quickShopChips">
                  {recentMerchants.map((shop) => (
                    <button
                      type="button"
                      key={shop}
                      className="quickShopChip"
                      onClick={() => setMerchant(shop)}
                    >
                      {shop}
                    </button>
                  ))}
                </div>
              </label>

              <label className="field">
                <span>4. Note (optional)</span>
                <input
                  value={note}
                  onChange={(e) => setNote(e.target.value)}
                  placeholder="e.g. Lunch with friends, milk 2L"
                />
              </label>

              <button type="submit" className="btnPrimary fullSaveBtn" disabled={busy}>
                {busy ? 'Saving...' : 'Save Expense'}
              </button>
            </form>
          </div>
        </div>
      )}

      {editingTx && (
        <div
          className="modalBackdrop"
          onClick={() => setEditingTx(null)}
        >
          <div className="modalCard" onClick={(e) => e.stopPropagation()}>
            <div className="cardHead">
              <div>
                <h2>Edit Expense</h2>
                <p className="mutedText">
                  {editingTx.payment_method || 'Payment'} · {editingTx.app_name || editingTx.source}
                </p>
              </div>
              <button
                type="button"
                className="deleteIconBtn"
                onClick={() => setEditingTx(null)}
              >
                ✕
              </button>
            </div>
            <form onSubmit={saveEditedExpense} className="modalForm">
              <div className="contextChipsRow">
                <input
                  type="date"
                  className="contextDateInput"
                  value={editDate}
                  onChange={(e) => setEditDate(e.target.value || getLocalDateString())}
                  aria-label="Expense date"
                />
              </div>

              <div className="amountHeroCard">
                <span className="amountHeroCaption">AMOUNT SPENT (TAP TO EDIT)</span>
                <div className="amountHeroInputWrap">
                  <span className="amountHeroPrefix">- ₹</span>
                  <input
                    required
                    type="number"
                    min="0.01"
                    step="0.01"
                    className="amountHeroInput"
                    value={editAmount}
                    onChange={(e) => setEditAmount(e.target.value)}
                  />
                </div>
              </div>

              <div className="field">
                <div className="stepLabelRow">
                  <span>Category *</span>
                  <span className="stepSelectedMint">{editCategory}</span>
                </div>
                <div className="catTileGrid">
                  {CATEGORIES.map((x) => {
                    const meta = CATEGORY_META[x] || CATEGORY_META.Other;
                    const active = editCategory === x;
                    return (
                      <button
                        type="button"
                        key={x}
                        className={`catTileCard ${active ? 'active' : ''}`}
                        onClick={() => setEditCategory(x)}
                      >
                        <span
                          className="catTileIcon"
                          style={{ background: meta.bg, color: meta.color }}
                        >
                          <CategoryGlyph category={x} />
                        </span>
                        <span className="catTileLabel">{x}</span>
                      </button>
                    );
                  })}
                </div>
              </div>

              <label className="field">
                <span>Paid to *</span>
                <input
                  value={editMerchant}
                  onChange={(e) => setEditMerchant(e.target.value)}
                  placeholder="Shop or person"
                />
              </label>

              <label className="field">
                <span>Note (optional)</span>
                <input
                  value={editNote}
                  onChange={(e) => setEditNote(e.target.value)}
                  placeholder="Add any short note"
                />
              </label>

              <div className="modalActions">
                <button
                  type="button"
                  className="btnGhost"
                  onClick={() => {
                    const id = editingTx.id;
                    setEditingTx(null);
                    moveToTrash(id);
                  }}
                >
                  Trash
                </button>
                <button type="submit" className="btnPrimary fullSaveBtn" disabled={busy}>
                  {busy ? 'Saving...' : 'Save Changes'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
}
