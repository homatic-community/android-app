# iOS → Android sync log

Each Android chunk records the `ios-app` commit it was ported from. Before a phase starts:
`git -C ../ios-app log --oneline <last synced>..main` and add the relevant changes to that phase's brief.

| Chunk | Android commit | Ported from iOS | Notes |
|---|---|---|---|
| Phase 0 scaffolding | (this) | 33ddf19 | strings.xml generated from Localizable.xcstrings at this commit |

Last synced iOS commit: **33ddf19**
