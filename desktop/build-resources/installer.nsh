; YAiPlayer installer pages (welcome + finish), RU and EN.
; LangString ids: 1049 = Russian, 1033 = English.

!macro customHeader
  LangString yaiWelcomeTitle 1049 "YAiPlayer — IPTV-плеер для компьютера"
  LangString yaiWelcomeTitle 1033 "YAiPlayer — IPTV player for your computer"
  LangString yaiWelcomeText 1049 "YAiPlayer — современный IPTV-плеер для просмотра ваших плейлистов и Stalker-порталов на компьютере, Android TV и смартфоне.$\r$\n$\r$\n• Работает с плейлистами M3U, Xtream и Stalker-порталами: телегид, архив передач, избранное, фильмы и сериалы.$\r$\n• Встроенное радио и один аккаунт на всех устройствах: избранное и настройки всегда с вами.$\r$\n$\r$\nВажно: плеер не содержит и не хранит никаких телеканалов, плейлистов и источников. Вы добавляете свои источники сами — от вашего провайдера.$\r$\n$\r$\nАккаунт: зарегистрируйтесь в приложении или на сайте yaiplayer.pages.dev и входите тем же логином на ТВ, телефоне и компьютере."
  LangString yaiWelcomeText 1033 "YAiPlayer is a modern IPTV player for watching your own playlists and Stalker portals on your computer, Android TV and phone.$\r$\n$\r$\n• Works with M3U playlists, Xtream and Stalker portals: TV guide, catch-up, favorites, movies and series.$\r$\n• Built-in radio and one account on all your devices: favorites and settings go with you.$\r$\n$\r$\nImportant: the player does not contain or store any channels, playlists or sources. You add your own sources yourself, from your provider.$\r$\n$\r$\nAccount: sign up in the app or at yaiplayer.pages.dev and use the same login on your TV, phone and computer."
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
