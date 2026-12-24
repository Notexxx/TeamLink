# TeamLink

Корпоративное пространство коммуникаций на едином стеке **Kotlin** (ННГУ, курс «Проектирование и архитектура программных систем»).

Включает проекты и участников, темы обсуждений с категориями, комментарии с вложениями (до 20 МБ), личный чат в реальном времени через WebSocket, внутреннюю почту с e-mail уведомлениями, полнотекстовый поиск PostgreSQL (GIN) и центр уведомлений.

## Модули репозитория

| Модуль | Назначение |
| --- | --- |
| `shared` | Общий KMP-контракт: `@Serializable` DTO, `enum`, маршруты `ApiPaths`, константы лимитов |
| `server` | Бэкенд на Ktor 3 (Netty), Exposed, HikariCP, Flyway, PostgreSQL 16, BCrypt, JWT, WebSocket, Jakarta Mail |
| `client-core` | Общая клиентская логика и UI Compose Multiplatform: `KtorApiClient`, `RealtimeClient`, `AuthStore`, чат, почта, поиск, уведомления |
| `app-manager` | Настольный клиент **TeamLink Manager** для `ADMIN` и `MANAGER` |
| `app-executor` | Настольный клиент **TeamLink Workspace** для `EXECUTOR` |
| `app-cli` | Консольный клиент **TeamLink CLI** для всех трёх ролей |

## Архитектура развёртывания

```mermaid
flowchart LR
    C["Desktop-клиенты (Manager / Workspace)"] -->|HTTPS/HTTP + WSS/WS| N["Nginx (:8088 / :443)"]
    CLI["TeamLink CLI"] -->|HTTPS/HTTP + WSS/WS| N
    N -->|/api/, /ws| B["Ktor Backend (:8080)"]
    N -->|/download/| D["Установщики MSI / DMG / DEB"]
    B -->|JDBC + Flyway| DB["PostgreSQL 16"]
    B -->|файлы UUID| U["Том uploads_data"]
    B -->|SMTP| M["Mailpit / внешний SMTP"]
```

## Быстрый запуск всего стека через Docker Compose

Требуется Docker 24+ с Docker Compose v2+.

1. Скопируйте шаблон переменных окружения:
   ```powershell
   Copy-Item deploy\.env.example deploy\.env
   ```
   > Перед публикацией на боевом сервере обязательно задайте надёжные `POSTGRES_PASSWORD` и `JWT_SECRET` (минимум 32 символа) и отключите `SEED_DEMO_USERS=false`.

2. Поднимите все контейнеры (`db`, `mailpit`, `backend`, `nginx`):
   ```powershell
   docker compose -f deploy\docker-compose.yml up -d --build
   ```
   Миграции Flyway (`V1`–`V4`) применяются автоматически при старте сервера.

3. Точки входа после запуска (при настройках по умолчанию):
   - Через Nginx: `http://localhost:8088/api/v1/health`, WebSocket: `ws://localhost:8088/ws?token=<jwt>`, страница загрузок: `http://localhost:8088/download/`
   - Прямой доступ к Ktor: `http://localhost:8080/api/v1/health`
   - Почтовый перехватчик Mailpit UI: `http://localhost:8025`
   - PostgreSQL 16 (только `127.0.0.1`): `localhost:5433` (внутри Docker-сети — `db:5432`)

4. Демо-учётные записи (создаются автоматически в пустой БД при `SEED_DEMO_USERS=true`):

| Роль | E-mail | Пароль | Клиент |
| --- | --- | --- | --- |
| `ADMIN` | `admin@teamlink.test` | `admin123` | `app-manager` |
| `MANAGER` | `manager@teamlink.test` | `manager123` | `app-manager` |
| `EXECUTOR` | `executor@teamlink.test` | `executor123` | `app-executor` |

## Настольные клиенты

Запуск из корня репозитория (требуется JDK 21):

```powershell
.\gradlew.bat :app-manager:run
.\gradlew.bat :app-executor:run
```

На экране входа укажите адрес сервера `http://localhost:8088` (через Nginx) или `http://localhost:8080` (напрямую к Ktor).

Сборка установщиков для текущей ОС (`MSI` / `DMG` / `DEB`):

