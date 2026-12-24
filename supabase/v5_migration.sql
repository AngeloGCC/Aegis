-- ============================================================================
-- AEGIS SYSTEM v5.0.0 — Migração SQL (Perfis Públicos, Árvore Compartilhável,
-- Histórico de Conquistas, Boss Mensal Multiplayer-Ready e Calibração B/A/S)
-- Pode rodar inteiro no SQL Editor do Supabase (é 100% idempotente).
-- ============================================================================

-- 1. PERFIL PÚBLICO, FOTO, BIO, CONQUISTAS, TAGS DE DOMÍNIO E ÁRVORE PÚBLICA
alter table public.leaderboard_entries
  add column if not exists avatar_url text not null default '',
  add column if not exists bio text not null default '',
  add column if not exists public_tree_enabled boolean not null default false,
  add column if not exists public_tree_snapshot jsonb not null default 'null'::jsonb,
  add column if not exists achievements jsonb not null default '[]'::jsonb,
  add column if not exists domain_tags text[] not null default '{}'::text[],
  add column if not exists city_club text not null default '',
  add column if not exists share_slug text unique,
  add column if not exists avatar_frame text not null default '',
  add column if not exists player_title text not null default '';

create index if not exists idx_leaderboard_domain_tags on public.leaderboard_entries using gin (domain_tags);
create index if not exists idx_leaderboard_share_slug on public.leaderboard_entries (share_slug);

-- 2. ENCONTROS DE BOSS MENSAL (Solo, Rival Sombra e base para 1v1 / 1vN Multiplayer)
create table if not exists public.boss_encounters (
  id uuid primary key default gen_random_uuid(),
  month_key text not null,
  domain_tag text not null default 'geral',
  mode text not null default 'solo_monthly' check (mode in ('solo_monthly', 'rival_shadow', '1v1', 'gauntlet_1vN')),
  title text not null,
  description text not null default '',
  target_value numeric not null default 100,
  target_unit text not null default 'pts',
  challenger_id uuid references auth.users(id) on delete cascade,
  defender_id uuid references auth.users(id) on delete set null,
  challenger_progress numeric not null default 0,
  defender_progress numeric not null default 0,
  status text not null default 'active' check (status in ('active', 'victory', 'defeat', 'expired')),
  reward_xp integer not null default 150,
  reward_wallet integer not null default 100,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists idx_boss_encounters_month on public.boss_encounters (month_key, domain_tag);
create index if not exists idx_boss_encounters_challenger on public.boss_encounters (challenger_id);

alter table public.boss_encounters enable row level security;

drop policy if exists "boss_encounters_select" on public.boss_encounters;
create policy "boss_encounters_select"
  on public.boss_encounters for select
  using (auth.uid() = challenger_id or auth.uid() = defender_id or public.is_current_user_admin());

drop policy if exists "boss_encounters_insert_own" on public.boss_encounters;
create policy "boss_encounters_insert_own"
  on public.boss_encounters for insert
  with check (auth.uid() = challenger_id);

drop policy if exists "boss_encounters_update_own" on public.boss_encounters;
create policy "boss_encounters_update_own"
  on public.boss_encounters for update
  using (auth.uid() = challenger_id or auth.uid() = defender_id or public.is_current_user_admin());

-- 3. SOLICITAÇÕES DE VERIFICAÇÃO DE RANKING INICIAL (Rank B, A ou S via Admin)
create table if not exists public.calibration_requests (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  display_name text not null default 'Guardião',
  trunk_id text not null,
  node_id text not null,
  node_name text not null,
  requested_rank text not null check (requested_rank in ('B', 'A', 'S')),
  evidence_text text not null default '',
  evidence_url text not null default '',
  status text not null default 'pending' check (status in ('pending', 'approved', 'rejected')),
  reviewed_by uuid references auth.users(id) on delete set null,
  reviewed_at timestamptz,
  created_at timestamptz not null default now()
);

alter table public.calibration_requests enable row level security;

drop policy if exists "calibration_select_own_or_admin" on public.calibration_requests;
create policy "calibration_select_own_or_admin"
  on public.calibration_requests for select
  using (auth.uid() = user_id or public.is_current_user_admin());

drop policy if exists "calibration_insert_own" on public.calibration_requests;
create policy "calibration_insert_own"
  on public.calibration_requests for insert
  with check (auth.uid() = user_id);

drop policy if exists "calibration_update_admin" on public.calibration_requests;
create policy "calibration_update_admin"
  on public.calibration_requests for update
  using (public.is_current_user_admin());

grant select, insert, update on public.boss_encounters to authenticated;
grant select, insert, update on public.calibration_requests to authenticated;

-- 4. TOKENS DE PUSH INSTANTÂNEO (FIREBASE CLOUD MESSAGING — v5.2.2)
create table if not exists public.device_push_tokens (
  fcm_token text primary key,
  user_id uuid not null references auth.users(id) on delete cascade,
  platform text not null default 'android',
  device_label text not null default '',
  app_version text not null default '5.2.2',
  updated_at timestamptz not null default now()
);

create index if not exists idx_device_push_tokens_user on public.device_push_tokens (user_id);

alter table public.device_push_tokens enable row level security;

drop policy if exists "device_push_tokens_own" on public.device_push_tokens;
create policy "device_push_tokens_own"
  on public.device_push_tokens for all
  using (auth.uid() = user_id or public.is_current_user_admin())
  with check (auth.uid() = user_id);

grant select, insert, update, delete on public.device_push_tokens to authenticated;

insert into public.app_releases (version, notes, is_latest)
values (
  '5.0.0',
  'Mascote Coruja Branca estilizada + Sons, Reparentamento de Nós, Missões com Calendário, Portais de Ascensão, Pausa de Atividades, Leniência Semanal em Cascata, Barras de XP em Ramos/Sub-ramos, Perfil Público e Árvore Compartilhável, Toggle de Desfoque, Notificações Manhã/Noite, Widget To-Do, PWA Apple/iOS, Calibrador de Ranking Base, Boss Mensal e Botões Informativos.',
  true
)
on conflict (version) do update set
  notes = excluded.notes,
  is_latest = true,
  published_at = now();
