-- ============================================================================
-- AEGIS SYSTEM v5.3.0 — PAINEL ADMINISTRATIVO SEGURO (SOMENTE ADMINS)
-- Troca de senha, Banimento, Suspensão temporária, Presentes Personalizados,
-- Controle total de contas, Inspeção de árvores privadas e Log de Auditoria.
-- 100% idempotente — cole inteiro no SQL Editor do Supabase e clique em "Run".
-- ============================================================================

create extension if not exists pgcrypto with schema extensions;

-- 1. COLUNAS DE MODERAÇÃO NA TABELA leaderboard_entries
alter table public.leaderboard_entries
  add column if not exists account_status text not null default 'active',
  add column if not exists ban_reason text not null default '',
  add column if not exists suspended_until timestamptz default null;

do $$
begin
  if not exists (
    select 1 from pg_constraint where conname = 'leaderboard_entries_account_status_check'
  ) then
    alter table public.leaderboard_entries
      add constraint leaderboard_entries_account_status_check
      check (account_status in ('active', 'suspended', 'banned'));
  end if;
end $$;

-- Atualiza política pública: contas banidas ou suspensas somem do Ranking público (exceto para o próprio dono e Admins)
drop policy if exists "leaderboard_select_public" on public.leaderboard_entries;
create policy "leaderboard_select_public"
  on public.leaderboard_entries for select
  using (
    (show_in_ranking = true and is_invisible = false and account_status = 'active')
    or auth.uid() = user_id
    or public.is_current_user_admin()
  );

-- Protege is_admin, is_invisible, account_status, ban_reason e suspended_until contra edição direta por jogadores comuns
create or replace function public.protect_leaderboard_roles()
returns trigger
language plpgsql
as $$
begin
  if current_setting('aegis.role_update', true) is distinct from '1' then
    if tg_op = 'INSERT' then
      new.is_admin := false;
      new.is_invisible := false;
      new.account_status := 'active';
      new.ban_reason := '';
      new.suspended_until := null;
    else
      new.is_admin := old.is_admin;
      new.is_invisible := old.is_invisible;
      new.account_status := old.account_status;
      new.ban_reason := old.ban_reason;
      new.suspended_until := old.suspended_until;
    end if;
  end if;
  return new;
end;
$$;

drop trigger if exists trg_protect_leaderboard_roles on public.leaderboard_entries;
create trigger trg_protect_leaderboard_roles
  before insert or update on public.leaderboard_entries
  for each row execute function public.protect_leaderboard_roles();


-- 2. FILA DE PRESENTES / ITENS PERSONALIZADOS ENVIADOS PELOS ADMINS
create table if not exists public.player_gifts (
  id uuid primary key default gen_random_uuid(),
  target_user_id uuid not null references auth.users(id) on delete cascade,
  granted_by uuid references auth.users(id) on delete set null,
  granted_by_name text not null default 'Admin',
  wallet_delta integer not null default 0,
  custom_title text not null default '',
  grant_frame text not null default '',
  grant_tree_style text not null default '',
  unlock_studio boolean not null default false,
  shields_delta integer not null default 0,
  potions_delta integer not null default 0,
  achievement_icon text not null default '',
  achievement_title text not null default '',
  achievement_detail text not null default '',
  message text not null default '',
  claimed_at timestamptz default null,
  created_at timestamptz not null default now()
);

create index if not exists idx_player_gifts_target on public.player_gifts (target_user_id, claimed_at);

alter table public.player_gifts enable row level security;

drop policy if exists "player_gifts_select_own_or_admin" on public.player_gifts;
create policy "player_gifts_select_own_or_admin"
  on public.player_gifts for select
  using (auth.uid() = target_user_id or public.is_current_user_admin());

drop policy if exists "player_gifts_update_claim_own" on public.player_gifts;
create policy "player_gifts_update_claim_own"
  on public.player_gifts for update
  using (auth.uid() = target_user_id or public.is_current_user_admin())
  with check (auth.uid() = target_user_id or public.is_current_user_admin());

drop policy if exists "player_gifts_insert_admin" on public.player_gifts;
create policy "player_gifts_insert_admin"
  on public.player_gifts for insert
  with check (public.is_current_user_admin());

grant select, insert, update on public.player_gifts to authenticated;


