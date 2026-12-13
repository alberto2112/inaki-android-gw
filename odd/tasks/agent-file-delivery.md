# Agent file delivery (server tool + app media)

Objective: the agent can send files to the user through the gateway; the app caches them on disk with a size cap, shows images inline and full screen, plays audio in the background, and opens other files with the system app.
Branches: server `inaki` worktree branch from `main`; app worktree branch from `main`. Delivery strategy: `ask-on-risk`. Test runners: server `pytest` (repo `/Users/alberto/Workspace/python/IA/inaki`); app `./gradlew :core:test :app:testDebugUnitTest`.
Orchestrated from the main checkout session; work done by nested Sonnet sessions (L5).

## Specs

Server (`/Users/alberto/Workspace/python/IA/inaki`, channel `inaki/channels/gateway/`):

- **S1 — LLM tool to send files.** User (L1): "confirmar o implementar herramientas necesarias que el arnés debe exponer al llm para facilitarle el envío de ficheros." Design agreed: one channel-agnostic tool `send_file` that sends to the chat of the current turn through the channel's `IChannelOutbound` (from `ChannelOutboundRegistry`, keyed by `ctx.channel_type`), checking `capabilities()` for the requested kind. Parameters mirror `send_to_telegram`: `content_type` (`photo|audio|video|file|album`), `filename` (path, or list for `album`), optional `caption`. Same path resolution and containment as `send_to_telegram`, same `record_history = not tool_calls_persisted` rule, same `ToolResult` error shape with `retryable`. For the gateway the destination is `ctx.reply_to` (`"<user>/<session>"`), never the bare session id. Registered for agents that have the gateway and/or Telegram channel. `send_to_telegram` keeps working unchanged for existing agents (no break of a consumed tool name).
- **S2 — Ephemeral sessions out of scope.** User (L3): "Fuera por ahora". `send_file` called from an ephemeral gateway turn fails with a clear, non-retryable error; nothing is delivered.
- **S3 — Size cap.** A configurable limit for agent → user files, default 50 MB (same as `max_upload_mb`). Over the cap: non-retryable error naming the limit; nothing is delivered.
- **S4 — Media metadata on `adjuntos`.** Optional keys added to each attachment JSON (REST history and SSE `message.created`): `ancho`, `alto` (integers, pixels, after EXIF orientation) for images; `duracion_ms` (integer) for audio/video only when obtainable without a new dependency. Absent when unknown. Computed when the `ficheros` row is created (agent deliveries and user uploads). Existing keys unchanged. Persisted in `gateway.db` with a migration that keeps existing rows (columns nullable).

App (`/Users/alberto/Workspace/inaki-android`):

- **S5 — Download cache.** User (L1): "Gestion de caché: implementar un gestor de caché configurable desde el screen de configuración. El gestor asegurará en la medida de lo posible que el peso de todos los ficheros descargados a caché no sobrepasen el umbral configurado: 2GB, 5GB, 10GB, ilimitado. Tal cual lo hace Telegram." User (L2): cache stored "En claro" (plaintext; this relaxes S8 of `inaki-android-app.md` for downloaded media only — update that comment/spec). Design: files streamed (not buffered in memory) to `cacheDir/media/`, keyed by `(serverId, fileId)`; least-recently-used eviction above the limit, never evicting a file in use (playing / open in viewer); Settings shows the limit choice (2 GB / 5 GB / 10 GB / Unlimited), current usage and a "Clear cache" action. Ephemeral sessions unchanged (S2).
- **S6 — Images.** User (L1): "Implementar visualizador de imagenes a pantalla completa con navegador. El navegador permite ver las imagenes de esa sesion. las imagenes se visualizan en el chat. en el chat se limitará el tamaño de la imagen adjuntada a un máximo de 1/2 del alto del viewport." Design: inline image height ≤ ½ viewport height, space reserved from `ancho`/`alto` when present (no layout jump); tap opens a full-screen viewer with a horizontal pager over the images of that session, pinch zoom.
- **S7 — Audio player.** User (L1): "implementar reproductor de audio. por el momento sólo reproducirá el audio de la pista en cuestion, y deberá permitir la reproducción del audio en segundo plano, sin pisar nuevos eventos del sistema como las llamadas telefónicas o nuevos streams (podrá pisar los sonidos de las notificaciones)." Design: Media3 ExoPlayer in a `MediaSessionService` (`foregroundServiceType="mediaPlayback"`), audio focus handled (pauses on call / other stream, ducks for notifications), pauses when headphones disconnect; plays only the chosen track.
- **S8 — Playback notification.** User (L4): "al reproducir un audio debe aparecer una notificación. en la notificación debe aparecer el control para pausar o reanudar". Design: Media3 media notification restricted to play/pause (no previous/next); title = file name, subtitle = session title or agent; tap opens that chat; removed when the track ends.
- **S9 — Other documents.** User (L1): "la apertura de otros documentos se hará a través de las aplicaciones por defecto en el sistema." Design: `ACTION_VIEW` with a `FileProvider` URI of the cached file (add the cache path to `file_paths.xml`), `FLAG_GRANT_READ_URI_PERMISSION`; a clear message when no app can open it. Existing "save to device" stays. Video keeps its current inline playback (reading from the cache instead of memory).

