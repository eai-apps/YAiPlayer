; YAiPlayer installer pages (welcome + finish), RU and EN.
; LangString ids: 1049 = Russian, 1033 = English.

!macro customHeader
  LangString yaiWelcomeTitle 1049 "Установка YAiPlayer"
  LangString yaiWelcomeTitle 1033 "Welcome to YAiPlayer"
  LangString yaiWelcomeText 1049 "YAiPlayer — современный IPTV-плеер для компьютера, Android TV и смартфонов.$\r$\n$\r$\n• Плейлисты M3U, Xtream и Stalker-порталы, телегид, архив, избранное.$\r$\n• Один аккаунт на всех устройствах: источники и избранное синхронизируются.$\r$\n• Есть приложения для Android TV и телефона; в телефоне — пульт для Android-приставки.$\r$\n$\r$\nАккаунт: зарегистрируйтесь в приложении или на сайте yaiplayer.pages.dev и входите тем же логином на ТВ, телефоне и компьютере."
  LangString yaiWelcomeText 1033 "YAiPlayer is a modern IPTV player for computers, Android TV and smartphones.$\r$\n$\r$\n• M3U playlists, Xtream and Stalker portals, TV guide, catch-up, favorites.$\r$\n• One account on all devices: sources and favorites stay in sync.$\r$\n• Apps for Android TV and phones; the phone app has a remote for Android TV boxes.$\r$\n$\r$\nAccount: sign up in the app or at yaiplayer.pages.dev and use the same login on your TV, phone and computer."
  LangString yaiFinishText 1049 "YAiPlayer установлен, значок — на рабочем столе.$\r$\n$\r$\nВход в аккаунт: Настройки → Аккаунт — логином и паролем или по QR-коду с телефона.$\r$\n$\r$\nПриложения для ТВ и телефона — на сайте и в Telegram-боте @YAiPlayer_App_bot. Новости — @YAiPlayer, помощь — чат @YAiPlayer_Chat."
  LangString yaiFinishText 1033 "YAiPlayer is installed, the icon is on your desktop.$\r$\n$\r$\nSign in: Settings → Account — with login and password or a QR code from your phone.$\r$\n$\r$\nTV and phone apps: on the website and in the Telegram bot @YAiPlayer_App_bot. News: @YAiPlayer, help: @YAiPlayer_Chat."
  LangString yaiFinishLink 1049 "Открыть сайт YAiPlayer"
  LangString yaiFinishLink 1033 "Open the YAiPlayer website"
!macroend

!macro customWelcomePage
  !define MUI_WELCOMEPAGE_TITLE "$(yaiWelcomeTitle)"
  !define MUI_WELCOMEPAGE_TEXT "$(yaiWelcomeText)"
  !insertmacro MUI_PAGE_WELCOME
!macroend

!macro customFinishPage
  Function StartApp
    ${if} ${isUpdated}
      StrCpy $1 "--updated"
    ${else}
      StrCpy $1 ""
    ${endif}
    ${StdUtils.ExecShellAsUser} $0 "$launchLink" "open" "$1"
  FunctionEnd

  !define MUI_FINISHPAGE_RUN
  !define MUI_FINISHPAGE_RUN_FUNCTION "StartApp"
  !define MUI_FINISHPAGE_TEXT "$(yaiFinishText)"
  !define MUI_FINISHPAGE_LINK "$(yaiFinishLink)"
  !define MUI_FINISHPAGE_LINK_LOCATION "https://yaiplayer.pages.dev"
  !insertmacro MUI_PAGE_FINISH
!macroend
