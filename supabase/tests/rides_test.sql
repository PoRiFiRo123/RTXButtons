-- Scenario test for 0001_rides.sql, run as signed-in riders with row level security enforced.
-- Needs a database with Supabase's auth stub (see supabase/tests/run.sh). Any failed check raises.
\set ON_ERROR_STOP 1
insert into auth.users (id, email, raw_user_meta_data) values
  ('00000000-0000-0000-0000-00000000000a', 'asha@example.com', '{"full_name":"Asha"}'),
  ('00000000-0000-0000-0000-00000000000b', 'bala@example.com', '{"name":"Bala"}'),
  ('00000000-0000-0000-0000-00000000000c', 'chetan@example.com', '{}');

create or replace function pg_temp.check(ok boolean, what text) returns void language plpgsql as $$
begin if not coalesce(ok, false) then raise exception 'FAILED: %', what; end if; raise notice 'ok: %', what; end $$;

set role authenticated;
-- Asha creates a group.
select set_config('request.jwt.claim.sub', '00000000-0000-0000-0000-00000000000a', false);
select pg_temp.check((select name from profiles where id = auth.uid()) = 'Asha', 'profile made from Google name');
create temp table g as select * from create_group('Sunday Riders', 'Nandi Hills runs', 'moto');
select pg_temp.check((select role from group_members where group_id = (select id from g) and user_id = auth.uid()) = 'owner', 'creator is owner');
select pg_temp.check(length((select invite_code from g)) = 8, 'invite code made');

-- Bala can't see it until he joins.
select set_config('request.jwt.claim.sub', '00000000-0000-0000-0000-00000000000b', false);
select pg_temp.check((select count(*) from groups) = 0, 'outsider sees no groups');
select pg_temp.check((select members from peek_invite((select lower(invite_code) from g))) = 1, 'invite preview (case-insensitive)');
select join_group((select invite_code from g));
select pg_temp.check((select count(*) from groups) = 1, 'member sees the group');
select pg_temp.check((select name from profiles where id = '00000000-0000-0000-0000-00000000000a') = 'Asha', 'members see each other');

-- Bala (rider) can't rename the group or change roles.
update groups set name = 'Hacked' where id = (select id from g);
select pg_temp.check((select name from groups where id = (select id from g)) = 'Sunday Riders', 'rider cannot rename');
do $$ begin perform set_member_role((select id from groups limit 1), auth.uid(), 'admin'); raise exception 'should fail';
exception when others then if sqlerrm = 'should fail' then raise; end if; end $$;

-- Bala plans a trip and RSVPs.
insert into trips (group_id, title, starts_at, created_by, dest_name, dest_lat, dest_lng)
values ((select id from g), 'Nandi sunrise', now() + interval '1 day', auth.uid(), 'Nandi Hills', 13.37, 77.68);
insert into trip_rsvps (trip_id, user_id, answer) select id, auth.uid(), 'going' from trips;
select pg_temp.check((select count(*) from trips) = 1, 'member creates a trip');

-- Chetan (not a member) can't share into the group or see anything.
select set_config('request.jwt.claim.sub', '00000000-0000-0000-0000-00000000000c', false);
select pg_temp.check((select count(*) from trips) = 0, 'outsider sees no trips');
do $$ begin perform share_position((select id from groups limit 1), 1, 1, p_until => now() + interval '1 hour'); raise exception 'should fail';
exception when others then if sqlerrm = 'should fail' then raise; end if; end $$;
-- Then joins as a rider.
select join_group((select invite_code from g));

