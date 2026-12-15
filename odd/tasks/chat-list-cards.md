# Chat list as cards

Objective: redesign the sessions list as spaced cards (mockup variant B), with per-mode grouping, unread counters on every tab and an optional last-message preview.
Branch: `feat/chat-list-cards`. Delivery strategy: `ask-on-risk`. Test runner: Gradle (`./gradlew :core:test`, `./gradlew :app:testDebugUnitTest`).
Mockup: https://claude.ai/artifact/JPt9RFu4cSMBq5uXcDKkqU (variant "B · Tarjetas").

## Specs

- **S1 — Cards.** "quiero que el aspecto sea el de una aplicacion de mensajería" / "la lista muestra las conversaciones una detrás de otra y parece que se amontonan". Every row is a rounded card (18dp) on a tinted list background, 8dp apart, 12dp side margins, as in variant B. Unread rows: bold title, accent time, counter badge.
- **S2 — Avatars.** "respetando la politica de avatares de hoy (solo aparece avatar cuando no se muestran pestañas por servidor)". Unchanged rule: server avatar on rows only when servers are not shown in tabs.
- **S3 — Without server tabs.** "si el interruptor "mostrar servidores por pestañas" está desactivado entonces se mostrarán 2 pestañas: persistentes (con grupo colapsable bandeja, un separador y el resto de conversaciones), efímeras." The Inbox group header folds/unfolds its rows; folded, it shows the group's unread count.
- **S4 — Counters on Persistent/Ephemeral tabs.** "añade badge con contador en las pestañas (Persistentes y Efímeras) cuando el interruptor de mostrar servidores por pestañas esté apagado." Persistent counts every persistent session's unread (inbox included); Ephemeral counts ephemerals' unread (S9).
- **S5 — With server tabs.** "cuando el usuario activa el interruptor para mostrar servidores por pestañas:"
  - "añade badges con contador de mensajes no leidos." (per server tab; ephemerals of that server included)
  - "la lista aparece ordenada por fecha de interaccion, como hoy, pero sin grupos."
  - "la sesión de bandeja de entrada, que es obligatoria, debe quedar pineada la primera."
  - "las conversaciones efímeras se marcarán con un sutil fondo oscuro y letras grises."
- **S6 — Inbox icon.** "quiero cambiar el iconito del pin por el de una bandeja de entrada. quiero reservarme el pin para un gesto que quiero implementar en otra sesión." The pinned inbox row shows an inbox icon, never a pin.
- **S7 — Last message setting.** "añade una opcion en el modulo de configuración quemodificará la forma en que se muestran las sesiones en la llista: mostrar un pedazo del último mensaje". A Settings switch; on, a row's second line is the last message ("Agent: text" / "Tú: text"), from the device's message copy; off, today's "agent · server" line.
- **S8 — Keep today's behaviour.** Swipe to toggle unread, long press to rename, search and filters, tab reordering by drag, FAB, empty states stay.
- **S9 — Ephemeral unread (dropped, L9).** Ephemerals count, on this device, the agent replies that arrive while that ephemeral is not open; opening it clears the count.

## Tasks

| ID | Specs | Route | Status | Commit |
|----|-------|-------|--------|--------|
| T1 | S1, S2, S3, S5, S6, S8 | inline | done | 829d0fe |
| T2 | S4, S5 (counters), S9 | inline | done (counters in T1); S9 dropped, L9 | 829d0fe |
| T3 | S7 | inline | done | e65466f |

## Log

- **L1 (2026-12-15, user):** "actividad principal: quiero rediseñar la lista de chats, sólo la lista, utiliza tus capacidades de diseño para crear diferentes propuestas visuales interactivas con mis ideas. quiero que el aspecto sea el de una aplicacion de mensajería, pero respetando la politica de avatares de hoy (solo aparece avatar cuando no se muestran pestañas por servidor). lo que hoy me chirria es que la lista muestra las conversaciones una detrás de otra y parece que se amontonan, sabes a lo que me refiero ? añade una opcion en el modulo de configuración quemodificará la forma en que se muestran las sesiones en la llista: mostrar un pedazo del último mensaje si el interruptor "mostrar servidores por pestañas" está desactivado entonces se mostrarán 2 pestañas: persistentes (con grupo colapsable bandeja, un separador y el resto de conversaciones), efímeras. cuando el usuario activa el interruptor para mostrar servidores por pestañas: * añade badges con contador de mensajes no leidos. * la lista aparece ordenada por fecha de interaccion, como hoy, pero sin grupos. * la sesión de bandeja de entrada, que es obligatoria, debe quedar pineada la primera. * las conversaciones efímeras se marcarán con un sutil fondo oscuro y letras grises."
- **L2 (2026-12-15, user):** "la B me cierra bien, añade badge con contador en las pestañas (Persistentes y Efímeras) cuando el interruptor de mostrar servidores por pestañas esté apagado."
- **L3 (2026-12-15, user):** "Sí, implementa la B. quiero cambiar el iconito del pin por el de una bandeja de entrada. quiero reservarme el pin para un gesto que quiero implementar en otra sesión."
- **L4:** The server sends no last message in `GET /v1/sessions`; the device copy `session_messages` (offline-history S4) gets every `message.created` of every session, so S7 reads it. Ephemerals have no unread today (S9).
- **L5:** Ephemeral turns run in `EphemeralChatViewModel`'s scope (`viewModelScope.launch { source.send(...) }`): leaving the chat cancels the turn, so a reply can never arrive while the ephemeral is closed. S9 as written would always count 0. Decision pending with the user.
- **L6 (2026-12-15, user):** "un momento, el nombre de las burbujas que no tienen mensajes sin leer no debe aparecer en negrita, perdona, no lo ví anteds" — read titles use normal weight (app and mockup).
- **L7:** T1 (829d0fe): cards, kind tabs with counts, foldable inbox, separator, server tab counts, list by date with inbox pinned (inbox icon), dimmed ephemerals. Without server tabs the search filter chips hide (kind tabs filter); the old test of the filter with tabs off now runs with tabs on. RED observed (compile) for `byDate` and the VM counts; suite green. Risk: none.
- **L8:** T3 (e65466f): `last_message_preview` setting (off by default), `observeNewest` queries (no window functions: minSdk 29), `lastShown` in core (skips tool rows), `previewLine` in UI. Tests written first but run only after the implementation (no separate RED run). Suite green, installed on the phone. Risk: none.
- **L9 (2026-12-15, user):** "Dejarlo así" — ephemerals keep no unread count: the Ephemeral tab counter is wired but stays hidden, since a reply only arrives with the chat open (L5). Feature closed.
