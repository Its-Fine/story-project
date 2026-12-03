# Полная настройка Jenkins на Linux

Эта инструкция описывает установку Jenkins для Story Project на Linux с нуля:
controller и доверенный Docker-agent, GitHub webhook, Docker Registry,
production deploy по SSH, HTTPS, резервное копирование и обновление.

Команды ниже рассчитаны на Ubuntu 22.04/24.04 или Debian 12. Jenkins запускается
из репозитория в Docker Compose, поэтому Java, Maven и Node на хост устанавливать
не нужно.

## 1. Схема развёртывания

Рекомендуются две Linux-машины:

1. **CI-хост** — Jenkins controller и контейнер `story-jenkins-agent`.
2. **Production-хост** — Docker Engine с приложением, PostgreSQL и MinIO.

Controller не имеет доступа к Docker socket и не выполняет сборки. Socket
`/var/run/docker.sock` подключён только к доверенному agent-контейнеру с меткой
`story-docker`. Такой доступ эквивалентен административному доступу к CI-хосту:
не запускайте в этом Jenkins непроверенные Jenkinsfile.

Разместить CI и приложение на одной машине технически можно, но для production
это хуже из-за общей точки отказа и общих ресурсов.

## 2. Что подготовить заранее

- Linux-сервер с 4 ГБ RAM и 50 ГБ свободного места как практический минимум;
- пользователь с `sudo`;
- домен Jenkins, например `jenkins.example.edu`;
- HTTPS-сертификат для домена;
- GitHub-доступ к репозиторию;
- Docker Registry и учётная запись с правом push/pull;
- домен production-приложения;
- отдельный Linux-пользователь для deploy на production-хосте.

Открывать наружу нужно только `22/tcp`, `80/tcp` и `443/tcp`. Не открывайте
`2375/tcp`, Docker socket и Jenkins `8081/tcp` в интернет.

## 3. Установка Docker на CI-хосте

Установите Docker Engine, Buildx и Docker Compose plugin по официальной
инструкции для своей системы:

- Ubuntu: <https://docs.docker.com/engine/install/ubuntu/>
- Debian: <https://docs.docker.com/engine/install/debian/>
- Compose plugin: <https://docs.docker.com/compose/install/linux/>

Добавьте только доверенного администратора CI в группу `docker`:

```bash
sudo usermod -aG docker "$USER"
newgrp docker
docker version
docker compose version
docker run --rm hello-world
```

Членство в группе `docker` даёт права уровня root. Не добавляйте туда обычных
пользователей сервера.

## 4. Получение проекта

```bash
sudo install -d -o "$USER" -g "$USER" /opt/story-project
git clone https://github.com/Its-Fine/story-project.git /opt/story-project
cd /opt/story-project
git switch main
```

Перед запуском проверьте, что рабочее дерево чистое:

```bash
git status --short
```

## 5. Production-настройки Story Project

Создайте локальный env-файл из шаблона:

```bash
cp Story-Data/.env.example Story-Data/.env
chmod 600 Story-Data/.env
nano Story-Data/.env
```

Заполните все обязательные значения. Для production обязательно:

- отдельные случайные пароли БД;
- `STORY_JWT_SECRET` не короче 32 случайных байт в Base64;
- `STORY_COOKIE_SECURE=true`;
- точный HTTPS origin в `STORY_CORS_ALLOWED_ORIGINS`;
- `STORY_BOOTSTRAP_ADMIN_ENABLED=false` после одноразового создания администратора;
- `STORY_FLYWAY_BASELINE_ON_MIGRATE=false` после подтверждённой baseline-процедуры.

Проверка без запуска:

```bash
bash Story-Data/tools/storyctl.sh check-config
```

Подробности находятся в [инструкции по конфигурации](configuration.md) и
[инструкции по миграциям](database-migrations.md).

## 6. Секреты и SSH-ключи локального Jenkins-agent

Перейдите в корень проекта и создайте отдельные ключи agent. Они не используются
для production deploy.

