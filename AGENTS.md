# AGENTS.md — Grace Launcher

Single-module Android launcher (Kotlin, Jetpack Compose, Material 3, Room). Package `com.galaxyrio.gracelauncher`, module `:app`, default branch `master`.

## Commands

Build and test through Docker; the host has no JDK/Android SDK. `scripts/docker-gradle.sh` builds the image from `Dockerfile` if missing, reuses the `grace-launcher-gradle` cache volume and passes its arguments to Gradle:

```bash
scripts/docker-gradle.sh                    # = :app:assembleDebug; APK: app/build/outputs/apk/debug/app-debug.apk
scripts/docker-gradle.sh :app:testDebugUnitTest             # host JVM inside the container, no device needed
scripts/docker-gradle.sh :app:testDebugUnitTest --tests '*ClockStyleTest'
scripts/docker-gradle.sh :app:connectedDebugAndroidTest     # needs a device/emulator visible to Docker
scripts/docker-gradle.sh :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.galaxyrio.gracelauncher.SettingsStructureTest
python third_party/fonts/verify_fonts.py     # offline check of vendored fonts (host python)
```

- The image is JDK 21 + SDK Platform 37 + Build Tools 36.1.0. Rebuild with `docker build -t grace-launcher-build .` after editing `Dockerfile`. `GRACE_BUILD_IMAGE` / `GRACE_GRADLE_VOLUME` override the image and cache volume names.
- The container runs as the host uid/gid; this checkout is on NTFS, where root-owned Gradle outputs would not be writable or deletable by the user.
- Do not run `./gradlew` on the host: no JDK is installed and `gradlew` is not executable on the NTFS mount.
- **`src/test` is plain JUnit only** (no Robolectric). Anything touching Android APIs, Room or resources must go in `src/androidTest`.
- Connected tests deliberately do **not** uninstall an existing app with a different signature (`android.experimental.testOptions.uninstallIncompatibleApks=false`) and leave the APKs installed. If a store/release build is on the device, uninstall it first or the run fails.
- `StoreScreenshotTest` is skipped unless run with `-Pandroid.testInstrumentationRunnerArguments.storeScreenshots=true` (English emulator with Monocons, Gmail and Chrome). `scripts/capture-store-screenshots.ps1` wraps it for Windows and overwrites `fastlane/metadata/android/en-US/images/phoneScreenshots/`.

## Layout

- Entry points: `MainActivity` (HOME activity → `ui/LauncherRoute` / `LauncherScreen` / `LauncherViewModel`), `SettingsActivity` (→ `ui/settings/LauncherSettingsScreen`), `PinItemActivity`, `WidgetSetupActivity`.
- `data/` holds models, stores and repositories (Room, SharedPreferences, JSON); `platform/` holds Android-framework integrations (widget host, accessibility, weather/task/calendar providers, transitions); `ui/` is Compose screens with `ui/settings/` being most of the surface.
- UI tests render screens directly with `GraceLauncherTheme(dynamicColor = false) { LauncherSettingsScreen(LauncherUiState(...), LauncherActions(...), onBack = {}) }`, drive state through `LauncherActions(updateSettings = …)` and locate nodes by `testTag` (`settings_category_*`, `settings_back`, …).

## Persistent settings and the database

- Settings flow `LauncherSettings` (`data/LauncherSettings.kt`) ↔ `LauncherSettingsEntity` (single row `id = 0` in Room) ↔ `LauncherSettingsRepository`, which maps both directions by hand. New persisted setting = field in all three places, with `@ColumnInfo(defaultValue = …)` on the entity; nested groups are stored as JSON in `*Json` columns.
- `LauncherDatabase` is version 37 with `exportSchema = true`. A schema change needs: bump `version`, add `Migration<n>To<n+1>` in the companion, **and** append it to the `addMigrations(...)` list, then commit the exported `app/schemas/com.galaxyrio.gracelauncher.data.LauncherDatabase/<version>.json`.
- Backups (`LauncherBackup`) restore rows without migration. A backup from an older `databaseVersion` is accepted when every column it contains still exists (missing columns keep their defaults); newer backups are rejected.
- Settings navigation is a `SettingsPage` enum plus `settingsDirectory()` in `ui/settings/SettingsDirectory.kt`; `SettingsDirectoryTest` (unit) asserts each page appears once and specific sections/pages stay together.

## Resources and vendored assets

- Add user-facing strings only to `app/src/main/res/values/strings.xml`. `values-*/strings.xml` are managed by Weblate (merged as `chore(l10n)` commits); incomplete translations are expected and `MissingTranslation` is a lint warning on purpose.
- Every `<plurals>` in every `values-*` file must contain a non-empty `quantity="other"` (Android does not fall back to English and throws); enforced by `PluralResourcesTest`.
- A new language must also be listed in `app/src/main/res/xml/locales_config.xml` — the in-app language picker reads that file.
- `res/drawable/ms_*.xml` are vendored Material Symbols Outlined vectors. When adding one, record its upstream URL in `third_party/material-symbols/NOTICE.md`.
- `app/src/main/assets/fonts/*.ttf` are vendored and hash-pinned in `third_party/fonts/sources.json`; do not subset or replace them without updating that manifest and `NOTICE.md`.
- `R.raw.aboutlibraries` is generated at build time by the AboutLibraries plugin (offline mode) and is not committed. `res/raw/settings_*_licenses.txt` are static notices kept by `res/raw/keep.xml`.
- The app is offline except for the opt-in built-in web feed, which uses `INTERNET` to load Google Discover in a WebView and stores its sign-in cookies locally. Native feed providers use binder IPC only.

## Memory

Keep repository notes in `NOTES.md` at the repo root, newest entry first: what was asked, what changed, how it was verified, and what stays open. Do not store this repository's summaries in `~/.config/opencode/memory/`.

## Release

Bump `versionCode`/`versionName` in `app/build.gradle.kts`, add the entry to `CHANGELOG.md` and to `fastlane/metadata/android/{en-US,zh-CN}/changelogs/<versionCode>.txt`, and tag `v<versionName>`.