-- 3. LOG DE AUDITORIA DAS AÇÕES ADMINISTRATIVAS
create table if not exists public.admin_audit_logs (
  id uuid primary key default gen_random_uuid(),
  admin_id uuid references auth.users(id) on delete set null,
  admin_name text not null default 'Admin',
  target_user_id uuid,
  target_name text not null default '',
  action text not null,
  details text not null default '',
  created_at timestamptz not null default now()
);

create index if not exists idx_admin_audit_created on public.admin_audit_logs (created_at desc);

alter table public.admin_audit_logs enable row level security;

drop policy if exists "admin_audit_select_admin" on public.admin_audit_logs;
create policy "admin_audit_select_admin"
  on public.admin_audit_logs for select
  using (public.is_current_user_admin());

grant select on public.admin_audit_logs to authenticated;


-- Helper interno para registrar log de auditoria
create or replace function public._log_admin_action(
  p_target_user_id uuid,
  p_target_name text,
  p_action text,
  p_details text
)
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
  v_admin_name text;
begin
  select coalesce(display_name, 'Admin') into v_admin_name
  from public.leaderboard_entries
  where user_id = auth.uid();

  insert into public.admin_audit_logs (admin_id, admin_name, target_user_id, target_name, action, details)
  values (auth.uid(), coalesce(v_admin_name, 'Admin'), p_target_user_id, coalesce(p_target_name, ''), p_action, coalesce(p_details, ''));
end;
$$;


-- 4. RPC: LISTAR TODAS AS CONTAS DO SISTEMA (COM E-MAIL, STATUS, WALLET, RANK) — SOMENTE ADMIN
create or replace function public.admin_list_players()
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
  v_result jsonb;
begin
  if not public.is_current_user_admin() then
    raise exception 'Acesso negado: apenas administradores.';
  end if;

  select coalesce(jsonb_agg(row_to_json(t) order by t.global_xp desc, t.created_at desc), '[]'::jsonb)
  into v_result
  from (
    select
      u.id as user_id,
      coalesce(u.email, '') as email,
      u.created_at,
      u.last_sign_in_at,
      coalesce(lb.display_name, u.raw_user_meta_data->>'display_name', split_part(coalesce(u.email, 'Guardião'), '@', 1)) as display_name,
      coalesce(lb.avatar_icon, '🛡️') as avatar_icon,
      coalesce(lb.avatar_url, '') as avatar_url,
      coalesce(lb.avatar_frame, '') as avatar_frame,
      coalesce(lb.player_title, '') as player_title,
      coalesce(lb.global_rank, 'F') as global_rank,
      coalesce(lb.global_xp, 0) as global_xp,
      coalesce(lb.alma_rank, 'F') as alma_rank,
      coalesce(lb.mente_rank, 'F') as mente_rank,
      coalesce(lb.corpo_rank, 'F') as corpo_rank,
      coalesce(lb.is_admin, false) as is_admin,
      coalesce(lb.is_invisible, false) as is_invisible,
      coalesce(lb.show_in_ranking, true) as show_in_ranking,
      coalesce(lb.account_status, 'active') as account_status,
      coalesce(lb.ban_reason, '') as ban_reason,
      lb.suspended_until,
      coalesce(lb.public_tree_enabled, false) as public_tree_enabled,
      coalesce((us.state->>'wallet')::integer, 0) as wallet,
      coalesce(us.app_version, '') as app_version,
      coalesce(us.device_label, '') as device_label,
      coalesce(us.updated_at, lb.updated_at, u.created_at) as last_sync_at
    from auth.users u
    left join public.leaderboard_entries lb on lb.user_id = u.id
    left join public.user_saves us on us.user_id = u.id
  ) t;

  return v_result;
end;
$$;


-- 5. RPC: TROCAR SENHA DE QUALQUER PLAYER (CRIPTOGRAFIA BCRYPT + ENCERRA SESSÕES ANTIGAS)
create or replace function public.admin_set_player_password(
  p_target_user_id uuid,
  p_new_password text
)
returns jsonb
language plpgsql
security definer
set search_path = public, auth, extensions
as $$
declare
  v_target_name text;
