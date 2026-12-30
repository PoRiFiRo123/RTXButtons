#!/usr/bin/env python3
"""Sets up MotoPlay's Supabase project (Rides: groups, trips, live map) from CI.

Secrets and variables (repository Settings > Secrets and variables > Actions):
- SUPABASE_ACCESS_TOKEN (secret): a personal access token, Supabase > Account > Access Tokens (starts sbp_).
- SUPABASE_PROJECT_REF (variable, optional): the project's ref, if the account has more than one project.
  Without it, the project whose name contains "motoplay" is used.
- GOOGLE_CLIENT_ID, GOOGLE_CLIENT_SECRET (secrets, optional): the Google Cloud "Web application" OAuth client.
  With them, Google sign-in is switched on here; without them it must be switched on by hand in Supabase.

1. Applies supabase/migrations/*.sql that haven't run yet (tracked in public._motoplay_migrations).
2. Sign-in: Google only, returning to the apps at motoplay://auth-callback.
3. Writes the project URL and its public (publishable) key to $GITHUB_OUTPUT as `url` and `key` for the
   Android and iPhone builds. Both are public by design; the data is guarded by row level security.

Without the token it writes empty outputs, and the apps build with Rides showing "not set up in this build".
"""
import glob, json, os, sys, urllib.error, urllib.request

API = "https://api.supabase.com/v1"
TOKEN = os.environ.get("SUPABASE_ACCESS_TOKEN", "").strip()
OUT = os.environ.get("GITHUB_OUTPUT")
REDIRECT = "motoplay://auth-callback"


class SetupError(Exception):
    pass


def output(url="", key=""):
    if OUT:
        with open(OUT, "a") as f:
            f.write(f"url={url}\nkey={key}\n")


def call(method, path, body=None):
    req = urllib.request.Request(API + path, method=method, data=None if body is None else json.dumps(body).encode(),
                                 headers={"Authorization": f"Bearer {TOKEN}", "Content-Type": "application/json",
                                          "User-Agent": "motoplay-ci"})
    try:
        with urllib.request.urlopen(req, timeout=120) as r:
            text = r.read().decode()
            return json.loads(text) if text else None
    except urllib.error.HTTPError as e:
        raise SetupError(f"Supabase API {method} {path} failed: HTTP {e.code} {e.read().decode()[:600]}")


def main():
    if not TOKEN:
        print("SUPABASE_ACCESS_TOKEN is not set: building without Rides.")
        return output()
    projects = call("GET", "/projects") or []
    ref = os.environ.get("SUPABASE_PROJECT_REF", "").strip()
    if not ref:
        named = [p for p in projects if "motoplay" in p.get("name", "").lower().replace(" ", "")]
        if len(named) == 1:
            ref = named[0]["ref"]
        else:
            sys.exit("Set the SUPABASE_PROJECT_REF repository variable to MotoPlay's project. Projects: "
                     + ", ".join(f"{p['name']} ({p['ref']})" for p in projects))
    print(f"Project: {ref}")

    def query(sql):
        return call("POST", f"/projects/{ref}/database/query", {"query": sql})

    query("create table if not exists public._motoplay_migrations (name text primary key, applied_at timestamptz not null default now());"
          "alter table public._motoplay_migrations enable row level security;")
    done = {r["name"] for r in (query("select name from public._motoplay_migrations") or [])}
    root = os.path.join(os.path.dirname(__file__), "..", "..", "supabase", "migrations")
    for path in sorted(glob.glob(os.path.join(root, "*.sql"))):
        name = os.path.basename(path)
        if name in done:
            continue
        print(f"Applying {name}")
        query(open(path).read() + f"\ninsert into public._motoplay_migrations(name) values ('{name}');")

    # Sign-in: Google only (no email accounts), back to the apps through the custom scheme.
    current = call("GET", f"/projects/{ref}/config/auth") or {}
    allow = [u for u in (current.get("uri_allow_list") or "").split(",") if u.strip()]
    if REDIRECT not in allow:
        allow.append(REDIRECT)
    auth = {"uri_allow_list": ",".join(allow), "site_url": current.get("site_url") or REDIRECT,
            "disable_signup": False, "external_email_enabled": False}
    gid = os.environ.get("GOOGLE_CLIENT_ID", "").strip()
    gsecret = os.environ.get("GOOGLE_CLIENT_SECRET", "").strip()
    if gid and gsecret:
        auth.update({"external_google_enabled": True, "external_google_client_id": gid, "external_google_secret": gsecret})
        print("Google sign-in is on.")
    elif current.get("external_google_enabled"):
        print("Google sign-in is on (set up in Supabase).")
    else:
        print("::warning title=Google sign-in is off::Add the GOOGLE_CLIENT_ID and GOOGLE_CLIENT_SECRET secrets, "
              "or switch Google on in Supabase > Authentication > Providers.")
    call("PATCH", f"/projects/{ref}/config/auth", auth)

    keys = call("GET", f"/projects/{ref}/api-keys?reveal=true") or []
    key = next((k["api_key"] for k in keys if k.get("type") == "publishable" and k.get("api_key")), None) \
        or next((k["api_key"] for k in keys if k.get("name") == "anon" and k.get("api_key")), None)
    if not key:
        sys.exit("No publishable or anon key found for the project.")
    # The apps' own queries, without a rider: an empty list or "no permission" is fine, "unknown table or
    # relationship" would leave every map empty.
    for path in ("positions?select=*,profile:profiles(name)&limit=1", "alerts?select=*,profile:profiles(name)&limit=1",
                 "hazards?select=*&limit=1"):
        req = urllib.request.Request(f"https://{ref}.supabase.co/rest/v1/{path}", headers={"apikey": key, "User-Agent": "motoplay-ci"})
        try:
            with urllib.request.urlopen(req, timeout=30) as r:
                answer = f"HTTP {r.status}"
        except urllib.error.HTTPError as e:
            answer = f"HTTP {e.code} {e.read().decode()[:200]}"
        print(f"{path.split('?')[0]}: {answer}")
        if "PGRST" in answer:
            print(f"::warning title=Rides query::{answer}")
    print("Database and sign-in are ready.")
    output(f"https://{ref}.supabase.co", key)


if __name__ == "__main__":
    # A setup problem shouldn't stop the app builds: they build without Rides and the run shows a warning.
    try:
        main()
    except (SetupError, SystemExit, OSError) as e:
        msg = str(e)
        if "401" in msg:
            msg += " -- the SUPABASE_ACCESS_TOKEN secret is wrong or revoked: make a new personal access token " \
                   "(Supabase > Account > Access Tokens, starts with sbp_) and save it as the secret."
        print(f"::warning title=Rides not set up::{msg}")
        output()
