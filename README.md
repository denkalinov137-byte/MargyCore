# MargyCore

Свой Android-агент: нативный мозг, любой провайдер со своим API, Debian Linux
внутри телефона и воркеры с отдельными моделями.

- Дизайн: `docs/specs/2026-12-01-margycore-design.md`
- План: `docs/plans/2026-12-01-implementation-plan.md`

## Состояние

M1.1 — каркас приложения. Сборка в GitHub Actions, APK в артефактах.

## Сборка

```
gradle :app:assembleDebug
```

Gradle 8.9, JDK 17, compileSdk 35, minSdk 26.