```bash
cd /opt/story-project
umask 077

ssh-keygen -q -t ed25519 -N '' \
  -C story-jenkins-agent \
  -f jenkins/agent_id_ed25519

ssh-keygen -q -t ed25519 -N '' \
  -C story-jenkins-agent-host \
  -f jenkins/agent_host_ed25519_key

mkdir -p jenkins/agent_known_hosts
awk '{print "agent "$1" "$2}' jenkins/agent_host_ed25519_key.pub \
  > jenkins/agent_known_hosts/known_hosts
```

Создайте `jenkins/.env`. Команда не печатает сгенерированный пароль:

```bash
admin_password="$(openssl rand -base64 32 | tr -d '\n')"
agent_public_key="$(cat jenkins/agent_id_ed25519.pub)"

cat > jenkins/.env <<EOF
JENKINS_ADMIN_ID=admin
JENKINS_ADMIN_PASSWORD=$admin_password
JENKINS_URL=https://jenkins.example.edu/
JENKINS_BIND_ADDRESS=127.0.0.1
JENKINS_AGENT_SSH_PUBKEY=$agent_public_key
EOF

unset admin_password agent_public_key
chmod 600 jenkins/.env jenkins/agent_id_ed25519 \
  jenkins/agent_host_ed25519_key
```

Замените `jenkins.example.edu` своим доменом. Файлы `.env` и закрытые ключи
игнорируются Git; не копируйте их в репозиторий или сообщения.

## 7. Запуск Jenkins

```bash
docker compose \
  --file jenkins/docker-compose.yml \
  --env-file jenkins/.env \
  up --detach --build
```

Проверка:

```bash
docker compose --file jenkins/docker-compose.yml ps
docker compose --file jenkins/docker-compose.yml logs --tail=100 jenkins
docker compose --file jenkins/docker-compose.yml logs --tail=100 agent
curl --fail http://127.0.0.1:8081/login
```

Пароль администратора можно посмотреть только на сервере:

```bash
sed -n 's/^JENKINS_ADMIN_PASSWORD=//p' jenkins/.env
```

Configuration as Code автоматически создаёт:

- `story-project-local` — проверка текущих локальных файлов;
- `story-project-main` — checkout `main`, тесты и сборка образов;
- `story-maintenance` — безопасные операции status/start/logs/restart/update.

## 8. HTTPS через Nginx

Jenkins по умолчанию привязан к `127.0.0.1:8081`, поэтому снаружи он должен
открываться только через reverse proxy.

```bash
sudo apt-get update
sudo apt-get install -y nginx
```

Пример `/etc/nginx/sites-available/story-jenkins`:

```nginx
server {
    listen 80;
    server_name jenkins.example.edu;
    return 301 https://$host$request_uri;
}

server {
    listen 443 ssl http2;
    server_name jenkins.example.edu;

    ssl_certificate /etc/letsencrypt/live/jenkins.example.edu/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/jenkins.example.edu/privkey.pem;

    location / {
        proxy_pass http://127.0.0.1:8081;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Host $host;
        proxy_set_header X-Forwarded-Port 443;
        proxy_set_header X-Forwarded-Proto https;
        proxy_set_header Upgrade $http_upgrade;
        proxy_set_header Connection "upgrade";
        proxy_request_buffering off;
    }
}
```

Активируйте конфигурацию:

```bash
sudo ln -s /etc/nginx/sites-available/story-jenkins \
  /etc/nginx/sites-enabled/story-jenkins
sudo nginx -t
sudo systemctl reload nginx
```

Получите сертификат своим штатным способом, например Certbot. После запуска
откройте `https://jenkins.example.edu/` и убедитесь, что Jenkins не показывает
ошибку reverse proxy.

Официальная справка Jenkins:
<https://www.jenkins.io/doc/book/system-administration/reverse-proxy-configuration-with-jenkins/>

## 9. GitHub webhook

В образ включён Jenkins GitHub plugin, а `story-project-main` имеет
`githubPush` trigger.

