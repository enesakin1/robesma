# Robesma — Development roadmap and protocols

> This file is the single source of truth for the project. The **stage status**,
> **verification notes** and **changelog** sections are updated at the end of
> every stage.

Last update: 2026-12-11

---

## 1. Product goal

A Turkish- (and now English-) speaking user who is not tech-savvy controls a
Roborock robot vacuum with big buttons or voice commands. The backend
supports every vacuum on the V1 protocol (see section 3 for the model list);
the Q7 Max is the only model owner-tested on real hardware. Supported
commands:

| # | Command | Action |
|---|---------|--------|
| 1 | "Clean the living room" | Selective single-room clean |
| 2 | "Clean the kitchen" | Selective single-room clean |
| 3 | "Clean the bedroom" | Selective single-room clean |
| 4 | "Clean these rooms: living room and kitchen" | Selective multi-room clean |
| 5 | "Clean the whole house" | Full-home clean |
| 6 | "Go to the dock" | Return to the charging dock |
| 7 | "Stop cleaning" | Stop the clean |
| 8 | "Resume" / "Continue" | Continue a paused or low-battery-interrupted job with the matching resume command |
| 9 | "What's the status?" | Spoken status + battery |
| 10 | "What's the battery?" | Spoken battery level |
| 11 | "Remap" / "Delete the map and rescan" | Delete map + quick mapping (with confirmation) |

Room names are never hardcoded. Segment ids are discovered from the device;
users assign their own names in their own language. Every command separates
"sent" from "verified".

The app is bilingual: English by default, Turkish when the phone language is
Turkish. The backend answers in the request language (`Accept-Language`).

---

## 2. Architecture decision

### Chosen: B — Android (Kotlin) + small Python FastAPI backend

```
[Android / Kotlin]  --HTTPS + Bearer token-->  [FastAPI / python-roborock]
   voice + big buttons                           Roborock cloud (MQTT/RPC)
                                                           |
                                                    [Q7 Max at home]
```

**Why?**

- `python-roborock` 7.13.0 requires Python 3.11+ and supports the Q7 Max's V1
  protocol, room map and `app_segment_clean`; it cannot run inside
  Kotlin/Android.
- There is no official, stable public Roborock developer API. The protocol is
  reverse-engineered; Roborock-side changes can break the integration.
- Running the proven library on a small server is more reliable than porting
  the protocol to Kotlin or embedding Python (Chaquopy) in the APK.
- No always-on computer at home is needed. The backend runs on a tiny cloud
  VM (Oracle Always Free, $0; see `deploy/`).

### Rejected alternatives

| Alternative | Why not |
|-------------|---------|
| Kotlin-only, direct Roborock | No official SDK; porting the protocol is large and fragile |
| Python on the phone (Chaquopy) | Python 3.11+ and native dependencies; APK size/stability risk |
| Always-on home PC | Against the requirements |
| Cloud backend (chosen) | One small, cheap VM; proven library, simple clients |

---

## 3. Verified library contract (python-roborock 7.13.0)

Source: `research/python-roborock` (local checkout, git-ignored),
`roborock/web_api.py`, `roborock/devices/device_manager.py`,
`roborock/devices/traits/v1/{status,rooms,command,home}.py`,
`docs/V1_API_COMMANDS.md`, `pyproject.toml`.

| Need | Verified interface |
|------|--------------------|
| Login | `RoborockApiClient(username=email)` → `await request_code()` → `await code_login(code)` → `UserData` |
| Zone/URL | `await web_api.base_url` (after login: `UserParams.base_url`) |
| Device discovery | `create_device_manager(UserParams(...))` → `await manager.get_devices()` |
| Q7 Max / V1 check | `device.v1_properties is not None`; `device.device_info.pv == "1.0"` |
| Status/battery | `device.v1_properties.status.refresh()` → `.state`, `.battery`, `.error_code` |
| Room discovery | `device.v1_properties.rooms.refresh()` → `.rooms` (`segment_id`, `raw_name`) |
| Room names | `raw_name` from the Roborock cloud; fallback `Room <segment_id>`; custom names stored backend-side |
| Room clean | `command.send(RoborockCommand.APP_SEGMENT_CLEAN, params=[{"segments": [id...], "repeat": 1}])` |
| Full clean | `command.send(RoborockCommand.APP_START)` |
| Dock | `command.send(RoborockCommand.APP_CHARGE)` |
| Pause | `command.send(RoborockCommand.APP_PAUSE)` |
| Resume | `state == paused`, or charging with an unfinished job (`state in {8, 100}`): `RESUME_SEGMENT_CLEAN` (`in_cleaning == 3`), `RESUME_ZONED_CLEAN` (`2`), `APP_START` (`1`) |
| Stop | `command.send(RoborockCommand.APP_STOP)` |

