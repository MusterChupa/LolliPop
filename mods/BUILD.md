# Как собрать моды LolliPop

Моды пишутся под **Fabric 1.21.4** (Java 21). Сборка — обычная Gradle+Loom.

## Вариант 1: GitHub Actions (ничего не устанавливать)

В репозитории должен лежать файл `.github/workflows/build.yml` (содержимое — в
`mods/.github/workflows/build.yml` этого проекта). Тогда каждый push в `mods/**`
собирает jar-ы, а готовые файлы лежат в **Actions → build-mods → Artifacts →
lollipop-mods**.

Положить файл можно двумя способами:
- GitHub → Add file → Create new file → путь `.github/workflows/build.yml` → вставить
  содержимое → Commit;
- или дать токену право **Workflows: Read and write** — тогда файл зальётся сам.

## Вариант 2: на своём ПК (Windows)

1. Установить **JDK 21** (Adoptium Temurin 21).
2. В папке `mods` запустить `build.bat` — он скачает Gradle 8.12 в свою папку и соберёт всё.

Готовые файлы появятся в `mods/<мод>/build/libs/*.jar` (без суффикса `-sources`).

## Что собирается сейчас

| Проект | jar | Что делает |
|---|---|---|
| `lpsyfex` | `lpsyfex-1.0.0+1.21.4.jar` | ядро-мост `ws://127.0.0.1:7733`, `config/lollipop.json`, тариф, события игры |

Дальше по плану: `lollipop-friends`, `lponlinechat`, `lponlineparty`, `lpchathelper`,
`lppartyhelper`, `lollipop-waypoints`, скины и косметика.

## Как мод попадает к игроку

1. Собранные jar-ы выкладываются в релиз `mods-vX.Y.Z` вместе с `manifest.json`
   (имя файла + sha256 + тариф: `free` / `pro` / `lollipop`).
2. Лаунчер по тарифу решает, какие файлы класть в `builds/<сборка>/mods`.
3. Экран «Модули» показывает то, что реально лежит в папке, и переключает
   `X.jar` ↔ `X.jar.off`, дублируя состояние в `builds/<сборка>/config/lollipop.json`.

## Токен моста

Лаунчер при запуске игры передаёт:

```
-Dlollipop.token=<случайные 48 hex на запуск> -Dlollipop.port=7733 -Dlollipop.build=<сборка>
```

`LPSyfex` поднимает сервер только на `127.0.0.1` и принимает первое сообщение
`{"t":"hello","token":"…"}`. Без верного токена соединение закрывается.
