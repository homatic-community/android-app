# Homatic for Android

Native Kotlin + Jetpack Compose port of the Homatic iOS app (`../ios-app`). Same scope, same priorities:
security > load/render speed > local↔remote switch speed > native feel.

Modules: `:core` (pure JVM logic), `:plugins` (JS runtime host, registry, installer), `:app` (Compose UI, widgets, services).

Shared with iOS as-is (read from the sibling checkout, never copied into git here): `../ios-app/fixtures`,
`../ios-app/HANative/Plugins/Resources`. Strings are generated: `node ../scripts/xcstrings-to-android.mjs`.

```
./gradlew :core:test :plugins:test          # logic + parity vectors
./gradlew :app:verifyRoborazziDebug         # screenshot diff against snapshots/baseline
./gradlew :app:assembleDebug                # debug APK
```

See `IOS_SYNC.md` for the iOS commit each chunk was ported from, `docs/SETUP_CHECKLIST.md` for the Play/Firebase steps.
