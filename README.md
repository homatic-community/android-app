# Homatic for Android

Native Kotlin + Jetpack Compose port of the Homatic iOS app (`../ios-app`): same scope (dashboards with native cards,
Music Assistant, community plugins, widgets / tiles / controls / shortcuts, location, push, doorbell calls), same priorities:
security > load/render speed > local↔remote switch speed > native feel.

## Parity rule
- **iOS is the reference.** Features are built in `ios-app` first and ported here; when behaviour differs, Android
  changes to match iOS.
- **Features and behaviour: identical to iOS.** Same features, logic, edge cases and data handling (sign-out, plugins,
  routing, widgets…). The shared parity vectors (`ios-app/fixtures/parity`) and story ids keep them in step.
- **UI: native to the platform.** Android uses Material / Android components and idioms (switches, progress
  indicators, sheets, dialogs, navigation, typography); it never imitates iOS visuals. Screenshot comparisons with the
  iOS baselines check layout and content, not widget styles.

## Modules
- `:core` – pure Kotlin/JVM: JSON helpers, `Entity`/`EntityModel` (per-entity `StateFlow`), `Credentials`, `HARoute`
  (local/remote: `/auth/providers` probe, ≤ 2.5 s), `Http` (mTLS key manager, same-origin redirects), `HAAuth`,
  `HAConnection` (OkHttp WebSocket, reconnect, route switching), `HAStore`, `HAQuickClient` (REST for widgets),
  `format/`, `lovelace/`, `charts/`, `cards/`, `music/`, `onboarding/`, `mock/MockBackend` (offline backend for the gallery).
- `:plugins` – community plugins: QuickJS VM (`runtime/PluginJSContext`, drained + validated `__host` records, CPU
  watchdog, memory cap – see `docs/PLUGIN_VM_SPIKE.md`), session/root/tree, schema validation, capabilities, signed
  registry (Ed25519), hardened tar.gz installer.
- `:app` – Compose UI (theme, MDI icon font, cards, dashboards, more-info, statistics, onboarding, profile, music,
  plugin renderer), platform (Keystore-sealed credentials, client certificates, network monitor, login via Custom Tabs),
  HA settings WebView (external auth, origin-restricted bridge), action trampoline (biometric for unlock / open cover).

## Shared with iOS (read from the sibling checkout, never copied into git)
- `../ios-app/fixtures` – demo / home fixtures, plugin vectors, `parity/*.json` (test vectors both apps run),
  `stories.json` (the iOS gallery exported by `HANativeTests/StoriesExportTests.swift`).
- `../ios-app/HANative/Plugins/Resources` – runtime prelude, primitive schema, MDI font (synced into assets at build time).
- Strings: `node ../scripts/xcstrings-to-android.mjs` (+ `l10n/android-only.json` for Android-only texts).

## Commands
```sh
./gradlew :core:test :plugins:test            # unit tests + parity vectors (-Phomatic.live: real WS against demo.homatic.app)
node scripts/stories-android.mjs [regex]      # screenshot diff (Roborazzi, JVM) · --accept · --record
node scripts/story-parity.mjs                 # which iOS gallery shots Android can't render yet
./gradlew :app:assembleDebug                  # debug APK (com.istvanmakary.homatic.debug)
```
Debug launch extras: `adb shell am start -n com.istvanmakary.homatic.debug/com.istvanmakary.homatic.MainActivity
-e HA_FIXTURE <name> -e HA_NOW 2026-12-01T09:41:00Z -e HA_SCHEME dark` (fixture pushed into `files/fixtures/`),
or `-e HA_URL … -e HA_TOKEN …` (never persisted).

Releases: `docs/PLAY_RELEASE.md`. Owner setup: `docs/SETUP_CHECKLIST.md`. iOS sync log: `IOS_SYNC.md`.
