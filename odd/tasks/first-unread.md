# First unread message

Objective: opening a session with unread messages (from the session list or a notification) lands on the first unread message, marked by a "new messages" line, without server changes.
Branch: `feat/first-unread` from `main`. Delivery strategy: `ask-on-risk`. Test runner: `./gradlew :core:test :app:testDebugUnitTest`.
Design canvas: https://claude.ai/artifact/Trr7pbBCwSZiYuNtqagGua (chosen: variant A, "Línea de nuevos").

## Specs

- **S1 — Local read mark.** User (L1): "es esto posible de hacer sin modificar el servidor ?". The server's `no_leidos` counts events, not messages, so it cannot point at a message. The device keeps, per persistent session, the id of the newest message shown while the chat was open at the newest end of its history (encrypted Room table, migration 11 → 12 that only adds a table). It lives on this device only.
- **S2 — Open on the first unread.** User (L1): "bien desde la notificacion, o bien desde la lista de sesiones, la aplicacion debería llevar al usuario al primer mensaje no leido al abrir una sesion que contiene mensajes sin leer." When a chat opens without a message to focus, the session reads as unread (the same rule `markOpened` uses) and a read mark exists: the page around the mark is loaded (`around`), and the first message newer than the mark is where the chat opens, its line near the top of the screen. No highlight. Without a mark, with the mark's message gone (404), or with nothing newer than the mark: the chat opens as today, at the newest.
- **S3 — Line of new messages (variant A).** User (L3): "La A". A line in the primary color above the first unread message, with "N mensajes nuevos" (N = messages, not tool groups, newer than the mark in what is loaded). It stays while the chat is open.
- **S4 — Back to the newest.** While the newest message is not on screen after opening on the first unread, a small button takes the person to the newest (the existing "go to newest" button when newer history is still to be paged in).

## Tasks

| ID | Specs | Route | Status | Commit |
|----|-------|-------|--------|--------|
| T1 | S1 | inline | done | `7edeeb5` |
| T2 | S2, S3, S4 | inline | in progress | |

Risk: T1 item 1 (Room migration 11 → 12, only adds a table); T2 none.

## Log

- **L1 (2026-12-16, user):** "sesiones, mensajes no leidos: cuando llegan nuevos turnos, éstos se notifican al usuario. bien desde la notificacion, o bien desde la lista de sesiones, la aplicacion debería llevar al usuario al primer mensaje no leido al abrir una sesion que contiene mensajes sin leer. es esto posible de hacer sin modificar el servidor ?"
- **L2 (2026-12-16):** Analysis: `no_leidos` comes from `eventos` (`sessions.py:unread_items`) and a manual unread mark points at no message, so counting back from it is unreliable. Reused pieces: `pageAround`/`pageAfter` and the anchored window from media-library S9; notification taps open the same `ChatRoute`. Proposed a local read mark; per-device only (another device does not know what was read here).
- **L3 (2026-12-16, user):** "Antes una propuesta visual" → canvas with variants A (line), B (pill like the day marks), C (highlight + toast). User: "La A".
- **L4 (2026-12-16):** T1 done (`7edeeb5`): RED `RoomReadMarksTest` (unresolved `RoomReadMarks`) → GREEN with `RoomServerAvatarsTest`; Room exported `12.json` and validated the migrated table on open. Native assess: `medium`, `review_due: false` (`under_budget`). The migration names risk item 1: one independent verifier at the feature end.
