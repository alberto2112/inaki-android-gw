# Inaki Android app

Objective: native Android client for the Inaki harness `/v1` channel: several servers, persistent and ephemeral sessions, live SSE.
Branch: to be named by the user (asked before the first commit). Delivery strategy: `ask-on-risk`. Test runner: Gradle (`./gradlew :core:test`, `./gradlew :app:testDebugUnitTest`, Compose UI tests where they apply).
Source of truth, in order: server code `inaki/channels/android/` @ `1abcdc1` > `docs/plans/canal-android/diseno.md` > `requisitos.md` > mockup `https://claude.ai/artifact/SzNEwm1t9ti9Gk9eY2Xifq`.

## Specs

- **S1 — Platform.** "Kotlin + Jetpack Compose + Material 3, `minSdk 29`." Palette: primary `#3B5BA9`, container `#DAE2FF`, bg `#FAF8FF`; ephemeral sessions use dark `#17171C` with accent `#F2BF48`. Font Roboto.
- **S2 — Typed `/v1` client (diseño §7, code `app.py`, `rutas_*.py`).** One typed call per endpoint:
  `POST /v1/pair {token_registro, nombre_dispositivo}` → `{token_dispositivo, device_id, usuario{id,nombre,rol}, agentes[{id,nombre,descripcion}]}`;
  `GET /v1/me` → `{usuario, agentes}`;
  `GET /v1/sessions` → `{sesiones[{session_id, agent_id, tipo, titulo, creada, actualizada, no_leidos, trabajando}]}`;
  `POST /v1/sessions {agent_id}` (201) → `{sesion}`; `PATCH /v1/sessions/{id} {titulo}` → `{sesion}`;
  `GET /v1/sessions/{id}/messages?before=&limit=` → `{mensajes[{id, role, content, timestamp, adjuntos?, tool_calls?, tool_call_id?}], siguiente}`;
  `POST /v1/sessions/{id}/messages` JSON `{texto}` or multipart (`texto`, `files[]`, `voz`) → 202 `{estado: iniciado|encolado|depositado, adjuntos?, aviso?}`;
  `POST /v1/sessions/{id}/cancel` → `{cancelado}`; `POST /v1/sessions/{id}/read {seq}` → `{session_id, no_leidos}`;
  `DELETE /v1/sessions/{id}?consolidar=si|no` → `{session_id, consolidado}`;
  `POST /v1/ephemeral/turn` multipart (`datos` JSON `{agent_id, eph_id, historial, estado, texto}`, `files[]`, `voz`) → SSE stream; `DELETE /v1/ephemeral/{eph_id}` → 204;
  `GET /v1/files/{file_id}`; `GET /v1/events` SSE with `Last-Event-ID`.
  Auth: `Authorization: Bearer <token_dispositivo>` on everything except `/v1/pair`.
- **S3 — Stable errors.** "Errores: un `{"error": "<clase>", "detalle": "..."}` estable." The app decides by `error`, never by text. Extra fields are added (e.g. `pendientes` on `409 sin_consolidar`). `429` carries `Retry-After`. `401 no_autenticado` means the device token no longer works.
- **S4 — Delete session (diseño §8).** "`DELETE` sin `consolidar`: si `count_uninfused(scope) > 0`, devuelve **`409 {error: "sin_consolidar", pendientes: N}`**; la app muestra **Aprender y borrar · Borrar sin aprender · Cancelar**." `consolidar=si` / `consolidar=no` respectively. `409 turno_en_curso` and `502 consolidacion_fallida` leave the session intact.
- **S5 — SSE contract (diseño §9, `hub.py`).** "`event: <tipo>`, `data: <json>` y, solo en los durables, `id: <seq>`. Heartbeat `: ping`." Durable: `message.created`, `session.created`, `session.updated`, `session.deleted`, `turn.finished`, `turn.failed`, `unread.changed`. Transient: `turn.started`, `turn.thinking`, `turn.intermediate`, `tool.started`, `tool.finished`, `inflight.ack`, `resync`, `server.restarting`. "Los transitorios no se reproducen." `resync` → reload sessions. Reconnect with backoff and `Last-Event-ID` = last durable `seq`.
- **S6 — Ephemeral stream (`efimeros.py`).** Same event types without `id`, payloads keyed by `eph_id`; ends in `final {respuesta, mensajes_nuevos[], estado{sticky_skills, sticky_tools}, no_incorporados?, titulo?}` or `turn.failed {error_clase, no_incorporados?}`; a message sent while a turn is alive gets a single `inflight.ack`. `eph_id` matches `^[A-Za-z0-9_-]{8,64}$`. History: max 500 messages, 2 MB, roles `user|assistant|tool|tool_result`, never `thinking`/`provider_content`.
- **S7 — Several servers (D-24, diseño §13.1).** "Servidor: `{server_id local, alias, url, puerto, token_dispositivo, usuario}`." Editable "sin perder el emparejamiento". "El QR lleva **solo el token**"; pasting by hand also works. Agents from `GET /v1/me`. Sessions identified by `(server_id, session_id)`. Per server: one SSE connection, one `Last-Event-ID`, offline queue, ephemerals and Bandeja. Removing a server deletes its cached sessions, ephemerals and token.
- **S8 — Local storage (diseño §13.2).** "Room + SQLCipher. La clave de la base va envuelta por una clave AES-GCM del Android Keystore, no exportable." "Token en DataStore, cifrado con esa misma clave del Keystore." No `EncryptedSharedPreferences`.
- **S9 — Ephemeral sessions (D-1, D-12).** History lives only in the encrypted DB, survives process death; closing deletes its rows and calls `DELETE /v1/ephemeral/{eph_id}`. No bg-N, no reminders.
- **S10 — Offline queue.** WorkManager with network constraint; messages show as "pendientes".
- **S11 — Voice.** `MediaRecorder` AAC/m4a, sent as the `voz` part.
- **S12 — Share-sheet.** `SEND` / `SEND_MULTIPLE` opens the destination picker (`servidor · agente`).
- **S13 — Biometric lock (D-22).** Optional, off by default, `BIOMETRIC_STRONG | DEVICE_CREDENTIAL`, on open and after N minutes in background.
- **S14 — Done means.** "la app instala, empareja contra un arnés real con un token de `inaki users add <id> --qr`, lista servidores, agentes y sesiones, y chatea en sesión persistente y efímera con intermedios en vivo por SSE." No push in v1.

