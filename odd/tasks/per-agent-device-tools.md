# per-agent-device-tools

Objective: device tools are granted per agent instead of globally; each agent only sees and can call the tools the user enabled for it, default off. Spans the app (this repo) and the server (`inaki`, gateway channel). The avatar moves from the server to the agent, and a new agent screen holds the avatar and the switches.
Status: done (T1–T5). Push, PR and merge are the user's decision. Branches: `feature/per-agent-device-tools` in both repos. The user waived commit-message approval for this feature (L12). Delivery: `ask-on-risk`. Test runner: `./gradlew :core:test :app:testDebugUnitTest` (app), pytest (server).

## Specs

- **S1 — Grants per agent.** "sería mucho más coherente seleccionar las herramientas que se le exponen a un agente en específico". The switches for `notify`, `get_location`, `send_sms` and `find_contact` belong to one agent of one server. Default: all off ("por defecto, como hoy, todo desactivado").
- **S2 — Flag scopes.** "estimo que 'SMS silencioso', 'Solo contactos' y 'Compartir con operadores' deberian tener alcance por agente. el ajuste 'Segundo plano' es por teléfono." `sms_silent`, `sms_contacts_only` and `shared_with_operators` are per agent. `background` stays per phone.
- **S3 — Announce.** New `PUT /v1/device/agent-tools`:
  ```json
  {"agents": {"<agent_id>": {"tools": ["notify", "send_sms"], "shared_with_operators": false}}}
  ```
  - The body is a snapshot: it replaces every grant of this device.
  - `extra="forbid"` applies at every level.
  - Response 200: `{"agents": {...accepted...}, "ignored": {"agents": [...], "tools": {"<agent_id>": [...]}}}`. Lists are sorted, and agents with no accepted tool are left out.
  - An agent is ignored when it does not declare the gateway channel or when the user is not allowed to use it (the same filter as `/v1/me`).
  - `sms_silent` and `sms_contacts_only` never go on the wire.
- **S4 — Legacy announce refused.** `PUT /v1/device/tools` answers `410` and clears that device's grants and sharing. It is never read as "every agent".
- **S5 — English keys.** "'expira' debería estar en inglés, esto forma parte del consenso de codigo" and, for the phone's answer, "Sí, todo en inglés".
  - The event `device.tool_call` becomes `{"call_id", "tool", "args", "agent": {"id", "name"}, "requested_by"?, "expires_at"}`. `agent` is always present.
  - `POST /v1/device/tool-calls/{call_id}` takes `{"status": "ok"|"error", "result", "error", "detail"}`.
  - Out of scope: `/v1/me` and the gateway-wide error envelope.
- **S6 — Hidden and refused.** "El modelo sigue viendo las herramientas no otorgadas ? no, no las ve" and "también hay que denegarlas si no están otorgadas."
  - The gateway leaves out of each turn's tool schemas every device tool that no connected device of the turn's user granted to that agent.
  - Execution is still checked, because page-in lets the model call any registered tool by name. A call for an ungranted tool returns the new non-retryable error `not_granted`, whose detail says only the user can enable it in the app.
  - Update the tool description text and the `call_device` detail strings to the per-agent wording.
- **S7 — Every channel.** "Sí, en todos". A grant applies to every turn of that agent, whatever channel it came in on: gateway, Telegram, scheduler, REST/CLI. A delegated child's call counts as the calling agent's.
- **S8 — Operators.** An operator's call to an owner's phone needs three things: the owner granted the tool to that agent, the owner set `shared_with_operators` for that agent on that device, and the owner is allowed to use the agent. Otherwise the answer is `not_granted` or `not_shared`, as today's order.
- **S9 — Phone refuses on its own.** `DeviceToolDispatcher` answers `tool_disabled` when any of these holds:
  - the call has no `agent`;
  - the agent has no grant for that tool on that server;
  - `requested_by` is set and that agent's sharing is off. This check is new.
  
  After those checks, it applies that agent's `sms_silent` and `sms_contacts_only`.
- **S10 — Prune vanished agents.** "Sí, borrarlas". After a successful `/v1/me` refresh, the app deletes the grants and flags of agents of that server that are no longer listed. A returning agent starts all off.
- **S11 — Version skew fails closed.**
  - **New app, old gateway:** the new route answers 404 or 405. The app then sends `PUT /v1/device/tools {"tools": []}` once per connect, to clear the old gateway's stale set, which survives disconnects (`devices.py` `_announced`). It also shows that the server needs an update. It never sends a non-empty flat set.
  - **Old app, new gateway:** S4 applies.
