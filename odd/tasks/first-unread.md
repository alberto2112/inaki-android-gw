# First unread message

Objective: opening a session with unread messages (from the session list or a notification) lands on the first unread message, marked by a "new messages" line, without server changes.
Branch: `feat/first-unread` from `main`. Delivery strategy: `ask-on-risk`. Test runner: `./gradlew :core:test :app:testDebugUnitTest`.
Design canvas: https://claude.ai/artifact/Trr7pbBCwSZiYuNtqagGua (chosen: variant A, "Línea de nuevos").

## Specs

- **S1 — Local read mark.** User (L1): "es esto posible de hacer sin modificar el servidor ?". The server's `no_leidos` counts events, not messages, so it cannot point at a message. The device keeps, per persistent session, the id of the newest message shown while the chat was open at the newest end of its history (encrypted Room table, migration 11 → 12 that only adds a table). It lives on this device only.
- **S2 — Open on the first unread.** User (L1): "bien desde la notificacion, o bien desde la lista de sesiones, la aplicacion debería llevar al usuario al primer mensaje no leido al abrir una sesion que contiene mensajes sin leer." When a chat opens without a message to focus, the session reads as unread (the same rule `markOpened` uses) and a read mark exists: the page around the mark is loaded (`around`), and the first message newer than the mark is where the chat opens, its line near the top of the screen. No highlight. Without a mark, with the mark's message gone (404), or with nothing newer than the mark: the chat opens as today, at the newest.
- **S3 — Line of new messages (variant A).** User (L3): "La A". A line in the primary color above the first unread message, with "N mensajes nuevos" (N = the agent's messages from the line on in what is loaded). The line sits above the first message after the mark that is not the person's own: their own messages (one sent right before leaving has no id yet, so the mark never covers it) are not new to them. It stays while the chat is open.
- **S4 — Back to the newest.** While the newest message is not on screen after opening on the first unread, a small button takes the person to the newest (the existing "go to newest" button when newer history is still to be paged in).

## Tasks

| ID | Specs | Route | Status | Commit |
|----|-------|-------|--------|--------|
| T1 | S1 | inline | done | `7edeeb5` |
| T2 | S2, S3, S4 | inline | done | `5bca566`, see L7 |

Risk: T1 item 1 (Room migration 11 → 12, only adds a table); T2 none.

## Log

- **L1 (2026-12-16, user):** "sesiones, mensajes no leidos: cuando llegan nuevos turnos, éstos se notifican al usuario. bien desde la notificacion, o bien desde la lista de sesiones, la aplicacion debería llevar al usuario al primer mensaje no leido al abrir una sesion que contiene mensajes sin leer. es esto posible de hacer sin modificar el servidor ?"
- **L2 (2026-12-16):** Analysis: `no_leidos` comes from `eventos` (`sessions.py:unread_items`) and a manual unread mark points at no message, so counting back from it is unreliable. Reused pieces: `pageAround`/`pageAfter` and the anchored window from media-library S9; notification taps open the same `ChatRoute`. Proposed a local read mark; per-device only (another device does not know what was read here).
- **L3 (2026-12-16, user):** "Antes una propuesta visual" → canvas with variants A (line), B (pill like the day marks), C (highlight + toast). User: "La A".
- **L4 (2026-12-16):** T1 done (`7edeeb5`): RED `RoomReadMarksTest` (unresolved `RoomReadMarks`) → GREEN with `RoomServerAvatarsTest`; Room exported `12.json` and validated the migrated table on open. Native assess: `medium`, `review_due: false` (`under_budget`). The migration names risk item 1: one independent verifier at the feature end.
- **L5 (2026-12-16):** T2 (`5bca566`): RED in `ChatViewModelTest` (unresolved `readsUnread`, `readMark`, `newFromKey`, `newCount`, `unreadScroll`) → GREEN; `LiveChatSourceTest` covers `readsUnread`; `FocusItemIndexTest` covers the line in the list indices. The line goes right after the last bubble the mark covers, so a tool-call group (null id) after the mark sits below it and is not counted. `goToNewest` with the newest already loaded only un-anchors (the screen scrolls down); before, that state had no button. Full suite: core 306, app 778, 0 failures; `:app:assembleDebug` OK. Not covered by tests: Compose scroll to the line, button visibility. Independent verifier launched before installing on the phone (migration runs on the real database).
- **L6 (2026-12-16):** Independent verifier (sonnet): S1–S3 pass, migration SQL matches `12.json`, only adds a table, no destructive fallback; suites core 306 / app 778 green. Defect in S4: once newer pages are all paged in, `anchored` turns false and the go-to-newest button hid while the newest was screens below. Fixed: the button also shows while `newFromKey` is set and the list is away from the newest. Also the read mark now starts being kept before `markOpened` (which may wait on the network).
- **L7 (2026-12-16):** Device check on the user's phone (SM-G990B, debug build installed over the existing data: migration 11 → 12 ran on the real database, no crash). Found and fixed a design gap: a message sent right before leaving has no id, so the line went above the person's own message ("2 mensajes nuevos"). Now the line goes above the first message after the mark that is not the person's, and only the agent's messages count (two new `ChatViewModelTest` cases; written with the fix, no separate RED observed). On the phone, in a new test session "Prueba de la app" with Anacleto: opened from the list with "1 MENSAJE NUEVO" above the reply and the person's message above the line, the go-to-newest button shown and taking the list to the end; opened from the notification with the line and no button (short reply); reopened once read: at the newest, no line. Suites green after the fixes: app 780.
- **L8 (2026-12-16, user):** "Sí, merge y push" → merged into `main` (`17f4473`) and pushed.
