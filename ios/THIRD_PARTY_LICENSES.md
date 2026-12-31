# Сторонние библиотеки

Ниже — библиотеки, которые подключает сборка ядра и приложения.

| Библиотека | Версия | Лицензия | Где используется |
|---|---|---|---|
| Kotlin standard library | 2.0.21 | Apache-2.0 | всё ядро |
| kotlinx.coroutines | 1.8.1 | Apache-2.0 | сеть и клиенты источников |
| kotlinx.serialization | 1.6.3 | Apache-2.0 | разбор JSON |
| kotlinx-datetime | 0.6.1 | Apache-2.0 | даты и часовые пояса |
| Ktor client core | 2.3.12 | Apache-2.0 | HTTP на всех платформах |
| Ktor client CIO | 2.3.12 | Apache-2.0 | HTTP на JVM |
| Ktor client Darwin | 2.3.12 | Apache-2.0 | HTTP на iOS |
| Okio | 3.9.0 | Apache-2.0 | распаковка gzip |
| OkHttp MockWebServer | 4.12.0 | Apache-2.0 | только JVM-тесты |
| JUnit | 4.13.2 | EPL-1.0 | только JVM-тесты, в приложение не входит |
| MobileVLCKit | 3.7.5 | LGPL-2.1 | второй движок плеера, динамический `MobileVLCKit.xcframework` |
| Onest (шрифт) | 2021 | SIL OFL 1.1 | интерфейс, текст лицензии `App/Fonts/OFL.txt` |

JUnit нужен лишь для запуска уже существующих тестов и в поставку приложения не входит.

MobileVLCKit подключается динамическим фреймворком и не линкуется статически. Исходники: https://code.videolan.org/videolan/VLCKit. Готовый архив: https://artifacts.videolan.org/VLCKit/MobileVLCKit/MobileVLCKit-3.7.5-a213fd11-6de05adc.tar.xz. Текст LGPL-2.1 лежит в архиве как `COPYING.txt`. Заменить библиотеку можно, подменив `Vendor/MobileVLCKit.xcframework` и пересобрав приложение.