## Tasks

| ID | Specs | Route | Status | Commit |
|---|---|---|---|---|
| T1 | S1 (scaffold), S2 (all but the two SSE endpoints), S3 | inline | done, awaiting commit approval | — |
| T2 | S2 (`/v1/events`, `/v1/ephemeral/turn`), S5, S6 (SSE parser + reconnecting client) | inline | pending | — |
| T3 | S7, S8 (servers store, Keystore-wrapped secrets, Room+SQLCipher) | inline | pending | — |
| T4 | S1, S7, S14 (pairing + servers + sessions list UI) | inline | pending | — |
| T5 | S2, S4, S5 (persistent chat UI, delete dialog) | inline | pending | — |
| T6 | S6, S9 (ephemeral chat) | inline | pending | — |
| T7 | S10, S11, S12, S13 (offline, voice, share, biometric) | inline | pending | — |

## Log

- **L1 (2026-12-02, task from parent session, verbatim):** "Construir la app Android de Inaki en este repo (`~/Workspace/inaki-android`). Está vacío: solo hay `git init` en `main`, sin commits." Sources in authority order: server code @ `1abcdc1`, `diseno.md` §7/§8/§9/§11/§13, `requisitos.md` D-1..D-24, mockup. "Una primera tarea razonable: scaffold Gradle con version catalog, un cliente de red tipado contra `/v1` y sus tests contra un servidor falso (MockWebServer). Orden sugerido por el diseño: emparejamiento y lista primero, después chat persistente, después efímera, y al final compartir y offline." User rules: ask the branch name before creating one; show the commit message and wait for approval (conventional commits, no AI attribution); ask before push/merge.
- **L2:** Toolchain observed: Temurin JDK 21, Android SDK platforms 33–36, Gradle 9.7.0 (brew). Versions from Maven: AGP 9.5.3, Kotlin 2.5.0, OkHttp 5.5.1, kotlinx-serialization 1.13.0, coroutines 1.11.0, Compose BOM 2026.12.00.
- **L3 — Architecture decision:** two modules. `:core` is pure Kotlin/JVM (domain, `/v1` client, SSE parsing) so its tests run as plain JUnit against MockWebServer; `:app` is the Android/Compose shell (adapters: Room, Keystore, WorkManager, UI). JSON keys stay as the server sends them via `@SerialName`; Kotlin names are English.
- **L4 — T1 evidence.** RED: `./gradlew :core:test` → 28 tests, 28 failed (`TODO()` stubs). GREEN: 28/28 pass (`InakiApiTest` 22, `ServerAddressTest` 6). `./gradlew :app:assembleDebug :app:testDebugUnitTest` passes. Dependencies forced `compileSdk 37.2` (okhttp-android and Compose UI need it); AGP installed platforms 37.0 and 37.2 into the local SDK. Namespace/applicationId `dev.inaki.app` chosen as default. `.atl/` (Gentle AI skill registry, generated at session start) stays untracked. Risk: none (new repo; no shared code, data, security or contracts touched; tests cover every endpoint). Next: T2.
