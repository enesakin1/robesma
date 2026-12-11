# Robesma — Voice control for the Roborock Q7 Max

Control your Roborock Q7 Max with your voice or big buttons, in **English or
Turkish**. No home server needed: a tiny backend runs on a free cloud VM and
the Android app talks to it over HTTPS.

```
[Android app] --HTTPS + Bearer token--> [FastAPI backend] --> Roborock cloud --> [Q7 Max]
```

> **Status:** All automated tests pass with a mocked robot. On the real
> devices everything works: login, status/battery/rooms, voice commands
> with spoken replies, and physical cleaning commands on the Q7 Max
> (owner-confirmed, 2026-12-11).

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

Manual equivalent: [`deploy/KURULUM.md`](deploy/KURULUM.md) (Oracle) /
[`deploy/KURULUM-GCP.md`](deploy/KURULUM-GCP.md) (Google Cloud).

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

## Security, in short

- No password is ever stored. Roborock login uses a code emailed to you;
  the session is stored Fernet-encrypted on the server only.
- The phone pairs once with a one-time pairing code and gets its own
  256-bit token (only its SHA-256 hash is stored; the token sits in the
  Android Keystore on the phone). No shared secret in the APK.
- HTTPS everywhere (Caddy + Let's Encrypt on the server), rate-limited
  pairing/login, one worker, per-device command lock.
- `.env`, the database, SSH keys and logs are git-ignored and must never
  be committed.

## Hosting

One small always-on VM is enough. Recommended: **Oracle Cloud Always Free**
($0/month, public IPv4 included) — see `deploy/KURULUM.md`. Alternative:
Google Cloud e2-micro (~$3.65/month for the external IP) — see
`deploy/KURULUM-GCP.md`. The kit is Docker Compose (`backend` + `caddy`),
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
- Q7 Max (V1 protocol) only. Real-device use (voice, TTS, cleaning
  commands) is owner-confirmed; automated tests still run against a
  mocked robot, never a physical one.
- Voice wave animation: "voice_wave" by **youngjun kim** (LottieFiles,
  Simple License); Lottie for Android by Airbnb (Apache 2.0).
- This project itself is MIT licensed (see [LICENSE](LICENSE)), except the
  third-party animation above.
