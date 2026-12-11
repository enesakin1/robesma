# Robesma — Voice control for Roborock robot vacuums (V1 protocol)

Control your Roborock robot vacuum with your voice or big buttons, in
**English or Turkish**. No home server needed: a tiny backend runs on a free
cloud VM and the Android app talks to it over HTTPS.

```
[Android app] --HTTPS + Bearer token--> [FastAPI backend] --> Roborock cloud --> [your vacuum]
```

> **Status:** All automated tests pass with a mocked robot. On the real
> devices everything works: login, status/battery/rooms, voice commands
> with spoken replies, and physical cleaning commands on the Q7 Max
> (owner-confirmed, 2026-12-11).

---

## Which Robesma should I use?

Two apps, same job — voice/button control for V1 Roborock vacuums:

|  | **Robesma** (this repo) | **[Robesma Local](https://github.com/enesakin1/robesma-local)** |
|---|---|---|
| Server to run | Yes — small backend on a free VM | None |
| Command path | app → your backend → Roborock cloud | app → Roborock cloud directly |
| Login session stored | Encrypted on your server | On the phone only |
| Stack | Kotlin Android + FastAPI backend | React Native (TypeScript), no backend |
| Pick this if | you want a thin phone app and a server you control | you don't want to host or maintain a server |

## Requirements

- **Phone:** Android 6.0 (API 23) or newer. For voice, the Google app with
  English (`en-US`) and/or Turkish (`tr-TR`) speech language packs installed —
  every voice command also exists as a button.
- **Robot:** a Roborock vacuum on the V1 protocol (`pv = "1.0"`, list below)
  with internet access, plus a Roborock account (sign-in uses an emailed
  code — no password is stored).
- **Server:** one small always-on Linux VM with Docker (Oracle Cloud Always
  Free works; 1 GB RAM is enough), a domain pointing at it, and HTTPS — the
  `deploy/` kit sets this up with Caddy + DuckDNS.
- **Build from source:** JDK 17 + Android SDK 34 (app), Python 3.12
  (`backend/`, see Quick start).

## Install

Download the APK from [Releases](https://github.com/enesakin1/robesma/releases)
and install it on the phone (sideload: allow installs from your browser/files
app). Then follow `deploy/INSTALL.md` to bring up the backend, open the app
and pair it. Note: the first properly-signed release cannot be installed over
old debug-signed builds — uninstall those first.

---

## 🤖 For AI agents: install this for me (copy-paste prompt)

Paste this to your coding agent and give it SSH access to a small Ubuntu VM
(oracle cloud free tier works, 1 GB RAM is enough):

```
Install Robesma on my server and prepare my phone app. Follow deploy/ in this
repo. Steps:
1. On the VM: install Docker, clone this repo privately (never commit secrets),
   run: sudo bash deploy/setup.sh
2. When it asks, use the values I give you: my DuckDNS/domain, ACME email and
   DuckDNS token. The script generates deploy/.env (chmod 600) by itself —
   never print APP_ENCRYPTION_KEY or any token. Show me the PAIRING_CODE
   exactly once, at the end.
3. Verify: curl https://<my-domain>/ returns 200 {"ok":true,...} and an
   unauthenticated protected endpoint returns 401.
4. Build the Android app: cd android && ./gradlew assembleDebug, then tell me
   where the APK is. Do NOT install it on a phone for me.
5. Stop there. Do not send any cleaning, dock or remap command to the robot.
   Give me: server URL, pairing code, APK path, and the exact steps to open
   the app, pair, and sign in to Roborock with the emailed code.
Rules: never commit .env, *.db, SSH keys or logs. Never echo secret values
into logs or chat (PAIRING_CODE once in your final summary is OK).
If a step fails, stop and show me the exact error instead of guessing.
```

Manual equivalent: [`deploy/INSTALL.md`](deploy/INSTALL.md) (Oracle) /
[`deploy/INSTALL-GCP.md`](deploy/INSTALL-GCP.md) (Google Cloud).

## Quick start (local dev)

**Backend** (Python 3.12):

```powershell
cd backend
py -3.12 -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements-dev.txt
# create backend/.env with APP_ENCRYPTION_KEY + PAIRING_CODE (see .env.example)
.\.venv\Scripts\python.exe run_server.py      # Windows: use this, not bare uvicorn
```

**Android** (JDK 17, Android Studio 2024.1.1 works):

```powershell
cd android
# set sdk.dir in local.properties, JAVA_HOME to Android Studio's jbr
.\gradlew.bat testDebugUnitTest assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

Release builds sign with your own key when `android/keystore.properties`
(and the keystore it points to) exists — both git-ignored, never commit
them:

```bash
keytool -genkeypair -keystore android/app/robesma-release.keystore \
  -alias robesma -keyalg RSA -keysize 2048 -validity 10000
# android/keystore.properties:
# storePassword=...  keyPassword=...  keyAlias=robesma
# storeFile=robesma-release.keystore
cd android && ./gradlew assembleRelease
```

Keep the keystore and passwords backed up — without them you cannot ship
updates for an installed copy.

**Tests:** `backend: .\.venv\Scripts\python.exe -m pytest` ·
`android: .\gradlew.bat testDebugUnitTest`

## What it can do

| Say (English) | Söyle (Türkçe) | Action |
|---|---|---|
| "Clean the kitchen." | "Mutfağı temizle." | Clean one room |
| "Clean the living room and the kitchen." | "Salonu ve mutfağı temizle." | Clean several rooms |
| "Clean the whole house." | "Bütün evi temizle." | Full-home clean |
| "Clean all rooms except the kitchen." | "Mutfak hariç tüm odaları temizle." | All rooms except one |
| "Go to the dock." | "İstasyona dön." | Return to dock |
| "Pause." / "Resume." / "Stop." | "Duraklat." / "Devam et." / "Durdur." | Pause / resume / stop |
| "What's the battery?" / "Status?" | "Şarjı kaç?" / "Robotun durumunu söyle." | Spoken status + battery |
| "Remap the map." | "Yeniden haritalandır." | Delete map + quick remap (asks you to confirm) |

Room names come from your robot — nothing is hardcoded. Long-press a room
button to give it your own name in your language, then just say that name.
If a name is unknown or matches several rooms, the app **asks instead of
guessing**. Resume after a low-battery recharge continues the *same* job
(room/zone/full) instead of restarting from scratch.

The app follows your phone language: English UI/voice by default,
Turkish when the system language is Turkish (backend messages likewise
follow `Accept-Language`). You can also force English or Turkish in
Settings → **Language** (top of the Setup screen, reached from the gear
icon at the top right of the home screen). Voice needs Google speech
recognition with
`en-US` / `tr-TR` downloaded on the phone; every action is also a button.

## Supported robots

Robesma works with Roborock robot vacuums on the **V1 protocol**
(`python-roborock` exposes them as `pv = "1.0"`). Known V1 models of the
pinned library include:

- **S series:** S4, S4 Max, S5, S5 Max, S6, S6 Pure, S6 MaxV, S7, S7 MaxV,
  S7 MaxV Ultra, S7 Pro Ultra, S8, S8 Pro Ultra, S8 MaxV Ultra
- **Q series:** Q5, Q5 Pro, Q7, **Q7 Max**, Q8 Max, Q Revo (P10),
  Qrevo S / Pro / MaxV / Master / Curv
- **Others:** E2, E4, Xiaomi 1S, C1, G10, G10S, G10S Pro, G20S Ultra,
  Saros 10, Saros 10R, P30 Pro (plus regional aliases such as T6/T7)

**Tested on a real device: Q7 Max only.** Other V1 models should work the
same way (the backend talks to the protocol, not to a model), but they are
not owner-verified. Not supported: B01-protocol models (newer Q7/Q10 units
with `sc`/`ss` model codes) and A01 devices (Dyad wet/dry vacuums, Zeo
washing machines) — the app shows a clear "not supported" error for those.
If your account has several V1 vacuums, set `ROBOROCK_DEVICE_NAME` on the
server to the exact robot name to pick one.

Robots can keep **several maps**. When more than one map exists, the app
shows a map selector at the bottom of the home screen (each map with its
room count; the robot's active map is marked). If the active map has no
rooms yet (for example a fresh second map), the app falls back to a map
that does have rooms and says so in the error text if none do — finish
mapping or delete the unused map in the Roborock app in that case.

## Security, in short

- No password is ever stored. Roborock login uses a code emailed to you;
  the session is stored Fernet-encrypted on the server only.
- The phone pairs once with a one-time pairing code and gets its own
  256-bit token (only its SHA-256 hash is stored; the token sits in the
  Android Keystore on the phone). No shared secret in the APK.
- HTTPS everywhere (Caddy + Let's Encrypt on the server), rate-limited
  pairing/login, one worker, per-device command lock.
- Optional **child lock**: when opening the app, require the phone's own
  screen lock (PIN, pattern or biometric) so little hands cannot start the
  robot by accident. Off by default; enable it on the Setup/Settings screen.
  There is no separate app PIN — whatever unlocks the phone unlocks Robesma.
- `.env`, the database, SSH keys and logs are git-ignored and must never
  be committed.

## Hosting

One small always-on VM is enough. Recommended: **Oracle Cloud Always Free**
($0/month, public IPv4 included) — see `deploy/INSTALL.md`. Alternative:
Google Cloud e2-micro (~$3.65/month for the external IP) — see
`deploy/INSTALL-GCP.md`. The kit is Docker Compose (`backend` + `caddy`),
a one-shot `setup.sh`, and `backup.sh` for the SQLite database.

## Repository layout

```
android/   Kotlin app (minSdk 23, targetSdk 34) — UI, voice parser, tests
backend/   FastAPI + python-roborock 7.13.0 (pinned) — API, tests
deploy/    Docker Compose + Caddy + setup/backup scripts + guides
```

Protocol, commands and full history: [`ROADMAP.md`](ROADMAP.md).

## Known limits

- Unofficial, reverse-engineered Roborock protocol (via the pinned
  `python-roborock` library) — a Roborock-side change can break it.
- V1-protocol vacuums only (see the supported list above), and only the
  Q7 Max is owner-tested on real hardware. Automated tests run against a
  mocked robot, never a physical one.
- The voice wave animation is drawn in code by a custom view (no
  third-party animation assets).
- This project itself is MIT licensed (see [LICENSE](LICENSE)).