```powershell
.\gradlew.bat :app-manager:packageDistributionForCurrentOS
.\gradlew.bat :app-executor:packageDistributionForCurrentOS
```

## Консольный клиент

Для сборки нужна JDK 21. Команды для Windows из корня проекта:

```powershell
.\gradlew.bat :app-cli:installDist
chcp 65001
.\app-cli\build\install\app-cli\bin\app-cli.bat --server http://localhost:8088
```

Для Linux и macOS используйте `./gradlew :app-cli:installDist` и `./app-cli/build/install/app-cli/bin/app-cli`.
По умолчанию клиент подключается к `http://localhost:8080`. Укажите адрес того же сервера,
что и в настольном приложении. Если в БД созданы демонстрационные пользователи, подойдут
учётные записи из таблицы выше. Для удалённого сервера нужен HTTPS.

Для пробы без сервера запустите `.\gradlew.bat -q :app-cli:run --args="--demo" --console=plain`.
Войдите как `manager@teamlink.test`, `executor@teamlink.test` или `admin@teamlink.test` с паролем `test`.
В этом режиме все изменения хранятся в памяти одного процесса до закрытия программы.
Переменная `TEAMLINK_AUTH_MOCK=true` также включает этот режим, если адрес не задан явно.
Для настоящих паролей запускайте собранный клиент в терминале. При запуске через Gradle ввод может быть виден.

Выбирайте пункты меню по номерам. Доступны проекты, обсуждения, материалы, чат, почта,
поиск, уведомления и профиль. Права определяет сервер. У администратора есть раздел управления
сотрудниками. Для отмены ввода наберите `/назад`. В меню `0` возвращает на уровень выше,
в главном меню завершает сеанс, на экране входа закрывает программу.
В чате выберите «К последним сообщениям», чтобы обновить историю. Счётчик уведомлений
обновляется при возвращении в главное меню после события WebSocket.

## Локальная разработка (IntelliJ IDEA)

Запустить только инфраструктуру (`postgres:16-alpine` и `mailpit`):

```powershell
docker compose -f deploy\docker-compose.dev.yml up -d
```

Сервер `:server` запускается из `ru.teamlink.server.ApplicationKt` с `JDK 21` (по умолчанию подключается к `localhost:5433` и `localhost:1025`).

## HTTPS/WSS в production

По умолчанию `deploy/nginx.conf` работает по HTTP для локального демо (клиент разрешает HTTP только для `localhost` / `127.0.0.1` / `[::1]`). Для боевого сервера используйте шаблон `deploy/nginx.tls.conf.example` с сертификатами в `deploy/certs/` (`TLS 1.2/1.3`, HSTS, редирект HTTP → HTTPS, WebSocket upgrade для `wss://`).

## Резервное копирование и восстановление (СТ-05)

Скрипт `deploy/backup.sh` сохраняет дамп PostgreSQL (`pg_dump -Fc`) и архив вложений (`uploads_data`) в каталог `backups/` и автоматически хранит последние `7` копий:

```sh
sh deploy/backup.sh
```

Пример восстановления БД из дампа:

```sh
docker compose -f deploy/docker-compose.yml exec -T db pg_restore -U teamlink -d teamlink --clean --if-exists < backups/teamlink-db-<TIMESTAMP>.dump
```

Остановка стека:

```powershell
docker compose -f deploy\docker-compose.yml down
```

(Добавить `-v` только если нужно полностью удалить тома `pgdata` и `uploads_data`.)

## Проверки и качество кода

```powershell
.\gradlew.bat check
```

Выполняет компиляцию всех 6 модулей, проверку стиля **Detekt + ktlint** и модульные/маршрутные автотесты (**JUnit 5**, **Ktor `testApplication`**, **MockK**; зависимости **Testcontainers** подключены в каталоге версий для будущих интеграционных тестов с PostgreSQL). В GitHub Actions тот же чек запускается автоматически на каждый PR и push в `main`.

## Проектная документация

- `docs/1_Концепция_проекта_TeamLink_v1.1.docx`
- `docs/2_Структура_проекта_TeamLink_v1.1.docx`
- `docs/3_Функциональная_спецификация_TeamLink_v1.1.docx`
