# Локальный Jenkins и браузерная утилита Story Project

Каталог запускает Jenkins LTS controller и отдельный Linux-agent в Docker.
Controller не получает Docker socket и сам не выполняет сборки. Socket подключён
только к контейнеру story-jenkins-agent, который имеет метку story-docker.

> Важно: доступ к /var/run/docker.sock даёт agent-контейнеру права уровня
> администратора Docker-хоста. Запускайте этот набор только на доверенном
> компьютере и не выполняйте в нём чужие Jenkinsfile.

## Запуск на Windows с Docker Desktop

    .\jenkins\setup.ps1

Скрипт автоматически создаёт локальный SSH-ключ agent, отдельный постоянный SSH
host key, добавляет credentials в Jenkins Configuration as Code, собирает оба
контейнера и подключает agent с обязательной проверкой host key.

Jenkins открывается по адресу <http://localhost:8081/>. Пользователь — admin.
Случайный пароль находится в jenkins/.env; .env и закрытые ключи игнорируются
Git.

Создаются три задачи:

- story-project-local — проверяет текущие локальные файлы без commit/push;
- story-project-main — получает main из GitHub и запускает Jenkinsfile;
- story-maintenance — браузерный интерфейс для безопасных команд storyctl.sh.

## Браузерная утилита

Откройте story-maintenance, нажмите **Build with Parameters** и выберите:

- status — состояние контейнеров;
- start — запуск проекта или сервиса;
- logs — последние строки логов;
- restart — перезапуск приложения после подтверждения;
- update — сборка и обновление приложения после подтверждения;
- check-config — проверка .env и Docker Compose.

Результат виден в **Console Output**. Операций удаления контейнеров, volumes и
данных здесь нет. Файл Story-Data/.env импортируется как Jenkins Secret file и
не выводится в консоль.

## Перенос на Linux

На сервере используйте отдельного Jenkins-agent с Git, Docker Engine и Docker
Compose v2 и меткой story-docker. Доступ к Jenkins ограничьте администраторами,
а веб-интерфейс публикуйте через HTTPS/VPN. Не открывайте Docker daemon на
незащищённом TCP-порту 2375.

Production registry и SSH-ключ развертывания настраиваются через Jenkins
Credentials по инструкции docs/ci-cd.md.
