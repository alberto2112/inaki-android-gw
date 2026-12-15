# Media library (per server and per chat)

Objective: one place to find every photo, audio, video and document exchanged with the agents of a server, with filters, and a per-chat version of the same screen locked to that chat; from any file, jump to the message that holds it.
Branches: server `feature/media-library` from `main` (name chosen by the user, worktree `.claude/worktrees/media-library`) (repo `/Users/alberto/Workspace/python/IA/inaki`); app `feat/media-library` from `main`. Delivery strategy: `ask-on-risk`. Test runners: server `pytest`; app `./gradlew :core:test :app:testDebugUnitTest`.
Status: server merged to `main` and pushed; app merged to `main` and pushed; checked on the phone against the real server. Design canvas: https://claude.ai/artifact/5HyaYE4wtRzBxTKZ8nurb5 (chosen: `Main.dc.html` = entry A, `Timeline.dc.html` = layout 2, `ChatLibrary.dc.html`, `Viewer.dc.html`).

## Specs

User (L1): "estaría bien tener una biblioteca que reuna todos los ficheros multimedia que he enviado y que el llm me ha enviado, con posibilidad de aplicar filtros." / "una biblioteca común por servidor, y otra por cada chat, que funcionaría igual pero esta tendría un filtro más activado permanentemente para mostrar unicamente los ficheros de esa sesion."

Source of truth: the server's `ficheros` table (`gateway.db`). The device copy keeps only 256 messages per session (`offline-history.md`), so a library built on it would be incomplete.

Server (`/Users/alberto/Workspace/python/IA/inaki`, channel `inaki/channels/gateway/`):

- **S1 — Who sent each file.** New nullable column `origen` on `ficheros` (`usuario` | `agente`), set when the row is registered: user uploads and voice notes → `usuario`; `send_file` deliveries → `agente`. Migration keeps every existing row; existing rows are backfilled from the role of their `mensaje_id` row in the agent's `history.db` where it can be resolved, otherwise left `NULL` (unknown). `origen` is added to the attachment JSON (`a_json`) only when known. Existing keys unchanged.
- **S2 — List endpoint.** `GET /v1/files`, authenticated, only the caller's rows with a `session_id`. Query parameters (English names, like `before`/`limit` of the messages endpoint), all optional: `session_id`; `kind` = `image` | `video` | `audio` | `document` (derived from `mime`: `image/*`, `video/*`, `audio/*`, anything else); `origin` = `user` | `agent` (matches `origen` = `usuario` | `agente`); `q` = case-insensitive substring of `nombre`; `before` = the opaque cursor of the previous page; `limit` (default 50, max 100, like messages). Invalid values → 422 like the other endpoints. Newest first by `(creado, rowid)`. Response `{"ficheros": [...], "siguiente": "<opaque string>" | null}`; each item is the attachment JSON (`file_id`, `nombre`, `mime`, `tamano`, optional `ancho`/`alto`, optional `origen`) plus `session_id`, `mensaje_id` (integer or `null`) and `creado` (ISO-8601 with offset, as stored). New index on `ficheros(usuario_id, creado)`.
- **S3 — Thumbnails.** `GET /v1/files/{file_id}/thumb`: images only, longest side 320 px, EXIF orientation applied, encoded as JPEG, generated with Pillow (already a dependency) on first request and cached on disk. Same 404 as the download for a missing or foreign file; a non-image answers 404 `miniatura_no_disponible`. Long-lived cache headers (a `file_id` never changes content). Videos get no thumbnail (no ffmpeg); the app shows an icon.
- **S4 — Messages around one message.** `GET /v1/sessions/{id}/messages` gains two optional parameters, exclusive with each other and with `before` (422 when combined): `around=<message id>` returns a page holding that message with up to `limit // 2` older and the rest newer neighbours; `after=<message id>` returns the `limit` messages right after it (towards the newest). Every page keeps today's shape and order (`"mensajes"` newest first, `"siguiente"` = cursor for older pages or `null`) and gains `"recientes"`: the id to pass as `after` for the next newer page, or `null` when the page reaches the newest message (always `null` without `around`/`after`). An `around` id that does not exist in the session → 404 `mensaje_no_encontrado`. `before` keeps its behaviour; only parameters and one key are added.

App (`/Users/alberto/Workspace/inaki-android`):

