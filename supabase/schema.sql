-- ============================================================================
-- AEGIS — Schema Completo (Contas, Backup/Sync, Ranking Global e Atualizações)
-- Cole este arquivo inteiro no SQL Editor do Supabase e clique em "Run".
-- ============================================================================

-- 1. BACKUP E SINCRONIZAÇÃO PRIVADA DE CADA USUÁRIO
create table if not exists public.user_saves (
  user_id uuid primary key references auth.users(id) on delete cascade,
  state jsonb not null default '{}'::jsonb,
  state_updated_at timestamptz not null default now(),
  device_label text not null default '',
  app_version text not null default '2.2.0',
  updated_at timestamptz not null default now()
);

alter table public.user_saves enable row level security;

drop policy if exists "user_saves_select_own" on public.user_saves;
create policy "user_saves_select_own"
  on public.user_saves for select
  using (auth.uid() = user_id);

drop policy if exists "user_saves_insert_own" on public.user_saves;
create policy "user_saves_insert_own"
  on public.user_saves for insert
  with check (auth.uid() = user_id);

drop policy if exists "user_saves_update_own" on public.user_saves;
create policy "user_saves_update_own"
  on public.user_saves for update
  using (auth.uid() = user_id)
  with check (auth.uid() = user_id);

drop policy if exists "user_saves_delete_own" on public.user_saves;
create policy "user_saves_delete_own"
  on public.user_saves for delete
  using (auth.uid() = user_id);


-- 2. RANKING GLOBAL DE TODAS AS CONTAS
create table if not exists public.leaderboard_entries (
  user_id uuid primary key references auth.users(id) on delete cascade,
  display_name text not null check (char_length(trim(display_name)) between 1 and 40),
  avatar_icon text not null default '🛡️',
  global_rank text not null default 'F',
  global_xp integer not null default 0 check (global_xp >= 0),
  alma_xp integer not null default 0 check (alma_xp >= 0),
  mente_xp integer not null default 0 check (mente_xp >= 0),
  corpo_xp integer not null default 0 check (corpo_xp >= 0),
  alma_rank text not null default 'F',
  mente_rank text not null default 'F',
  corpo_rank text not null default 'F',
  total_levels integer not null default 0 check (total_levels >= 0),
  show_in_ranking boolean not null default true,
  updated_at timestamptz not null default now()
);

create index if not exists idx_leaderboard_global_xp on public.leaderboard_entries (global_xp desc, updated_at asc);
create index if not exists idx_leaderboard_alma_xp   on public.leaderboard_entries (alma_xp desc, updated_at asc);
create index if not exists idx_leaderboard_mente_xp  on public.leaderboard_entries (mente_xp desc, updated_at asc);
create index if not exists idx_leaderboard_corpo_xp  on public.leaderboard_entries (corpo_xp desc, updated_at asc);

alter table public.leaderboard_entries enable row level security;

drop policy if exists "leaderboard_select_public" on public.leaderboard_entries;
create policy "leaderboard_select_public"
  on public.leaderboard_entries for select
  using (show_in_ranking = true or auth.uid() = user_id);

drop policy if exists "leaderboard_insert_own" on public.leaderboard_entries;
create policy "leaderboard_insert_own"
  on public.leaderboard_entries for insert
  with check (auth.uid() = user_id);

drop policy if exists "leaderboard_update_own" on public.leaderboard_entries;
create policy "leaderboard_update_own"
  on public.leaderboard_entries for update
  using (auth.uid() = user_id)
  with check (auth.uid() = user_id);

drop policy if exists "leaderboard_delete_own" on public.leaderboard_entries;
create policy "leaderboard_delete_own"
  on public.leaderboard_entries for delete
  using (auth.uid() = user_id);


-- 3. CONTROLE DE VERSÕES / ATUALIZAÇÕES AUTOMÁTICAS
create table if not exists public.app_releases (
  id serial primary key,
  version text unique not null,
  notes text not null default '',
  windows_url text not null default '',
  android_url text not null default '',
  linux_pacman_url text not null default '',
  linux_deb_url text not null default '',
  linux_tar_url text not null default '',
  is_latest boolean not null default true,
  published_at timestamptz not null default now()
);

alter table public.app_releases enable row level security;

drop policy if exists "app_releases_select_all" on public.app_releases;
create policy "app_releases_select_all"
  on public.app_releases for select
  using (true);

-- 4. PERMISSÕES PARA O APP (chaves Publishable / usuários logados)
grant usage on schema public to anon, authenticated;
grant select, insert, update, delete on public.user_saves to authenticated;
grant select on public.leaderboard_entries to anon, authenticated;
grant insert, update, delete on public.leaderboard_entries to authenticated;
grant select on public.app_releases to anon, authenticated;

-- Registra a versão 2.2.0 inicial
insert into public.app_releases (version, notes, is_latest)
values (
  '2.2.0',
  'Contas na nuvem, backup e sincronização entre PC e celular, Ranking Global e verificador de atualizações.',
  true
)
on conflict (version) do nothing;
