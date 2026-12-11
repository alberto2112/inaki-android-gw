# find_contact — look up contacts by name for the agent

Objective: a new device tool `find_contact` so the agent can turn a name ("isabelle") into phone numbers before `send_sms`. Branch `feat/find-contact` in `inaki-android` and in the `inaki` server (`~/Workspace/python/IA/inaki`). Delivery: `ask-on-risk`. Test runners: `./gradlew :core:test :app:testDebugUnitTest` (app), `pytest` (server).

## Specs

- **S1 — Tool contract.** `find_contact` args `{"query": str}` (non-empty) → `{"contacts": [{"name": str, "numbers": [str, ...]}]}`. It matches the address-book display name the way Android's contacts filter does (case and accents ignored, prefix of any word). Only contacts that have at least one phone number are returned. The numbers of one contact have no duplicates. At most 10 contacts come back. No match → `{"contacts": []}`. Errors: `tool_disabled`, `invalid_args`, `permission_denied`. User's case: "a la peticion `manda un mensaje a isabelle` inaki no puede adivinar el numero".
- **S2 — Own switch.** "sí, su propio interruptor." The Device tools page gets a `find_contact` switch with its own description. It is off by default and independent of `send_sms`. Turning it on asks for `READ_CONTACTS`; if that is refused, the switch stays off. If the permission is revoked later, the call answers `permission_denied`. The switch is announced in the capability set like the other tools (device-tools S1).
- **S3 — Server.** The `inaki` server knows `find_contact`: it accepts it in `PUT /v1/device/tools`, waits up to 30 s for the answer, and exposes it to the LLM with an English description that says to use it to resolve a name before `send_sms`, and to ask the user when several contacts match. `send_sms`'s description points to `find_contact` when the user gives a name. Only `device_timeout` is retryable.
- **S4 — Journal.** Every `find_contact` call writes a journal line: summary `Contacts "<query>"`, and the detail shows the query and the result or the error.

## Tasks

| ID | Specs | Route | Status | Commit |
|---|---|---|---|---|
| T1 | S1, S2, S4 | inline (app) | done, uncommitted (RED: compile errors; GREEN: 593 tests) | |
| T2 | S3 | inline (server) | done, uncommitted (RED: import error; GREEN: 5151 tests) | |

## Log

- L1 (2026-12-11) User: "la tool para mandar sms no permite buscar numeros de contactos, creo que habría que crear una nueva tool que le permitiera buscar nombres en la agenda de contactos, porque a la peticion `manda un mensaje a isabelle` inaki no puede adivinar el numero"
- L2 (2026-12-11) Proposal: `find_contact {"query"}` → `{"contacts": [{"name", "numbers"}]}`, at most about 10 matches, with its own switch because it sends address-book names and numbers to the server and the LLM. User: "sí, su propio interruptor." Branch name chosen by the user: `feat/find-contact` in both repos.
- L3 (2026-12-11) Routing: both units are about 100–200 lines each, in different repos, done inline one after the other (no Writer trigger reason). Repo rules: ask the branch name first, show every commit message for approval, no AI attribution.
- L4 (2026-12-11) T1: `ContactsDirectory` port + `FoundContact`; the dispatcher trims the query, keeps contacts with numbers, removes repeated numbers, caps at 10. `AndroidContactsLookup` also implements the name search with `Phone.CONTENT_FILTER_URI`. New `find_contact` switch (DataStore key `tool_find_contact`, off by default, asks `READ_CONTACTS` alone). Journal: `Contacts "<query>"`, detail `Query:` + result or error. `./gradlew :core:test :app:testDebugUnitTest`: 593 tests, 0 failures, 12 of them new.
- L5 (2026-12-11) T2: `FindContactTool` in `tools_dispositivo.py` (only `device_timeout` retryable), 30 s in `TIMEOUTS_SEGUNDOS`, `send_sms` description points to `find_contact`, `docs/canal-gateway.md` updated. Server tests run with `/opt/anaconda3/bin/python -m pytest` (`.venv` has no pytest): 5151 passed; `ruff format --check`, `ruff check` and `lint-imports` (17 contracts) clean.
- L6 (2026-12-11) Existing behaviour: a new app talking to an old server is fine, because the old server ignores `find_contact` in the announce. An old app with the new server never announces the tool, so the server answers `device_unavailable`. With the switch off by default, the announced set does not change. Not run: a real device with a real address book. Risk: none (an opt-in tool that is off by default; no stored data or existing contract changes).