-- Asha starts the trip; both share; points recorded.
select set_config('request.jwt.claim.sub', '00000000-0000-0000-0000-00000000000a', false);
create temp table t as select id from trips;
select start_trip((select id from t));
select share_position((select id from g), 12.97, 77.59, 10, 0, 5, (select id from t), null, true);
select share_position((select id from g), 13.00, 77.60, 20, 0, 5, (select id from t), null, true);
select set_config('request.jwt.claim.sub', '00000000-0000-0000-0000-00000000000b', false);
select share_position((select id from g), 12.98, 77.59, 15, 0, 5, (select id from t), null, true);
select pg_temp.check((select count(*) from positions) = 2, 'both riders visible during live trip');
select pg_temp.check((select distance_km from trip_stats((select id from t)) where name = 'Asha') between 3 and 4, 'Asha distance ~3.4 km');
select pg_temp.check((select top_kmh from trip_stats((select id from t)) where name = 'Asha') = 72, 'top speed 20 m/s = 72 km/h');
select pg_temp.check((select count(*) from trip_track((select id from t))) = 3, 'track points');
insert into alerts (group_id, trip_id, user_id, kind) values ((select id from g), (select id from t), auth.uid(), 'fuel');
select pg_temp.check((select count(*) from alerts) = 1, 'alert sent');

-- Points kept without signal: a batch counts once, however often it is sent.
create temp table batch as select jsonb_agg(jsonb_build_object('lat', 12.98 + i * 0.001, 'lng', 77.59, 'speed', 12,
  'at', now() - interval '20 seconds' + i * interval '1 second')) as pts from generate_series(1, 5) i;
select pg_temp.check(share_points((select id from t), (select pts from batch)) = 5, 'offline points added');
select pg_temp.check(share_points((select id from t), (select pts from batch)) = 0, 'the same batch counts once');
select pg_temp.check(share_points((select id from t), jsonb_build_array(jsonb_build_object('lat', 1, 'lng', 1, 'at', now() - interval '2 days'))) = 0,
  'points from before the trip are ignored');
insert into hazards (group_id, user_id, kind, lat, lng) values ((select id from g), auth.uid(), 'pothole', 12.99, 77.59);
insert into trip_expenses (trip_id, paid_by, title, paise, shares) values
  ((select id from t), auth.uid(), 'Fuel', 90000, array['00000000-0000-0000-0000-00000000000a', '00000000-0000-0000-0000-00000000000b']::uuid[]);
insert into my_items (id, kind, at, data) values ('11111111-0000-0000-0000-000000000001', 'fuel', now(), '{"litres": 9}');
update trips set lead_id = '00000000-0000-0000-0000-00000000000a', sweep_id = auth.uid() where id = (select id from t);
select pg_temp.check((select sweep_id from trips where id = (select id from t)) = auth.uid(), 'creator sets lead and sweep');
-- Two riders in a voice call: Bala's offer reaches Asha once.
select voice_poll((select id from g), 'bbbbbbbb-0000-0000-0000-000000000000');
select set_config('request.jwt.claim.sub', '00000000-0000-0000-0000-00000000000a', false);
select pg_temp.check(jsonb_array_length(voice_poll((select id from g), 'aaaaaaaa-0000-0000-0000-000000000000')->'peers') = 1, 'voice: sees the other rider');
select set_config('request.jwt.claim.sub', '00000000-0000-0000-0000-00000000000b', false);
select voice_signal((select id from g), 'bbbbbbbb-0000-0000-0000-000000000000', 'aaaaaaaa-0000-0000-0000-000000000000', 'offer', 'sdp');
select set_config('request.jwt.claim.sub', '00000000-0000-0000-0000-00000000000a', false);
select pg_temp.check(voice_poll((select id from g), 'aaaaaaaa-0000-0000-0000-000000000000')->'signals'->0->>'kind' = 'offer', 'voice: offer delivered');
select pg_temp.check(jsonb_array_length(voice_poll((select id from g), 'aaaaaaaa-0000-0000-0000-000000000000')->'signals') = 0, 'voice: offer delivered once');
select pg_temp.check((select count(*) from voice_signals) = 0 and (select count(*) from voice_peers) = 0, 'voice tables are closed to riders');
select pg_temp.check((select count(*) from hazards) = 1, 'the group sees the hazard');
select pg_temp.check((select count(*) from trip_expenses) = 1, 'the group sees the cost');
select pg_temp.check((select count(*) from my_items) = 0, 'the bike log is private');
delete from trip_expenses;
do $$ begin insert into trip_expenses (trip_id, paid_by, title, paise, shares) values ((select id from t),
  '00000000-0000-0000-0000-00000000000b', 'Fake', 100, array[auth.uid()]); raise exception 'should fail';
