# Backup export screen

Objective: an operator exports agents from the agent screen and gets the ZIP in that agent's Bandeja.
Branch: to be named by the user before the first commit. Delivery strategy: single PR. Test runner: `./gradlew :core:test :app:testDebugUnitTest`.
Server side: inaki `odd/tasks/backup-frontend.md`, S7, S9 and S10 (`/backup export`, `"needed"`, `agentes=`).

## Specs

- **S1** Placement and flow. The user said: "El usuario se dirige a la página del agente y pusla el botón exportar. Una nueva ventana se abre. esta ventana tiene varios interruptores para seleccionar qué quiere exportar el usuario. El usuario hace su seleccion y hace click en el boton confirmar. La app android manda la llamada al backend (en este caso al gateway) [...] El usuario ve el mensaje en la bandeja del agente y decide descargar el fichero."
  - The button sits on the agent screen (`AgentScreen`, the new agent page).
  - On confirm, the app sends the text command to that agent's Bandeja, the session with `kind == "bandeja"` for that server and agent.
  - When the server answers, the app opens that Bandeja, where the reply and the ZIP appear.
- **S2** Switches by category, with no catalog. The user said: "sí, interruptores por categoría sin catálogo".
  - The switches are: sub-agents it uses, extensions it uses, agent data, global configuration, and workspace.
  - Each switch has a detail line saying what it includes.
  - There is no caches switch: the server never sends caches to the app.
- **S3** Agent choice. The user said: "sí, lista de agentes más la opción Todos".
  - A "Todos los agentes" switch (`agentes=todos`). When it is off, a list of the server's agents from `/v1/me` with checkboxes, and this agent preselected.
  - Confirm is disabled with no agent chosen.
- **S4** The command is `/backup export agentes=<todos|a,b> [subagentes] [extensiones] [datos] [config] [workspace]`, with only the words of the switches that are on. Agent ids keep their case and the list's order.
- **S5** Operators only. The button shows only when `GET /v1/me` → `usuario.rol == "operator"`.
- **S6** The send waits for the answer. The server holds the request up to about 60 s while it makes the copy.
  - The app sends on a client with a longer read timeout, like the existing ones for events and ephemeral turns.
  - `{"estado":"comando"}` is a known send state.
- **S7** Failures are shown on the screen and the choice is kept for another try: no Bandeja, network error, or a server error.
- Assumption: switch defaults are sub-agents, extensions and data on, configuration and workspace off. That copy works on its own and leaves out the instance-wide files.

## Tasks

| ID | Specs | Route | Status | Commit |
|---|---|---|---|---|
| T1 | S6 | inline: `SendState.COMMAND`, `ServerManager.commands()` | done (commit pending approval) | L2 |
| T2 | S2–S4, S7 | inline: `ExportChoice` command builder, `ExportViewModel`, `ExportScreen`, strings in en/es/fr | done (commit pending approval) | L2 |
| T3 | S1, S5 | inline: button on `AgentScreen`, `ExportRoute`, `LiveBackupExport` (Bandeja lookup, role check), `/backup` in the slash suggestions | done (commit pending approval) | L2 |

## Log

- **L1** (2026-12-20) The user: "podemos retomar T8" (inaki `backup-frontend.md`). The agent page exists now (`ui/agents/AgentScreen.kt`, commit a2dbb50).
- **L2** (2026-12-20) T1–T3 done.
  - RED observed for T1: the core tests did not compile without `COMMAND` and `commands()`.
  - For the ViewModel and the screen, the tests were written before the code but first run after it, so their RED was not observed separately.
  - `/backup` joins the operator slash suggestions, matching the server's `/help` (seven commands).
  - The command client waits 3 minutes. The server waits up to 60 s for the copy, then delivers it to the store.
  - Checks:
    - `./gradlew :core:test :app:testDebugUnitTest` passes.
    - `:app:assembleDebug` passes.
    - `:app:lintDebug` shows 5 errors, all pre-existing: `MissingPermission` ×3, `NonObservableLocale`, and `RestrictedApi` at `nav.currentBackStack`, which was already in HEAD.
  - Not checked on a device.
  - Risk: none. Hiding the button is only UI: the server enforces the operator role on `/backup`, and that was verified in inaki L8. The send state and the client are additions.
