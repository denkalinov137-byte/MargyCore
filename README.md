# MargyCore

Свой Android-агент: нативный мозг, любой провайдер со своим API, Debian Linux
внутри телефона и воркеры с отдельными моделями.

- Дизайн: `docs/specs/2026-12-01-margycore-design.md`
- План: `docs/plans/2026-12-01-implementation-plan.md`
- Паритет с Claude Code: `docs/PARITY.md`
- Дорожная карта: `docs/ROADMAP.md`

## Состояние

M1.6 — агент полного цикла на телефоне: чат со стримингом, свои провайдеры,
права ALLOW/ASK/DENY с правилами, план-режим, чекпоинты с откатом по ходам,
todo, вопросы, очереди сообщений, карточки инструментов, копия сессии и экспорт.
Рой воркеров — отдельным переключателем. Тесты и сборка в GitHub Actions,
APK в релизе `latest`.

## Сборка

```
gradle :app:assembleDebug
```

Gradle 8.9, JDK 17, compileSdk 35, minSdk 26.

## Откуда что берётся

- Ядро агента: `agent/AgentRuntime.kt` — цикл «модель вызывает инструменты,человек видит ход».
- Права: `tools/PermissionEngine.kt` — сначала план-режим,потом правила человека,потом риск.
- Откат: `core/CheckpointStore.kt` — снимок файлов каждого хода,`/undo` и `/rewind`.
- Интерфейс: `ui/chat/` — экран только рисует,всё состояние в `ChatViewModel`.