## Tasks

| ID | Specs | Repo | Route | Status | Commit / evidence |
|---|---|---|---|---|---|
| T1 | S1, S2, S3 | server | session `server` (Sonnet) | done | `c8e2510`, `7845abc` merged to server `main` (ff) |
| T2 | S4 | server | session `server` (Sonnet); Risk item 1 (gateway.db migration) → independent verifier | done | `adebace`, `8d833e1`; `duracion_ms` skipped (no dependency) |
| T3 | S5 (+ DTO fields of S4) | app | session `app` (Sonnet) | done | `e8d7453`, `bf93f9a`; merged to `main` (ff, by user) |
| T4 | S6 | app | session `app` (Sonnet); Risk item 5 (new deps) | done | `daba3db`, `497fcd9` |
| T5 | S7, S8 | app | session `app` (Sonnet); Risk item 5 (new deps, manifest service) | done | `91983a8`, `b0b8316`, `13c0b6e`, `8a3b95a` |
| T6 | S9 | app | session `app` (Sonnet) | done | `3eb718d`, `7cec81c` (S8 note) |

Route evidence: server and app are disjoint repositories → parallel writer sessions (user asked, L5). App tasks share `Attachments.kt`/`ChatScreen.kt`, so they run sequentially in one session.

## Log

- **L1 (2026-12-13, user, verbatim):** "vamos a diseñar algo juntos: quiero que el arnés tenga capacidad de enviar ficheros a través del gateway. esto implica cambios del lado del servidor (quizás) y del lado de la aplicacion.

cambios del servidor: 

* confirmar implementacion en el gateway del mecanismo de envio de ficheros.
* confirmar o implementar herramientas necesarias que el arnés debe exponer al llm para facilitarle el envío de ficheros.


cambios de la app: 