begin
  if not public.is_current_user_admin() then
    raise exception 'Acesso negado: apenas administradores.';
  end if;

  if p_new_password is null or char_length(p_new_password) < 6 then
    raise exception 'A nova senha deve ter pelo menos 6 caracteres.';
  end if;

  select coalesce(lb.display_name, u.email, p_target_user_id::text) into v_target_name
  from auth.users u
  left join public.leaderboard_entries lb on lb.user_id = u.id
  where u.id = p_target_user_id;

  if v_target_name is null then
    raise exception 'Conta não encontrada.';
  end if;

  update auth.users
  set
    encrypted_password = extensions.crypt(p_new_password, extensions.gen_salt('bf')),
    updated_at = now()
  where id = p_target_user_id;

  -- Invalida sessões e tokens antigos para exigir login com a nova senha
  begin
    delete from auth.refresh_tokens where user_id = p_target_user_id::text;
    delete from auth.sessions where user_id = p_target_user_id;
  exception when others then
    null;
  end;

  perform public._log_admin_action(p_target_user_id, v_target_name, 'password_reset', 'Senha redefinida pelo administrador.');
  return jsonb_build_object('ok', true, 'target', v_target_name);
end;
$$;


-- 6. RPC: BANIR, SUSPENDER OU REATIVAR CONTA
create or replace function public.admin_set_account_status(
  p_target_user_id uuid,
  p_status text,
  p_reason text default '',
  p_suspended_until timestamptz default null
)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
  v_target_name text;
begin
  if not public.is_current_user_admin() then
    raise exception 'Acesso negado: apenas administradores.';
  end if;

  if p_status not in ('active', 'suspended', 'banned') then
    raise exception 'Status inválido (use active, suspended ou banned).';
  end if;

  if p_target_user_id = auth.uid() and p_status <> 'active' then
    raise exception 'Você não pode banir ou suspender a própria conta admin.';
  end if;

  select coalesce(lb.display_name, u.email, p_target_user_id::text) into v_target_name
  from auth.users u
  left join public.leaderboard_entries lb on lb.user_id = u.id
  where u.id = p_target_user_id;

  perform set_config('aegis.role_update', '1', true);

  insert into public.leaderboard_entries (user_id, display_name, account_status, ban_reason, suspended_until, updated_at)
  values (
    p_target_user_id,
    coalesce(v_target_name, 'Guardião'),
    p_status,
    coalesce(p_reason, ''),
    case when p_status = 'suspended' then p_suspended_until else null end,
    now()
  )
  on conflict (user_id) do update set
    account_status  = excluded.account_status,
    ban_reason      = excluded.ban_reason,
    suspended_until = excluded.suspended_until,
    updated_at      = now();

  -- Se banido ou suspenso, derruba sessões ativas
  if p_status in ('banned', 'suspended') then
    begin
      delete from auth.refresh_tokens where user_id = p_target_user_id::text;
      delete from auth.sessions where user_id = p_target_user_id;
    exception when others then
      null;
    end;
  end if;

  perform public._log_admin_action(
    p_target_user_id,
    v_target_name,
    'status_' || p_status,
    coalesce(p_reason, '') || case when p_status = 'suspended' and p_suspended_until is not null then ' (até ' || to_char(p_suspended_until, 'YYYY-MM-DD HH24:MI') || ' UTC)' else '' end
  );

  return jsonb_build_object('ok', true, 'status', p_status, 'target', v_target_name);
end;
$$;


-- 7. RPC: ATUALIZAR DADOS E PAPÉIS DA CONTA DE UM PLAYER (NOME, ADMIN, INVISÍVEL, RANKING)
create or replace function public.admin_update_player_account(
  p_target_user_id uuid,
  p_display_name text default null,
  p_is_admin boolean default null,
  p_is_invisible boolean default null,
  p_show_in_ranking boolean default null
)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
  v_target_name text;
  v_clean_name text;
