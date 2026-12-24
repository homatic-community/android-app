# Plugin VM spike (phase 5), 2026-12-25

**Decision: quickjs-kt 1.1.4 (`io.github.dokar3:quickjs-kt`), QuickJS in-process on a dedicated JS thread.**

Measured on the Mac JVM (`./gradlew :plugins:test --tests '*QuickJsSpike*'`, `HOMATIC_SPIKE_BUNDLE=<ultra-card plugin.bundle.js>`):

| | |
|---|---|
| Runtime prelude (191 KB) from source | 15–22 ms |
| Prelude from bytecode | 2 ms (bytecode 882 KB; cache per app version) |
| ultra-card bundle (228 KB, worst case) | 12 ms |
| `mount` → first commit drained | 0–5 ms, real primitive tree out |
| Memory per context after mount | ~1.5 MB |
| Memory cap (`memoryLimit`) | `InternalError: out of memory`, context stays usable |
| CPU limit (`evaluationTimeoutMillis` 250) | interrupted at 250 ms, context stays usable |
| APK cost | `libquickjs.so` ~1 MB per ABI |

- **Zipline (app.cash.zipline 1.28) rejected:** its raw `QuickJs.evaluate` never runs pending jobs (Promise
  microtasks), and the runtime (React reconciler) depends on them like JSC drains them after each call. Its
  host-call channel is internal API.
- **`androidx.javascriptengine` not needed:** QuickJS gives the memory cap and a real interrupt in-process, which JSC on
  iOS can't (iOS abandons the thread). Isolated-process messaging would be async-only and slower to mount.
- **Host boundary, no native callbacks:** `__host` is a frozen JS object whose five functions append length-framed
  records (`c|r|t|x|l` + `<len>:<text>` fields) to a closure string; the host drains it after every call
  (`__homaticDrain()`), then checks types/sizes in Kotlin exactly like `PluginJSContext.swift`. Only primitive `typeof`
  checks and `+` concatenation run in JS, so a plugin can't hook the shim through prototypes. Assigning to `__host`
  throws (frozen, non-writable).
- Both quickjs-kt and Zipline ship macOS arm64 JVM natives, so plugin stories run in Roborazzi without an emulator.
