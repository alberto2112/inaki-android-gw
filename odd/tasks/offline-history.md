# Offline session history

Objective: keep a device copy of the newest messages of every persistent session so a chat can be read offline, and bring it up to date on reconnect.
Branch: `feat/offline-history`. Delivery strategy: `ask-on-risk`. Test runner: Gradle (`./gradlew :core:test`, `./gradlew :app:testDebugUnitTest`).

## Specs

- **S1 — Device copy.** "una copia de las sesiones debería persistirse en el dispositivo". Messages of persistent sessions are kept in the app's encrypted Room database (table `session_messages`, Room 5 → 6, additive migration). Only messages with a server id are kept (the copy is keyed by it); ephemerals already live on the device and are out of scope.
- **S2 — Bound.** "se deberán almacenár los uútimos 256 mensajes por sesión para que sean consultables fuera de linea". After every write a session keeps its 256 newest messages (by server id); older ones are dropped.
- **S3 — Offline reading.** Opening a chat shows the stored copy at once; the server page then replaces/merges it. When the server cannot be reached the stored messages stay visible (the existing load-failed notice and retry remain). Loading older messages past the copy still needs the network.
- **S4 — Filling the copy.** Every page the chat loads from the server and every `message.created` the live stream applies (for any session of that server, open or not) is written to the copy.
- **S5 — Sync on reconnect.** "al reconectar a internet se producirá la sincronización de la sesión activa en ese momento (y de las sesiones que contengan mensajes nuevos entrantes)". On a stream (re)connect: the open chat reloads its newest page; missed `message.created` events replayed by the server through `Last-Event-ID` fill the copy of every affected session (S4); every session list refresh (app start, pull to refresh, and a `resync` after a replay gap) fetches the newest page of every session with `unread > 0` into the copy.
- **S6 — Lifetime.** The copy of a session goes when the session goes (deleted event, missing from a refreshed list), when its server is removed (cascade) and when the account data is cleared on re-pairing as another user.
- Assumption: sync runs while the live stream runs (app visible, or the background service on); with the app closed it happens on next open.

## Tasks

| ID | Specs | Route | Status | Commit |
|----|-------|-------|--------|--------|
| T1 | S1, S2, S6 | inline | done | 032c125 |
| T2 | S3, S4 (chat pages) | inline | done | 702da3d |
| T3 | S4 (stream), S5 | inline | done | 821caa0 |

Risk: item 1 (DB migration 5 → 6, additive table) on T1.

## Log

- **L1 (2026-12-11, user):** "hoy las conversaciones/sesiones no se quedan guardadas en el dispositivo, lo que estando offline impide consultar los ultimos mensajes de una sesion. una copia de las sesiones debería persistirse en el dispositivo. se deberán almacenár los uútimos 256 mensajes por sesión para que sean consultables fuera de linea; al reconectar a internet se producirá la sincronización de la sesión activa en ese momento (y de las sesiones que contengan mensajes nuevos entrantes )"
- **L2:** Mapping: messages come from `GET /v1/sessions/{id}/messages` (newest-first pages keyed by rowid) and `message.created` (durable, replayed by `Last-Event-ID`, for every session). `LiveEvents` applies events to `SessionStore` but not messages. `SessionDao.replace` deletes and reinserts all session rows, so the new table references `servers` (cascade), not `sessions`.
- **L3:** T1 done (032c125): `session_messages` + migration 5 → 6, `RoomMessageCache`, lifetime in `SessionDao.replace/remove` and `clearAccountData`. RED was a compile failure (store missing); 9 store tests + 1 migration test green.
- **L4:** T2 done (702da3d): `ChatSource.cached()/keep()`; `load()` shows the copy first and keeps the page; `loadOlder()` keeps too. RED observed (2 tests failed on order) then green.
- **L5:** T3 done (821caa0): `LiveEvents` keeps `message.created`; `SessionDirectory.refreshAndSync` (used by `ServerHub` and `resync`) fetches the newest page of sessions with `unread > 0`; `ChatSource.reconnected` makes the open chat reload on its server's `Connected`. Tests written with the code (no separate RED observed). Full suite: 580 tests, 0 failures; `:app:assembleDebug` OK.
- **L6:** Review assess (base `main`, committed-only): risk high (`configuration_change` on schema 6.json + escalation item 1), `review_due: true`. Independent verifier launched on the whole feature.
- **L7:** Verifier: S1–S6 PASS, no blockers. Notes: orphan copy rows for sessions not yet listed are cleaned at the next refresh (bounded by 256); a first connect may load the open chat twice (harmless); a failed cache write in the manual refresh would reach the caller → fixed: `refreshAndSync` tolerates a failed write (test added). Full suite 581 tests, 0 failures; `:app:assembleDebug` OK.