- **S5 — Entry A.** A library icon in the session list top bar, between search and servers, opens the server library. With server tabs on it opens the selected tab's server; otherwise the last server used in the library (first server the first time). A server switch in the library's top bar changes server.
- **S6 — Layout 2: timeline with filter chips.** Files grouped by day, newest first (Hoy, Ayer, Esta semana, then month names), in the device's time zone. Photos and videos in a 3-column grid of thumbnails (S3); audio and documents as rows with chat, sender, size and date, audio rows with an inline play button. Chips, scrollable in one row: type (Todo, Fotos, Vídeos, Audio, Documentos), Míos, Del agente, and Chat (opens a picker of the server's chats). Search by name from the top bar search icon (`q`). Endless scroll through `next_cursor`. Empty state "No hay archivos con estos filtros" with "Quitar filtros". Offline: the existing load-failed notice and retry; thumbnails already seen stay cached.
- **S7 — Chat library.** A button in the chat top bar ("Archivos del chat") opens the same screen with a chip for that chat that cannot be removed (lock icon), no Chat chip and no server switch.
- **S8 — Viewer.** Photos and videos open full screen with a pager over the library's current filtered list (generalize `ImageViewer`, which today pages one chat's images and loads older ones through `olderCursor`: here the cursor is the library's `next_cursor`). It shows who sent it, the chat and the date, with "Ir al mensaje", save and share. Audio and documents open a bottom sheet: audio with a player through the existing `PlaybackSession` (same focus and notification rules), documents with "Abrir con…" through the existing `OpenFile`.
- **S9 — Ir al mensaje (first delivery).** User (L3): "en la primera". Opens the chat on the message that holds the file (S4 `around`), scrolled to it and highlighted; the user can scroll both ways (older through `before`, newer through `after`). Disabled when the file has no `mensaje_id`.
- **S10 — Durations without a new dependency.** User (L4): "sin dependencia. si en algún momento lo necesito añadiremos mutagen, dejalo apuntado en algun lado". The server sends no duration. Rows show the size; once the app knows the duration of a file (cached and probed, or played by ExoPlayer) it remembers it by `file_id` and shows it instead.
- **S11 — Live updates.** A `message.created` with attachments adds them to an open library when they match its filters; `session.deleted` and `messages.truncated` (rewind) remove the affected files (refetch).
- Out of scope: ephemeral sessions (their files are never registered in `ficheros`), Telegram, deleting or multi-selecting from the library.

## Tasks

| ID | Specs | Repo | Route | Status | Commit / evidence |
|---|---|---|---|---|---|
| T1 | S1 | server | delegated writer (context + parallel with app T5); Risk item 1 (migration + backfill) → independent verifier: pass | done | `c4f4593` |
| T2 | S2 | server | delegated writer (same unit) | done | `f4c039e` |
| T3 | S3 | server | delegated writer (same unit) | done | `64e02cc` |
| T4 | S4 | server | delegated writer (same unit) | done | `72f22d8` |
| T5 | S2–S4 client | app (`core`) | delegated writer (parallel with server) | done | `2029c3a` |
| T6 | S5, S6, S7 | app | delegated writer (context backstop) | done | `13f8d0c` |
| T7 | S8, S10 | app | delegated writer (same unit) | done | `9acd160` |
| T8 | S9 | app | delegated writer (context backstop); device fixes inline | done | `647d480`, `656f9aa`, `2a32bf2` |
| T9 | S11 | app | delegated writer (same unit) | done | `be7c52a` |

Order: server first (T1–T4), the app depends on it. Server and app are disjoint repositories, so T1–T4 and T5 can run in parallel once S2–S4 shapes are fixed.

## Deferred

- **Durations on the server with `mutagen`.** Not now (S10, L4). If needed later: add `mutagen` (pure Python, no binaries) to read the duration of audio and video when a `ficheros` row is registered, store it as `duracion_ms` (the optional key agent-file-delivery S4 already reserved), backfill existing rows in a migration, and drop the app's local-only fallback. Risk item 5 (new dependency).
- **Video thumbnails.** Needs ffmpeg or similar on the server; videos show an icon until then.

## Log

- **L1 (2026-12-15, user, verbatim):** "me gustaría añadir un gestor de ficheros multimedia, bueno, más bien que un gestor un visualizador. el problema que experimento hoy es que para encontrar un fichero (audio o foto) tengo que navegar por todas las conversaciones hasta encontrarlo, a veces no recuerdo bien dónde se creó.

estaría bien tener una biblioteca que reuna todos los ficheros multimedia que he enviado y que el llm me ha enviado, con posibilidad de aplicar filtros. el problema es que no sé ubicarlo.