- **S12 — Phone data may be dropped.** "se pierden. yo soy el unico usuario activo, la app no ha sido distribuida todavia". Today's global switches and the server avatars are discarded with no migration.
- **S13 — Screens.** "los interruptores van en la pantalla del agente, y el avatar también."
  - The servers screen becomes connection-only: URL, port and pairing, with its agents listed and tappable.
  - A new agent screen holds the agent's avatar, its name and description (both from the server), and its switches.
  - Lists that show an avatar show the agent's avatar.
  - The global device tools screen keeps only per-phone things: background, the journal and Android permissions.
  - The visual layout is to be designed with the user before coding.
- **S14 — Attribution.** Journal entries record the agent (id and name), refusals included. The SMS confirmation sheet and notification show which agent is asking, next to `requested_by`.
- **S15 — Announce timing.**
  - The app announces to a server when it connects to it and when a grant of one of its agents changes.
  - It also announces after a `/v1/me` refresh changes the agent list.
  - It keeps single-flight per server, reading the settings at send time.
  - The body holds only agents present in the server's cached list that have at least one tool on.

## Tasks

- T1 (S3, S4, S5, S7, S8, server) — contract, per (device, agent) storage, targeting, `not_granted`, English keys, docs `canal-gateway.md`. Route: inline. Risk: item 3 (contract), item 2 (access boundary). Done: server `01e8ab9`; 31 new tests in `tests/channels/gateway/test_device_agent_grants.py` (RED at import, then GREEN), full suite 5727 passed. Independent verifier: S3, S4, S5, S7 PASS; S6 execution PASS; S8 PARTIAL (see L14).
- T2 (S6, server) — per-turn schema filter for ungranted device tools in the kernel tool selection, plus execution refusal tests. Route: inline. Risk: re-assessed as none (see L15). Done: server `82a1fb8`; 11 new tests (RED, then GREEN); full suite 5738 passed.
- T3 (S5, S9, S10, S11, S12, S14, S15, app core and runtime) — wire format, per-agent grant storage, dispatcher checks, pruning, skew handling, journal and SMS attribution. Route: inline. Risk: item 3 (wire contract), item 2 (phone-side refusal). Done: app `ac78c31`; core and app suites green (see L16). Independent verifier: no blockers (see L17).
- T4 (S12, S13, app UI) — agent screen with the per-agent switches (tools, SMS flags, sharing with its notice and device-lock step), servers screen, avatar keyed by (server, agent). The global screen was already reduced to background in T3. Route: inline. Risk: none beyond T3's (UI over the T3 store; the dispatcher still decides). Done: app `a2dbb50`; suites green (see L18).
- T5 — end-to-end check: two agents on one server, an operator, a guest, Telegram and scheduler turns, old and new versions. Route: delegated (independent verifier, high-risk items 2 and 3 across both repos). Done: no blockers (see L19).

## Log

- L1 (2026-12-19) "herramientas de la app: hoy la app propone herramientas especificas para mandar sms, notificaciones, consultar contactos, etc. ese parámetro es global por diseño, se decidió así. hoy me doy cuenta de que sería mucho más coherente seleccionar las herramientas que se le exponen a un agente en específico así que habría que armar esta feature y sacar ala configuración de donde está hoy para introducirla a cada agente configurado. antes de tocar una sola linea rediseñemos la estructura visual de la página de perfil (...) el/los parámetros (interruptores) irían dentro de esa página y la app sólo expondrá las herramientas seleccionadas al agente en question. por defecto, como hoy, todo desactivado."
- L2 (2026-12-19) Finding: the screen with the avatar is `ServerFormScreen`, the server's screen. `ServersScreen` shows one card per server with its agents as chips. Pairing is device ↔ server, and the agents come from `GET /v1/me`.
- L3 (2026-12-19) User: "creo que sera mucho más coherente elegir herramientas por agente que por servidor. esto implica tener que rediseñar la pantalla de servidores, y mover el avatar del servidor para que se convierta en el avatar del agente (desde el principio lo entendí mal). los interruptores van en la pantalla del agente, y el avatar también."
- L4 (2026-12-19) User: "sí, empecemos por el contrato con el gateway. respecto a los datos guardados en el teléfono: se pierden. (...) no empieces a programar hasta que yo te dé luz verde".
- L5 (2026-12-19) Read-only analysis of both repos: three mappers, three designs and one judge. Verified facts:
  - The gateway registers all four device tools on every agent with the gateway channel (`inaki/app/assembly.py:937`), whatever was announced.
  - `DeviceHub._announced` is never cleared on disconnect (`devices.py:119`).
  - The phone does not refuse operator calls itself; only the global `isEnabled` is checked (`DeviceToolDispatcher.kt:30`).
  - `_wire_gateway` has `b.cfg.id` available to pass to the tools.
