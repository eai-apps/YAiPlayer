# clients/shells — Classic / Vizo / Mate screens

Owner 9.12 (п.189–191). Library modules `:vizo` (phone + TV) and `:mate` (TV only), written with Codex in
`eai-apps/yai-player-shells` (tag v0.2.31.1, commit b076965) and brought into the beta by Claude. The adapters
(`TvVizoHome`, `TvVizoSchedule`, `MobileVizoHome` and the `classicMode / vizoEnabled / mateEnabled` branches in the
shells and screens) live in the apps next to the code they wrap.

- The choice is kept in SharedPreferences `yai_shell_appearance`, key `mode`; it is opened from the profile screen
  (tile «Тема оформления») on phone and TV.
- Copyright (c) 2026 YAi. Built on YAiPlayer's Kotlin/Compose clients, so these files go out under GPL-3.0 with the app.
- **Slyx Player:** do NOT copy files from here into Slyx without checking each one — the adapters in the apps are
  derived from GPL code. Only the files in this folder written from scratch (icons, layout ideas) are candidates,
  and only after the owner confirms the origin.
- Strings: English + Russian only (uk/de fall back to English) — to add.
