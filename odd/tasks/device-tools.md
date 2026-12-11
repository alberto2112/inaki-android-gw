# Device tools

Objective: the app becomes a remote tool provider for the Inaki agent: `notify`, `get_location`, `send_sms`, with per-tool switches, an SMS policy, a 21-day journal and an optional background service.
Branch: `feat/device-tools` (app); server work in `python/IA/inaki` by its own session. Delivery strategy: `ask-on-risk`. Test runner: Gradle (`./gradlew :core:test`, `./gradlew :app:testDebugUnitTest`).
Source of truth: this document > mockup in the 2026-12-10 conversation (settings page, SMS confirmation, journal).

## Specs

### Protocol (shared contract with the server)

- **S1 — Capability announce.** The app sends its full enabled set: `PUT /v1/device/tools {"tools": ["notify", "get_location", "send_sms"]}` → `200 {"tools": [...]}` (the names the server accepted; unknown names are ignored, not an error). Idempotent full state, stored per `device_id`, overwritten on each call. Sent to every paired server on every SSE (re)connect and on every switch change while online. "las capacidades se sincronizan al reabrir la aplicacion teniendo una conexion a internet" — an offline change stays local and goes out on the next connect.
- **S2 — Call (server → device).** Transient SSE event `device.tool_call`, data `{"call_id": "<opaque id>", "tool": "<name>", "args": {...}, "expira": "<ISO-8601 UTC>"}`, published **only to the streams of the target device** (the hub today fans out per user; it needs per-device targeting). Target = the user's device with the tool enabled and an open stream that connected most recently. No device → the tool returns `device_unavailable` at once.
- **S3 — Result (device → server).** `POST /v1/device/tool-calls/{call_id}` with `{"estado": "ok", "resultado": {...}}` or `{"estado": "error", "error": "<class>", "detalle": "..."?}` → `204`. Only the device the call went to may answer: any other device, an unknown or expired id → `404 llamada_desconocida`; a second answer → `409 llamada_resuelta`. Errors follow the channel's stable `{"error", "detalle"}` shape.
- **S4 — Timeouts.** Server waits 30 s for `notify` and `get_location`, 120 s for `send_sms` (human confirmation). On expiry the tool returns `device_timeout`; a late answer gets `404`.
- **S5 — Tools and wire shapes.**
  - `notify` args `{"title": str, "text": str}` → `{"shown": true}`.
  - `get_location` args `{}` → `{"lat": num, "lon": num, "accuracy_m": num, "time": "<ISO-8601 UTC>"}`.
  - `send_sms` args `{"to": [str, 1..20], "text": str}` → `{"results": [{"to": str, "status": "sent" | "failed" | "not_in_contacts"}]}`. "el destinatario del sms sea en formato de lista, pues podria necesitar enviar el mismo mensaje a multiples destinatarios".
  - Error classes from the device: `tool_disabled`, `permission_denied`, `invalid_args`, `location_unavailable`, `rejected_by_user`, `internal_error` (the device failed unexpectedly; `detalle` holds only the exception class). From the server: `device_unavailable`, `device_timeout`.
- **S6 — Policies live on the device.** The phone re-checks its own switches and SMS policy when it executes a call; the server is never trusted with them. A stale server view is harmless: a disabled tool answers `tool_disabled`.

### App

