# Коды клавиш пульта

| Действие | Обычная клавиатура | Tizen | webOS | Android TV / Fire |
|---|---|---|---|---|
| Вверх / вниз / влево / вправо | 38 / 40 / 37 / 39 | те же | те же | те же |
| OK | 13 Enter | 13 | 13 | 13 / DPAD_CENTER 23 |
| Back | 27 Escape, 8 Backspace | 10009 | 461 | 4 / 27 |
| Красная / зелёная / жёлтая / синяя | F1–F4 | 403 / 404 / 405 / 406 | 403–406 | 403–406 |
| Play | MediaPlay | 415 | 415 | 126 |
| Pause | MediaPause, 19 | 19 | 19 | 19 |
| Play/Pause | Space, 85 | 10252 | — | 85 |
| FF | MediaFastForward | 417 | 417 | 127 |
| RW | MediaRewind | 412 | 412 | 89 |
| Stop | MediaStop | 413 | 413 | 90 |
| CH+ / CH- | ChannelUp/Down | 427 / 428 | 33 / 34 | 166 / 167 |
| Info | Info | 457 | — | — |
| Цифры | 48–57, 96–105 | те же | те же | те же |

Регистрация клавиш Tizen: `tizen.tvinputdevice.registerKey` только внутри try/catch.
