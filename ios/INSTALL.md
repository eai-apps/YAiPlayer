# Установка на iPhone и iPad с MacBook

## Одной командой (основной способ)

Xcode установлен, в нём выполнен вход в Apple ID, iPhone подключён кабелем. В Терминале:

`curl -fsSL https://raw.githubusercontent.com/eai-apps/YAiPlayer/test/ios/tools/ios-install/install.sh | bash`

Скрипт берёт готовую сборку из ветки `ios-build`, подписывает и ставит. Проверка: `.github/workflows/ios-install.yml` (без Apple ID и телефона).

## Вручную через Xcode (запасной способ)

Нужны Xcode из App Store, кабель и обычный Apple ID. С бесплатным Apple ID приложение работает 7 дней, потом его ставят заново тем же способом; данные остаются, если приложение не удалять.

1. Скачать `YAiPlayer-iOS-Xcode.zip` из ветки `ios-build`, распаковать, открыть `YAiPlayer.xcodeproj`.
2. Xcode → Settings → Accounts → «+» → Apple Account: войти.
3. Проект YAiPlayer → TARGETS → YAiPlayer → Signing & Capabilities → Automatically manage signing → Team: Personal Team.
4. Подключить iPhone, выбрать его вверху окна, нажать ▶.
5. На iPhone: Настройки → Конфиденциальность и безопасность → Режим разработчика; затем Основные → VPN и управление устройством → доверять.

В архиве уже лежат готовые ядро и MobileVLCKit: Gradle и Java не нужны.
`YAiPlayer-iOS.ipa` — неподписанная сборка для программ, которые подписывают сами.
