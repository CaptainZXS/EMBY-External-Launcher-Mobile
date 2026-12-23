# EMBY External Launcher Android — Agent Instructions

Project root: `D:\Project\EMBY External Launcher Android` (standalone Jetpack Compose Android app; `settings.gradle.kts`, `app/`, `build.gradle.kts`).

## Project-level skills

OpenCode discovers these automatically from `.opencode/skills/`. Other agents should read them before relevant work:

- `.opencode/skills/android-clean-architecture/SKILL.md` — Use when implementing or modifying Android architecture. Follow separation of UI, ViewModels, domain logic, repositories, and data sources; preserve the existing project architecture and avoid unnecessary rewrites.
- `.opencode/skills/landing-page-design/SKILL.md` — Use when designing or improving application screens and visual interfaces (Home, navigation, library, settings, media cards, and other screens). Apply its typography, spacing, hierarchy, consistency, and interaction principles, adapted to native Android/Jetpack Compose UI rather than copying web-only patterns verbatim; respect the existing `ui/theme/DesignEngine.kt` as the single source of truth for the app's visual identity.
