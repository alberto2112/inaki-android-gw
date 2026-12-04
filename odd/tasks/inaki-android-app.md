# Inaki Android app

Objective: native Android client for the Inaki harness `/v1` channel: several servers, persistent and ephemeral sessions, live SSE.
Branch: `main` (user's choice for T1). Delivery strategy: `ask-on-risk`. Test runner: Gradle (`./gradlew :core:test`, `./gradlew :app:testDebugUnitTest`, Compose UI tests where they apply).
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
- **S15 — Transport security (user decisions 2026-12-03, L16).** "TLS autofirmado + pin", then "QR con token y huella". No cleartext `http://`. A server whose certificate is CA-valid for its host (e.g. Cloudflare Tunnel) uses normal TLS. Any other server is pinned to its leaf SPKI SHA-256. The pin comes from the QR `inaki://pair?token=<XXXX-XXXX>&pin=<base64url(spki)>`, or, for a pasted bare token, from the person confirming the displayed fingerprint (`base32(spki[0:10])` as `XXXX-XXXX-XXXX-XXXX`). A mismatch refuses pairing before anything is sent. A pinned server ignores the host name, so editing the IP keeps the pairing. Contract shared with the server side: side-session note `tls-pin-contract.md`.
- **S14 — Done means.** "la app instala, empareja contra un arnés real con un token de `inaki users add <id> --qr`, lista servidores, agentes y sesiones, y chatea en sesión persistente y efímera con intermedios en vivo por SSE." No push in v1.

## Tasks

| ID | Specs | Route | Status | Commit |
|---|---|---|---|---|
| T1 | S1 (scaffold), S2 (all but the two SSE endpoints), S3 | inline | done | `fb23c15`, review fixes `add8c94` |
| T2 | S2 (`/v1/events`, `/v1/ephemeral/turn`), S5, S6 (SSE parser + reconnecting client) | inline | done | `ab33064` (events), `52168ad` (ephemeral) |
| T3 | S7, S8 (servers store, Keystore-wrapped secrets, Room+SQLCipher) | inline; independent verifier (risk item 2) | done | `e6f6d8a` (core), `b15a97d` (app) |
| T4a | S7, S15 (pairing code, TLS probe, SPKI pinning, pin stored per server) | inline; independent verifier (risk item 2) | done | `6d6aa32` (core) + the app pin storage commit |
| T4b | S1, S7, S14 (pairing + servers + sessions list UI, app wiring) | inline | done | `8084659` (core API thread), `9e3393a` (core sessions), `99f28ff`, `307a78a`, `84467da`, `4bbf58b`, `82a098d` (app) |
| T5 | S2, S4, S5 (persistent chat UI, delete dialog, W2 wiring, live events) | inline; independent verifier (risk item 4) | done | ce1af97, 7527dd4, 2613424, e6cdac5 |
| T6 | S6, S9 (ephemeral chat) | inline | done | 85377e9, 6efc6ef |
| T7a | S10 (offline queue: persistent outbox + WorkManager, ephemeral pending) | inline; independent verifier (risk item 1, migration v2→v3) | done | `0e6c449` |
| T7b | S11 (voice notes, hold to record, `voz` part) | inline | done | `0403d08` |
| T7c | S12 (share-sheet destination picker, attachments) | inline | done | pending commit |
| T7d | S13 (biometric lock, Ajustes toggle) | inline | pending | — |

## Log

- **L1 (2026-12-02, task from parent session, verbatim):** "Construir la app Android de Inaki en este repo (`~/Workspace/inaki-android`). Está vacío: solo hay `git init` en `main`, sin commits." Sources in authority order: server code @ `1abcdc1`, `diseno.md` §7/§8/§9/§11/§13, `requisitos.md` D-1..D-24, mockup. "Una primera tarea razonable: scaffold Gradle con version catalog, un cliente de red tipado contra `/v1` y sus tests contra un servidor falso (MockWebServer). Orden sugerido por el diseño: emparejamiento y lista primero, después chat persistente, después efímera, y al final compartir y offline." User rules: ask the branch name before creating one; show the commit message and wait for approval (conventional commits, no AI attribution); ask before push/merge.
- **L2:** Toolchain observed: Temurin JDK 21, Android SDK platforms 33–36, Gradle 9.7.0 (brew). Versions from Maven: AGP 9.5.3, Kotlin 2.5.0, OkHttp 5.5.1, kotlinx-serialization 1.13.0, coroutines 1.11.0, Compose BOM 2026.12.00.
- **L3 — Architecture decision:** two modules. `:core` is pure Kotlin/JVM (domain, `/v1` client, SSE parsing) so its tests run as plain JUnit against MockWebServer; `:app` is the Android/Compose shell (adapters: Room, Keystore, WorkManager, UI). JSON keys stay as the server sends them via `@SerialName`; Kotlin names are English.
- **L4 — T1 evidence.** RED: `./gradlew :core:test` → 28 tests, 28 failed (`TODO()` stubs). GREEN: 28/28 pass (`InakiApiTest` 22, `ServerAddressTest` 6). `./gradlew :app:assembleDebug :app:testDebugUnitTest` passes. Dependencies forced `compileSdk 37.2` (okhttp-android and Compose UI need it); AGP installed platforms 37.0 and 37.2 into the local SDK. Namespace/applicationId `dev.inaki.app` chosen as default. `.atl/` (Gentle AI skill registry, generated at session start) stays untracked. Risk: none (new repo; no shared code, data, security or contracts touched; tests cover every endpoint). Next: T2.
- **L5 (2026-12-02).** User: "Commit en main". T1 committed as `fb23c15` on `main`. HEAD was found pointing at an unborn `feat/android-app` (not created by this session); the branch was renamed to `main` as requested. Native review assess (base = empty tree, committed-only, `.atl/` excluded): risk high (`gradlew` executable mode and shell process), `review_due: true`; consent relayed to the user.
- **L6 (2026-12-02) — Native review of `fb23c15`.** User granted review (lenses risk, reliability). Result: approved, acknowledged, authority burned (lineage `review-e4a4e04ab6329b0d`). Advisory, non-blocking findings to address as follow-up: R1-001/R3-003 `url()` splits caller ids on `/` and resolves `..` (validate ids, keep one encoded segment); R3-001 `sendMultipart` with no parts throws `IllegalStateException` (breaks "never throws"); R3-002 a non-primitive `pendientes` throws in `errorOf`; R3-004 no test for a non-null `siguiente` cursor, and `downloadFile` test name promises a file name that is not returned; R1-002 cleartext `http://` LAN URLs (blocked by default at targetSdk 36; decide a policy before enabling); R1-003 add `distributionSha256Sum` to the wrapper. Reviewed boundary is now `fb23c15`.
- **L7 (2026-12-02) — Review follow-ups (T1-fix).** User: "Sí, corregilos". RED: 36 tests, 6 failed, reproducing `IllegalStateException` (empty multipart), `IllegalArgumentException` (object `pendientes`), unvalidated ids and missing file name. GREEN: 36/36. Fixes: every path argument is one `addPathSegment` and ids must match `^[A-Za-z0-9_-]{1,128}$` (server formats: hex session ids, `token_urlsafe` file ids, `eph_id`), else `422 solicitud_invalida` without a request (R1-001/R3-003); `sendMultipart` rejects no-parts and voice+files like the server (R3-001); non-primitive `pendientes` → `pending = null` (R3-002); non-null `siguiente` test and `DownloadedFile.fileName` from `Content-Disposition` incl. RFC 5987 (R3-004); wrapper `distributionSha256Sum` pinned to the official value, wrapper jar checked against the official sha256 (R1-003). Open: R1-002 cleartext policy for LAN `http://` servers, to decide with the servers screen (T3/T4). `./gradlew :core:test :app:assembleDebug :app:testDebugUnitTest` passes. Risk: none.
- **L8 (2026-12-02) — Server contract change announced by the server session** (branch `fix/android-follow-ups`, commit `b4ff189`, not yet on the server's `main`; verified in its `docs/canal-android.md`). Text sent to the app no longer carries server paths: message `content` (`message.created`, replay, `GET .../messages`), `turn.intermediate`, session titles and the ephemeral stream (`final`, `mensajes_nuevos`, `no_incorporados`, `turn.failed`) write a stored file as `file:<file_id>`, the same id `GET /v1/files/{file_id}` serves (e.g. `@photo foto.jpg (image/jpeg) at file:abc123`, `@analysis (for file:abc123): ...`). Ephemeral attachments have no file_id and appear as `file:<name on disk>` (`<hex>-<name>.<ext>`), not downloadable. `adjuntos` lists exactly that message's files (same bytes uploaded twice = two ids). A bg-N delivery to a deleted session now lands in the Bandeja history with a lost-session note. Impact: none on T1 (content is opaque); T5/T6 render `file:<id>` references as downloadable attachments and must not link ephemeral `file:` names.
- **L9 (2026-12-02).** User: "Sí, commitealo". Review fixes committed as `add8c94` on `main`. Native assess (base `fb23c15`, committed-only): risk medium, `review_due: false` (`under_budget`); not auto-reviewed, the reviewed boundary stays at `fb23c15` with `add8c94` pending. Next: T2.
- **L10 (2026-12-02) — T2.** User: "Sí, arrancá T2". RED: 64 tests, 28 failed (all new T2 tests on `TODO()` stubs). GREEN: 65/65 (one extra test added after a test-data bug: SSE `data:` must be one line, as the server writes compact JSON; the client already surfaced the truncated `final` as `Interrupted`). Built: `HttpErrors` (shared error mapping, extracted from `InakiApi`); `sse/openSse` over okhttp-sse with a 60 s read timeout (3 missed 20 s pings); `ServerEvents.parse` → typed `ServerEvent` (durable with `seq`, transient, `Resync`, `ServerRestarting`, `Unknown` never throws); `Backoff` (exponential, cap, jitter); `EventStream.updates(lastEventId)` reconnecting forever with `Last-Event-ID` = last durable seq, honours `Retry-After`, resets after a successful open, stops only on 401 (`Unauthorized`); `EphemeralTurns.send` (JSON `datos`, or multipart with `datos` + `files[]`/`voz`), events until a terminal `Final`/`Failed`/`Queued`/`Rejected`/`Interrupted`, never retried; `EphemeralIds` (128-bit base64url). `./gradlew :core:test :app:assembleDebug :app:testDebugUnitTest` passes. Size ~1050 authored lines (≈half tests), above the 400 heuristic: proposed as two commits (event stream; ephemeral turn). Risk: none (no stored data, auth logic unchanged: the same bearer header; tests cover each path).
- **L11 (2026-12-02).** User: "Sí, los dos". Events committed as `ab33064` (verified alone: `:core:test` green with the ephemeral files stashed); the ephemeral turn stream is the next commit, with this document.
- **L12 (2026-12-02).** Ephemeral committed as `52168ad`. Native assess, committed-only: `ab33064` and `52168ad` each medium, `review_due: false` (`under_budget`); the open slice `fb23c15..52168ad` is also medium / not due. Reviewed boundary stays `fb23c15`; `add8c94`, `ab33064` and `52168ad` pending until a high-risk commit or the user asks. Next: T3.
- **L13 (2026-12-02) — T3.** User: "Sí, arrancá T3". T3a (`:core`): `Server`, `ServerPairing`, ports `ServerRepository` and `TokenVault`, `ServerManager` (add/edit keeping pairing and token, pair with trimmed QR/pasted token storing the device token apart, refreshAgents from `/v1/me`, remove = token + local cascade). Token providers became `suspend () -> String?` (vault is suspend). RED 76/11 failed → GREEN 76/76. T3b (`:app`): `AesGcmCipher` (v1|iv|ct+tag, AAD, null on any auth failure), `KeystoreKey` (AES-256-GCM, non-exportable), `DataStoreTokenVault` (token encrypted with AAD = server id), `DatabaseKey` (32-byte SQLCipher passphrase wrapped by the Keystore key; lost wrap ⇒ new key and old DB dropped), Room `InakiDatabase` v1 (servers, agents, sessions; FK cascade; schema exported) opened through SQLCipher `SupportOpenHelperFactory`, `RoomServerRepository` (update never touches `lastEventId`). JVM RED 8/8 + 4/4 failed → GREEN 12/12 (Robolectric sdk 35). Instrumented on emulator API 35: 3/3 (key not exportable; DB file has no SQLite header; wrong passphrase cannot read) — integration checks, RED not observed. Risk: item 2 (device token storage and database encryption) ⇒ independent verifier before commit.
- **L14 (2026-12-02) — T3 verification.** Independent verifier (S7, S8): PASS on both, no blockers; 5 warnings fixed in one correction batch. (1) `DatabaseKey` now takes `dropDatabase` and runs it after the new wrapped key is written and fsynced but before it is renamed into place, so a process death can no longer leave a key that does not open the DB on disk; `InakiDatabase.key(context, file, cipher)` wires it; `open` hands SQLCipher a copy of the passphrase. (2) `AesGcmCipher.decrypt` returns null only on `AEADBadTagException`; a key that cannot be loaded throws, so a transient Keystore error never wipes the DB; `DataStoreTokenVault.get` reads such a failure as no token, without crashing. (3) Key file write is durable (`fd.sync()`). (4) Re-pairing as a different user calls the new `ServerRepository.clearAccountData` (drops cached sessions). (5) `pair` re-reads the row after the network call (removed ⇒ `NotFound`, nothing stored; concurrent edits kept) and edit/pair/remove are serialised per server with a `Mutex`. RED: 8 failed (one test hardened after passing for an incidental reason) → GREEN: core 82/82, app JVM 18/18. Instrumented tests extended with lost-key-drops-DB and FK cascade under SQLCipher. Deferred suggestions: version byte in the AAD when a v2 format exists; revoking the previous device token on re-pair; key file in `noBackupFilesDir` (T4 wiring).
- **L15 (2026-12-02).** User: "Sí, commitealos". T3 committed as `e6f6d8a` and `b15a97d`. Native assess on the open slice `fb23c15..b15a97d`, committed-only, escalated with item 2: risk high, `review_due: true`. User granted the review; lenses risk, resilience and reliability. Result: approved, acknowledged, authority burned (lineage `review-40097dfad7bd817f`). Reviewed boundary is now `b15a97d`.
- **L16 (2026-12-03) — T4 transport decision.** R1-002 (cleartext LAN) became a transport question. User: "la conexion entre el cliente android y el arnés se podría en algunos casos hacer directamente a través de internet si se conoce la dirección ip correcta. no quiero depender de certificados, esto es muy limitante. implementar un protocolo distinto a http con cifrado. el token de autorizacion podria utilizarse como clave de cifrado. qué opciones tengo ?". Options offered: self-signed TLS + pin, Noise with PSK, body-only encryption, VPN. User: "TLS autofirmado + pin". The first pin binding proposed (an HMAC of the registration token over the SPKI) was withdrawn: tokens are 40-bit `XXXX-XXXX` (`inaki/identity/domain/token.py`), so it can be brute-forced offline. User: "QR con token y huella". T4 split into T4a (transport, S15) and T4b (UI). The server side (certificate, CLI QR, peer-IP rate limit) is in the shared note `tls-pin-contract.md`, handed to the parent session.
- **L17 (2026-12-03) — T4a built.** `dev.inaki.core.tls`:
  - `Fingerprint`: SPKI SHA-256, base64url `pin`, grouped base32 `display`, constant-time equality.
  - `PairingCode`: a bare token, or `inaki://pair?token=…&pin=…`. A broken pin is refused, never ignored.
  - `Tls.probe`: CA-valid, self-signed (leaf key recorded by a trust manager that aborts the handshake, so nothing is sent) or unreachable. The TLS failure is searched in suppressed causes because OkHttp races IPv4 and IPv6.
  - `Tls.pinned`: accepts only the pinned key, whatever the host name.
  - `ServerAddress` rejects `http`. `ServerManager.pair` probes first. A CA-valid server pairs over plain TLS and ignores a QR pin, as behind the tunnel. A self-signed server needs the QR pin or a `confirmed` fingerprint (`ConfirmFingerprint`, `CertificateMismatch`, `InvalidCode`).
  - The pin is kept in `ServerPairing.certPin`. `httpClient(server)` is what every connection must use; a corrupt stored pin trusts nothing.
  - Room: `servers.certPin`. The v1 schema is edited in place because the app is unreleased.
  - RED: tls 13/13, then server manager and address 7 failed (one test hardened after passing by accident), Room 1 failed. GREEN: core 100/100, app JVM 18/18, `assembleDebug` OK.
  - Risk: item 2 (TLS trust decisions and where tokens are sent), so an independent verifier runs before commit.
- **L18 (2026-12-03) — T4a verification.** Independent verifier: S15 MET, S7 MET, no blockers. Fixed:
  - (W1) A 307/308 to `http://` would replay the pairing body in clear. `Tls.noRedirects` now refuses redirects for every client `ServerManager` makes, pinned ones included.
  - (S5) A scanner that upper-cases the scheme is accepted.
  - (S7) `Fingerprint.fromPin` is strict (43 base64url characters).
  - (S3) Pinned clients are cached per key, so connections are pooled.
  - Added tests: a corrupt stored pin trusts nothing; editing keeps the pin. RED 4 failed (plus one test-data bug fixed), GREEN core 105/105, app JVM 18/18, `assembleDebug` OK.
  - Carried to T4b: `EventStream` and `EphemeralTurns` must be built with `ServerManager.httpClient(server)`, with a wiring test (W2).
  - Not done: a CA-valid server ignores a QR pin without saying so (S8, by design for the tunnel).
- **L19 (2026-12-03).** User: "Sí, commitealos". T4a committed as `6d6aa32` (core) and `f9693b4` (app).
  - Native assess `b15a97d..f9693b4`, committed-only, escalated item 2: high, `review_due: true`. User granted the review; lenses risk, resilience and reliability.
  - Result: approved, acknowledged, authority burned (lineage `review-8745a65a1bcb9f78`). Reviewed boundary is now `f9693b4`.
  - Advisory, non-blocking findings:
    - R4-001/R3-003: any `SSLException` (e.g. a reset mid-handshake) sends the probe down the self-signed path, so a CA server such as the tunnel could get pinned to a rotating leaf key. Only certificate and host-name failures should.
    - R4-002: a pin mismatch after a key change looks like "unreachable"; it needs its own error so the UI can offer to pair again.
    - R3-001/R4-003: v1 schema edited in place breaks existing dev installs (clear data); needs a version bump or a release gate before any release.
    - R1-001: a CA-valid server silently ignores a QR pin (tunnel design).
    - R3-002: stored `http` rows have no migration path (none exist: unreleased).
    - R3-004: the upper-case comment overstates what is accepted.
- **L20 (2026-12-03) — T4a review follow-ups.** User: "Sí, corregilos".
  - R4-001/R3-003: `Tls.probe` takes the self-signed path only when the certificate or the host name was rejected (`CertificateException` / `SSLPeerUnverifiedException` anywhere in the cause or suppressed chain). A reset mid-handshake is `Unreachable`, so a CA server is never pinned by accident.
  - R4-002: the pinned trust manager throws a dedicated `KeyMismatchException`, and `Tls.isKeyMismatch(error)` tells "the server's key changed, pair again" apart from "unreachable". A corrupt stored pin reports it too. T4b uses it for the UI.
  - R3-004: comment narrowed, and a test pins down that a wholly upper-cased QR is refused.
  - RED 2 failed (the reset case reproduced the pinning of a CA key). GREEN core 107/107, app JVM 18/18, `assembleDebug` OK.
- **L21 (2026-12-03) — T4b: pairing, servers and sessions UI.** User: "sí" (start T4b).
  - Core: `SessionDirectory` refreshes agents and sessions per server and maps failures to `ServerStatus` (`KEY_CHANGED` from `Tls.isKeyMismatch`, `REVOKED` from `401 no_autenticado`).
  - App: `RoomSessionStore`, a `ServerHub` shared by the screens, plus `ServerFormViewModel` (add, edit, pair, fingerprint confirmation, check, remove) and `SessionsViewModel`.
  - Screens from the mockup: Welcome, Sessions with Inbox, filters, search and the new-session sheet, Servers, and Edit server. `AppGraph` opens the database off the main thread, with the key file in `noBackupFilesDir`.
  - QR scanning uses Google's code scanner (`play-services-code-scanner`), so the app needs no camera permission. Strings are English in `values/` and Spanish in `values-es/`.
  - Emulator bug: `InakiApi` read response bodies on the caller's thread, and Android killed the app with `NetworkOnMainThreadException` after a `401` on pair. The fix is an injectable IO dispatcher. My first guess that the SSE streams had the same bug was wrong: okhttp-sse reads on OkHttp's threads. Their guard tests stay as regression tests.
  - Emulator fixes:
    - After pairing, the status resets to "checking" instead of keeping the old "key changed".
    - The token field has no autocorrect.
    - "Pair again" opens the token field.
    - The chat placeholder shows a title fallback.
    - The empty state asks to pair when nothing is paired.
  - Checked on the emulator against a local self-signed stand-in of `/v1` (scratchpad, not the real harness):
    - Welcome, then pasting a lower-case token: the dialog showed `KWE3-KBQA-5NVZ-C7OZ`, the same value openssl computes for the certificate.
    - After confirming: pair `200`, then `/v1/me` and `/v1/sessions` over the pinned connection. The list matched the mockup and a new session was created.
    - After regenerating the server key: "Key changed", and no request reached the server.
    - "It doesn't match": nothing was sent.
    - Pairing again with the new key: connected.
    - The scanner opens and can be cancelled.
    - The Spanish locale renders.
  - Not verified:
    - Pairing with a real harness: the server does not serve TLS yet (`tls-pin-contract.md`).
    - Decoding a real QR.
    - The CA-trusted path on a device.
  - Tests:
    - RED: 3 store tests, 17 list and form tests, 7 hub and sessions tests, 1 re-pair test, and 1 caller-thread test (4 written).
    - GREEN: core 118/118, app JVM 46/46, instrumented 5/5, `assembleDebug` OK.
  - Follow-ups:
    - W2 (the `EventStream` and `EphemeralTurns` wiring through `ServerManager.httpClient`) moves to T5.
    - SQLCipher derives the key with PBKDF2: a warm start shows the screen at about 1.5 s on the emulator. Passing a raw key would skip the derivation.
  - Risk: item 4 (`InakiApi` now reads bodies on an IO dispatcher) and item 5 (new dependencies: navigation-compose, the code scanner, lifecycle-compose, material-icons-core).
- **L22 (2026-12-03) — T4b committed and verified.** User: "commitea así".
  - Commits: `8084659`, `9e3393a`, `99f28ff`, `307a78a`, `84467da`, `4bbf58b`, `82a098d`. Each intermediate commit compiles (`:core:compileTestKotlin :app:compileDebugUnitTestKotlin`, offline).
  - RDD: assess on `f9693b4..82a098d` (excluding the untracked `.atl/`) returned medium / `under_budget`, so no review was due. The reviewed boundary stays at `f9693b4`.
  - Independent verifier (risk items 4 and 5): no blockers.
    - S1: met.
    - S7 and S15: met for the T4b scope.
    - S14: partly in range.
    - Threading and new dependencies: ok.
    - Unverified, as before: the real harness, a real QR, and the CA path.
  - Advisories:
    1. A refresh started before `ServerHub.paired(id)` that finishes after it writes its stale status back. There is no per-id generation check. The verifier's probe reproduces it (expected ONLINE, got KEY_CHANGED).
    2. `overallStatus` returns CONNECTED when any server is ONLINE, so the chip hides a second server that is KEY_CHANGED or REVOKED. To be checked against the mockup.
  - The verifier's probes (`VerifyStatusProbeTest`, `VerifyFlowProbeTest`) are kept in the scratchpad and not added yet.
- **L23 (2026-12-03) — Fix advisory 1: overlapping refreshes.** User: "sí, dale, arregla la carrera del refresh".
  - `ServerHub` tags each refresh with a per-server round. A result is recorded only while its round is still the latest, and `paired` starts a new round with the status cleared.
  - The verifier's probes were added to the existing tests:
    - `ServerHubTest`: the race. RED: expected ONLINE, got KEY_CHANGED.
    - `ServerFormViewModelTest`: after a rejected fingerprint, confirming does nothing and saving asks again.
    - `SessionDirectoryTest`: a 401 on sessions after a good `me` reads as revoked; other 401, 403 and 5xx errors read as offline. These two already passed and now pin the behaviour.
  - GREEN: core 120/120, app JVM 48/48, `assembleDebug` OK.
  - Recheck: the verifier's own probe, now passing in the suite.
  - Advisory 2 (the overall chip) is still open, to be checked against the mockup.
  - Risk: item 4 (async ordering of refresh results).
- **L24 (2026-12-03) — Advisory 2: the overall chip.** User: "cierra lo del chip y luego continua T5".
  - The mockup's Main header reads "Conectado" while Servidores shows Casa connected and "Pi del salón" offline. So a server being offline does not change the chip. The mockup says nothing about a server that needs the person.
  - Decision: ATTENTION (key changed or revoked) now outranks CONNECTED.
  - RED: expected ATTENTION, got CONNECTED. GREEN: app JVM suite passes.
  - Risk: none.
- **L25 (2026-12-03) — T5: persistent chat, live events and delete.** User: "cierra lo del chip y luego continua T5".
  - Core:
    - W2 is done: `ServerManager.events` and `ServerManager.ephemeral` build their clients from the server's own (pinned) client and send the device token. The event stream gets a 60 s read timeout, above the server's 20 s heartbeat. Ephemeral turns get 10 min, since their stream has no heartbeat.
    - `LiveEvents` follows one stream per paired server, resuming from the stored `Last-Event-ID`.
      - It applies session events to the cache: created, updated, deleted, unread, and working from `turn.started` / `turn.finished` / `turn.failed`.
      - A `resync` reloads that server's sessions.
      - It stores each durable seq after applying the event.
      - It restarts a server's stream when the address or the pairing changes, but not on a rename, and stops following a removed server.
      - It passes every update on.
    - `SessionDirectory.statusOf(StreamUpdate)` maps the stream to the server status, which `ServerHub.observed` records as newer than any refresh in flight.
  - App:
    - `ChatViewModel` behind a `ChatSource` seam (`LiveChatSource` over the API and `LiveEvents`).
      - History is oldest first, without `tool` / `tool_result` / `system` rows or empty assistant tool-call rows. Older pages load on demand.
      - A sent message shows at once and is matched to the server's echo, so it is not duplicated. When sending fails, the text goes back to the draft.
      - `encolado` or `inflight.ack` shows "Lo incorporo a lo que estoy haciendo".
      - The live turn card shows the clock, thinking, the latest intermediate and the tools.
      - `turn.failed` is shown with its error class. "Stop" calls cancel.
      - Reads are marked with the durable seq.
      - Delete follows S4: confirm, then on `409 sin_consolidar` "Aprender y borrar · Borrar sin aprender · Cancelar". `turno_en_curso`, `consolidacion_fallida` and `sesion_borrandose` each have their own message. A session deleted on another device closes the chat.
    - A small Markdown renderer for answers: bold, italic, code, bullets, headings.
    - Strings are in English and Spanish, with the Spanish delete copy taken from the mockup.
    - The streams run only while the app is in the foreground (`repeatOnLifecycle(STARTED)`).
  - Emulator, against the scratchpad stand-in, extended with SSE, messages, turns, read, cancel and delete:
    - The stream opened over the pinned TLS. The list shows "Connected".
    - The history hid the tool trail and rendered the Markdown.
    - Sending "yerba" showed the bubble, then a live "Thinking · 0:04" card with the intermediate and `shopping_list · running`, then the answer, with no duplicated user message.
    - A second message during the turn showed the taken-in note.
    - Delete got `409` (14 pending), then "Learn and delete" sent `consolidar=si`. The app went back to the list and the session disappeared via `session.deleted`.
    - Going to the background and back resumed with `Last-Event-ID 113`.
    - Opening the inbox marked it read, and the badge went to 0.
    - Spanish renders.
  - Bugs found on the emulator and fixed:
    - Messages stuck to the top: `spacedBy` needs `Alignment.Bottom` in a reversed list.
    - The untitled inbox read "New session": it now falls back to "Inbox".
  - Not verified:
    - The real harness (still no TLS).
    - Stop/cancel on a real turn: the stand-in only drops the turn.
    - The "Inbox" fallback title on screen: the stand-in auto-titles the inbox, so this is build-only evidence.
  - Advisories:
    - A session opened with unread messages before this install has seen any durable event cannot be marked read: there is no seq yet.
    - `session.updated` carries no `trabajando`, so an upsert resets `working` to false. This only matters if a rename happens mid-turn.
  - Tests:
    - RED, then GREEN: W2 wiring (3), `LiveEvents` (8), stream status (1), Room store (1), `ServerHub.observed` (1, written together with the code), `ChatViewModel` (25), `LiveChatSource` (3), Markdown (3).
    - Suites: core 132/132, app JVM 82/82, `assembleDebug` OK.
  - Risk: item 4 (one coroutine per server stream, event ordering, `Last-Event-ID` persisted after apply).

- **L26 (2026-12-03) — T5 independent verifier (risk item 4).**
  - S2, S4, S5 and S7 met.
  - Blocker B1, fixed: one server's failing apply killed `run()`, which also stopped every other server's stream. Now only that server stops until the next `run()`, and its seq is not persisted.
  - Advisories fixed, each with a RED test observed first:
    - A4: a re-pair resumed from the old `Last-Event-ID`. `LiveEvents` now starts a re-paired stream from null, and `ServerManager.pair` clears the seq before updating the pairing.
    - A1: a resync duplicated a pending message.
    - A2: the first page dropped a live message.
    - A3: a null-id echo after a page that already had the message was duplicated.
    - A7: a 404 `sesion_no_encontrada` on delete now closes the chat.
  - Advisories left open:
    - A5: SharedFlow backpressure with a slow chat consumer. Recovery by `Last-Event-ID` covers it.
    - A6: a successful delete leaves the cache entry until `session.deleted` arrives.
    - A8: `session.updated` resets `working`.
    - Known heuristic: text matching can merge two identical user texts until the next reload.
  - Tests: `LiveEventsRecoveryTest` (4) and `ChatViewModelMergeTest` (5).
  - Suites: core 136/136, app JVM 87/87, `assembleDebug` OK.
  - Verifier scratch removed.
- **L27 (2026-12-03) — RDD review of 7527dd4 (live events), lenses resilience + reliability.**
  - Approved and acknowledged (lineage `review-ac5fa3977705205b`). The range from f9693b4 exceeded the lens budget, so only the high-risk commit was reviewed. The other T4b/T5 commits stay medium/under_budget.
  - Non-blocking findings:
    - R4: a server whose apply failed stops silently. Its entry stays in `following`, it is not retried until the next `run()`, and no Disconnected is emitted, so the chip keeps ONLINE.
    - R4/R3: SharedFlow backpressure (= A5).
    - R3: a re-pair through an unpaired state reads the stored seq; `pair` now clears it before the update.
  - Candidate follow-up: drop the failed entry so it is retried, and emit Disconnected.
- **L28 (2026-12-03) — Fix for R4 silent stream death.** User: "Sí, arreglalo".
  - A server whose event cannot be applied now emits `Disconnected(30 s, null)`. The chip shows it OFFLINE through `statusOf`.
  - It is followed again after `LiveEvents.RETRY_AFTER_FAILURE_MILLIS` from the last applied seq, so the failed event is replayed. Reading the stored seq is inside the guarded block.
  - RED observed first: the test did not compile, missing the constant.
  - Test: `a server whose apply failed reports it and is followed again from the applied seq`.
  - Suites: core 137/137, app 87/87, `assembleDebug` OK.
  - Risk: item 4 (async retry loop per server). Covered by the deterministic virtual-time test; no separate verifier, since the change is narrow and already inside the reviewed unit's scope.
- **L29 (2026-12-03) — T6 ephemeral chat.** User: "ok, dale al t6".
  - **Store:** `EphemeralStore` in core and `RoomEphemeralStore` in app.
    - Room v1→v2 adds the `ephemerals` and `ephemeral_messages` tables (additive migration `ADD_EPHEMERALS`, schema `2.json`), with FK cascade from servers.
    - `clearAccountData` also drops the ephemerals.
  - **Chat:** `EphemeralChatViewModel` sends the last 500 history messages with `estado`.
    - Only a `final` is persisted.
    - Failed, rejected, interrupted or stopped turns put the text and `no_incorporados` back into the composer.
    - `inflight.ack` marks joined messages.
    - Close forgets the ephemeral locally first, then calls DELETE; a 404 is ignored.
  - **Screen:** `EphemeralChatScreen` follows the mockup's Efimera artboard (dark amber theme).
  - **Sessions list and new-session sheet:** an "Efímeras · solo en este dispositivo" section, and a Tipo radio in the new-session sheet.
  - **Cold-start fix:** `InakiDatabase.open` now uses `JournalMode.TRUNCATE`.
    - Every SQLCipher connection re-derives the key, about 30 s on the memory-starved emulator, and WAL opened up to 3 reader connections, so the list took more than 90 s.
    - It is now one keying (logcat) and the list in 28 s.
    - Pre-existing since T1, but more visible with the extra `observe` query.
  - **Tests** (suites: core 137/137, app 109/109, `assembleDebug` OK):
    - `RoomEphemeralStoreTest` (4), `InakiDatabaseMigrationTest` (1), `EphemeralChatViewModelTest` (11), `LiveEphemeralSourceTest` (3), plus additions in `SessionListTest` and `SessionsViewModelTest`.
    - RED was NOT observed for `EphemeralChatViewModelTest` before implementing: the tests were written first, but not run red.
    - The journal-mode change has no unit test, because Robolectric cannot load sqlcipher; the emulator logcat is the evidence.
  - **Emulator** (fake harness):
    - The migration preserved the pairing and sessions.
    - Turn with live intermediate/tool output, a joined second message, the final title, the second turn carrying history 3 and `estado`.
    - After force-stop, the ephemeral and its history are still there.
    - Stop restores "corto" to the composer and keeps nothing.
    - Cerrar removes the row and sends DELETE (404 ignored).
  - Risk: item 1 (Room migration v1→v2 on the encrypted DB; journal-mode change on existing files). This needs an independent verifier.
- **L30 (2026-12-03) — T6 independent verifier.** Verdicts: S9 pass, migration schema pass (DDL identical to `2.json`), S6 partial.
  - **B1 fixed:** on `turn.failed`, a joined message the agent had already taken is in neither the screen nor `no_incorporados`. Every resolved text now goes back to the composer, deduplicated against `no_incorporados`.
    - RED observed first, then GREEN.
    - Test: `a failed turn returns every joined message, not only the first`.
    - App suite 110/110.
  - **WAL→TRUNCATE checked on a real file:** the emulator is not low-RAM (`ro.config.low_ram` unset), so v1 ran in WAL (jdb showed non-primary connections).
    - After the switch, `databases/` holds only `inaki.db`, with no `-wal`/`-shm` left.
    - Pairing, sessions and ephemeral history survived.
  - **Non-blocking, left as follow-ups:**
    - N1: `takeLast(500)` can start on an orphan tool result.
    - N2: there is no client hint at the 2 MB / 422 `historial_demasiado_grande` limit.
    - N3: `appendTurn` is unguarded inside the collector.
- **L31 (2026-12-03) — T6 committed.** User: "Sí, commitealo".
  - **85377e9** (database unit): compiles standalone, checked in a scratch worktree.
    - RDD assess: medium / under_budget, escalated to item 1 (migration).
    - Review lineage `review-16fa69602b718ce4` with the risk and reliability lenses; consent pending.
  - **6efc6ef** (UI unit): RDD assess medium / under_budget, so it is not auto-reviewed.
- **L32 (2026-12-03) — RDD review of 85377e9.** User consent: "granted".
  - Lineage `review-16fa69602b718ce4`, lenses risk and reliability: approved, acknowledged, authority burned.
  - Four non-blocking advisory findings, none of which opens a correction. They are follow-ups; the review output only gives their locations:
    - R1-001 / R3-003 at `RoomServerRepository.kt:57-60` (clearAccountData);
    - R3-001 at `Daos.kt:132-136` (`appendTurn`; likely an FK failure if the ephemeral was deleted mid-final);
    - R3-002 at `InakiDatabase.kt:70` (TRUNCATE journal mode has no unit test).
- **L33 (2026-12-03) — T7 started.** User: "Sí, dale al T7".
  - T7 is split into four units, each with its own commit: T7a offline, T7b voice, T7c share, T7d biometric.
  - The units are not parallel-safe: they share the composer, the navigation and the dependencies, so they run inline and in order.
  - **T7a design** (sources: RF-M2 "queda en cola en el dispositivo, marcado como pendiente, y se envía solo al reconectar. El usuario puede cancelarlo mientras tanto", diseño §13 "WorkManager con restricción de red", and the mockup Efimera "Pendiente · se enviará al reconectar · Cancelar"):
    - **Persistent sessions.** A send that fails with a network error goes to an `outbox` table in the encrypted DB (Room v3, additive migration). It does not go into WorkManager's unencrypted DB, which receives only the trigger.
    - **Worker.** A `CoroutineWorker` with a CONNECTED constraint drains the outbox in order. A network error, 429 or 5xx means retry. Any other HTTP error marks the message failed with its error class, and the person can still cancel it.
    - **Ephemeral sessions.** The turn needs its live stream, so a network-failed message stays pending in the open chat and is retried when connectivity returns.
  - **Assumption:** the queue holds text only. Voice and attachments without a network fail visibly (RF-M2 speaks of "un mensaje escrito").
  - Dependencies: work-runtime-ktx 2.12.0 and biometric 1.4.0 (current releases on Google Maven).
- **L34 (2026-12-03) — T7a implemented.**
  - **Core:** `Outbox` and `QueuedMessage` in `core/outbox`. `OutboxSender.drain()` gives each server its own queue:
    - Ok removes the message;
    - a network error, 429 or 5xx blocks that server and means RETRY;
    - any other HTTP error marks the message failed with its class.
  - **App storage:** `outbox` table in Room v3 (additive `ADD_OUTBOX`; DDL identical to `3.json`), with FK cascade from servers. `clearAccountData` also drops the outbox.
  - **Worker:** `OutboxWorker` (CoroutineWorker, CONNECTED constraint, exponential backoff 30 s, unique work `APPEND_OR_REPLACE` so a running drain is never cut).
    - `InakiApplication` is the `Configuration.Provider`, with on-demand WorkManager; the manifest removes the startup initializer.
    - It schedules the outbox on `onCreate`, for queues left by a killed process.
  - **Persistent chat:** a NetworkError send goes to the queue. Queued messages show "Pendiente · se enviará al reconectar" with "Cancelar", or "No se pudo enviar (clase)" when failed.
  - **Ephemeral chat:** `Interrupted(NetworkError)` keeps the texts as in-memory `queued`, resent in order when `online` turns true. Resending is safe because the server keeps nothing of an ephemeral.
    - `onlineFlow` uses the default-network callback.
    - Bug found on the emulator and fixed: `onLost` read `activeNetwork`, still the lost network, so `false` was never emitted.
  - **Tests** (RED observed first for each; suites core 142/142, app 122/122, `assembleDebug` OK):
    - OutboxSenderTest (5), RoomOutboxTest (4), OutboxWorkerTest (2);
    - ChatViewModelTest (+2 new; the refused-send test now uses an HTTP 409 because a network error queues);
    - EphemeralChatViewModelTest (+3), LiveChatSourceTest (+1), migration test extended to v3.
  - **Emulator** (airplane mode, fake harness):
    - v2→v3 migration kept the pairing, sessions and ephemerals.
    - A persistent message shows pending.
    - Process killed (`am kill`) and airplane mode off: WorkManager started the process and the POST was sent within 26 s. Reopening shows the message and the answer, with no pending left.
    - An ephemeral message shows pending; with the network back it was resent within 8 s, and the final came with its title.
  - **Ephemeral queue limit:** the queue is in memory only, so a process death loses an ephemeral pending message. Accepted per the T7a assumption.
  - Risk: item 1 (migration v2→v3) and item 4 (async queue / WorkManager). This needs an independent verifier.
- **L35 (2026-12-03) — T7a independent verifier.**
  - Verdicts: S8 met, S7 met, migration v2→v3 met (DDL identical to `3.json`), S10 partial. Three item-4 blockers were fixed in one batch, each with RED observed first:
    - **B1, cancel during an earlier send was ignored.** `drain` now reads `waiting()` again before each send. Test: `a message cancelled during an earlier send is not sent`.
    - **B2, an ephemeral pending message was stranded while online.** A network-failed message is now retried after `RETRY_MILLIS` (15 s) when the device is online, as well as on an offline→online change. Test: `a pending message is retried later while the device stays online`.
    - **B3, per-session order.** While the session has waiting messages, a new one is queued behind them instead of being sent directly. Test: `a message written while others wait is queued behind them`.
  - Also fixed: an exception in the worker (the DB not opening yet) now returns `retry`, not `failure`.
  - Suites: core 143/143, app 124/124, `assembleDebug` OK.
  - **Non-blocking, left as follow-ups:**
    - a 401 marks the message failed forever (the only action is to cancel);
    - backoff can reach 5 h while a server stays down;
    - the send is at-least-once, with no idempotency key on the server;
    - `Retry-After` is ignored;
    - a wifi→cellular handoff may emit only `onAvailable` (not checked on a device).
- **L36 (2026-12-04) — T7a committed and reviewed.** User: "Sí, commitealo", then "granted".
  - Commit `0e6c449`. RDD assess medium / under_budget, escalated to item 1 because of the v2→v3 migration and the async queue.
  - Reviewed from a scratch worktree, lineage `review-8c7924b07434c608`, lenses risk, resilience and reliability: approved, acknowledged, authority burned.
  - Ten non-blocking advisories; the output gives locations only. They are follow-ups:
    - `ChatViewModel.kt:163-167`, flagged by R1, R3 and R4: the NetworkError→queue path. A lost response re-sends (at-least-once), and the window before `queue` is lost if the scope is cancelled.
    - `ChatViewModel.kt:147` (R3);
    - `EphemeralChatViewModel.kt:101-103` and `210-216` (R1, R3, R4: online collector and the retry timer);
    - `Connectivity.kt:19-27` (R3: handoff and validation);
    - `OutboxWorker.kt:28-31` (R3, the runCatching retry);
    - `OutboxWorker.kt:45-50` (R4: `APPEND_OR_REPLACE` behind a long backoff).
- **L37 (2026-12-04) — T7b implemented (S11 voice).**
  - Server contract read from `media.py`, `efimeros.py` and `config.py`.
    - Persistent: the `voz` part always leaves the `@audio … at file:<id>` block in the history. Without a transcription the answer is `depositado` + `aviso` (`voz_deshabilitada`, `audio_demasiado_grande`, `transcripcion_fallida`).
    - Ephemeral: the same classes come back as 422 before the stream.
  - **Gap in the server contract:** `config.py` says "Con ``False`` la app no debe ofrecer grabar audio", but `/v1/me` and `/v1/agents` only give the agent's id, name and description, never `voice_enabled`. So the app always offers the mic, and `voz_deshabilitada` shows as "%1$s no acepta notas de voz." Follow-up for the server: expose the flag per agent.
  - Core: `MessageBody.parse` turns a user message's `@<type> … at file:<id>` lines into what is shown.
    - Its `@transcription:` and `@caption:` lines count only after an attachment line, so text the person typed is left alone.
  - App, persistent: `ChatSource.sendVoice` calls `sendMultipart(voice=…)`; `ChatViewModel.sendVoice` adds a pending voice bubble.
    - The server's copy confirms the bubble, matched on text and voice.
    - A warning becomes `ChatProblem.VoiceNotTranscribed`.
    - A network or HTTP error drops the bubble with `SendFailed`.
  - App, ephemeral: the source's `send(turn, voice)` sends the note as a turn of its own.
    - A 422 with a voice class becomes `VoiceNotTranscribed`.
    - A network cut reports `SendFailed` and does not queue an empty text.
  - **Decision:** voice notes do not join the offline queue. The recording lives in the cache only while it is being made, so nothing audio stays on the device. Assumption: the user re-records.
  - UI:
    - `VoiceRecorder` records AAC/MPEG-4 at 44.1 kHz, 64 kbps.
    - Presses under 600 ms are taps and show "Mantené pulsado…".
    - `VoiceButton` replaces send when the draft is empty and no turn runs. Holding it shows "Grabando… soltá para enviar"; the first press asks for `RECORD_AUDIO`.
    - The bubble shows "Nota de voz" with the transcription in italics, and hides the audio chip.
    - The mic icon is drawn locally from Material's path, so the extended icons dependency is not needed.
  - Tests:
    - `MessageBodyTest` (4);
    - `ChatViewModelTest` +4; `EphemeralChatViewModelTest` +3; `LiveChatSourceTest` adds a `sendVoice` assertion.
    - Suites: core 147/147, app 131/131.
  - Emulator, fake harness extended with multipart `voz`:
    - persistent 29 KB note: POSTed as `voice.m4a audio/mp4`, a valid ISO MP4, and shown with its transcription;
    - a short note: `depositado` + `transcripcion_fallida`, snackbar plus a "Nota de voz" bubble with no transcription;
    - ephemeral: a turn with `voz` and a final showing the transcription, and a 422 showing the snackbar.
    - Not checked: the permission dialog, because it was granted with `pm grant`.
  - Not done, follow-ups:
    - audio playback in the bubble (CA-9 "la burbuja muestra el audio": only the marker and transcription are shown);
    - slide to cancel.
  - Risk: none of items 1–6 judged; the change adds a send path and does not change shared helpers beyond the bubble matching, which is covered by the existing echo tests.
- **L38 (2026-12-04) — T7b committed.** User: "Sí, commitealo". Commit `0403d08`.
  - RDD assess: medium / `under_budget`, so no review. The commit stays pending until a high-risk commit or the user asks for a review.
  - Next: T7c (S12 share sheet).
- **L39 (2026-12-04) — T7c implemented (S12 share sheet).**
  - Inaki receives `SEND` / `SEND_MULTIPLE` (`*/*`). `SharedIntents.sharedContent` reads the streams, the name and size (OpenableColumns) and `EXTRA_TEXT`.
  - `ShareScreen` follows the mockup:
    - a card for the shared files and the too-large warning;
    - an optional comment;
    - "Enviar a" with the inbox, persistent and ephemeral sessions, plus "+ Nueva persistente / efímera". New sessions are created only at send time.
  - The chosen chat takes a one-shot `Handoff` (`ShareHandoffs`) and calls `sendShared(text, uploads)`:
    - files are streamed from their content URI with no copy on the device;
    - an unreadable URI becomes an IOException;
    - the 50 MB limit is checked on the client;
    - a share carrying files is never queued offline: the failure is reported and the text returns to the draft;
    - a text-only share goes through the normal text path.
  - Bugs found on the emulator, each reproduced with a RED test where one is runnable:
    - an ephemeral share handed over before the chat loaded was dropped; it now waits for `loaded`;
    - a provider's SecurityException in `writeTo` crashed the app;
    - BACK on the share screen left the share pending; it now closes the share.
  - Emulator checks, sharing from Photos with a real grant, against the fake harness:
    - ephemeral destination with the comment "para la cena": `POST /v1/ephemeral/turn` carried `IMG_2041.png` (25729 B); the bubble showed the attachment and the comment, and the turn streamed;
    - persistent destination: a chunked body was POSTed (202), and the bubble was confirmed by the server's copy.
  - **Unresolved:** the share activity once closed itself right after the keyboard opened. It did not repeat in two later runs.
  - Follow-ups:
    - uploads are chunked, so the server cannot know the size up front;
    - the server does not expose `voice_enabled`;
    - no playback in the voice bubble;
    - no slide to cancel a recording;
    - the `RECORD_AUDIO` permission dialog was not exercised (granted with `pm grant`);
    - media are not queued offline.
  - Risk: none of items 1–6. The change adds new send paths, and `ChatViewModel.send` now delegates to `sendText` with the same behavior, which the existing tests cover.