Support is gated by protocol, not by model name: in `device_manager.py` a
device gets V1 traits when `device.pv == "1.0"` (`DeviceVersion.V1`) and its
category is `VACUUM`. The pinned library (7.13.0, `roborock/const.py`) knows
these V1 vacuum families: S4/S4 Max, S5/S5 Max, S6/S6 Pure/S6 MaxV, S7 and
variants (MaxV, MaxV Ultra, Pro Ultra), S8/S8 Pro Ultra/S8 MaxV Ultra, Q5/Q5
Pro, Q7/Q7 Max/Q7 Plus, Q8 Max, Q Revo (P10) and Qrevo S/Pro/MaxV/Master/
Curv, E2, E4, 1S, C1, G10/G10S/G10S Pro, G20S Ultra, Saros 10/10R, P30 Pro
(plus regional aliases such as T6/T7). Not used by this project: B01 models
(newer Q7/Q10 units with `sc`/`ss` model codes) and A01 devices (Dyad
wet/dry vacuums, Zeo) — the backend errors clearly instead of guessing.
Backend device selection prefers a Q7, falls back to a single V1 vacuum,
and otherwise requires `ROBOROCK_DEVICE_NAME`.

**Tested:** Q7 Max only, on the owner's real robot. Other V1 models are
expected to work through the same protocol path but are not owner-verified.

**Critical safety rule:** "Resume" runs only when the robot is paused or
charging with an unfinished job (`in_cleaning` 1/2/3). Room/zone jobs must
never use `app_start` — it abandons the saved job and starts a fresh
full-home clean. An idle docked robot with no unfinished job gets no command.

---

## 4. Protocols

### 4.1 Android ↔ backend (HTTPS/JSON)

All endpoints (pairing excepted) require `Authorization: Bearer <device-token>`.
Requests/responses are UTF-8 JSON. Timeouts: connect 10 s, read 30 s.
`Accept-Language` (`en` default, `tr` supported) selects the language of all
user-facing messages.

| Method | Path | Purpose |
|--------|------|---------|
| POST | `/api/v1/pair` | Exchange a one-time pairing code for a device token |
| GET | `/api/v1/health` | Authenticated health check |
| POST | `/api/v1/auth/request-code` | Request a Roborock email code |
| POST | `/api/v1/auth/verify-code` | Verify the code, store the session encrypted |
| GET | `/api/v1/session` | Session/device state and selected robot |
| POST | `/api/v1/auth/logout` | Delete the Roborock session and device token |
| GET | `/api/v1/devices` | Discovered robots (masked info) |
| GET | `/api/v1/status` | Live status + battery + localized status text |
| GET | `/api/v1/rooms` | Segment ids + display names |
| PUT | `/api/v1/rooms/{segment_id}` | `{"name":"Kitchen"}` friendly name |
| POST | `/api/v1/commands/clean-rooms` | `{"segment_ids":[17,18]}` |
| POST | `/api/v1/commands/clean-all` | Full-home clean |
| POST | `/api/v1/commands/dock` | Return to dock |
| POST | `/api/v1/commands/pause` | Pause |
| POST | `/api/v1/commands/resume` | Resume (paused or interrupted-at-dock job; correct resume command per job type) |
| POST | `/api/v1/commands/stop` | Stop |
| POST | `/api/v1/commands/remap` | Delete map + quick mapping |

Common command response envelope:

```json
{
  "ok": true,
  "accepted": true,
  "verified": false,
  "state": "cleaning",
  "state_text": "Cleaning",
  "battery": 87,
  "message": "Cleaning command sent."
}
```

`accepted`: the device RPC accepted the command. `verified`: re-reading the
status afterwards saw the expected state family. HTTP 200 alone never means
"cleaning started". User-facing wording is action-specific and friendly
(same in both languages).

Error envelope:

```json
{"ok": false, "error": "DEVICE_OFFLINE", "message": "The robot is offline."}
```

