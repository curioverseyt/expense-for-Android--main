create extension if not exists pgcrypto;

create table if not exists public.transactions (
 id uuid primary key default gen_random_uuid(),
 user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
 amount numeric(12,2) not null check (amount > 0),
 currency text not null default 'INR',
 merchant text,
 upi_id text,
 category text not null default 'Other',
 source text not null default 'manual' check (source in ('manual','cash','notification','sms','bank_alert','card_alert','net_banking')),
 app_name text,
 payment_method text,
 note text,
 occurred_at timestamptz not null default now(),
 fingerprint text not null,
 status text not null default 'needs_review' check (status in ('needs_review','confirmed')),
 raw_text text,
 trashed boolean not null default false,
 trashed_at timestamptz,
 created_at timestamptz not null default now(),
 unique(user_id, fingerprint)
);

alter table public.transactions add column if not exists upi_id text;
alter table public.transactions add column if not exists app_name text;
alter table public.transactions add column if not exists payment_method text;
alter table public.transactions add column if not exists trashed boolean not null default false;
alter table public.transactions add column if not exists trashed_at timestamptz;

create index if not exists transactions_user_date_idx on public.transactions(user_id, occurred_at desc);

alter table public.transactions enable row level security;
drop policy if exists "Users read own transactions" on public.transactions;
create policy "Users read own transactions" on public.transactions for select using (auth.uid() = user_id);
drop policy if exists "Users insert own transactions" on public.transactions;
create policy "Users insert own transactions" on public.transactions for insert with check (auth.uid() = user_id);
drop policy if exists "Users update own transactions" on public.transactions;
create policy "Users update own transactions" on public.transactions for update using (auth.uid() = user_id) with check (auth.uid() = user_id);
drop policy if exists "Users delete own transactions" on public.transactions;
create policy "Users delete own transactions" on public.transactions for delete using (auth.uid() = user_id);

create table if not exists public.merchant_rules (
 id uuid primary key default gen_random_uuid(),
 user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
 pattern text not null,
 category text not null,
 updated_at timestamptz not null default now(),
 unique(user_id, pattern)
);

alter table public.merchant_rules enable row level security;
drop policy if exists "Users manage own merchant rules" on public.merchant_rules;
create policy "Users manage own merchant rules" on public.merchant_rules for all using (auth.uid() = user_id) with check (auth.uid() = user_id);

-- Required Postgres table grants so RLS policies can execute for signed-in users
grant usage on schema public to anon, authenticated, service_role;
grant select, insert, update, delete on public.transactions to authenticated;
grant select, insert, update, delete on public.merchant_rules to authenticated;
grant all on public.transactions to service_role;
grant all on public.merchant_rules to service_role;

-- Safe RPC for signed-in users to inspect their own row count & database storage usage
create or replace function public.get_storage_stats()
returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
 uid uuid := auth.uid();
 tx_count bigint;
 rule_count bigint;
 tx_bytes bigint;
 rule_bytes bigint;
 db_bytes bigint;
begin
 if uid is null then
  raise exception 'Not authenticated';
 end if;

 select count(*), coalesce(sum(pg_column_size(t.*)), 0)
 into tx_count, tx_bytes
 from public.transactions t
 where t.user_id = uid;

 select count(*), coalesce(sum(pg_column_size(r.*)), 0)
 into rule_count, rule_bytes
 from public.merchant_rules r
 where r.user_id = uid;

 db_bytes := pg_database_size(current_database());

 return jsonb_build_object(
  'my_transactions_count', tx_count,
  'my_rules_count', rule_count,
  'my_estimated_bytes', tx_bytes + rule_bytes,
  'db_total_bytes', db_bytes,
  'db_quota_bytes', 524288000
 );
end;
$$;

revoke all on function public.get_storage_stats() from public;
grant execute on function public.get_storage_stats() to authenticated;