begin
  if not public.is_current_user_admin() then
    raise exception 'Acesso negado: apenas administradores.';
  end if;

  if p_target_user_id = auth.uid() and p_is_admin = false then
    raise exception 'Você não pode remover o próprio cargo de Administrador.';
  end if;

  select coalesce(lb.display_name, u.email, 'Guardião') into v_target_name
  from auth.users u
  left join public.leaderboard_entries lb on lb.user_id = u.id
  where u.id = p_target_user_id;

  v_clean_name := nullif(left(trim(coalesce(p_display_name, '')), 40), '');

  perform set_config('aegis.role_update', '1', true);

  insert into public.leaderboard_entries (user_id, display_name, is_admin, is_invisible, show_in_ranking, updated_at)
  values (
    p_target_user_id,
    coalesce(v_clean_name, v_target_name, 'Guardião'),
    coalesce(p_is_admin, false),
    coalesce(p_is_invisible, false),
    coalesce(p_show_in_ranking, true),
    now()
  )
  on conflict (user_id) do update set
    display_name    = coalesce(v_clean_name, leaderboard_entries.display_name),
    is_admin        = coalesce(p_is_admin, leaderboard_entries.is_admin),
    is_invisible    = coalesce(p_is_invisible, leaderboard_entries.is_invisible),
    show_in_ranking = coalesce(p_show_in_ranking, leaderboard_entries.show_in_ranking),
    updated_at      = now();

  perform public._log_admin_action(
    p_target_user_id,
    coalesce(v_clean_name, v_target_name),
    'account_update',
    'nome=' || coalesce(v_clean_name, '(inalterado)') ||
    ', admin=' || coalesce(p_is_admin::text, '-') ||
    ', invisivel=' || coalesce(p_is_invisible::text, '-') ||
    ', ranking=' || coalesce(p_show_in_ranking::text, '-')
  );

  return jsonb_build_object('ok', true);
end;
$$;


-- 8. RPC: DAR PRESENTE / ITEM PERSONALIZADO (MOEDAS, TÍTULO LIVRE, MOLDURA, ESTILO, ESTÚDIO, ESCUDOS, POÇÕES, CONQUISTA)
create or replace function public.admin_grant_custom_gift(
  p_target_user_id uuid,
  p_wallet_delta integer default 0,
  p_custom_title text default '',
  p_grant_frame text default '',
  p_grant_tree_style text default '',
  p_unlock_studio boolean default false,
  p_shields_delta integer default 0,
  p_potions_delta integer default 0,
  p_achievement_icon text default '',
  p_achievement_title text default '',
  p_achievement_detail text default '',
  p_message text default ''
)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
  v_admin_name text;
  v_target_name text;
  v_gift_id uuid;
begin
  if not public.is_current_user_admin() then
    raise exception 'Acesso negado: apenas administradores.';
  end if;

  select coalesce(display_name, 'Admin') into v_admin_name
  from public.leaderboard_entries where user_id = auth.uid();

  select coalesce(lb.display_name, u.email, p_target_user_id::text) into v_target_name
  from auth.users u
  left join public.leaderboard_entries lb on lb.user_id = u.id
  where u.id = p_target_user_id;

  insert into public.player_gifts (
    target_user_id, granted_by, granted_by_name,
    wallet_delta, custom_title, grant_frame, grant_tree_style, unlock_studio,
    shields_delta, potions_delta,
    achievement_icon, achievement_title, achievement_detail, message
  )
  values (
    p_target_user_id, auth.uid(), coalesce(v_admin_name, 'Admin'),
    coalesce(p_wallet_delta, 0), trim(coalesce(p_custom_title, '')), trim(coalesce(p_grant_frame, '')),
    trim(coalesce(p_grant_tree_style, '')), coalesce(p_unlock_studio, false),
    coalesce(p_shields_delta, 0), coalesce(p_potions_delta, 0),
    trim(coalesce(p_achievement_icon, '')), trim(coalesce(p_achievement_title, '')),
    trim(coalesce(p_achievement_detail, '')), trim(coalesce(p_message, ''))
  )
  returning id into v_gift_id;

  perform public._log_admin_action(
    p_target_user_id,
    v_target_name,
    'custom_gift',
    'pts=' || coalesce(p_wallet_delta, 0) ||
    case when trim(coalesce(p_custom_title, '')) <> '' then ', titulo=' || trim(p_custom_title) else '' end ||
    case when trim(coalesce(p_grant_frame, '')) <> '' then ', moldura=' || trim(p_grant_frame) else '' end ||
    case when trim(coalesce(p_grant_tree_style, '')) <> '' then ', estilo=' || trim(p_grant_tree_style) else '' end ||
    case when coalesce(p_unlock_studio, false) then ', estudio=sim' else '' end ||
    case when coalesce(p_shields_delta, 0) <> 0 then ', escudos=' || p_shields_delta else '' end ||
    case when coalesce(p_potions_delta, 0) <> 0 then ', pocoes=' || p_potions_delta else '' end ||
    case when trim(coalesce(p_achievement_title, '')) <> '' then ', conquista=' || trim(p_achievement_title) else '' end
  );

  return jsonb_build_object('ok', true, 'gift_id', v_gift_id, 'target', v_target_name);
