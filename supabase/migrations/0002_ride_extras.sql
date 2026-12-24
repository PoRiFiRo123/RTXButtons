-- MotoPlay Rides, part 2: points recorded without signal, lead and sweep riders, hazards, shared costs,
-- each rider's own bike log (synced between their phones) and group voice signalling.
-- Same access model as 0001: row level security on every table; anything more is a function below.

-- Lead and sweep of a trip: set like the trip's other fields, by admins or the trip's creator.
alter table public.trips add column if not exists lead_id uuid references public.profiles(id) on delete set null;
alter table public.trips add column if not exists sweep_id uuid references public.profiles(id) on delete set null;

-- A UPI ID, so group mates can pay a rider back. Optional; seen by riders who share a group.
alter table public.profiles add column if not exists upi text;
alter table public.profiles drop constraint if exists profiles_upi_check;
alter table public.profiles add constraint profiles_upi_check
  check (upi is null or (char_length(upi) <= 80 and upi ~ '^[A-Za-z0-9._-]{2,}@[A-Za-z0-9.-]{2,}$'));

-- One point per rider per moment, so a batch sent twice counts once.
create unique index if not exists trip_points_once on public.trip_points(trip_id, user_id, at);

create table if not exists public.hazards (
  id bigint generated always as identity primary key,
  group_id uuid not null references public.groups(id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  kind text not null check (kind in ('pothole', 'gravel', 'accident', 'animals', 'roadwork', 'water', 'checkpoint')),
  lat double precision not null,
  lng double precision not null,
  created_at timestamptz not null default now(),
  expires_at timestamptz not null default now() + interval '12 hours'
);
create index if not exists hazards_group on public.hazards(group_id, expires_at desc);

create table if not exists public.trip_expenses (
  id uuid primary key default gen_random_uuid(),
  trip_id uuid not null references public.trips(id) on delete cascade,
  paid_by uuid not null references public.profiles(id) on delete cascade,
  title text not null check (char_length(title) between 1 and 60),
  paise bigint not null check (paise between 1 and 1000000000),
  shares uuid[] not null check (cardinality(shares) between 1 and 60),
  created_at timestamptz not null default now()
);
create index if not exists trip_expenses_trip on public.trip_expenses(trip_id, created_at);

-- A rider's own log: solo rides, fuel, service, papers, parked spot. Phones write here first to
-- themselves and sync when they can, so ids come from the phone and deletions are kept as marks.
create table if not exists public.my_items (
  id uuid primary key,
  user_id uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  kind text not null check (kind in ('bike', 'fuel', 'service', 'paper', 'park', 'ride')),
  at timestamptz not null,
  data jsonb not null default '{}'::jsonb check (octet_length(data::text) <= 200000),
  deleted boolean not null default false,
  updated_at timestamptz not null default now()
);
create index if not exists my_items_user on public.my_items(user_id, updated_at);

create or replace function public.touch_updated_at() returns trigger language plpgsql as $$
begin new.updated_at := now(); return new; end $$;
drop trigger if exists my_items_touch on public.my_items;
create trigger my_items_touch before insert or update on public.my_items
  for each row execute function public.touch_updated_at();

-- Group voice: who is in the call, and the connection offers between their phones (deleted once read).
create table if not exists public.voice_peers (
  group_id uuid not null references public.groups(id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  session uuid not null,
  seen_at timestamptz not null default now(),
  primary key (group_id, user_id)
);
create table if not exists public.voice_signals (
  id bigint generated always as identity primary key,
  group_id uuid not null references public.groups(id) on delete cascade,
  from_user uuid not null references public.profiles(id) on delete cascade,
  from_session uuid not null,
  to_session uuid not null,
  kind text not null check (kind in ('offer', 'answer')),
  sdp text not null check (char_length(sdp) <= 40000),
  created_at timestamptz not null default now()
);
create index if not exists voice_signals_to on public.voice_signals(to_session, id);

alter table public.hazards enable row level security;
alter table public.trip_expenses enable row level security;
alter table public.my_items enable row level security;
-- No policies on the voice tables: only the voice_* functions touch them.
alter table public.voice_peers enable row level security;
alter table public.voice_signals enable row level security;

drop policy if exists hazards_read on public.hazards;
create policy hazards_read on public.hazards for select to authenticated
  using (public.is_member(group_id) and expires_at > now());
drop policy if exists hazards_insert on public.hazards;
create policy hazards_insert on public.hazards for insert to authenticated
  with check (user_id = auth.uid() and public.is_member(group_id) and expires_at <= now() + interval '1 day');
drop policy if exists hazards_delete on public.hazards;
create policy hazards_delete on public.hazards for delete to authenticated
  using (user_id = auth.uid() or public.is_admin(group_id));

drop policy if exists expenses_read on public.trip_expenses;
create policy expenses_read on public.trip_expenses for select to authenticated
  using (exists (select 1 from trips t where t.id = trip_id and public.is_member(t.group_id)));
drop policy if exists expenses_insert on public.trip_expenses;
create policy expenses_insert on public.trip_expenses for insert to authenticated
  with check (paid_by = auth.uid() and exists (select 1 from trips t where t.id = trip_id and public.is_member(t.group_id)));
drop policy if exists expenses_delete on public.trip_expenses;
create policy expenses_delete on public.trip_expenses for delete to authenticated
  using (paid_by = auth.uid() or exists (select 1 from trips t where t.id = trip_id and public.is_admin(t.group_id)));

drop policy if exists my_items_own on public.my_items;
create policy my_items_own on public.my_items for all to authenticated
  using (user_id = auth.uid()) with check (user_id = auth.uid());

-- Points a phone kept while it had no signal: [{"lat":..,"lng":..,"speed":..,"at":"..."}], up to 500 a
-- call. Accepted for a live trip, and afterwards for moments while it was live. Returns how many were new.
create or replace function public.share_points(p_trip uuid, p_points jsonb) returns int
language plpgsql security definer set search_path = public as $$
declare t trips; added int;
begin
  if auth.uid() is null then raise exception 'not signed in'; end if;
  select * into t from trips where id = p_trip;
  if not found or not is_member(t.group_id) then raise exception 'trip not found'; end if;
  if t.started_at is null then raise exception 'the trip has not started'; end if;
  if jsonb_typeof(p_points) <> 'array' or jsonb_array_length(p_points) > 500 then raise exception 'send up to 500 points'; end if;
  insert into trip_points (trip_id, user_id, lat, lng, speed, at)
  select p_trip, auth.uid(), x.lat, x.lng, x.speed, x.at
  from jsonb_to_recordset(p_points) as x(lat double precision, lng double precision, speed real, at timestamptz)
  where x.lat between -90 and 90 and x.lng between -180 and 180
    and x.at >= t.started_at - interval '1 minute' and x.at <= coalesce(t.ended_at, now()) + interval '1 minute'
  on conflict (trip_id, user_id, at) do nothing;
  get diagnostics added = row_count;
  return added;
end $$;

-- Forget where I rode on a trip (my track and stats; the trip stays).
create or replace function public.delete_my_track(p_trip uuid) returns void
language sql security definer set search_path = public as $$
  delete from trip_points where trip_id = p_trip and user_id = auth.uid();
$$;

-- Voice, every 2 s: "I'm here" plus who else is, and the offers waiting for me. Six riders at most,
-- because every phone sends its voice to every other one.
create or replace function public.voice_poll(p_group uuid, p_session uuid) returns jsonb
language plpgsql security definer set search_path = public as $$
declare peers jsonb; signals jsonb;
begin
  if not is_member(p_group) then raise exception 'not in this group'; end if;
  delete from voice_peers where group_id = p_group and seen_at < now() - interval '15 seconds';
  delete from voice_signals where group_id = p_group and created_at < now() - interval '1 minute';
  if not exists (select 1 from voice_peers where group_id = p_group and user_id = auth.uid())
     and (select count(*) from voice_peers where group_id = p_group) >= 6 then
    raise exception 'The call is full (6 riders)';
  end if;
  insert into voice_peers (group_id, user_id, session) values (p_group, auth.uid(), p_session)
  on conflict (group_id, user_id) do update set session = excluded.session, seen_at = now();
  select coalesce(jsonb_agg(jsonb_build_object('session', v.session, 'name', p.name)), '[]') into peers
  from voice_peers v join profiles p on p.id = v.user_id where v.group_id = p_group and v.user_id <> auth.uid();
  with taken as (delete from voice_signals where group_id = p_group and to_session = p_session returning *)
  select coalesce(jsonb_agg(jsonb_build_object('from', from_session, 'kind', kind, 'sdp', sdp) order by id), '[]') into signals from taken;
  return jsonb_build_object('peers', peers, 'signals', signals);
end $$;

create or replace function public.voice_signal(p_group uuid, p_session uuid, p_to uuid, p_kind text, p_sdp text) returns void
language plpgsql security definer set search_path = public as $$
begin
  if not exists (select 1 from voice_peers where group_id = p_group and user_id = auth.uid() and session = p_session) then
    raise exception 'not in the call';
  end if;
  if not exists (select 1 from voice_peers where group_id = p_group and session = p_to) then return; end if;
  insert into voice_signals (group_id, from_user, from_session, to_session, kind, sdp)
  values (p_group, auth.uid(), p_session, p_to, p_kind, p_sdp);
end $$;

create or replace function public.voice_leave(p_group uuid) returns void
language sql security definer set search_path = public as $$
  delete from voice_peers where group_id = p_group and user_id = auth.uid();
$$;

revoke execute on function public.share_points, public.delete_my_track, public.voice_poll, public.voice_signal,
  public.voice_leave from public, anon;
grant execute on function public.share_points, public.delete_my_track, public.voice_poll, public.voice_signal,
  public.voice_leave to authenticated;

-- Tracks are kept for a year; starting any trip clears older ones. Otherwise start_trip is as in 0001.
create or replace function public.start_trip(p_trip uuid) returns public.trips
language plpgsql security definer set search_path = public as $$
declare t trips;
begin
  select * into t from trips where id = p_trip;
  if not found then raise exception 'trip not found'; end if;
  if not (is_admin(t.group_id) or t.created_by = auth.uid()) then raise exception 'only admins can start the trip'; end if;
  update trips set status = 'live', started_at = coalesce(started_at, now()), ended_at = null
  where id = p_trip returning * into t;
  insert into trip_rsvps (trip_id, user_id, answer) values (p_trip, auth.uid(), 'going')
  on conflict (trip_id, user_id) do update set answer = 'going', updated_at = now();
  delete from trip_points where at < now() - interval '1 year';
  return t;
end $$;
