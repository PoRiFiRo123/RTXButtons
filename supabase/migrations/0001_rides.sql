-- MotoPlay Rides: riding groups, trips, live rider positions.
-- Applied by .github/scripts/supabase-setup.py (tracked in public._motoplay_migrations).
--
-- Access model: every table has row level security. User columns reference profiles (same id as
-- auth.users), so one request can embed rider names: group_members?select=*,profile:profiles(name). Riders read what belongs to groups they are in;
-- anything that has to stay consistent (creating a group with its owner, joining by code, roles,
-- starting and ending trips, sharing a position) goes through the security-definer functions below,
-- which check membership and roles themselves.

create extension if not exists pgcrypto;

-- ---------------------------------------------------------------------------------------------
-- Tables

create table if not exists public.profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  name text not null default 'Rider' check (char_length(name) between 1 and 40),
  avatar_url text,
  bike text check (bike is null or char_length(bike) <= 40),
  created_at timestamptz not null default now()
);

create table if not exists public.groups (
  id uuid primary key default gen_random_uuid(),
  name text not null check (char_length(name) between 1 and 40),
  description text check (description is null or char_length(description) <= 200),
  icon text not null default 'moto',
  invite_code text not null unique,
  -- Who made it; kept as history (ownership lives in group_members), so it survives the account.
  created_by uuid references public.profiles(id) on delete set null,
  created_at timestamptz not null default now()
);

