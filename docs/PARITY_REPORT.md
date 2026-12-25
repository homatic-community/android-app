# iOS ↔ Android parity report (2026-12-25)

Rule (README "Parity rule"): features and behaviour identical, UI native to the platform. Compared against
`ios-app` 268fb09 and `android-app` 4fe4dba by four read-only reviews; the top findings were re-checked in code.

**Status 2026-12-25 (main 5ed2d4a): all behaviour gaps below are fixed** (lanes 8c12e28 cards/dashboard, 58e299e
connection/onboarding/root, e90fe60 integrations/plugins/music; Device Controls auth regression 4fe4dba). Decisions taken:
guarded actions always authenticate (iOS), `double_tap_action` removed (iOS has none), on/off/open shortcut variants added.
Still open:
- Sign-out: Android also stops location and the push/`mobile_app` registration; iOS keeps them — kept stricter on Android
  on purpose (security first); the gap is on iOS.
- Entity-row toggle touch area 96×44 dp (iOS 96×48 behind a 44 pt row).
- Platform limits: widget refresh 30 min, 4 Quick Settings tiles, no Siri "get state" equivalent.
- Native UI: done 2026-12-25 (main 1319619) – Material 3 colour scheme, top app bars, list items, M3 sliders/switches/segmented buttons/chips/search bar, snackbar, navigation bar, Glance widgets on Material You. Brand kept on purpose: app background gradient, dashboard glass cards, onboarding step indicator / phone mockup, loading splash.

## Behaviour gaps

### High
| # | Area | Gap | Fix |
|---|---|---|---|
| H1 | Security | Cleartext allowed app-wide (`network_security_config`); non-HA clients (registry, images, feedback, relay) could use http. iOS ATS: local networking only. | `Http.plain` rejects http except private IP / `.local` / localhost; HA client unchanged. |
| H2 | Dashboard | Badges ignore tap/hold (no `ActionArea`, no pending spinner, no `show_entity_picture`). | Wrap in `ActionArea`, add picture branch. |
| H3 | Dashboard | Error toast and connection pill hidden under more-info / pop-up sheets and the statistics dialog. | Host the toast above sheets (shared overlay). |
| H4 | Onboarding | No client-certificate (mTLS) section in the server step: mTLS users can't sign in. | Disclosure with `ClientCertificateRow`. |
| H5 | Navigation | Dashboard opened from Profile has no system back / back arrow. | `BackHandler` + back icon. |

### Medium
- Failed-connect screen has only "Sign out"; iOS also offers "Server settings".
- Iframe card: no client certificate for the HA host, persistent web data.
- Mushroom title card drops templates (`TemplateText` exists).
- Panel view with a single map card isn't full screen.
- Error toast title lacks "Couldn't run: ", 3 vs 2 lines, no swipe dismiss.
- Push: `subtitle`, `group`, `interruption-level` ignored.
- Device Controls miss media_player, siren, humidifier, automation.
- Telemetry missing: `Onboarding.*`, `App.home`, `App.deepLink`, `Dashboard.loaded/unsupportedCard`, `Feature.moreInfo/music*/siriSettings`, `Settings.server/addCurrentWiFi/clientCertificate/appearance/textSize/language/dashboardOrder/tabBarMinimize/siriExposure`.
- Music: recent searches store every keystroke prefix.
- In-app (mTLS) login: no load-error handling; browser login not ephemeral.
- Onboarding push may name the device before the HA user is loaded.
- Plugins: no hang escalation (iOS blocks all plugins after 3 hangs); `trimMemory` never called.

### Low
Quick-client route cache kept after non-401 errors; `HAConnection.update` ignores `needsLogin`; relogin error text without the certificate explanation; HA settings web view back; silent bridge failure; connection log may carry ip:port; no haptic after toggle/service call; slider tile on unavailable entity runs hold; entity-row toggle hit area 96×32 (iOS 96×48); no `push` log category; widget refresh 30 min (platform minimum); 4 fixed QS tiles (platform); text-input + uri action loses the reply; plugin image signing skip not debug-guarded; tar.gz accepts concatenated gzip members.

### Decisions needed
- Locking / closing from widgets, tiles, shortcuts: iOS requires auth for every lock/cover action, Android only for unlock/open.
- `double_tap_action`: Android-only (iOS doesn't support it).
- iOS sign-out keeps location tracking and the `mobile_app` registration; Android stops both (iOS gap?).
- Assistant surface: iOS Siri has on/off/open/get-state intents; Android shortcuts only toggle/run.

## UI not native on Android (imitates iOS)
Profile pages (custom bar, grouped glass lists, iOS colours) · more-info / statistics lists (`IosSlider`, `SegmentedRange`,
chevron picker rows, iOS colours) · plugin consent sheet and small buttons · music chrome (custom nav bar, Safari-style
search, pill chips, iOS sliders) · onboarding glass / phone mockup · widgets with fixed iOS colours (no Material You) ·
diagnostics page · no ripple feedback (~50 `indication = null`) · little accessibility semantics.
Material already: production spinners, dialogs, date picker, dropdowns, modal sheets.
