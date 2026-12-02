# MargyCore

Свой Android-агент: нативный мозг, любой провайдер со своим API, Debian Linux
внутри телефона и воркеры с отдельными моделями.

- Дизайн: `docs/specs/2026-12-01-margycore-design.md`
- План: `docs/plans/2026-12-01-implementation-plan.md`
- Паритет с Claude Code: `docs/PARITY.md`
- Дорожная карта: `docs/ROADMAP.md`

## Состояние

M1–M3 — агент полного цикла на телефоне: чат со стримингом, свои провайдеры,
права с правилами и отдельным подтверждением пакетов, план-режим, чекпоинты
с откатом по ходам, патчи, todo, вопросы, очереди, сессии с поиском,
карточки инструментов, терминал, Debian с проверкой rootfs, MCP-коннекторы,
память проекта и лимит токенов. Тесты и сборка в GitHub Actions, APK в
релизе `latest`.

## Откуда что берётся

- Ядро агента: `agent/AgentRuntime.kt` — цикл «модель вызывает инструменты, человек видит ход».
- Права: `tools/PermissionEngine.kt` — план-режим, правила, запреты, пакеты, доверие, риск.
- Откат: `core/CheckpointStore.kt` — снимок файлов каждого хода, `/undo` и `/rewind`.
- Патчи: `core/Patch.kt` — унифицированный дифф с проверкой контекста.
- Интерфейс: `ui/chat/` — экран рисует, состояние в `ChatViewModel`; `ui/terminal/` — терминал.
- Linux: `linux/Rootfs.kt` — докачка, sha256, распаковка, proot из архива.
- MCP: `mcp/` — JSON-RPC клиент, `tools/McpTool.kt` — list и call.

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