Error codes: `PAIRING_REQUIRED`, `PAIRING_INVALID`, `PAIRING_DISABLED`,
`AUTH_REQUIRED`, `AUTH_EXPIRED`, `ROBOROCK_LOGIN_REQUIRED`,
`ROBOROCK_INVALID_EMAIL`, `ROBOROCK_ACCOUNT_NOT_FOUND`,
`ROBOROCK_CODE_INVALID`, `ROBOROCK_USER_AGREEMENT`, `ROBOROCK_RATE_LIMIT`,
`DEVICE_NOT_FOUND`, `DEVICE_DISCOVERY_FAILED`, `DEVICE_OFFLINE`, `DEVICE_BUSY`,
`ROOMS_UNAVAILABLE`, `UNKNOWN_ROOM`, `UNSUPPORTED_COMMAND`, `INVALID_STATE`,
`COMMAND_REJECTED`, `COMMAND_UNVERIFIED`, `ROBOROCK_TIMEOUT`, `INVALID_REQUEST`,
`RATE_LIMITED`, `REQUEST_TOO_LARGE`, `BACKEND_ERROR`.

HTTP mapping: 400 validation, 401 auth/session, 404 resource, 409 busy/state,
422 business rule, 429 rate limit, 502 Roborock, 503 robot/backend
unreachable, 504 timeout.

### 4.2 Authentication and secrets

- No passwords, tokens or API keys in source code.
- The backend pairs the first phone with `PAIRING_CODE` (env var, min 16
  chars). Each installation gets a random 256-bit device token; only its
  SHA-256 hash is stored. There is no shared secret inside the APK.
- Roborock `UserData` (access tokens) is stored Fernet/AES-encrypted with
  `APP_ENCRYPTION_KEY`. Email and password are never stored; login uses an
  emailed code.
- The Android token lives in `EncryptedSharedPreferences` + Android Keystore.
- All remote traffic is HTTPS. Logs never contain email, tokens, codes or raw
  Roborock responses.
- Pairing/login endpoints are rate-limited; every endpoint validates requests
  and applies timeouts.
- `.env`, the database and key files are git-ignored.

### 4.3 Turkish/English command parsing

- Android `SpeechRecognizer` with the app language (`en-US` default,
  `tr-TR` on Turkish phones), `EXTRA_LANGUAGE_MODEL=FREE_FORM`.
- Deterministic parser, no LLM; it can only produce the allowlisted actions.
- Normalization: locale lowercase, Unicode decomposition, Turkish letter
  folding (Turkish mode), apostrophe/punctuation removal, whitespace
  collapsing.
- Room names are matched **as the user named them** — never translated.
  Turkish suffixes/softening handled in TR mode; light plural stemming in EN.
- No match or ambiguous match → the user is asked; the app never guesses.
- Spoken confirmation is requested only for the destructive remap action;
  cleaning commands start immediately.
- Double-taps are disabled while a request runs; the backend serializes
  per device.

### 4.4 Development protocol

1. Mark the relevant boxes in this file at stage start; record results at the end.
2. No invented interfaces — only the verified contract above.
3. The physical robot runs only with explicit owner approval. Tests are mocked.
4. Secrets are never committed; tests use fake values.
5. Tests: `pytest` (backend) + `./gradlew test` (Android). Builds must be clean.
6. Anything not verified on the real device is listed as such (see section 7).
7. When blocked, research alternatives; never leave silent TODOs.

---

## 5. Stages and acceptance criteria

### Stage 0 — Environment and library research ✅
- Toolchain inspected (SDK 33/34/35, JDK 17, Android Studio JBR, Python 3.12).
- python-roborock 7.13.0 source inspected; Q7 Max/V1, room and command
  interfaces verified. No live account/device at that time.

### Stage 1 — Roadmap and protocols ✅
- This file created: architecture, API, security and test protocols defined.

### Stage 2 — Backend skeleton, auth, encrypted storage ✅
- FastAPI project, settings, SQLite, Fernet, device tokens.
- Pairing + auth + health endpoints; lazy Roborock service wrapper.
- Tests: pairing, invalid token, encrypted session, unauthorized access (39).

### Stage 3 — Roborock integration (mock) ✅
- Email-code login, device discovery, Q7 Max/V1 selection.
- Status/battery, room discovery, command layer with accepted≠verified.
- Live read-only verification followed later (login, status `Charging`,
  battery 100, rooms 16–20). A Windows event-loop bug was found and fixed
  here (see stage 7).

### Stage 4 — Android project and UI ✅
- Gradle/Kotlin project; minSdk 23, targetSdk 34.
- Big "Speak" button, dynamic room buttons, status/battery card, dialogs,
  Keystore-backed token storage; Material 3, light/dark themes.

