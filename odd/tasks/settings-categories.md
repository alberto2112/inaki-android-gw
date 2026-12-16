# Settings categories

Objective: group the Settings screen into categories, each shown as a block of rounded rows (variant C), so that the audio toggles of the next two plans have a place to go. Plan 1 of 3 (2: cascade playback, 3: auto-play).
Branch: `feat/settings-categories` from `main`. Delivery strategy: `ask-on-risk`. Test runner: `./gradlew :app:testDebugUnitTest`.
Design canvas: https://claude.ai/artifact/PfY5MxJo7dLVFyYC15JGN2 (chosen: variant C, "Grupos en bloques").

## Specs

- **S1 — Categories.** User (L2): "dentro del modulo de configuracion habrá que crear categorias para organizar los interruptores asociados." The screen shows, in this order: **General** (Language), **Lista de chats** (list style, Servers in tabs, Show the last message), **Privacidad y seguridad** (Lock with fingerprint or PIN and its timeouts, Device tools) and **Almacenamiento** (media cache limit, usage and "Vaciar caché"). The **Audio** category goes between Lista de chats and Privacidad y seguridad, but it is added by plan 2 together with its first toggle: plan 1 shows no empty category. A category whose rows are all hidden (their values are null, as today) is not shown.
- **S2 — Blocks of rounded rows (variant C).** User (L4): "Las 3 me gustan mucho. todavía es pronto para la B. Me quedo con la C". Each category is its title in the primary color (14 sp, medium, 32 dp from the screen edge) above a block 16 dp in from each side. The rows of a block are separate tiles 2 dp apart, filled with `#EEECF4`; the block's outer corners are 22 dp and the corners between tiles are 6 dp (a single tile: 22 dp all round). The fill is a constant of the settings screen, not a new theme color: other screens that use the theme's containers do not change.
- **S3 — Today's list style picker stays.** User (L3): "me gustaria conservar el selector de estilo de lista que existe hoy". `ListStylePicker` keeps its two thumbnails (Aire, Tarjetas), its behaviour and its link to the other two list toggles; it sits in the first tile of Lista de chats. On the tile's fill, the unselected thumbnail's outline is darker (`#C6C5D0`) so it still stands out.
- **S4 — Nothing else changes.** Every row keeps its text, its control, what it does and its confirmations (language dialog, "¿Vaciar la caché de medios?" dialog, lock authentication). The lock timeouts still unfold as radio buttons under the lock switch, inside its block. Assumption (not asked): the canvas drew them as one "Volver a pedir tras" row only to keep the mockup short.

## Tasks

| ID | Specs | Route | Status | Commit |
|----|-------|-------|--------|--------|
| T1 | S1, S2, S3, S4 | inline | done | see L5 (commit on `feat/settings-categories`) |

Risk: none expected (the settings screen only; `SettingRow`, `SectionTitle` and `RadioRow` are private to `SettingsScreen.kt`). Re-check at the end that no other screen uses what changes.

Test plan (T1): RED first in `SettingsScreenTest` — the category titles appear in the S1 order; without a language callback there is no General category; the lock timeouts still unfold inside Privacidad y seguridad. Every existing `SettingsScreenTest` case must stay green unchanged (they pin S4). New strings in `values`, `values-es` and `values-fr`: "General" and "Privacy and security" ("Privacidad y seguridad", "Confidentialité et sécurité").

## Log

- **L1 (2026-12-16, user):** "he imaginado que los audios podrían reproducirse en cascada, con un segundo y medio de intercalado entre audio y audio. […] esta opción debe ser configurable y debe ser global […] puedo añadir un interruptor en algún lado en la conversación para activar la reproduccion automática, este parámetro seria individual y exclusivo de cada sesión."
- **L2 (2026-12-16, user):** "privacidad: añade un interruptor en la configuracion global. dentro del modulo de configuracion habrá que crear categorias para organizar los interruptores asociados. necesitaré propuestas visuales." Later: "son varios frentes, harán falta 3 planes" and "sí, empecemos por las categorías de configuración." The privacy toggle (plan 3) applies both conditions: headphones connected and the phone not silenced.
- **L3 (2026-12-16, user):** Canvas with A (one list with sections), B (category index with a screen per category) and C (blocks of rounded rows). User: "me gustaria conservar el selector de estilo de lista que existe hoy" → the canvas now draws today's picker in all three.
- **L4 (2026-12-16, user):** "Las 3 me gustan mucho. todavía es pronto para la B. Me quedo con la C". B stays an option for when the list of settings grows.
- **L5 (2026-12-16, T1 done):** `SettingsScreen` now builds four categories — General (Language), Lista de chats (`ListStylePicker` in the first tile, Servers in tabs, Show the last message), Privacidad y seguridad (lock switch with its timeouts unfolding inside the same tile, Device tools), Almacenamiento (cache slider + "Vaciar caché") — each a `Category` of tiles (`#EEECF4` private to `SettingsScreen.kt`, 2 dp gap, 22 dp outer / 6 dp inner corners, title 14 sp medium primary at 32 dp). A category with no tiles is not drawn. `ListStylePicker`'s unselected outline is `#C6C5D0`. New strings `settings_general`, `settings_privacy` in `values`, `values-es`, `values-fr`. RED: `the categories appear in order, each with its own rows` and `the lock timeouts unfold inside Privacy and security` failed (no "General" / "Privacy and security" node); `without a language callback there is no General category` passed from the start (guard). GREEN: `SettingsScreenTest` 23/23, `:app:testDebugUnitTest` 783 tests 0 failures, `:app:assembleDebug` OK. Risk: none — `SettingRow`, `SectionTitle`, `RadioRow` and `ListStylePicker` are used only by the settings screen. Not verified: the look on a device (no screenshot taken).
