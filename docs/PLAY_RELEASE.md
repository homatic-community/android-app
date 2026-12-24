# Play release notes (phase 7)

Everything here is prepared locally; uploads, store listing changes and the relay deploy happen only after the owner's "mehet".

## Build + upload
```sh
# versionName = semver (same as the matching iOS build), versionCode just increments – app/build.gradle.kts
./gradlew :core:test :plugins:test                 # unit + parity
node scripts/stories-android.mjs                   # 0 CHANGED
./gradlew :app:bundleRelease                       # signed with keystore/upload.jks (keystore.properties)
node scripts/play-upload.mjs --track internal --notes "…" [--dry-run]
```
Play App Signing holds the app signing key; `keystore/upload.jks` is only the upload key (resettable via Play support).

## Reviewer notes (App access)
> This app is a client for Home Assistant. A demo server is provided: on the "Connect your server" step tap
> "Try the demo home" – the app connects to `https://demo.homatic.app` and signs in with the demo account
> (username `demo`, password `homatic-demo`). The demo home is shared and resets every hour.

## Data safety form (draft – review before submitting)
| Data | Collected? | Shared? | Purpose / notes |
|---|---|---|---|
| Precise location | Yes, **optional** (only if the user turns on location in Profile → Location) | Sent only to the user's own Home Assistant server (`mobile_app` webhook) – not to us | App functionality (presence in HA). Not collected by the developer. |
| App interactions / diagnostics | Yes (TelemetryDeck, anonymous signal names, no PII, no hosts) | No | Analytics. Opt-out in the app where iOS has it. |
| Crash logs | Stay on the device (Diagnostics); attached to feedback only if the user chooses | No | Diagnostics. |
| Feedback survey (rating, text, optional email) | Yes, only when the user submits it | No | Developer communication / app improvement. Stored in our Cloudflare D1. |
| Push token | Yes (FCM token, when notifications are enabled) | Relayed by our worker to Firebase Cloud Messaging only to deliver HA's notifications | App functionality. |
| Home Assistant credentials / home data | On the device only (Keystore-sealed); traffic goes directly to the user's server | No | Never reaches the developer. |
- Encryption in transit: yes (HTTPS to our services; the user's own HA may be plain http on the local network – that traffic never leaves their LAN/VPN).
- Data deletion: the survey can be deleted on request (email in the listing); everything else is on the user's device / server.

## Before production (later)
New personal Play accounts need a **closed test with 12 testers for 14 days** before production access. Internal testing is not affected.