exception when others then if sqlerrm = 'should fail' then raise; end if; end $$;
update profiles set upi = 'asha@okaxis' where id = auth.uid();
do $$ begin update profiles set upi = 'not a upi' where id = auth.uid(); raise exception 'should fail';
exception when others then if sqlerrm = 'should fail' then raise; end if; end $$;
select voice_leave((select id from g));

-- Chetan (rider, not the trip's creator) can't end it; Asha ends it; trip sharing stops.
select set_config('request.jwt.claim.sub', '00000000-0000-0000-0000-00000000000c', false);
do $$ begin perform end_trip((select id from trips limit 1)); raise exception 'should fail';
exception when others then if sqlerrm = 'should fail' then raise; end if; end $$;
select set_config('request.jwt.claim.sub', '00000000-0000-0000-0000-00000000000a', false);
select end_trip((select id from t));
select pg_temp.check((select count(*) from positions) = 0, 'trip sharing stops when the trip ends');

-- Afterwards: late points from the ride still count, and a rider can delete their own track.
select pg_temp.check((select points from trip_stats((select id from t)) where name = 'Asha') = 2, 'Asha has a track');
select delete_my_track((select id from t));
select pg_temp.check((select count(*) from trip_points where user_id = auth.uid()) = 0
  and (select count(*) from trip_points) > 0, 'only my own track is deleted');

-- Manual share with a timer: visible until it runs out.
select share_position((select id from g), 12.9, 77.5, p_until => now() + interval '30 minutes');
select set_config('request.jwt.claim.sub', '00000000-0000-0000-0000-00000000000b', false);
select pg_temp.check((select count(*) from positions) = 1, 'manual share visible');
reset role;
update positions set share_until = now() - interval '1 minute';
set role authenticated;
select pg_temp.check((select count(*) from positions) = 0, 'expired manual share hidden');

-- Roles, hand-over, leaving.
select set_config('request.jwt.claim.sub', '00000000-0000-0000-0000-00000000000a', false);
select set_member_role((select id from g), '00000000-0000-0000-0000-00000000000b', 'admin');
select transfer_group((select id from g), '00000000-0000-0000-0000-00000000000b');
select pg_temp.check((select role from group_members where user_id = auth.uid()) = 'admin', 'old owner is admin');
delete from group_members where user_id = auth.uid();
select pg_temp.check((select count(*) from groups) = 0, 'left the group');
select set_config('request.jwt.claim.sub', '00000000-0000-0000-0000-00000000000b', false);
select pg_temp.check((select count(*) from group_members) = 2, 'new owner and Chetan remain');
delete from group_members where user_id = auth.uid();
select pg_temp.check((select count(*) from group_members where user_id = auth.uid()) = 1, 'owner cannot just leave');

-- Delete account: the group passes to the next rider, and goes when nobody is left.
select delete_me();
reset role;
select pg_temp.check((select count(*) from trips) = 1 and (select created_by from trips) is null, 'trip survives its creator''s account');
select pg_temp.check((select role from group_members where user_id = '00000000-0000-0000-0000-00000000000c') = 'owner', 'ownership passes on');
set role authenticated;
select set_config('request.jwt.claim.sub', '00000000-0000-0000-0000-00000000000c', false);
select delete_me();
reset role;
select pg_temp.check((select count(*) from groups) = 0, 'empty group deleted with its last rider');
select pg_temp.check((select count(*) from auth.users) = 1, 'accounts deleted');
\echo ALL RIDES CHECKS PASSED
