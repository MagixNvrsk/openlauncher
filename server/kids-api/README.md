# kids-api — API KidsHome Remote

Лёгкий серверный API на Python 3 (только stdlib + SQLite WAL), слушает `127.0.0.1:8094`
за nginx на `https://api.nexserv.ru`. Один процесс, без сторонних зависимостей.

## Запуск

    python3 -m kids_api --host 127.0.0.1 --port 8094 --db /opt/kids-api/data/kids.db

Переменные окружения:

- `KIDS_DB_PATH` — путь к SQLite (по умолчанию `/opt/kids-api/data/kids.db`);
- `KIDS_BOT_TOKEN` — Bearer-токен внутреннего API для `kids-bot`;
- `KIDS_ADMIN_TOKEN` — Bearer-токен внутреннего API для админ-кабинета.

## Тесты

    python3 -m unittest tests.test_api -v

## Эндпоинты

Публичные (через nginx, только `/v1/`):

- `GET /v1/health`
- `POST /v1/device/enroll` `{"code": "...", "device_name": "...", "app_version": "..."}` →
  `{device_id, token, policy_version, sync_interval_minutes, server_time}`
- `POST /v1/device/sync` (Bearer device token)
  `{policy_version, vpn_state, do_state, app_version, pending_requests[]}` →
  `{policy_version, policy, decisions[], sync_interval_minutes, server_time}`
- `POST /v1/device/unenroll` (Bearer device token)

Внутренние (только localhost, Bearer `KIDS_BOT_TOKEN` / `KIDS_ADMIN_TOKEN`):

- заявки родителей: `POST /internal/v1/parent-requests`,
  `GET /internal/v1/parent-requests?status=&max_user_id=`,
  `POST /internal/v1/parent-requests/<id>/decide`;
- семьи: `GET/POST /internal/v1/families`, `GET /internal/v1/families/<id>`;
- родители: `GET/POST /internal/v1/families/<id>/parents`,
  `GET /internal/v1/parents/by-max-user?max_user_id=`;
- дети: `GET/POST /internal/v1/families/<id>/children`, `PATCH /internal/v1/children/<id>`;
- устройства: `GET /internal/v1/families/<id>/devices`, `GET/PATCH /internal/v1/devices/<id>`,
  `POST /internal/v1/devices/<id>/revoke`;
- коды привязки (10 мин, одноразовые): `POST/GET /internal/v1/families/<id>/pairing-codes`;
- политика: `GET/PUT /internal/v1/devices/<id>/policy`;
- запросы времени: `GET /internal/v1/time-requests?status=&family_id=&device_id=`,
  `POST /internal/v1/time-requests/<id>/decide`;
- админы (только admin-токен): `GET/POST /internal/v1/admin-users`,
  `GET/PATCH /internal/v1/admin-users/<id>`,
  `POST /internal/v1/admin-users/credentials-lookup` (для kids-admin: проверка пароля/TOTP);
- аудит: `GET /internal/v1/audit?limit=&family_id=&action=`,
  `POST /internal/v1/audit` (только admin-токен: события админ-кабинета `admin_ui.*`).

## Безопасность

- device-токены: `secrets.token_urlsafe(32)` (256 бит), в БД только SHA-256; отзыв — `revoked_at`;
- коды привязки: 8 цифр, SHA-256 в БД, TTL 10 минут, одноразовые;
- внутренние эндпоинты доступны только с loopback и требуют отдельный токен (bot / admin);
- `audit_log` хранится 90 дней (автоочистка раз в час при обращении + `prune_audit`);
- PIN/SMS/контакты/экран/трафик не принимаются и не логируются; тела запросов не пишутся в журнал;
- payload политики валидируется (`policy.py`): `time_mode` ∈ `not_configured|unlimited|limited`,
  интервал синхронизации ∈ 15/30/60/120/240, размер ≤ 64 КБ;
- БД — `/opt/kids-api/data/kids.db` (SQLite WAL), пользователь сервиса `kidsapi`.

## Деплой

Шаблоны в `deploy/`:

- `kids-api.service` → `/etc/systemd/system/kids-api.service`;
- `kids-api.nginx.conf` → `/etc/nginx/conf.d/kids-api.conf` (после выпуска сертификата `api.nexserv.ru`);
- `env.example` → `/etc/kids-api/env` (`chmod 600 root:root`, токены генерировать на сервере);
- `backup-service-kids-api`, `restore-service-kids-api` → `/usr/local/bin/`.

Код — в `/opt/kids-api/` (root:root), БД — в `/opt/kids-api/data/kids.db` (пользователь `kidsapi`).