### Stage 5 — Voice and command parsing ✅
- `tr-TR` SpeechRecognizer, permission flow, TTS answers.
- Deterministic parser + room matcher + multi-room + ambiguity handling.
- 36 Kotlin tests green at that point.

### Stage 6 — End-to-end integration and error cases ✅
- Android ↔ backend contract, double-tap/concurrent/network/session cases.
- Turkish README, Windows setup, credential-handling procedure.

### Stage 7 — Final verification and delivery ✅
- `pytest`, `testDebugUnitTest`, `assembleDebug` clean; secret scan clean.
- Windows event-loop fix (`app/loop.py` + `run_server.py`): uvicorn's
  ProactorEventLoop lacks `add_reader`/`add_writer`, which broke aiomqtt.
- Device discovery bounded by `ROBOROCK_CONNECT_TIMEOUT`.

### Stage 8 — Free hosting kit ✅
- Oracle Cloud Always Free ($0, recommended) and Google Cloud e2-micro
  (~$3.65/month) kits in `deploy/`: Docker Compose (backend + Caddy),
  persistent volume, single worker, HTTPS via DuckDNS + Let's Encrypt.
- `setup.sh` opens Oracle's `iptables` rules for 80/443 automatically;
  `backup.sh` takes consistent SQLite backups.
- **Verified on a real VM (2026-10-20):** Oracle `VM.Standard.E2.1.Micro`
  (Ubuntu 24.04) — `GET /` → 200, protected endpoint → 401, backend
  `healthy`, only 80/443 published, 1 GB swap active, DuckDNS timer running.

### Stage 9 — Delete map and remap ✅
- `POST /api/v1/commands/remap`: `del_map` (map_flag) → `app_start_build_map`.
- Safety gates: never sent while cleaning/paused/returning/mapping.
- Android button + voice commands with spoken confirmation; custom room
  names cleared for the new map; `REMAP_PARTIAL` on partial failure.

### Stage 10 — Friendly feedback ✅
- Action-specific success messages ("Cleaning the whole house.").
- TTS self-echo fix (TTS muted while the mic opens); friendly `DEVICE_BUSY`
  wording; real robot room names tested with the matcher.

### Stage 11 — Voice UI animation ✅
- Voice panel feedback while listening; live partial transcript;
  "Listening…" / "Understanding…" states.

### Stage 12 — Recognition and animation fixes ✅
- Removed wrong language extras; prefers the full Google recognizer with
  fallback; partial-result recovery on `ERROR_NO_MATCH`.
- Replaced the custom wave view with a Lottie animation; the button no
  longer scales.

### Stage 13 — Resume after a charging break ✅
- `in_cleaning` distinguishes a saved interrupted job at the dock.
- Resume uses `RESUME_SEGMENT_CLEAN` / `RESUME_ZONED_CLEAN` / `APP_START`
  by job type; an idle docked robot with no saved job is rejected.

### Stage 14 — Transient Roborock dropouts ✅
- Status/room reads retry once on transient 502/503/504 failures; the
  library's generic "timed out" exception maps to 504.

### Stage 15 — Bilingual EN/TR + public release tidy-up ✅
- README rewritten short in English with a copy-paste AI-agent install
  prompt at the top; detailed guides moved to `deploy/`.
- Backend: `Accept-Language` (EN default, TR supported) via `app/i18n.py`
  for all user-facing messages.
- Android 1.2.0: default UI English (`values/`), Turkish in `values-tr/`;
  recognizer/TTS language follows the app language; English command
  vocabulary, room matching and yes/no confirmation added. Room names are
  matched as the user named them — never translated.
- Repo hygiene for the public release: tracked `.idea` IDE files removed
  and ignored; MIT `LICENSE` added.
- Tests: backend `pytest` 63, Android unit tests 69, lint clean,
  `assembleDebug` succeeds; APK verified to carry EN default + `tr` resources.

**Acceptance:** Mock tests + builds green, docs updated. The owner confirmed
on the real Q7 Max and phone (2026-12-11) that voice commands, spoken replies
and physical cleaning commands work. Automated tests never drive a physical
robot.

---

## 6. Risks and mitigation