- L6 (2026-12-19) User decisions: English keys, "Sí, todo en inglés"; flag scopes as S2; ungranted tools hidden and refused; grants on every channel, "Sí, en todos"; prune vanished agents, "Sí, borrarlas".
- L7 (2026-12-19) Note: no written rule on key language exists in the server's `docs/convenciones.md`. Suggested adding one.
- L8 (2026-12-19) User: "Sí, escríbelo". This document was written. Next: wait for the green light, then T1.
- L9 (2026-12-19) Entry points to the agent screen, as the user chose them: "Pantalla de servidores, Avatar en el chat".
- L10 (2026-12-19) Visual structure confirmed by the user ("Sí, me cuadra"). It keeps the existing Material 3 light theme.
  - **Agent screen**, top to bottom:
    - A centered avatar with a camera badge, opening the existing photo/color sheet.
    - The name and description from the server, read-only, then "On <server>".
    - A "Phone tools" card with the hint "<agent> only sees and uses what you turn on." It holds location, notifications, find contacts and send SMS. "Send without asking" and "Only to contacts" are nested under SMS and disabled while SMS is off.
    - An "Operators" card with "Share with operators", keeping the risk notice and PIN flow.
    - A footer pointing to Settings for background, permissions and the journal.
  - **Servers screen:**
    - One card per server: a generic server icon with a status dot, alias, URL, "paired as", and an edit pencil leading to URL, port and pairing.
    - Agent rows inside the card: avatar, name, "N phone tools on", and a chevron to the agent screen.
  - **Chat top bar:** gains the agent avatar, which opens the agent screen.
  - **Session list:** the server tabs show the generic server icon with the status dot, and the session rows show the agent avatar.
- L11 (2026-12-19) User: "luz verde, empieza con T1". The server branch name, as the user chose it: `feature/per-agent-device-tools`.
- L12 (2026-12-19) User: "comitea sin mi aprobacion y continua con el resto de fases siempre que no me necesites para respoderte a alguna pregunta".
- L13 (2026-12-19) T1 evidence, server `01e8ab9`.
  - The hub stores `AgentGrant(tools, shared)` per `(device_id, agent_id)`.
  - `call_device(user, AgentRef, tool, args, requester?)` answers in this order: `not_shared` (granted but not shared, operators only), then `not_granted` (some device of the user is connected), then `device_unavailable`.
  - `PUT /v1/device/tools` answers 410 `anuncio_retirado` for any body.
  - Each agent's tools carry `AgentRef(cfg.id, cfg.name)`, built in `_wire_gateway`.
  - Note for T5: scheduler turns have no linked user today, so they get `device_unavailable` whatever was granted.
  - RDD is off (clone-local), so no native review runs.
- L14 (2026-12-19) T1 verifier: no blockers. 772 tests passed in an isolated worktree, plus 2 extra probes (odd agent keys, duplicate tools, empty snapshot, Spanish answer keys, cross-agent sharing).
  - S8 is PARTIAL: "the owner is allowed to use the agent" is checked when the phone announces, not again at call time. A grant could outlive a later loss of access until the app re-announces.
  - Accepted for now: only the owner can make that grant, and the app re-announces on every connect and on each `/v1/me` refresh (S15).
- L15 (2026-12-19) T2 evidence, server `82a1fb8`.
  - `ITool.available()` defaults to True. `IToolExecutor.unavailable_names()` defaults to empty, and `ToolRegistry` implements it.
  - `run_semantic_routing` drops unavailable tools on every path, `tools_override` included, and returns them in `RoutingOutcome.unavailable_tools`. `RunAgentUseCase` drops them from page-in and drain re-routing; the one-shot child drops them too.
  - Device tools are visible only when `DeviceHub.reachable` holds: a connected phone of the turn's user granted the tool to that agent, or another user's connected phone grants and shares it (the operator `owner` path; a non-operator still gets `not_operator`).
  - Risk re-assessed as none. Hiding is not the access gate; the T1 execution refusal is. The kernel interface change is additive, with defaults.
  - Docs: `semantic-routing.md`, `canal-gateway.md`, and migration note `device-tools-por-agente`.
