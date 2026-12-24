# iOS → Android sync log

Each Android chunk records the `ios-app` commit it was ported from. Before a phase starts:
`git -C ../ios-app log --oneline <last synced>..main` and add the relevant changes to that phase's brief.

| Chunk | Android commit | Ported from iOS | Notes |
|---|---|---|---|
| Phase 0 scaffolding | db0355f | 33ddf19 | strings.xml generated from Localizable.xcstrings at this commit |
| Phase 1 core (skeleton + lanes A–D) | b16397a…c7c29b7 | 33ddf19 | parity vectors + Swift runners committed in ios-app abf6b52 |
| Phase 2 cards 2A–2G, harness, shell | 415c35e…94dce1b | 33ddf19 | stories exported from iOS (fixtures/stories.json) |

Last synced iOS commit: **33ddf19**
