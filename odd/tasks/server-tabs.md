# server-tabs

Objective: optional per-server tabs on the sessions screen, a search button that unfolds search + filters, and an icon-only connection status.
Branch: `feat/server-tabs`. Delivery: single branch, ask before merge. Test runner: `./gradlew :core:test :app:testDebugUnitTest`.

## Specs

- **S1 — Switch.** "nuevo interruptor en el módulo de configuración que al activarlo los servidores se mostrarán separados por pestañas. desactivado se mostrará cómo lo hacen hoy". Settings gets a "Servers in tabs" switch, off by default, stored on the device (DataStore).
- **S2 — Tabs.** "solo pestañas por servidor, sin "Todos"". On: one tab per loaded server (its alias); each tab shows today's sections for that server only, without the alias in the rows. With a single server no tab bar is shown. The chosen tab is kept while the app runs. Each tab carries an unread mark and its server's status color. New session preselects the active tab's server.
- **S3 — Search button.** "diseñar un botón que permita realizar búsquedas globales (sin importar el estado del switch); al pulsar el botón se desplegaría el formulario de busqueda." A search icon in the top bar unfolds the search field; search spans every server whatever the switch says (tabs hidden while searching, alias shown). Closing it clears the query.
- **S4 — Filters with the search.** "quiero que aparezcan, pero junto al formulario de busqueda cuando el usuario lo solicite." The filter chips are hidden with the field and shown together with it; closing resets the filter to All.
- **S5 — Status icon.** Status chip becomes an icon: CONNECTED plug green; CHECKING small spinner; OFFLINE plug crossed out gray; ATTENTION warning red; UNPAIRED link off amber. Tap → snackbar with the status word (action "Servers" for ATTENTION/UNPAIRED).
- **S6 — Long press.** "si este pulsa y mantiene el icono se muestra un mensaje aclaratorio más detallado." Long press opens a dialog explaining the state and what to do.

## Tasks

- T1 (S1–S6) — inline (one understood UI change). Done: core + app unit suites green (66 result files, 0 failures), `:app:assembleDebug` green. Icons not yet seen on a device.

## Log

- L1 (2026-12-12) "vamos a diseñar una nueva feature. nuevo interruptor en el módulo de configuración que al activarlo los servidores se mostrarán separados por pestañas. desactivado se mostrará cómo lo hacen hoy"
- L2 (2026-12-12) "solo pestañas por servidor, sin "Todos"" + search button + "el botón que indica el estado de conexion con el servidor podría reducirse a un par de iconos y un par de colores"
- L3 (2026-12-12) "el chip de estado de conexion no es binario, tenemos que encontrar pues más iconos y quizás más colores" → five-state table accepted.
- L4 (2026-12-12) "respecto a los chips de filtro quiero que esten escondidos junto con el input ... los iconos y colores de estado de conexion me convienen ... si este pulsa y mantiene el icono se muestra un mensaje aclaratorio más detallado."
- L5 `material-icons-extended` is not a dependency: plug / link-off icons are drawn as own vectors.