- L16 (2026-12-19) — T3 done in the app worktree.
  - core: `AgentKey`, `AgentToolGrant` (tools, `smsSilent`, `smsContactsOnly`, `sharedWithOperators`), `CallAgent`. `DeviceToolSettings` keeps only `background`.
  - `DeviceToolDispatcher.handle(serverId, call)` reads the calling agent's grant on every call and answers `tool_disabled` for no agent, no grant, or an operator's call while that agent does not share (S9). The SMS flags are that agent's.
  - Wire (S5): `device.tool_call` reads `expires_at` and `agent`, never `expira`. The answer body is `status`, `result`, `error`, `detail`. `announceAgentTools` sends `PUT /v1/device/agent-tools` with only `tools` and `shared_with_operators` per agent. `clearLegacyDeviceTools` sends `{"tools":[]}` to the old route.
  - Runtime (S11, S15, S10): announces on connect and when that server's own snapshot changes (grants or agent list). It sends only listed agents with a tool on, and an SMS flag change announces nothing. A 404 or 405 lists the server in `outdated` and empties the old flat set once per connect. A change of a paired server's agent list prunes the vanished agents' grants.
  - Storage (S12): one JSON value `agent_grants` in the device-tools DataStore. The old global keys are no longer read. Unreadable data reads as nothing granted.
  - Journal (S14): `agentId` and `agentName` on every entry, refusals included, with Room 13→14 `ADD COLUMN`. The SMS sheet and notification show "Agent: <name>".
  - `PermissionState(background, locationUsed)` replaces the settings in the permission planner. Background location is asked when any agent uses location.
  - `LockControl.confirmSharing(key, ...)` names the agent. `MainActivity` keeps the target across a rotation.
  - Gap until T4: no screen can grant tools yet, so the phone refuses every call, which fails closed.
  - Evidence: core and app tests were RED first (compile against the new API), then GREEN. `./gradlew :core:test :app:testDebugUnitTest` exit 0. New or rewritten test classes: dispatcher 31, runtime 13, store 6, journal 10, journal agent migration 1. Commit `ac78c31`.
- L17 (2026-12-19) — Independent verifier on `ac78c31`: no blockers. S5, S9, S11, S12, S14, S15 PASS; no fail-open path found; 1225 tests, 0 failures. Notes kept as follow-ups, not blockers: grants of a deleted or unpaired server stay stored (orphaned, never sent); an announce that fails for another reason waits for the next connect; `ignoredAgents` of the answer is unused; no test covers the paired-only filter in `AppGraph`.
- L18 (2026-12-19) — T4 done, app `a2dbb50`.
  - Agent screen (`ui/agents/AgentScreen.kt`, design L10): editable avatar (photo or color), name, description, "On <server>", the four tools with the SMS sub-switches disabled while `send_sms` is off, "Share with operators" with a notice naming the agent and the device-lock step, an outdated-server note, a not-listed note, and a footer to the phone-wide settings.
  - Servers screen: one card per server with `ServerIcon` and its status dot, an edit pencil, "Paired as", the pair button, an outdated note, and one row per agent with its avatar and "N phone tools on" leading to the agent screen. The chat top bar shows the agent avatar, which opens the same screen.
  - Avatars are keyed by (server, agent): Room 14→15 drops `server_avatars` and creates `agent_avatars` (FK to servers, cascade). The server form no longer edits an avatar.
  - Evidence: `./gradlew :core:test :app:testDebugUnitTest` exit 0. New: `AgentViewModelTest` 17, `AgentScreensTest` 7 (Robolectric Compose), `RoomAgentAvatarsTest` 2 (migration from the exported 14 schema). Both screens rendered to PNG under Robolectric and checked by eye; the server URL now ellipsizes.
- L19 (2026-12-19) — T5, independent end-to-end verifier: no blockers.
  - Run: the real gateway (`create_app`, `DeviceHub`, real `ToolRegistry` and device tools) against a simulated phone that sends the JSON shapes of `InakiApi.kt` and reads events with the fields of `ServerEvents.kt`.
  - PASS: S1, S3, S4, S5, S6, S8, S11 (server side). S2 PARTIAL: only `shared_with_operators` is server-side; the SMS flags and background are covered by the app suites. S9, S10, S12–S15 are phone-side and covered by the app suites only.
  - Operators and guests: no sharing gives `not_shared`; sharing reaches the owner's phone with `requested_by`; a guest naming an owner gets `not_operator`; a guest's announce of an agent they may not use ends in `ignored`.
  - Version skew: `main` answers 404 on `PUT /v1/device/agent-tools` (the app's fallback trigger) and 200 on `PUT /v1/device/tools {"tools":[]}`; the feature branch answers 410 on the old route and clears that device's grants.
  - S7 corrects L13: a Telegram chat linked to a gateway user and a scheduler task with a stored gateway identity both reach the phone with the agent. Unlinked Telegram chats and scheduler tasks with no identity have no user, so `device_unavailable`; `main` behaves the same, so this is not new.
  - Suites: gateway `5738 passed`; app `./gradlew :core:test :app:testDebugUnitTest` exit 0. Parent spot check: the e2e script re-run gave `11 passed`.