end;
$$;


-- 9. RPC: INSPECIONAR SAVE COMPLETO / ÁRVORE PRIVADA DE QUALQUER PLAYER (SOMENTE ADMIN)
create or replace function public.admin_get_player_save(p_target_user_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_state jsonb;
  v_name text;
begin
  if not public.is_current_user_admin() then
    raise exception 'Acesso negado: apenas administradores.';
  end if;

  select state into v_state from public.user_saves where user_id = p_target_user_id;
  select display_name into v_name from public.leaderboard_entries where user_id = p_target_user_id;
  return jsonb_build_object('display_name', coalesce(v_name, 'Jogador'), 'state', v_state);
end;
$$;


-- 10. RPC: EDITAR SAVE / RESETAR ÁRVORE DE UM PLAYER DIRETAMENTE (SOMENTE ADMIN)
create or replace function public.admin_replace_player_save(
  p_target_user_id uuid,
  p_new_state jsonb,
  p_reason text default 'Ajuste administrativo'
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_target_name text;
begin
  if not public.is_current_user_admin() then
    raise exception 'Acesso negado: apenas administradores.';
  end if;

  select coalesce(display_name, p_target_user_id::text) into v_target_name
  from public.leaderboard_entries where user_id = p_target_user_id;

  insert into public.user_saves (user_id, state, state_updated_at, device_label, updated_at)
  values (p_target_user_id, p_new_state, now(), 'Admin Panel', now())
  on conflict (user_id) do update set
    state = excluded.state,
    state_updated_at = now(),
    device_label = 'Admin Panel',
    updated_at = now();

  perform public._log_admin_action(p_target_user_id, v_target_name, 'edit_save', coalesce(p_reason, 'Ajuste administrativo'));
  return jsonb_build_object('ok', true);
end;
$$;


-- 11. RPC: VERIFICAR PRÓPRIO STATUS DA CONTA (PARA BLOQUEIO DE BAN/SUSPENSÃO COM AUTO-LIBERAÇÃO)
create or replace function public.get_my_account_status()
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_row public.leaderboard_entries%rowtype;
begin
  if auth.uid() is null then
    return jsonb_build_object('account_status', 'active');
  end if;

  select * into v_row from public.leaderboard_entries where user_id = auth.uid();
  if not found then
    return jsonb_build_object('account_status', 'active', 'ban_reason', '', 'suspended_until', null);
  end if;

  -- Se o prazo da suspensão já passou, reativa automaticamente!
  if v_row.account_status = 'suspended' and v_row.suspended_until is not null and v_row.suspended_until <= now() then
    perform set_config('aegis.role_update', '1', true);
    update public.leaderboard_entries
    set account_status = 'active', ban_reason = '', suspended_until = null, updated_at = now()
    where user_id = auth.uid();
    return jsonb_build_object('account_status', 'active', 'ban_reason', '', 'suspended_until', null);
  end if;

  return jsonb_build_object(
    'account_status', coalesce(v_row.account_status, 'active'),
    'ban_reason', coalesce(v_row.ban_reason, ''),
    'suspended_until', v_row.suspended_until
  );
end;
$$;


grant execute on function public.admin_list_players() to authenticated;
grant execute on function public.admin_set_player_password(uuid, text) to authenticated;
grant execute on function public.admin_set_account_status(uuid, text, text, timestamptz) to authenticated;
grant execute on function public.admin_update_player_account(uuid, text, boolean, boolean, boolean) to authenticated;
grant execute on function public.admin_grant_custom_gift(uuid, integer, text, text, text, boolean, integer, integer, text, text, text, text) to authenticated;
grant execute on function public.admin_get_player_save(uuid) to authenticated;
grant execute on function public.admin_replace_player_save(uuid, jsonb, text) to authenticated;
grant execute on function public.get_my_account_status() to authenticated;

notify pgrst, 'reload schema';
