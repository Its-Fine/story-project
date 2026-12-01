# Story Frontend

Фронтенд для системы Story на React + TypeScript (Create React App).

## Запуск

Для hot reload сначала запустите контейнерный Gateway на порту 3001, затем
React development server на порту 3000. Значения в `.env.development` уже
соответствуют этой схеме:

```powershell
$env:STORY_FRONTEND_HOST_PORT = '3001'
Set-Location ..\Story-Data
docker compose up -d --build
Set-Location ..\Story-Front
npm ci
npm start
```

Участник обращается к `/api/v1/participant`, авторизация — к `/api/v1/auth`,
а административные операции — к `/api/v1/admin` и `/api/v1/reports`. При
изменении порта Gateway переопределите `REACT_APP_API_URL`, `REACT_APP_AUTH_URL`
и `REACT_APP_ADMIN_URL` перед `npm start`.

## Сборка для продакшена

```bash
npm ci
npm run build
```

Docker-сборка использует относительные same-origin пути и не зависит от локального
порта 3001.

## Docker

Фронтенд собирается в Docker через `Dockerfile` в этой директории и раздаётся через nginx.