lo que estoy seguro de querer es una biblioteca común por servidor, y otra por cada chat, que funcionaría igual pero esta tendría un filtro más activado permanentemente para mostrar unicamente los ficheros de esa sesion.

ayudame a poner mis ideas en orden antes de implementar, y sobretodo, el plan de implementacion antes que la implementación. estudia las dificultades técnicas. necesito varias propuestas visuales interactivas para poder decidir"
- **L2 (2026-12-15):** Findings. `ficheros` already holds every gateway file per user and session (`mime`, `tamano`, `creado`, `mensaje_id`, `ancho`/`alto`), voice notes included. Missing: a list endpoint (only `GET /v1/files/{id}`; `list_by_session` is internal), who sent the file (only through the role of `mensaje_id` in the agent's `history.db`), thumbnails (a 60-photo grid would download ~120 MB of originals), durations (`duracion_ms` skipped in agent-file-delivery), and paging forward in messages (only `before`). Proposals published: entries A (icon), B (bottom bar), C (inside search); layouts 1 (tabs by type), 2 (timeline with chips), 3 (grouped by chat).
- **L3 (2026-12-15, user):** "A + 2" — then, on whether "Ir al mensaje" goes in the first or second delivery: "en la primera".
- **L4 (2026-12-15, user, verbatim):** "sin dependencia. si en algún momento lo necesito añadiremos mutagen, dejalo apuntado en algun lado"
- **L5 (2026-12-15, user):** "Sí, empieza". Server rules: branch name asked ("feature/media-library"); the four T1–T4 commit messages approved by the user: "apruebo los cuatro siempre y cuando no lleven coautoria inyectada."
- **L6 (2026-12-15):** Server T1–T4 done: full suite 5369 passed, ruff/mypy/lint-imports clean; `origen` backfill runs at every channel start (`origin_backfill.py`, `IHistoryStore.message_roles`); thumbnails at `<gateway.db dir>/gateway_thumbs/<sha256>.jpg`, removed with the last file that uses them. Independent verifier: S1–S4 pass, no blockers; old-schema migration probe kept every value, idempotent, concurrent start OK; differential vs `main` identical except the added `recientes: null`. Non-blocking: a failure in `unresolved_origins`/`set_origin` (e.g. locked `gateway.db`) would stop the channel start — fix before merge (needs an approved commit message); `around` at the newest end returns a short page; `after` with another session's id answers 200.
- **L7 (2026-12-15):** App T5–T9 done: `:core:test :app:testDebugUnitTest :app:assembleDebug` green (core 306, app 758). Not covered by tests: Compose scroll/highlight rendering, real NavController back stack, real server responses, real SSE. Open question: a focused window far from the newest is written to the offline copy (256 newest kept), which may leave a gap when the copy holds fewer than 256 rows.
- **L8 (2026-12-15, user):** "comitea y pushea el servidor (a main)". Server `main` fast-forwarded to `72f22d8` and pushed (nothing was uncommitted). App installed on the phone from `feat/media-library`: list shows the library icon, the library opens with its chips and shows "No se pudo cargar la biblioteca." + "Reintentar" (the running server predates the push), chat shows the "Archivos del chat" button and renders as before.
- **L9 (2026-12-15, user):** "servidor actualizado y corriendo". On-device check against the real server: library lists files by day with chat, sender (backfilled `origen` shows "Tú"/"Inaki") and durations of cached audio; "Fotos" chip filters; thumbnails load; viewer shows the photo with "Enviado por ti · Anacleto · fecha"; "Ir al mensaje" opens the chat on the message highlighted; back returns to the library with its filters; chat library shows the locked chip; audio sheet shows player, sender, "Ir al mensaje" and "Guardar". Two defects found and fixed: a focused message taller than the screen showed its end and hid the photo (`656f9aa`, aligned by its top while the bubble settles; checked on the phone, no unit test: Compose layout); the chat opened from "Ir al mensaje" showed "Sesión nueva" instead of its title (`2a32bf2`, RED/GREEN in `LibraryScreenTest`). `:core:test :app:testDebugUnitTest` green after both.
- **L10 (2026-12-15, user):** "Sí, merge y push". App `feat/media-library` merged into `main` (`7f72ee5`, merge commit as with earlier features) and pushed.
- Open (polish, not blocking): voice notes appear as `voice.m4a` (the server names them so; the design said "Nota de voz"); "Ir al mensaje" wraps to two lines in the audio sheet; the offline-copy gap question (L7); server fix for a failing backfill at start (needs an approved commit message); 