create table if not exists public.group_members (
  group_id uuid not null references public.groups(id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  role text not null default 'rider' check (role in ('owner', 'admin', 'rider')),
  joined_at timestamptz not null default now(),
  primary key (group_id, user_id)
);
create index if not exists group_members_user on public.group_members(user_id);

create table if not exists public.trips (
  id uuid primary key default gen_random_uuid(),
  group_id uuid not null references public.groups(id) on delete cascade,
  title text not null check (char_length(title) between 1 and 60),
  notes text check (notes is null or char_length(notes) <= 500),
  starts_at timestamptz not null,
  meet_name text, meet_lat double precision, meet_lng double precision,
  dest_name text, dest_lat double precision, dest_lng double precision,
  -- [{"name": "...", "lat": 12.9, "lng": 77.5}]
  stops jsonb not null default '[]'::jsonb,
  status text not null default 'planned' check (status in ('planned', 'live', 'done')),
  started_at timestamptz,
  ended_at timestamptz,
  created_by uuid references public.profiles(id) on delete set null,
  created_at timestamptz not null default now()
);
create index if not exists trips_group on public.trips(group_id, starts_at desc);

create table if not exists public.trip_rsvps (
  trip_id uuid not null references public.trips(id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  answer text not null check (answer in ('going', 'maybe', 'no')),
  updated_at timestamptz not null default now(),
  primary key (trip_id, user_id)
);

-- The latest position of each rider, per group they are sharing with. A row is visible while it is
-- being shared: during a live trip of that group, or until share_until for a manual share.
create table if not exists public.positions (
  user_id uuid not null references public.profiles(id) on delete cascade,
  group_id uuid not null references public.groups(id) on delete cascade,
  trip_id uuid references public.trips(id) on delete set null,
  share_until timestamptz,
  lat double precision not null,
  lng double precision not null,
  speed real,       -- m/s
  heading real,     -- degrees
  accuracy real,    -- metres
  updated_at timestamptz not null default now(),
  primary key (user_id, group_id)
);
create index if not exists positions_group on public.positions(group_id, updated_at desc);

-- A rider's track during a live trip, for each rider's distance, time and top speed afterwards.
create table if not exists public.trip_points (
  id bigint generated always as identity primary key,
  trip_id uuid not null references public.trips(id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  lat double precision not null,
  lng double precision not null,
  speed real,
  at timestamptz not null default now()
);
create index if not exists trip_points_trip on public.trip_points(trip_id, user_id, at);

-- Quick messages to the group: regroup, fuel stop, someone fell behind, or a short custom text.
create table if not exists public.alerts (
  id bigint generated always as identity primary key,
  group_id uuid not null references public.groups(id) on delete cascade,
  trip_id uuid references public.trips(id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  kind text not null check (kind in ('regroup', 'fuel', 'behind', 'stop', 'custom')),
  text text check (text is null or char_length(text) <= 120),
  created_at timestamptz not null default now()
);
create index if not exists alerts_group on public.alerts(group_id, created_at desc);

-- ---------------------------------------------------------------------------------------------
-- Helpers

create or replace function public.is_member(g uuid) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from group_members where group_id = g and user_id = auth.uid());
$$;

create or replace function public.member_role(g uuid) returns text
language sql stable security definer set search_path = public as $$
  select role from group_members where group_id = g and user_id = auth.uid();
$$;

create or replace function public.is_admin(g uuid) returns boolean
language sql stable security definer set search_path = public as $$
  select coalesce(public.member_role(g) in ('owner', 'admin'), false);
$$;

create or replace function public.shares_group(other uuid) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (
    select 1 from group_members a join group_members b on a.group_id = b.group_id
    where a.user_id = auth.uid() and b.user_id = other);
$$;

create or replace function public.new_invite_code() returns text
language plpgsql volatile set search_path = public as $$
declare
  alphabet constant text := 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
  code text;
begin
  loop
    code := '';
    for i in 1..8 loop
      code := code || substr(alphabet, 1 + floor(random() * length(alphabet))::int, 1);
    end loop;
    exit when not exists (select 1 from groups where invite_code = code);
  end loop;
  return code;
end $$;

-- A profile for every new account, named from the Google account.
create or replace function public.on_new_user() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  insert into profiles (id, name, avatar_url)
  values (new.id,
          left(coalesce(nullif(new.raw_user_meta_data->>'full_name', ''), nullif(new.raw_user_meta_data->>'name', ''),
                        split_part(coalesce(new.email, 'Rider'), '@', 1)), 40),
          new.raw_user_meta_data->>'avatar_url')
  on conflict (id) do nothing;
  return new;
end $$;

drop trigger if exists motoplay_new_user on auth.users;
create trigger motoplay_new_user after insert on auth.users for each row execute function public.on_new_user();

-- ---------------------------------------------------------------------------------------------
-- Row level security

alter table public.profiles enable row level security;
alter table public.groups enable row level security;
alter table public.group_members enable row level security;
alter table public.trips enable row level security;
alter table public.trip_rsvps enable row level security;
alter table public.positions enable row level security;
alter table public.trip_points enable row level security;
alter table public.alerts enable row level security;

drop policy if exists profiles_read on public.profiles;
create policy profiles_read on public.profiles for select to authenticated
  using (id = auth.uid() or public.shares_group(id));
drop policy if exists profiles_write on public.profiles;
create policy profiles_write on public.profiles for update to authenticated
  using (id = auth.uid()) with check (id = auth.uid());
drop policy if exists profiles_insert on public.profiles;
create policy profiles_insert on public.profiles for insert to authenticated with check (id = auth.uid());

drop policy if exists groups_read on public.groups;
create policy groups_read on public.groups for select to authenticated using (public.is_member(id));
drop policy if exists groups_update on public.groups;
create policy groups_update on public.groups for update to authenticated
  using (public.is_admin(id)) with check (public.is_admin(id));
drop policy if exists groups_delete on public.groups;
create policy groups_delete on public.groups for delete to authenticated using (public.member_role(id) = 'owner');

drop policy if exists members_read on public.group_members;
create policy members_read on public.group_members for select to authenticated using (public.is_member(group_id));
-- Leave a group yourself (the owner hands over first), or an admin removes a rider.
drop policy if exists members_delete on public.group_members;
create policy members_delete on public.group_members for delete to authenticated using (
  (user_id = auth.uid() and role <> 'owner')
  or (public.is_admin(group_id) and role = 'rider')
  or (public.member_role(group_id) = 'owner' and user_id <> auth.uid()));

drop policy if exists trips_read on public.trips;
create policy trips_read on public.trips for select to authenticated using (public.is_member(group_id));
drop policy if exists trips_insert on public.trips;
create policy trips_insert on public.trips for insert to authenticated
  with check (public.is_member(group_id) and created_by = auth.uid() and status = 'planned');
drop policy if exists trips_update on public.trips;
create policy trips_update on public.trips for update to authenticated
  using (public.is_admin(group_id) or created_by = auth.uid())
  with check (public.is_admin(group_id) or created_by = auth.uid());
drop policy if exists trips_delete on public.trips;
create policy trips_delete on public.trips for delete to authenticated
  using (public.is_admin(group_id) or created_by = auth.uid());

drop policy if exists rsvps_read on public.trip_rsvps;
create policy rsvps_read on public.trip_rsvps for select to authenticated
  using (exists (select 1 from trips t where t.id = trip_id and public.is_member(t.group_id)));
drop policy if exists rsvps_write on public.trip_rsvps;
create policy rsvps_write on public.trip_rsvps for insert to authenticated
  with check (user_id = auth.uid() and exists (select 1 from trips t where t.id = trip_id and public.is_member(t.group_id)));
drop policy if exists rsvps_update on public.trip_rsvps;
create policy rsvps_update on public.trip_rsvps for update to authenticated
  using (user_id = auth.uid()) with check (user_id = auth.uid());
drop policy if exists rsvps_delete on public.trip_rsvps;
create policy rsvps_delete on public.trip_rsvps for delete to authenticated using (user_id = auth.uid());

-- Positions: written only through share_position(); read by the group while they are being shared.
drop policy if exists positions_read on public.positions;
create policy positions_read on public.positions for select to authenticated using (
  public.is_member(group_id) and (
    user_id = auth.uid()
    or (share_until is not null and share_until > now())
    or exists (select 1 from trips t where t.id = trip_id and t.status = 'live')));
drop policy if exists positions_delete on public.positions;
create policy positions_delete on public.positions for delete to authenticated using (user_id = auth.uid());

drop policy if exists points_read on public.trip_points;
create policy points_read on public.trip_points for select to authenticated
  using (exists (select 1 from trips t where t.id = trip_id and public.is_member(t.group_id)));

drop policy if exists alerts_read on public.alerts;
create policy alerts_read on public.alerts for select to authenticated using (public.is_member(group_id));
drop policy if exists alerts_insert on public.alerts;
create policy alerts_insert on public.alerts for insert to authenticated
  with check (user_id = auth.uid() and public.is_member(group_id));

-- ---------------------------------------------------------------------------------------------
-- Functions the apps call (POST /rest/v1/rpc/<name>)

create or replace function public.create_group(p_name text, p_description text default null, p_icon text default 'moto')
returns public.groups language plpgsql security definer set search_path = public as $$
declare g groups;
begin
  if auth.uid() is null then raise exception 'not signed in'; end if;
  insert into groups (name, description, icon, invite_code, created_by)
  values (trim(p_name), nullif(trim(coalesce(p_description, '')), ''), coalesce(p_icon, 'moto'), new_invite_code(), auth.uid())
  returning * into g;
  insert into group_members (group_id, user_id, role) values (g.id, auth.uid(), 'owner');
  return g;
end $$;

create or replace function public.join_group(p_code text) returns public.groups
language plpgsql security definer set search_path = public as $$
declare g groups;
begin
  if auth.uid() is null then raise exception 'not signed in'; end if;
  select * into g from groups where invite_code = upper(trim(p_code));
  if not found then raise exception 'invite code not found'; end if;
  insert into group_members (group_id, user_id, role) values (g.id, auth.uid(), 'rider')
  on conflict (group_id, user_id) do nothing;
  return g;
end $$;

-- What an invite is for, before joining (name and size only).
create or replace function public.peek_invite(p_code text) returns table(id uuid, name text, icon text, members int)
language sql stable security definer set search_path = public as $$
  select g.id, g.name, g.icon, (select count(*)::int from group_members m where m.group_id = g.id)
  from groups g where g.invite_code = upper(trim(p_code));
$$;

create or replace function public.new_group_code(p_group uuid) returns text
language plpgsql security definer set search_path = public as $$
declare code text;
begin
  if not is_admin(p_group) then raise exception 'only admins can change the invite code'; end if;
  code := new_invite_code();
  update groups set invite_code = code where id = p_group;
  return code;
end $$;

-- Owner: make a rider an admin or back. Handing over ownership is transfer_group().
create or replace function public.set_member_role(p_group uuid, p_user uuid, p_role text) returns void
language plpgsql security definer set search_path = public as $$
begin
  if member_role(p_group) <> 'owner' then raise exception 'only the owner can change roles'; end if;
  if p_role not in ('admin', 'rider') then raise exception 'role must be admin or rider'; end if;
  update group_members set role = p_role where group_id = p_group and user_id = p_user and role <> 'owner';
end $$;

create or replace function public.transfer_group(p_group uuid, p_user uuid) returns void
language plpgsql security definer set search_path = public as $$
begin
  if member_role(p_group) <> 'owner' then raise exception 'only the owner can hand over the group'; end if;
  if not exists (select 1 from group_members where group_id = p_group and user_id = p_user) then
    raise exception 'that rider is not in the group';
  end if;
  update group_members set role = 'admin' where group_id = p_group and user_id = auth.uid();
  update group_members set role = 'owner' where group_id = p_group and user_id = p_user;
end $$;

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
  return t;
end $$;

create or replace function public.end_trip(p_trip uuid) returns public.trips
language plpgsql security definer set search_path = public as $$
declare t trips;
begin
  select * into t from trips where id = p_trip;
  if not found then raise exception 'trip not found'; end if;
  if not (is_admin(t.group_id) or t.created_by = auth.uid()) then raise exception 'only admins can end the trip'; end if;
  update trips set status = 'done', ended_at = now() where id = p_trip returning * into t;
  -- Sharing for the trip stops with it; manual shares carry on until their own time.
  delete from positions where trip_id = p_trip and (share_until is null or share_until <= now());
  return t;
end $$;

-- Share this rider's position with a group: for a live trip (p_trip) or until p_until (manual).
-- During a live trip it also records the track point used for the trip's stats.
create or replace function public.share_position(
  p_group uuid, p_lat double precision, p_lng double precision,
  p_speed real default null, p_heading real default null, p_accuracy real default null,
  p_trip uuid default null, p_until timestamptz default null, p_track boolean default false)
returns void language plpgsql security definer set search_path = public as $$
declare live boolean;
begin
  if auth.uid() is null then raise exception 'not signed in'; end if;
  if not is_member(p_group) then raise exception 'not in this group'; end if;
  live := p_trip is not null and exists (select 1 from trips where id = p_trip and group_id = p_group and status = 'live');
  if not live and (p_until is null or p_until <= now()) then raise exception 'nothing to share for'; end if;
  insert into positions (user_id, group_id, trip_id, share_until, lat, lng, speed, heading, accuracy, updated_at)
  values (auth.uid(), p_group, case when live then p_trip end, p_until, p_lat, p_lng, p_speed, p_heading, p_accuracy, now())
  on conflict (user_id, group_id) do update set
    trip_id = excluded.trip_id, share_until = excluded.share_until, lat = excluded.lat, lng = excluded.lng,
    speed = excluded.speed, heading = excluded.heading, accuracy = excluded.accuracy, updated_at = now();
  if live and p_track then
    insert into trip_points (trip_id, user_id, lat, lng, speed) values (p_trip, auth.uid(), p_lat, p_lng, p_speed);
  end if;
end $$;

create or replace function public.stop_sharing(p_group uuid default null) returns void
language sql security definer set search_path = public as $$
  delete from positions where user_id = auth.uid() and (p_group is null or group_id = p_group);
$$;

-- Each rider's distance (km), moving time (minutes) and top speed (km/h) on a trip.
create or replace function public.trip_stats(p_trip uuid)
returns table(user_id uuid, name text, distance_km double precision, moving_min double precision, top_kmh double precision, points int)
language sql stable security definer set search_path = public as $$
  with allowed as (
    select 1 from trips t where t.id = p_trip and is_member(t.group_id)
  ), pts as (
    select p.user_id, p.lat, p.lng, p.speed, p.at,
           lag(p.lat) over w as plat, lag(p.lng) over w as plng, lag(p.at) over w as pat
    from trip_points p where p.trip_id = p_trip and exists (select 1 from allowed)
    window w as (partition by p.user_id order by p.at)
  ), legs as (
    select user_id, speed, at, pat,
      case when plat is null then 0 else
        2 * 6371 * asin(sqrt(power(sin(radians(lat - plat) / 2), 2)
          + cos(radians(plat)) * cos(radians(lat)) * power(sin(radians(lng - plng) / 2), 2))) end as km
    from pts
  )
  select l.user_id, pr.name,
         round(sum(l.km)::numeric, 2)::double precision,
         round((sum(case when l.pat is not null and l.km > 0.01 and extract(epoch from l.at - l.pat) < 120
                         then extract(epoch from l.at - l.pat) else 0 end) / 60)::numeric, 1)::double precision,
         round((coalesce(max(l.speed), 0) * 3.6)::numeric, 1)::double precision,
         count(*)::int
  from legs l left join profiles pr on pr.id = l.user_id
  group by l.user_id, pr.name
  order by 3 desc;
$$;

-- A trip's track for the map: every rider's points, thinned to at most ~600 each.
create or replace function public.trip_track(p_trip uuid)
returns table(user_id uuid, lat double precision, lng double precision, at timestamptz)
language sql stable security definer set search_path = public as $$
  with allowed as (select 1 from trips t where t.id = p_trip and is_member(t.group_id)),
  numbered as (
    select p.user_id, p.lat, p.lng, p.at, row_number() over (partition by p.user_id order by p.at) as n,
           count(*) over (partition by p.user_id) as total
    from trip_points p where p.trip_id = p_trip and exists (select 1 from allowed)
  )
  select user_id, lat, lng, at from numbered
  where n % greatest(1, ceil(total / 600.0)::int) = 0 or n = total
  order by user_id, at;
$$;

-- Delete this account and everything that is only theirs. Groups they own go to the next admin,
-- else the longest-standing rider; a group left with nobody is deleted.
create or replace function public.delete_me() returns void
language plpgsql security definer set search_path = public, auth as $$
declare r record; heir uuid;
begin
  if auth.uid() is null then raise exception 'not signed in'; end if;
  for r in select group_id from group_members where user_id = auth.uid() and role = 'owner' loop
    select user_id into heir from group_members where group_id = r.group_id and user_id <> auth.uid()
    order by (role = 'admin') desc, joined_at limit 1;
    if heir is null then delete from groups where id = r.group_id;
    else update group_members set role = 'owner' where group_id = r.group_id and user_id = heir; end if;
  end loop;
  delete from auth.users where id = auth.uid();
end $$;

grant execute on function public.create_group, public.join_group, public.peek_invite, public.new_group_code,
  public.set_member_role, public.transfer_group, public.start_trip, public.end_trip, public.share_position,
  public.stop_sharing, public.trip_stats, public.trip_track, public.delete_me to authenticated;
revoke execute on function public.new_invite_code from public, anon, authenticated;
