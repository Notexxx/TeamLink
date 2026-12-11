# TeamLink

Два настольных клиента коммуникационной системы на Kotlin и Compose Multiplatform.

- **TeamLink Manager** — управление проектами, участниками, темами, категориями и учётными записями.
- **TeamLink Workspace** — проекты участника, обсуждения и материалы.
- **client-core** — общие экраны диалогов, почты, поиска, уведомлений и профиля.

## Запуск

Установите JDK 21. Откройте корень проекта и запустите в отдельных терминалах.

| Клиент | Windows (PowerShell) | Linux и macOS |
| --- | --- | --- |
| Manager | `.\gradlew.bat :app-manager:run` | `./gradlew :app-manager:run` |
| Workspace | `.\gradlew.bat :app-executor:run` | `./gradlew :app-executor:run` |

Войдите как Елена Иванова в Manager и как Артём Красавин в Workspace. В обоих клиентах откройте «Сайт клиента». Для проверки администрирования откройте Manager под профилем Владислава Солонина.

Демо использует общий локальный каталог `~/.teamlink-demo` для обоих приложений. Вход доступен через выбор демо-профиля. Интеграция с серверной авторизацией, REST, WebSocket и отправкой уведомлений на e-mail остаётся отдельным этапом.

## Сборка

`./gradlew :client-core:test` проверяет навигацию и сценарии работы с демо-данными.

`./gradlew :app-manager:packageDistributionForCurrentOS :app-executor:packageDistributionForCurrentOS` собирает установщики для текущей системы. В Windows используйте `.\gradlew.bat`. Результаты находятся в `app-manager/build/compose/binaries` и `app-executor/build/compose/binaries`.
