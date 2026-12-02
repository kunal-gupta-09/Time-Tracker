# Time Tracker

A mobile-first timesheet app for recording office hours. Employees sign in with Google, punch in / out, mark Work from Home or On Leave, add notes per day, view their history as a list or monthly calendar, and export to PDF or JSON.

Multi-user: each person sees only their own timesheet. Isolation is enforced by Postgres Row-Level Security, not by UI code.

Built as a Vite + React + TypeScript single-page app on [Supabase](https://supabase.com/), wrapped with [Capacitor](https://capacitorjs.com/) for the Android build.

## Features

- **Google Sign-In** — one-tap authentication on web and Android.
- **Punch In / Punch Out** — large circular button on the Home screen; live `H:MM:SS` elapsed counter while a session is active.
- **GPS auto punch (Android)** — set your office once; the app punches you in when you arrive and out when you leave, even with the app closed, with a notification for each. Multiple trips in a day follow first-in / last-out. See [Auto punch](#auto-punch-gps).
- **Manual entry** — pick a date and Type (Time / WFH / Leave). Time entries support optional Time Out (leave blank to start a Working session retroactively).
- **WFH & On Leave** — single-tap quick actions for today, or use the manual entry form for any date.
- **Notes per date** — tap any date card (or any calendar cell) to add or edit notes; the cell shows a small dot when notes exist.
- **Dashboard** — month dropdown, three summary cards (Total / Average / Days), color-coded entries (red < 7h, yellow 7–8h, green ≥ 8h, violet WFH, amber Leave, indigo Working).
- **Two views** — List and Calendar (view preference kept in localStorage).
- **Export** — PDF (per-month report, stamped with the employee's name and email) and JSON (re-importable backup), with month picker and Android's native share sheet.
- **Import** — load any JSON backup with a preview of how many entries will overwrite existing dates.
- **Color-coded average preview** in the Punch Out confirmation modal.
- **Account management** — Sign Out, Erase All Data, and Delete My Account (two-step confirmations).

## Tech stack

- [Vite](https://vitejs.dev/) 4 + React 18 + TypeScript 5
- [Tailwind CSS](https://tailwindcss.com/) 3
- [React Router](https://reactrouter.com/) 6
- [Supabase](https://supabase.com/) — Postgres, Auth (Google OAuth), Row-Level Security
- [jsPDF](https://github.com/parallax/jsPDF) + [jsPDF-AutoTable](https://github.com/simonbengtsson/jsPDF-AutoTable) for PDF export
- [Capacitor](https://capacitorjs.com/) 6 (`@capacitor/app`, `@capacitor/browser`, `@capacitor/share`, `@capacitor/filesystem`)

## Setup

### 1. Supabase project

1. Create a free project at [supabase.com](https://supabase.com/).
2. Open the **SQL Editor** and run [`supabase/schema.sql`](supabase/schema.sql). This creates the `profiles` and `records` tables, the RLS policies, the auto-profile trigger, and the account-deletion function.
3. Create a Google OAuth client in the [Google Cloud Console](https://console.cloud.google.com/apis/credentials) (type: *Web application*). Set the authorized redirect URI to `https://<your-project-ref>.supabase.co/auth/v1/callback`.
4. In Supabase, go to **Authentication → Providers → Google**, enable it, and paste the Client ID and Secret.
5. Under **Authentication → URL Configuration**, add these redirect URLs:
   - `http://localhost:5173`
   - `com.timesheet.app://auth-callback` (required for the Android app)

### 2. Environment

```bash
cp .env.example .env
```

Fill in `VITE_SUPABASE_URL` and `VITE_SUPABASE_ANON_KEY` from **Project Settings → API**. The anon key is safe to ship — RLS is the security boundary. Never put the `service_role` key in this file.

### 3. Run

```bash
npm install
npm run dev          # starts Vite dev server, listening on LAN (--host)
```

Open the URL shown in the terminal. On your phone, use `http://<your-pc-lan-ip>:5173/` (must be on the same Wi-Fi).

> If you used the app before it had accounts, your old localStorage entries are detected on first sign-in and you'll be offered a one-time upload into your account.

## Staging environment

A second Supabase project is used for testing, so production users are never
affected by a test.

| | Production | Staging |
|---|---|---|
| Env file | `.env` | `.env.staging.local` (copy `.env.staging.example`) |
| Web | `npm run dev` | `npm run dev:staging` |
| Android | `npm run android:sync` → `gradlew bundleRelease` | `npm run android:sync:staging` → `gradlew installStaging` |
| App id / name | `com.timesheet.app` / Time Tracker | `com.timesheet.app.staging` / Time Tracker STAGING |

The staging app installs **next to** the production app, and its sign-in deep
link uses its own scheme, so the two never mix. A staging build shows a
"STAGING" tag at the top of the screen. It refuses to start if
`.env.staging.local` is missing, rather than silently using production.

One-time staging setup:
1. Create a second Supabase project and run all of `supabase/schema.sql` in it.
2. Enable the Google provider with the same Google client ID and secret. In
   Google Cloud, add `https://<staging-ref>.supabase.co/auth/v1/callback` to
   that client's authorized redirect URIs.
3. In the staging project's URL Configuration, add `com.timesheet.app.staging://auth-callback`
   and `http://localhost:5173`.

Don't copy production users' data into staging. Use your own JSON export, or
start empty.

## Building the Android APK

Requires JDK 17 and the Android SDK installed (no full Android Studio required — the command-line tools work).

```bash
npm run android:sync           # builds web app and copies into Android project
cd android
./gradlew assembleDebug        # outputs app/build/outputs/apk/debug/app-debug.apk
```

To re-generate the app icons after editing the source SVGs:

```bash
node scripts/generate-icon.mjs
npx capacitor-assets generate --android
```

## Release builds

Signing is already configured. Credentials are read from `android/keystore.properties`,
which is **gitignored**; the keystore itself lives outside the repo entirely so it
can never be committed.

```
Keystore   ~/keystores/timetracker-release.jks
Alias      timetracker
Password   ~/keystores/PASSWORD-BACKUP.txt
```

> **Back up the keystore and its password somewhere off this machine.** If they
> are lost, the app can never be updated — you would have to republish under a
> new package name and lose every existing user. Google Play App Signing can
> reset a lost *upload* key, but only if you enrolled.

Building requires JDK 17 (the system default here is JDK 8, so set it per-shell):

```bash
export JAVA_HOME="C:/Tools/java/jdk17.0.13"   # PowerShell: $env:JAVA_HOME = "..."

npm run build && npx cap sync android
cd android
./gradlew bundleRelease      # -> app/build/outputs/bundle/release/app-release.aab
```

Verify it was signed with the right key before uploading:

```bash
keytool -printcert -jarfile app/build/outputs/bundle/release/app-release.aab
```

The SHA-1 must be `22:80:FF:48:B6:2F:EB:77:9A:27:90:B8:17:0E:23:14:F2:B3:FF:09`.

Bump `versionCode` in `android/app/build.gradle` before every upload — Play
rejects a reused one.

A fresh clone without `keystore.properties` still builds debug fine; only the
release tasks need it.

## Publishing to the Play Store

1. **Google Play Console** — $25 one-time developer registration.

2. **Enroll in Play App Signing** (offered on first upload). Google then holds
   the final signing key and your keystore becomes the *upload* key, which
   Google can reset if you lose it.

3. **Add the release SHA-1 to Google Cloud.** Create a second OAuth client,
   type **Android**, package `com.timesheet.app`, with the SHA-1 above.
   After enrolling in Play App Signing, also add the **app signing SHA-1** that
   the Play Console shows under *Setup → App integrity* — that is the
   fingerprint production installs actually carry.

   > Skipping this is the classic failure: sign-in works in debug, then breaks
   > for real users the moment the app ships.

4. **Privacy policy** — required, since the app collects email, name, and
   work-hours data. Source: [`docs/privacy-policy.md`](docs/privacy-policy.md).
   It must be reachable at a **public URL** before submission.

5. **Data Safety form** — declare:
   - *Personal info → Name, Email* — account management, required, not shared
   - *App activity / Other* — work hours, app functionality, required
   - *Location → Precise location* — app functionality, **optional** (Auto punch), not shared
   - Encrypted in transit: **yes**
   - Users can request deletion: **yes**

6. **Account deletion** — implemented in-app at *Dashboard → Delete My Account*.
   Play also requires a web-accessible deletion request URL in the console.

7. **Store listing** — icon (in `assets/`), feature graphic, at least two
   screenshots, short and full descriptions.

8. **Background location declaration** — Play Console → *App content →
   Sensitive permissions → Location*. Explain Auto punch and attach a short
   video showing the in-app disclosure, the "Allow all the time" prompt, and an
   automatic punch. Review takes longer than a normal update.

9. **Test on the internal testing track first**, with a real signed build, to
   confirm Google Sign-In works under the production signature.

## Project structure

```
src/
├── App.tsx                  # auth guard + router
├── main.tsx                 # entry point, wraps app in AuthProvider
├── index.css                # Tailwind directives + mesh background
├── context/
│   ├── AuthContext.tsx      # session, profile, sign-in/out, deep-link handling
│   └── SyncContext.tsx      # online status, pending queue, conflict state
├── components/
│   ├── BottomNav.tsx
│   ├── MigrationPrompt.tsx  # one-time localStorage → Supabase upload
│   ├── SyncBanner.tsx       # offline / pending-changes strip
│   └── ConflictModal.tsx    # pick local vs server version of a day
├── lib/
│   ├── types.ts             # TimeRecord / Profile + row ↔ record mappers
│   ├── supabase.ts          # Supabase client singleton
│   ├── auth.ts              # Google OAuth (web + native), profile, account deletion
│   ├── storage.ts           # Supabase CRUD (async, offline-tolerant)
│   ├── offlineQueue.ts      # local cache + pending mutation log + projection
│   ├── sync.ts              # queue replay, conflict detection
│   ├── network.ts           # connectivity detection + network-error heuristic
│   ├── localMigration.ts    # reads legacy localStorage data
│   ├── pdfExport.ts         # jsPDF report generator
│   └── importExport.ts      # JSON parse/export + saveBlob (Capacitor share)
└── pages/
    ├── LoginPage.tsx        # Google Sign-In screen
    ├── HomePage.tsx         # punch button, manual entry, greeting
    └── DashboardPage.tsx    # month dropdown, list/calendar views, account section

supabase/
└── schema.sql               # tables, RLS policies, triggers — run once

scripts/
├── generate-icon.mjs        # SVG → PNG for app icon
└── xlsm-to-json.mjs         # one-off importer for legacy .xlsm time-trackers

android/                     # Capacitor-generated native project
```

## Data shape

```ts
interface TimeRecord {
  id: string;
  userId: string;          // owner; stamped by the storage layer, enforced by RLS
  date: string;            // YYYY-MM-DD
  timeIn: string;          // HH:MM 24h (empty for WFH/Leave/Note)
  timeOut: string | null;
  totalHours: number | null;
  status: "Working" | "Completed" | "Note" | "WFH" | "Leave";
  notes?: string;
}
```

One record per user per day, enforced by a `unique (user_id, date)` constraint.

## Security model

All data isolation happens in Postgres, not in the client:

- Every `records` query is scoped by RLS to `user_id = auth.uid()`. The client never filters by user on reads — even a tampered client cannot see another employee's rows.
- `profiles.role` is an enum of `employee | admin`. The select policies already include `or is_admin()`, so a manager view can be enabled later by flipping one row — no migration needed.
- The anon key in `.env` is public by design. Security comes from RLS.

To promote someone to admin:

```sql
update profiles set role = 'admin' where email = 'you@company.com';
```

## Offline behavior

Punches work without a connection. A punch is never silently lost.

**How it works.** Each user gets two namespaced localStorage keys — `tt_cache_<userId>` (last known server state) and `tt_queue_<userId>` (mutations made offline). When a write fails because the network is unreachable, it's appended to the queue and replayed on reconnect. The UI renders `cache + queue` projected together, so an offline punch appears immediately.

Only genuine network failures fall back to the queue. RLS denials and constraint violations still throw — queueing those would just retry forever.

**What the user sees.** An amber "You're offline" bar with a pending count, plus a "Not synced" marker on affected entries (a dot in calendar view). Both disappear once the queue drains.

**Conflicts.** If a queued edit collides with a *different* server row for the same date — typically the employee punched on a second device — the sync pauses on that entry and asks which version to keep, showing both side by side. Nothing is overwritten until they choose.

**Edge cases handled:**
- Punch in then out while offline collapses into one queued write, not two conflicting ones
- `Erase All Data` supersedes everything queued before it
- Sign-out flushes the queue first; if it can't, the queue survives on disk until that user signs back in
- Local state is per-user, so a shared device never leaks one employee's cache into another's view
- **Import requires a connection** — a backup can be hundreds of rows and is never as time-critical as a punch

Queue logic is covered by a runtime test (19 assertions) exercising collapse, projection, deletes, `clearAll` precedence, and per-user isolation.

## Auto punch (GPS)

Android only; the card is hidden on web. Set up from **Dashboard → Auto punch**
while standing in the office.

**Setup.** An in-app disclosure (required by Play policy) is followed by the
Android permission prompts in order: location → "Allow all the time" →
notifications. The app takes a fresh GPS fix (rejected if worse than ±100 m),
saves it to the `office_locations` table, and registers a geofence with the
chosen radius (100–500 m, default 200 m).

**How events flow.**

1. Android's Geofencing API (Play Services) wakes
   `GeofenceBroadcastReceiver` on ENTER/EXIT — even with the app killed.
2. The receiver stores the event with its real timestamp in SharedPreferences
   and posts a notification immediately. It cannot reach Supabase (no WebView,
   no session), so it doesn't try.
3. When the app opens or resumes, or immediately if it's already running,
   `AutoPunchContext` drains the events through `processPendingEvents`
   (`src/lib/autoPunchRunner.ts`). They are applied in time order via the
   normal storage layer, so an offline drain lands in the offline queue like
   any punch.

**First-in / last-out** (`decideAutoPunch` in `src/lib/autoPunch.ts`, pure and
unit-tested). There is one record per day:

| Event | Today's record | Result |
|---|---|---|
| Enter | none / Note only | new Working session at the arrival time (notes kept) |
| Enter | Working | nothing |
| Enter | Completed, after its time out | reopened as Working; original time in kept |
| Enter | earlier than recorded time in | time in moved earlier |
| Enter | WFH / Leave | skipped, "skipped" notification |
| Exit | open Working session (any date) | closed at the exit time |
| Exit | nothing open, or exit before session start | nothing |

Breaks outside the office therefore count as worked time. An open session from
an earlier day (missed exit) is left for the user to fix, with a notification.

**Office Wi-Fi only (shared buildings).** GPS can't tell floors apart, so in a
shared building the geofence fires for the lobby, the cafeteria and other
companies' floors too. Users can add their office Wi-Fi name (SSID). Arrival
then needs **both** the geofence and that Wi-Fi. The native `PresenceGate` is
pure Java with JUnit tests (`gradlew testDebugUnitTest`) and applies these
rules before any event is recorded, so the JS rules above are unchanged.

| Situation | Result |
|---|---|
| Inside the geofence + on office Wi-Fi (either order) | arrival, at the moment the second one happens |
| Inside the geofence, not on office Wi-Fi | no punch; one "connect to Wi-Fi" hint per day, before the first punch-in |
| Office Wi-Fi name seen outside the geofence | ignored (stops a renamed hotspot at home from faking a punch-in) |
| Roaming between access points, reconnecting | ignored |
| Leaving the geofence after arriving | departure |
| Losing Wi-Fi inside the building | ignored |
| Leaving the geofence without ever reaching the office | ignored |

Wi-Fi joins are detected with JobScheduler, not a network callback. While the
phone is inside the geofence and waiting for office Wi-Fi (not yet arrived, or
arrived but Wi-Fi has dropped), `WifiJobs` keeps a job armed with a "Wi-Fi
network" constraint. Android starts the app for it when Wi-Fi connects, even
if the app is closed. The job reads the network name. If it isn't the office
network, the job re-checks every 2 minutes, for up to about 2 hours. Opening
the app also checks (`Geofence.recheck`) and re-arms the jobs. Reading the
network name needs the location permission that auto punch already has
(verified readable in the background on a Pixel 8 running Android 17).

Why not `registerNetworkCallback(PendingIntent)`: on current Android it is
one-shot. ConnectivityService releases it about 5 s after it first fires. It
was used up by the first Wi-Fi join, so by the next morning it was gone.

**Auto punch → Diagnostics** shows a log of each transition and job, with the
Wi-Fi name Android reported. Use it to explain a missed punch without adb. In
this mode, a session punched in by hand is not punched out automatically.

**Punch-out time in Wi-Fi mode.** Android reports a geofence EXIT minutes
late, often a kilometre into the drive home. The moment the phone left office
Wi-Fi is the truer departure, so that time is used when it can be:

| Situation | Punch-out time |
|---|---|
| Office Wi-Fi dropped ≤ 15 min before the EXIT | the Wi-Fi drop (notification says "left office Wi-Fi") |
| Dropped more than 15 min before the EXIT (dead spot, stayed on) | the EXIT |
| Reconnected to office Wi-Fi after a drop | that drop is forgotten; the next drop counts |
| No drop recorded (mobile data off, job deferred) | the EXIT |

Android never wakes a closed app when Wi-Fi is *lost*. Instead, each arrival
(and each reconnect) schedules `WifiLostJob`, a JobScheduler job with a cellular
network constraint, expedited on Android 12 and later. It runs when the phone
falls back to mobile data, which is the moment office Wi-Fi drops, and records
the time (`PresenceGate.State.wifiLostMs`). The rule itself is
`PresenceGate.punchOutTime`. This is best effort; to check whether the job ran
on a device, use `adb shell dumpsys jobscheduler | findstr timesheet`.

**Robustness.**

- Geofences are re-registered after reboot and app update (`BootReceiver`).
- On app open the office is re-synced from Supabase without an immediate ENTER,
  so opening the app never reopens a day you punched out of.
- Repeated same-type transitions within 2 minutes are dropped as GPS noise.
- Events are acked only after their write succeeds, and replays are no-ops.
- Sign-out applies pending events and removes the geofence, so a shared phone
  never punches the next person in as the previous one.

**Limitations.** Android may deliver transitions 1–3 minutes late, and can miss
them when location is off or the phone is in deep Doze. Punches made with the
app closed reach the server (and the admin view) only when the app is next
opened.

**Tests.** `npm test` runs the rule tests (vitest). On Windows, run it from a
shell whose path starts with uppercase `C:`. vitest 0.34 finds no tests when
the drive letter is lowercase.

## License

Personal project — no license specified.