| Risk | Impact | Mitigation |
|------|--------|------------|
| Roborock protocol changes | Control breaks | Pinned library version; clear error messages; fast update path |
| Account/session security | Account risk | No password storage; encrypted session; HTTPS; per-device token; rate limits |
| Hosting cost | Monthly bill | Oracle Always Free $0 (IP included); GCP external IP ~$3.65/month; budget warning in guides |
| Missing map/room ids | No selective clean | "Room list unavailable" + full-home alternative; rediscovery |
| Status lag | False "started" | accepted/verified split, short re-read loop |
| Wrong room match | Wrong room cleaned | No guessing on ambiguity; selection dialog |
| Map deletion is destructive | Map and custom names lost | Confirmation; only when idle/docked; names cleared; partial-failure warning |
| `del_map`/build-map firmware support | Rejection or missing map | `quick_map_builder` flag; continue without deletion when unsupported; clear message |

---

## 7. Stage status

| Stage | Status | Date | Note |
|-------|--------|------|------|
| 0 — Research | ✅ Done | 2026-10-19 | Library source and toolchain verified |
| 1 — Roadmap | ✅ Done | 2026-10-19 | This document |
| 2 — Backend core | ✅ Done | 2026-10-19 | FastAPI + SQLite + Fernet + pairing; 39 tests |
| 3 — Roborock (mock) | ✅ Done | 2026-10-19 | All command paths mock-tested; status/rooms read live |
| 4 — Android UI | ✅ Done | 2026-10-19 | Kotlin + Material 3, Turkish UI, `assembleDebug` OK |
| 5 — Voice/parser | ✅ Done | 2026-10-19 | tr-TR recognizer + TTS + deterministic parser; 36 tests |
| 6 — Integration/docs | ✅ Done | 2026-10-19 | End-to-end flow, Turkish README |
| 7 — Final verification | ✅ Done | 2026-10-19 | Tests + APK; live read-only verification |
| 8 — Free hosting | ✅ Done | 2026-10-20 | Real Oracle VM setup + HTTPS verified; GCP alternative documented |
| 9 — Map refresh | ✅ Done | 2026-10-20 | `del_map` + quick mapping; button + voice + confirmation |
| 10 — Friendly feedback | ✅ Done | 2026-10-21 | Action-specific messages, TTS echo fix, v1.1.1 |
| 11 — Voice UI | ✅ Done | 2026-10-21 | Live wave + partial transcript, v1.1.2 |
| 12 — Recognition fixes | ✅ Done | 2026-10-21 | Google recognizer preference, partial recovery, Lottie, v1.1.3 |
| 13 — Resume after charge | ✅ Done | 2026-11-19 | Correct resume command per job type |
| 14 — Transient retries | ✅ Done | 2026-11-27 | One retry on transient reads; timeout mapping |
| 15 — EN/TR + public tidy | ✅ Done | 2026-12-11 | English default + Turkish, backend i18n, README rewrite, LICENSE, v1.2.0 |

**Real-device status:** Login, device selection, status/battery and room
list were verified live with the owner's Roborock account. On 2026-12-11 the
owner confirmed on the real phone and robot that voice commands, spoken
replies and physical cleaning commands work (earlier "not verified" notes in
the changelog below describe the state before that confirmation and are kept
as history). Automated tests still use a mocked robot; no test starts a
physical clean or map deletion.

---

## 8. Changelog

