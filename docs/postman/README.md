# Postman для Story Project

Коллекция хранится в формате Postman Local Resources в каталоге
`docs/postman/Story Project — current API` и подключена через
`.postman/resources.yaml`. Откройте `C:\story-project` в разделе Local Files
Postman — коллекция появится автоматически. Она обращается к единой точке входа
Gateway:

```text
Auth/admin:  http://localhost:3000/api/v1
Participant: http://localhost:3000/api/v1/participant
```

## Быстрый порядок проверки

1. Заполните переменные `email`, `password`, `adminEmail`, `adminPassword`.
2. Выполните `Auth / Login participant` или `Auth / Login administrator`.
   Успешный запрос автоматически сохранит `access_token` в `accessToken`.
3. Выполняйте participant- или admin-запросы. Participant-папка использует
   `participantBaseUrl`, остальные запросы — `baseUrl`. Bearer-токен
   подставляется автоматически на уровне коллекции.
4. Refresh использует HttpOnly cookie `refreshToken`. Postman сохраняет его из
   ответа login автоматически; вручную копировать cookie в Bearer header не нужно.
   Каждый Refresh меняет refresh-токен и автоматически сохраняет новый
   `accessToken`.
5. Logout отзывает текущую серверную сессию и удаляет `accessToken` из переменных
   коллекции. Logout all devices отзывает все сессии пользователя. После этих
   запросов защищённые API должны возвращать 401 до нового входа.
6. После создания заявки сохраните её ID в `appId`, а после загрузки работы — ID
   в `workId`.

## Автоматические проверки

После выполнения запроса результат проверок отображается в ответе Postman. Тесты
добавлены для входа участника и администратора, текущего пользователя, ротации
токена, logout, выхода со всех устройств, смены пароля, списка конкурсов, статуса
мероприятия и списка административных заявок.

Папка `Security` не требует логина и проверяет три отрицательных сценария:

- participant API без токена возвращает 401;
- admin API без токена возвращает 401;
- устаревший маршрут `/api/v1/event/status` возвращает 404.

Административная папка также содержит CRUD номинаций и централизованное управление
ролями. Изменение permissions роли начинает действовать со следующего запроса:
сервисы загружают актуальные разрешения из БД, а не доверяют старой роли в JWT.

Регистрация использует snake_case только там, где это явно закреплено текущим
auth-контрактом: `first_name`, `last_name`, `birth_date`, `password_again`,
`parent_consent`. Остальные DTO используют camelCase.

Не сохраняйте реальные production-пароли или токены внутри коллекции.
