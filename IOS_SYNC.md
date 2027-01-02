# iOS → Android sync log

Each Android chunk records the `ios-app` commit it was ported from. Before a phase starts:
`git -C ../ios-app log --oneline <last synced>..main` and add the relevant changes to that phase's brief.

| Chunk | Android commit | Ported from iOS | Notes |
|---|---|---|---|
| Phase 0 scaffolding | db0355f | 33ddf19 | strings.xml generated from Localizable.xcstrings at this commit |
| Phase 1 core (skeleton + lanes A–D) | b16397a…c7c29b7 | 33ddf19 | parity vectors + Swift runners committed in ios-app abf6b52 |
| Phase 2 cards 2A–2G, harness, shell | 415c35e…94dce1b | 33ddf19 | stories exported from iOS (fixtures/stories.json) |

| Phases 2H–6A, 5B/5C (more-info, onboarding, profile, music, diagnostics, integrations, plugins) | 589df82…(this) | 33ddf19 + abf6b52 | gallery parity 322/322 renderable (+8 iOS-only) |
| Native alert / grid balance / power cards, card fallback | (this) | 0051df3, 0f4f3b4, 1030da0 | power cards draw live `stat_rate` sensors; fallback = domain-aware stand-in + Request |
| Doorbell call (Kaputelefon) | (this branch) | iOS build 40 (doorbell) | logic + shared HA automation (`ttl: 0`) in :core (`core/doorbell`), FCM `homatic_call` → CallStyle notification + full-screen DoorbellActivity, WebRTC (stream-webrtc-android) via HA camera / go2rtc ingress, Profile → Doorbell; stories `kaputelefon-*` |
| Doorbell: Homatic HA integration (`homatic/doorbells`, ring switch, device list) | (this) | cf1836b | `HAError.UnknownCommand`; doorbells cached per server (`doorbell_remote.<server>`), watcher observes all of them, `signalChanged` carries the signal, per-doorbell `timeout` (push too); Profile → Doorbell read-only + ring section; stories `kaputelefon-beallitasok-ha-bol-*` (missing from the committed iOS stories.json export — rendered from a local copy) |

Last synced iOS commit: **33ddf19**