В GitHub откройте **Settings → Webhooks → Add webhook**:

- Payload URL: `https://jenkins.example.edu/github-webhook/`;
- Content type: `application/json`;
- события: только push;
- Active: включено.

После сохранения GitHub должен показать успешный ping. Push в `main` запускает
`story-project-main`. Публикация и deploy всё равно выключены по умолчанию.

Текущая JCasC-конфигурация создаёт обычный Pipeline для `main`, а не
Multibranch Pipeline. Для автоматических проверок Pull Request нужен отдельный
Multibranch job и GitHub credential с минимальными правами чтения.

## 10. Docker Registry

Создайте в Registry отдельную техническую учётную запись. В Jenkins откройте
**Manage Jenkins → Credentials → System → Global credentials → Add Credentials**
и добавьте:

| ID | Тип | Значение |
|---|---|---|
| `story-registry` | Username with password | технический пользователь Registry |

Проверьте сначала тестовую публикацию:

1. Откройте `story-project-main`.
2. Нажмите **Build with Parameters**.
3. Укажите `PUBLISH_IMAGES=true`.
4. Укажите `IMAGE_REPOSITORY=registry.example.com/story`.
5. Оставьте `DEPLOY_TO_PRODUCTION=false`.

Образы публикуются только из `main` и получают неизменяемый тег из первых
12 символов commit SHA. Тег `latest` для deploy не используется.

## 11. Production-пользователь и SSH

На production-хосте установите Docker Engine и Compose plugin, затем создайте
отдельного пользователя:

```bash
sudo adduser --disabled-password --gecos '' story-deploy
sudo usermod -aG docker story-deploy
sudo install -d -m 700 -o story-deploy -g story-deploy \
  /home/story-deploy/.ssh
```

На доверенной административной машине создайте отдельный deploy-ключ:

```bash
ssh-keygen -t ed25519 -f ~/.ssh/story-production-deploy
ssh-copy-id -i ~/.ssh/story-production-deploy.pub \
  story-deploy@production.example.edu
```

Проверьте:

```bash
ssh -i ~/.ssh/story-production-deploy \
  story-deploy@production.example.edu docker version
```

Добавьте закрытый ключ в Jenkins Credentials:

| ID | Тип | Username |
|---|---|---|
| `story-production-ssh` | SSH Username with private key | `story-deploy` |

Пользователь в группе `docker` имеет административные права на production-хосте.
Ключ должен использоваться только Jenkins и регулярно заменяться.

Добавьте проверенный SSH host key production-сервера в
`/home/jenkins/.ssh/known_hosts` внутри agent volume. Сначала сравните
fingerprint через отдельный доверенный канал, затем:

```bash
docker exec story-jenkins-agent mkdir -p /home/jenkins/.ssh
ssh-keyscan -H production.example.edu > /tmp/story-production-known-host
docker cp /tmp/story-production-known-host \
  story-jenkins-agent:/home/jenkins/.ssh/known_hosts
docker exec story-jenkins-agent \
  chown -R jenkins:jenkins /home/jenkins/.ssh
rm /tmp/story-production-known-host
```

Не добавляйте ключ хоста вслепую: сначала проверьте fingerprint.

## 12. Production env credential

При запуске через `jenkins/docker-compose.yml` файл `Story-Data/.env`
монтируется read-only и JCasC автоматически создаёт Secret file credential
`story-production-env`. Не создавайте второй credential с тем же ID.

Перед deploy проверьте:

```bash
chmod 600 Story-Data/.env
bash Story-Data/tools/storyctl.sh check-config
```

## 13. Первый production deploy

Сначала успешно выполните обычную сборку и публикацию. Затем запустите
`story-project-main` с параметрами:

- `PUBLISH_IMAGES=true`;
- `DEPLOY_TO_PRODUCTION=true`;
- `IMAGE_REPOSITORY=registry.example.com/story`;
- `DEPLOY_DOCKER_HOST=ssh://story-deploy@production.example.edu`;
- `DEPLOY_IMAGE_TAG` оставить пустым для SHA текущей сборки.