| Date | Stage | Change |
|------|-------|--------|
| 2026-10-19 | 0–1 | python-roborock 7.13.0 inspected; V1 room/command contract extracted; roadmap, architecture and protocols written. |
| 2026-10-19 | 2–3 | Backend (`app/`: config, errors, security, db, models, turkish, roborock_service, main), Docker, `.env.example`, mock integration tests. |
| 2026-10-19 | 4–6 | Android Gradle/Kotlin app, Turkish Material 3 UI, Keystore token storage, TTS + deterministic parser; `assembleDebug` OK. |
| 2026-10-19 | 7 | Windows event-loop fix (`app/loop.py` + `run_server.py`): ProactorEventLoop broke aiomqtt (`add_reader` unsupported) → robot looked offline. Regression test added. Device discovery bounded by `ROBOROCK_CONNECT_TIMEOUT`. |
| 2026-10-19 | 7 | Live read-only verification with the real account: pair → status (`Charging`, battery 100) → rooms (segments 16–20); temporary test setup removed. Project renamed to Robesma (`com.robesma.app`). |
| 2026-10-20 | 8 | Free hosting kit: `deploy/docker-compose.yml` (backend + Caddy), `Caddyfile`, `setup.sh`, `backup.sh` and step-by-step guides. Verified on a real Oracle Always Free VM (Ubuntu 24.04): Let's Encrypt issued, `GET /` 200, protected endpoint 401, backend healthy, swap active, iptables 80/443 persisted. DuckDNS auto-updater (systemd timer, token only on the server). |
| 2026-10-20 | 4 | minSdk 26 → 23 (Android 6.0); no API-26+ calls; Keystore storage works from API 23. Full Material 3 refresh (light/dark), colored status dot and battery bar; visually verified on emulators. |
| 2026-10-20 | 9 | Remap: `POST /api/v1/commands/remap` (`del_map` + `app_start_build_map`), "Remap" button under Controls + confirmation, voice commands ("remap", "delete the map and rescan", …). Live read: `quick_map_builder=True`, `map_flag=0`. |
| 2026-10-21 | 10 | Friendly feedback: action-specific success messages, technical "reached/verified" wording removed from the UI; `accepted`/`verified` kept in the API. TTS muted while the mic opens (no self-echo 409s); rejected commands are spoken too. Android 1.1.1. |
| 2026-10-21 | 11 | Voice UI: `VoiceWaveView` reacting to mic RMS, live partial transcript, "Listening…" states. Android 1.1.2. |
| 2026-10-21 | 12 | Recognition + animation fix: wrong language extras removed, Google recognizer preferred with fallback, partial-result recovery on `ERROR_NO_MATCH`, 20 s timeout. Lottie `voice_wave` animation; the button no longer scales. Android 1.1.3. |
| 2026-11-12 | 12 | Confirmation simplified: spoken confirmation only for remap. Full-home and exclusion cleans start immediately. |
| 2026-11-19 | 13 | Resume after charging break: unfinished jobs distinguished via `in_cleaning`; resume never uses `app_start` for room/zone jobs (`RESUME_SEGMENT_CLEAN` / `RESUME_ZONED_CLEAN` / `APP_START`). Idle-at-dock resume is rejected. |
| 2026-11-27 | 14 | Transient Roborock dropouts: status/room reads retry once on 502/503/504; the library's generic timeout maps to 504. |
| 2026-12-11 | 15 | **Bilingual EN/TR:** README rewritten short in English with an AI-agent install prompt; backend `Accept-Language` i18n (EN default); Android default English + `values-tr`, recognizer/TTS follow app language, English voice vocabulary and matching (room names matched as named, never translated). `.idea` files untracked, MIT LICENSE added. Android 1.2.0 (`versionCode 6`); pytest 63, Android tests 69, lint clean. **Owner-confirmed on real devices:** voice commands, TTS replies and physical cleaning commands work. |
| 2026-12-11 | 15 | **Manual language picker + UI review:** Settings (Setup screen, now reached via the gear icon at the top right of the home screen) gained a System/English/Türkçe picker; the choice is stored locally and applied via `attachBaseContext` wrapping so UI, recognizer, TTS and backend messages always agree. Paired button rows now stretch to equal height (the long dock label wraps inside its own full-height button instead of shifting the row out of alignment). Android 1.2.1 (`versionCode 7`). |
| 2026-12-11 | 15 | **Supported-devices list:** positioning corrected from "Q7 Max only" to the V1 protocol (`pv = "1.0"` + vacuum category is the library's gate in `device_manager.py`). README/ROADMAP now list the pinned library's known V1 families (S/Q/G/Saros etc.) with an explicit "tested on Q7 Max only" note; B01 (`sc`/`ss`) and A01 devices remain unsupported with a clear error. |
| 2026-12-11 | 15 | **Custom voice wave + guide renames:** the Lottie third-party animation (which could not be driven by RMS levels predictably) was replaced by a hand-drawn `VoiceWaveView` (rounded bars, smoothed RMS response, gentle idle ripple) and the Lottie dependency/asset removed. Deploy guides renamed `KURULUM.md` → `INSTALL.md` and `KURULUM-GCP.md` → `INSTALL-GCP.md` with all links updated. |
| 2026-12-11 | 15 | **Multi-map support + child lock + TTS/mic mutual exclusion:** robots with several maps (e.g. a fresh second map became active) reported no rooms. The backend now collects every map's rooms (switching the active map and restoring it afterwards), picks deterministically (requested > active > most rooms/newest), and returns map summaries plus a detailed localized error when no map has rooms. Android shows a map selector at the bottom when 2+ maps exist (GET /rooms?map_flag=). The optional **child lock** (PIN, fingerprint shortcut, off by default, settable in onboarding/Settings) gates cold starts behind a lock screen. TTS and the microphone are now mutually exclusive: speaking is skipped while listening (message still shown) and the mic button is disabled while TTS talks, so the recogniser can never hear the app's own voice. Android 1.3.0 (`versionCode 8`). |