- **S7 — Settings page "Device tools".** One switch per tool (`get_location`, `notify`, `send_sms`). `send_sms` adds "Send without asking" (off → confirmation showing number(s) and text) and "Contacts only" ("limitar el envio unicamente a los contactos de la agenda"). Sub-switches are dimmed while `send_sms` is off but keep their values. A "Work in background" switch (S11). A "Journal" button opens S10. Assumed defaults (safest): all tools off, silent off, contacts only on, background off.
- **S8 — SMS policy.** Order: tool disabled → `tool_disabled`; `to` empty, more than 20 numbers or empty text → `invalid_args`; with "Contacts only", recipients not in the contacts get `not_in_contacts` and the rest go on ("enviar a válidos y rechazar desconocidos"); if nobody is left, answer the results without asking. Silent on → send; off → one confirmation for the batch listing who gets it and who is refused; reject → `rejected_by_user`. Number matching uses Android's `PhoneNumberUtils` (handles `+34` vs no prefix).
- **S9 — Confirmation.** In-app sheet when the app is visible; a notification with Send / Reject actions when it is in the background (S11), lock-screen visibility private. No answer before `expira` → `rejected_by_user`.
- **S10 — Journal.** Every call is logged, refusals included: time, server, tool, outcome, summary; SMS entries keep the **full text** and every recipient with its status. Stored in the app's encrypted database. "guardará las entradas de hasta 21 días de antigüedad; luego se purgan": purge on read and on write. Screen lists newest first with "N days ago".
- **S11 — Background mode.** "si el usuario quiere que sea reactivo entonces activa este servicio, si prefiere que solo funcione con la app abierta entonces lo desactiva". On → a foreground service keeps the SSE streams alive with a persistent notification. Off → streams close with the app (today's behaviour) and the agent gets `device_unavailable`. `get_location` in background needs `ACCESS_BACKGROUND_LOCATION`, requested when the switch goes on with `get_location` enabled.
- **S12 — Permissions.** Each tool asks for its Android permission when its switch goes on (`POST_NOTIFICATIONS`, `ACCESS_FINE_LOCATION`/`COARSE`, `SEND_SMS` + `READ_CONTACTS`). Refused → the switch stays off. Revoked later → the call answers `permission_denied`.

## Tasks

| ID | Specs | Route | Status | Commit |
|---|---|---|---|---|
| T0 | S1-S5 | inline: contract + shared core types | done | 6e6ba67 |
| T1 | S1-S6, S8 | delegated (parallel unit A): core protocol, API, SMS policy, dispatcher | done (verified by parent, one correction round) | a3b06b3, 1d8e51e, 3fec300 |
| T2 | S10 | delegated (parallel unit B): journal domain, Room table, screen | done (verified by parent) | 4f9ab38 |
| T3 | S7, S11, S12 | delegated (parallel unit C): settings store and page | done (verified by parent, one correction round) | 9c0a2e8, c6f146a |
| T4 | S5, S9, S11, S12 | delegated in two parallel units T4a (adapters) and T4b (runtime, confirmation, service, navigation) | done (verified by parent; T4b one correction round; T4a test fixes by parent) | 3a3d9b3, 03f1c39, d511c4b, 21da170, 94303d8, wiring commit |
| T5 | S1-S4 | server session in `python/IA/inaki` | pending | |
| T6 | all | end-to-end check against the server | pending | |

Route evidence: T1-T3 are independent units with disjoint edit surfaces (core/devicetools + core/events + core/api; core/journal + app/data/db + app/ui/journal; app/data/devicetools + app/ui/settings), each several files, launched together in isolated worktrees (parallel Gradle builds in one tree contend for locks). Shared navigation (`ui/InakiApp.kt`) and `AppGraph.kt` stay with the parent.

## Log

- L1 (2026-12-10) "sólo sideload. me gustaría hacer las tools get_location, notify y send_sms. todas las tools deberian tener un lugar en la página de configuracion, con un interruptor para habilitarla. la herramienta send_sms iría más allá de un solo interruptor, además contaria con los interruptores para aceptar el envio silencioso (si desactivado la app pediria confirmación mostrando texto y numero) y otro interruptor para limitar el envio unicamente a los contactos de la agenda."
- L2 (2026-12-10) Unknown numbers with "Contacts only": "rechazo directo". Journal: "además en la página de configuración implementa un botón para ver el journal, donde un registro de este tipo de eventos. el registro guardará las entradas de hasta 21 días de antigüedad; luego se purgan". Journal keeps the "texto completo".
- L3 (2026-12-10) "el destinatario del sms sea en formato de lista"; capabilities sync on reconnect. Then: "enviar a válidos y rechazar desconocidos" and the background service as a user switch (S11).
- L4 (2026-12-10) "sí, empieza. actúa como un agente coordinador. delega las tareas a subagentes sonnet y verifica su trabajo cuando terminen." Server findings: the gateway channel lives in `inaki/channels/gateway/`; `HubEventos.publicar` fans out per `usuario_id` only, so S2 needs per-device targeting. App: SSE closes in `MainActivity.onStop`.
- L5 (2026-12-10) T0 committed in 6e6ba67. T1-T3 launched in parallel worktrees. Checked for T4: `remoteMessaging` FGS type exists since API 34 and needs `FOREGROUND_SERVICE_REMOTE_MESSAGING`; the documented 6 h / 24 h limit applies to `dataSync` and `mediaProcessing` on Android 15, not to `remoteMessaging` (developer.android.com fgs/timeout, fgs/service-types).
- L6 (2026-12-10) T1-T3 verified and merged. Corrections sent back: T1 kept the sent SMS results when permission fails mid-batch (an error would make the agent resend duplicates); T3 asked background location when get_location goes on after background, and added the Spanish strings. Full suite on the merged branch: `./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug` green. T4 split in two parallel units: T4a Android adapters for the core ports, T4b runtime (call handling, announce, journal), confirmation, foreground service and navigation; the parent swaps T4b's placeholder ports for T4a's adapters at merge.
- L7 (2026-12-10) Usage limit reached: T4a (worktree-agent-a87f5f6a4d839f48f) and T4b (worktree-agent-a0ee844e901f4d144) were stopped before reporting. Resume: inspect each worktree (commits after 93ccf05 and uncommitted files), finish or relaunch, verify, merge, swap T4b's `// T4a:` placeholders for the adapters, run the full suite. T5 handed by the user to the server session; T6 pending.
- L8 (2026-12-11) T4b verified and merged after one correction round: a crashed call answers `internal_error` at once (added to S5; the server session must accept it as a device error class), the confirmation surface choice is a pure tested function (sheet only when started and not locked, notification otherwise), and the notification's Send action requires device authentication on API 31+. T4a's writer stalled waiting on a Gradle run that no longer existed; the parent found 3 failing SMS sender tests (Robolectric has no SMS service behind `divideMessage`, and `SmsManager.getDefault()` keeps the last send across tests), added a `divide` seam and made each test wait for a new send, then committed 94303d8. Adapters swapped into AppGraph. Full suite: core 206 tests, app 352 tests, 0 failures; `:app:assembleDebug` green. Not exercised on a device yet: the confirmation sheet and notification, the foreground service, navigation, real SMS and location.