Jenkins запросит ручное подтверждение. После него pipeline:

1. войдёт в Registry через credential `story-registry`;
2. проверит Compose-конфигурацию;
3. скачает commit-tagged образы;
4. запустит Flyway;
5. по одному обновит backend, auth, admin и frontend;
6. дождётся healthcheck каждого сервиса и выполнит logout из Registry.

После deploy проверьте сайт, Gateway health, вход участника и администратора,
загрузку файла и журналы сервисов.

## 14. Откат

Откат приложения выполняется повторным запуском pipeline:

- `DEPLOY_TO_PRODUCTION=true`;
- `DEPLOY_IMAGE_TAG=<SHA ранее успешной версии>`;
- остальные production-параметры без изменений.

Миграции БД автоматически назад не откатываются. Любая production-миграция
должна быть обратно совместимой, а перед опасным изменением нужен проверенный
backup PostgreSQL и MinIO.

## 15. Резервное копирование Jenkins

Jenkins home хранится в Docker volume `jenkins-home`. Перед резервной копией
узнайте фактическое имя:

```bash
docker volume ls | grep jenkins-home
```

Для согласованной копии остановите controller, не останавливая agent:

```bash
docker compose --file jenkins/docker-compose.yml stop jenkins
sudo install -d -m 700 /srv/backups/jenkins
docker run --rm \
  -v jenkins_jenkins-home:/source:ro \
  -v /srv/backups/jenkins:/backup \
  alpine sh -c 'tar -czf /backup/jenkins-home.tar.gz -C /source .'
docker compose --file jenkins/docker-compose.yml start jenkins
```

Если имя volume отличается, замените `jenkins_jenkins-home`. Храните backup
зашифрованным и отдельно от сервера. Отдельно сохраните:

- `jenkins/.env`;
- agent и production SSH-ключи;
- production `Story-Data/.env`;
- инструкции восстановления и список версий образов.

Периодически проверяйте восстановление на отдельной машине. Официальная
инструкция: <https://www.jenkins.io/doc/book/system-administration/backing-up/>.

## 16. Обновление Jenkins

Перед обновлением сделайте backup. Затем:

```bash
cd /opt/story-project
git pull --ff-only
docker compose --file jenkins/docker-compose.yml build --pull
docker compose --file jenkins/docker-compose.yml up --detach
docker compose --file jenkins/docker-compose.yml ps
```

После обновления запустите `story-project-local`, затем
`story-project-main` без публикации и deploy.

## 17. Диагностика

```bash
# Состояние
docker compose --file jenkins/docker-compose.yml ps

# Логи controller и agent
docker compose --file jenkins/docker-compose.yml logs --tail=200 jenkins
docker compose --file jenkins/docker-compose.yml logs --tail=200 agent

# Проверка Docker из agent
docker exec story-jenkins-agent docker version
docker exec story-jenkins-agent docker compose version

# Проверка места
df -h
docker system df

# Проверка HTTPS
curl -I https://jenkins.example.edu/login
```

Не используйте `docker compose down -v`: параметр `-v` удалит Jenkins home.
Не запускайте `docker system prune --volumes` без отдельной проверки списка
удаляемых данных.

## 18. Итоговый checklist

- [ ] Jenkins открывается только по HTTPS.
- [ ] Порт 8081 доступен только на loopback.
- [ ] Controller не имеет Docker socket.
- [ ] Agent online и имеет метку `story-docker`.
- [ ] Созданы три задачи JCasC.
- [ ] GitHub webhook получает успешный ответ.
- [ ] Обычная сборка проходит без публикации.
- [ ] Тестовый Registry принимает commit-tagged образы.
- [ ] Production SSH host key проверен.
- [ ] Deploy требует ручного подтверждения.
- [ ] Проверены healthcheck и откат на предыдущий тег.
- [ ] Настроены и проверены backup Jenkins, PostgreSQL и MinIO.
