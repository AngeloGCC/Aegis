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

-- ============================================================================
-- 5. CONTAS INVISÍVEIS (TESTES) E ADMINISTRADORES (v3.4.0+)
-- ============================================================================
alter table public.leaderboard_entries
  add column if not exists is_invisible boolean not null default false,
  add column if not exists is_admin boolean not null default false;

create or replace function public.is_current_user_admin()
returns boolean
language sql
security definer
set search_path = public
stable
as $$
  select exists (
    select 1 from public.leaderboard_entries
    where user_id = auth.uid() and is_admin = true
  );
$$;

drop policy if exists "leaderboard_select_public" on public.leaderboard_entries;
create policy "leaderboard_select_public"
  on public.leaderboard_entries for select
  using (
    (show_in_ranking = true and is_invisible = false)
    or auth.uid() = user_id
    or public.is_current_user_admin()
  );

create or replace function public.protect_leaderboard_roles()
returns trigger
language plpgsql
as $$
begin
  if current_setting('aegis.role_update', true) is distinct from '1' then
    if tg_op = 'INSERT' then
      new.is_admin := false;
      new.is_invisible := false;
    else
      new.is_admin := old.is_admin;
      new.is_invisible := old.is_invisible;
    end if;
  end if;
  return new;
end;
$$;

drop trigger if exists trg_protect_leaderboard_roles on public.leaderboard_entries;
create trigger trg_protect_leaderboard_roles
  before insert or update on public.leaderboard_entries
  for each row execute function public.protect_leaderboard_roles();

create or replace function public.redeem_aegis_code(p_code text)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_code text := upper(trim(coalesce(p_code, '')));
  v_role text := null;
begin
  if v_uid is null then
    return jsonb_build_object('ok', false, 'error', 'Faça login primeiro.');
  end if;

  if v_code = 'AEGIS-TESTE-2026' then
    v_role := 'invisible';
  elsif v_code = 'AEGIS-ADMIN-2026' then
    v_role := 'admin';
  else
    return jsonb_build_object('ok', false, 'error', 'Código inválido.');
  end if;

  perform set_config('aegis.role_update', '1', true);

  insert into public.leaderboard_entries (user_id, display_name, is_invisible, is_admin, show_in_ranking)
  values (
    v_uid,
    coalesce((select raw_user_meta_data->>'display_name' from auth.users where id = v_uid), 'Guardião'),
    v_role = 'invisible',
    v_role = 'admin',
    case when v_role = 'invisible' then false else true end
  )
  on conflict (user_id) do update set
    is_invisible = case when v_role = 'invisible' then true else leaderboard_entries.is_invisible end,
    is_admin = case when v_role = 'admin' then true else leaderboard_entries.is_admin end,
    show_in_ranking = case when v_role = 'invisible' then false else leaderboard_entries.show_in_ranking end,
    updated_at = now();

  return jsonb_build_object(
    'ok', true,
    'role', v_role,
    'is_invisible', (select is_invisible from public.leaderboard_entries where user_id = v_uid),
    'is_admin', (select is_admin from public.leaderboard_entries where user_id = v_uid)
  );
end;
$$;

grant execute on function public.redeem_aegis_code(text) to authenticated;
grant execute on function public.is_current_user_admin() to anon, authenticated;

-- ============================================================================
-- 6. AEGIS SYSTEM v5.0.0 (Perfis Públicos, Boss Mensal e Calibração B/A/S)
-- ============================================================================
alter table public.leaderboard_entries
  add column if not exists avatar_url text not null default '',
  add column if not exists bio text not null default '',
  add column if not exists public_tree_enabled boolean not null default false,
  add column if not exists public_tree_snapshot jsonb not null default 'null'::jsonb,
  add column if not exists achievements jsonb not null default '[]'::jsonb,
  add column if not exists domain_tags text[] not null default '{}'::text[],
  add column if not exists city_club text not null default '',
  add column if not exists share_slug text unique;

create index if not exists idx_leaderboard_domain_tags on public.leaderboard_entries using gin (domain_tags);
create index if not exists idx_leaderboard_share_slug on public.leaderboard_entries (share_slug);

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
