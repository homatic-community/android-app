# Manual setup (owner only)

Nothing here is done by the agents; each step needs your account.

## Play Console
1. Create the app: name **Homatic**, default language Hungarian (or English), App, Free.
2. Package name on first upload: `com.istvanmakary.homatic` (debug builds use `.debug` and are never uploaded).
3. Enable **Play App Signing** (default). The upload key is `android-app/keystore/upload.jks`
   (git-ignored; SHA-256 `3C:C4:C5:F8:23:11:06:EC:94:89:37:60:73:84:77:A6:18:82:B0:BD:F9:82:EB:50:24:6B:34:0D:C2:20:35:01`).
   Back up `keystore/` + `keystore.properties` somewhere safe; Play can reset a lost upload key, but it takes days.
4. Testing → Internal testing: create the track, add your Google account as tester.
5. For API uploads (phase 7): Google Cloud → service account → JSON key; Play Console → Users and permissions →
   invite the service account e-mail with "Release to testing tracks". Put the JSON at
   `android-app/keystore/play-service-account.json` (git-ignored folder).

## Firebase (push, phase 6)
1. Create project **homatic** (Analytics off).
2. Add Android app `com.istvanmakary.homatic` (and `com.istvanmakary.homatic.debug` only if you want debug push; iOS has none in Debug).
3. Download `google-services.json` → `android-app/app/google-services.json` (git-ignored).
4. Project settings → Service accounts → generate a key for **FCM HTTP v1**; it becomes a Worker secret
   (`wrangler secret put FCM_SERVICE_ACCOUNT`) when the relay change is deployed, after your "mehet".
