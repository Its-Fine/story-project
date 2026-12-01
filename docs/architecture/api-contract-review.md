# Сверка переданного API и Postman с кодом

Проверены «Запросы 3.xlsx.pdf», переданная коллекция `Story.postman_collection.json`
и действующие контроллеры/DTO (24–28.11.2026). Gateway разделяет внешние пути на
`/api/v1/auth/**`, `/api/v1/participant/**`, `/api/v1/admin/**` и
`/api/v1/reports/**`. PDF и исходная коллекция — ориентиры; источником истины
остаются код и опубликованные OpenAPI JSON. Поля не переименовываются массово без
перехода frontend.

| Раздел | Реальное состояние | Решение |
|---|---|---|
| Auth signup | JSON использует `first_name`, `last_name`, `birth_date`, `parent_consent`; PDF — camelCase | Сохранить работающий контракт, отдельно согласовать унификацию |
| Auth response | `access_token`, refresh в HttpOnly cookie `refreshToken`; PDF — `accessToken` | Сохранить совместимость с текущим frontend |
| Auth дополнительные маршруты | Есть `/me`, `/logout`, `/logout-all`, `PUT /reset`, отсутствующие в PDF | Включены в OpenAPI; reset требует текущий пароль, logout отзывает серверную сессию |
| Account GET | Возвращает `applicationsCount`, PDF — `contestsCount` | Это разные показатели, не переименовывать механически |
| Account PUT | `RequestUserDataDto`/service меняют имя и фамилию; дата рождения из PDF не реализована | Отдельно решить правила смены возраста после подачи заявки |
| Applications | CRUD реализован; owner-scoped запросы скрывают чужие заявки, DTO имеют дополнительные поля состояния | Негативные интеграционные тесты проверяют чтение, изменение и удаление чужих ресурсов |
| Works download | Ответ — байты с Content-Type файла, а не `multipart/form-data` | Исправить описание контракта при OpenAPI; загрузка остаётся multipart |
| Contests | `/all` и `/contests` относятся к participant API; административный CRUD находится в `story-admin` | Периоды отдельных номинаций оставлены будущим расширением; общий приём уже управляется из БД |
| Admin user access | Старый `/access` меняет `closedAccess`; реальная блокировка выполняется новым `/banned`. Роли меняются через `/roles` | Сохранить `/access` для совместимости; блокировка и роли требуют текущий пароль и пишутся в аудит |
| Admin password | DTO требует `currentPassword` и `newPassword`, PDF — только `password` | Не ослаблять подтверждение пароля; альтернативная версия с Keycloak рассматривается отдельно |
| Admin contests | CRUD реализован в `story-admin` по `/admin/contests` | Удаление запрещено при наличии связанных заявок |
| Event status | Поддерживаются `close` и `closed`; глобальное состояние хранится в `event_settings` отдельно от `closedAccess` | Сохранять совместимость обоих имён и защищать одновременные изменения версией записи |
| Reports | Внешний `/api/v1/reports/applications/excel` обслуживается `story-admin` | Сохранять отдельное административное пространство Gateway |

## Расхождения исходной Postman-коллекции

- `baseUrl` должен быть `http://localhost:3000/api/v1`, а participant-запросы
  используют `http://localhost:3000/api/v1/participant`; прямые порты Java-сервисов
  с хоста недоступны;
- signup в исходной коллекции использует camelCase, но текущий auth-контракт требует
  `first_name`, `last_name`, `birth_date`, `parent_consent`;
- отсутствовали `/auth/me`, `/auth/logout`, `/auth/logout-all`, `/auth/reset`;
- отсутствовали смена статуса заявки, оценивание работы, роли, реальная блокировка
  пользователя и Excel-отчёт;
- refresh-токен передаётся HttpOnly cookie и не копируется вручную в Bearer header.

Актуальная импортируемая коллекция хранится в `docs/postman`.

## Владение текущими маршрутами

| Текущий сервис | Внешние маршруты Gateway | Пространство API |
|---|---|---|
| `story-auth` | `/api/v1/auth/signup`, `/login`, `/refresh`, `/logout`, `/logout-all`, `/me`, `/reset` | auth API |
| `story-back` | `/api/v1/participant/account/**`, `/applications/**`, `/works/**`, `/contests/**`, `/event/status` | participant API |
| `story-admin` | `/api/v1/admin/users/**`, `/applications/**`, `/works/**`, `/event/status` | administrative API |
| `story-admin` | `/api/v1/reports/applications/excel` | administrative reports |

Сервисы физически разделены, но используют общую PostgreSQL с разными правами.
Gateway не является средством авторизации: JWT, permissions, ban и ownership
проверяются внутри соответствующего сервиса.

## Групповые заявки и файлы

Аккаунт, отправивший групповую заявку, является её единственным владельцем в API.
Участники из `members` описывают состав команды, но не становятся совладельцами и
не получают доступ к заявке или файлам. Имена и даты рождения обязательны,
одинаковые участники в одной заявке отклоняются.

При загрузке работа записывается в БД и MinIO в рамках согласованного сценария:
ошибка MinIO откатывает транзакцию, а ошибка фиксации БД запускает удаление уже
загруженного объекта. При удалении заявки или работы объект сначала ставится в
сохраняемую очередь `storage_cleanup_tasks`; повторная очистка MinIO выполняется
после фиксации БД и переживает временную недоступность хранилища и рестарт.