* Gestion de caché: implementar un gestor de caché configurable desde el screen de configuración. El gestor asegurará en la medida de lo posible que el peso de todos los ficheros descargados a caché no sobrepasen el umbral configurado: 2GB, 5GB, 10GB, ilimitado. Tal cual lo hace Telegram.
* Implementar visualizador de imagenes a pantalla completa con navegador. El navegador permite ver las imagenes de esa sesion. las imagenes se visualizan en el chat. en el chat se limitará el tamaño de la imagen adjuntada a un máximo de 1/2 del alto del viewport.
* implementar reproductor de audio. por el momento sólo reproducirá el audio de la pista en cuestion, y deberá permitir la reproducción del audio en segundo plano, sin pisar nuevos eventos del sistema como las llamadas telefónicas o nuevos streams (podrá pisar los sonidos de las notificaciones).
* la apertura de otros documentos se hará a través de las aplicaciones por defecto en el sistema."
- **Analysis (2026-12-13):** gateway delivery already exists (`GatewayChannelOutbound` → `ProactiveDelivery`, `GET /v1/files/{id}`); missing: an LLM tool for gateway turns (`send_to_telegram` rejects other channels, `send_to_telegram_tool.py:134`), media metadata, agent→user size cap. App buffers downloads in memory (`InakiApi.kt:150`), 8-entry in-memory LRU, no Coil/Media3/audio focus, inline image height uncapped.
- **L2 (2026-12-13, user, verbatim):** "En claro" (answer to: cache encrypted or plaintext).
- **L3 (2026-12-13, user, verbatim):** "Fuera por ahora" (answer to: ephemeral sessions in scope).
- **L4 (2026-12-13, user, verbatim):** "ajustar app audio: al reproducir un audio debe aparecer una notificación. en la notificación debe aparecer el control para pausar o reanudar"
- **L5 (2026-12-13, user, verbatim):** "actua como agente orquestador y comienza la implementación en sesiones anidadas. puedes encarar la app y el servidor en paralelo. usa agentes sonnet para el trabajo y revisa sus resultados, reitera hasta que el resultado sea el esperado. si el agente no es capaz de entregar un resultado favorable en la segunda iteración termina tú el trabajo de ese agente y continua."
- **Iteration 1 (2026-12-13):** both sessions delivered. Server: 5283 tests pass, ruff/mypy/lint-imports clean; cap applied to gateway only (Telegram has own limits). App: core 264 + app 574 tests pass, assembleDebug OK; lint has 8 pre-existing errors; Coil 3.7.0, telephoto 0.19.0, Media3 1.11.1. Independent verifiers launched for both branches.
- **Verify app, iteration 1 (2026-12-13):** independent verifier: S4 (app), S5, S7, S8, S9 PASS; S6 PARTIAL (viewer pager covers only loaded history). Non-blocking: pin leak if playback is cancelled during service connect; obtain→pin eviction window; voice notes use MUSIC content type. Iteration 2 sent to the app session for these four plus the S8 note in `inaki-android-app.md`.
- **Verify server, iteration 1 (2026-12-13):** independent verifier: S1–S4 PASS (migration keeps rows, old code reads migrated DB, EXIF header-only, containment same as `send_to_telegram`). Non-blocking: concurrent `ensure_schema` races on ALTER (`duplicate column name`); directory path gives a misleading cap error; `stat()` OSError window. Cap stays gateway-only (accepted). Iteration 2 sent to the server session.
- **Iteration 2 (2026-12-13):** server `8d833e1` (tolerant ALTER, race test), `7845abc` (directory / vanished file / ephemeral retryable=False); 5287 tests, ruff/mypy/lint-imports clean. App `497fcd9` (viewer loads older pages), `13c0b6e` (pin released on cancelled play), `bf93f9a` (pinned from fetch until use), `8a3b95a` (SPEECH for voice notes), `7cec81c` (S8 note). User told the app session "merge it into main": fast-forward to `7cec81c`, not pushed.
- **Orchestrator checks (2026-12-13):** server touched tests 61 passed; app on `main` `:core:test :app:testDebugUnitTest :app:assembleDebug` → 853 tests, 0 failures, build OK. Native review: server clone has RDD off (clone-local); app range `c871ec5..7cec81c` assessed high (item 5), review due, not started (needs the untracked-file selection and the user's consent). Pending: merge of the server branch (user decision); on-device checks (notification, audio focus, viewer zoom).
- **Server merge (2026-12-13):** user: "Sí, mergear". Server `main` fast-forwarded `4f2d859..7845abc`, not pushed; full suite on `main`: 5287 passed.
- **Cleanup (2026-12-13):** worktrees and branches `claude/send-file-677db9` and `claude/agent-file-delivery-ca8bdc` removed after merge. Still pending: on-device checks; native review of the app range (due, not started); `duracion_ms`.
