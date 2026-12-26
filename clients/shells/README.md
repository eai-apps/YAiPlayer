# clients/shells — Classic / Vizo / Mate screens

Owner 9.12 (п.189–191). Library modules `:vizo` (phone + TV) and `:mate` (TV only), written with Codex in
`eai-apps/yai-player-shells` (tag v0.2.31.1, commit b076965) and brought into the beta by Claude. The adapters
(`TvVizoHome`, `TvVizoSchedule`, `MobileVizoHome` and the `classicMode / vizoEnabled / mateEnabled` branches in the
shells and screens) live in the apps next to the code they wrap.

- The choice is kept in SharedPreferences `yai_shell_appearance`, key `mode`; it is opened from the profile screen
  (tile «Тема оформления») on phone and TV.
- Copyright (c) 2026 YAi. Built on YAiPlayer's Kotlin/Compose clients, so these files go out under GPL-3.0 with the app.
- **Slyx Player:** owner 25.12: «Визу — это же наша разработка», it goes into Slyx. Allowed: `vizo/` in this folder — it
  imports only AndroidX/Kotlin, and a line-by-line comparison with the GPL clients (25.12) found nothing in common but
  ordinary Compose calls. NOT allowed: everything outside this folder (`TvVizoHome`, `TvVizoSchedule`, `LiveScreen`,
  `OwnTVShell`, `MobileVizoHome`, `owntv-core`, `radio-shared`) — those are GPL-derived; Slyx writes its own adapters.
- Strings: English + Russian only (uk/de fall back to English) — to add.
- **Mate (owner 26.12, п.356–365):** one shelf that slides — channels, then ◀ categories, ◀ menu, settings. All of it is
  here: `MatePanels.kt` (levels in `ShellModes.mateLevel`, places in `MatePlace`), `MateHome.kt`, `MateNowPane.kt`; the
  programme is `VizoSchedule(bare = true)`. The app only fills `MateShell` (`TvMate.kt`, `LiveMate.kt` — those stay
  behind when Mate goes to Slyx).
- **Adding a source (п.351–355):** `VizoAddSource` and `VizoPhoneEntry` in `vizo/`; the app keeps the fields and the import.
