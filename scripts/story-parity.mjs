#!/usr/bin/env node
// iOS ↔ Android gallery parity. The Android gallery renders the stories iOS exports (ios-app/fixtures/stories.json,
// HANativeTests/StoriesExportTests.swift) under the same ids, so parity = every exported shot is renderable here,
// except the platform cases listed below. Fails (exit 1) on any other gap.
// usage: node scripts/story-parity.mjs [--verbose]
import fs from 'node:fs'; import path from 'node:path'; import { fileURLToPath } from 'node:url';

const root = path.join(path.dirname(fileURLToPath(import.meta.url)), '..');
const ios = process.env.HOMATIC_IOS_APP ?? path.join(root, '..', 'ios-app');
const stories = JSON.parse(fs.readFileSync(path.join(ios, 'fixtures/stories.json'), 'utf8')).stories;
const canvas = fs.readFileSync(path.join(root, 'app/src/debug/kotlin/com/istvanmakary/homatic/gallery/StoryCanvas.kt'), 'utf8');
const kinds = new Set([...(/renderableKinds\s*=\s*setOf\(([^)]*)\)/.exec(canvas)?.[1] ?? '').matchAll(/"([a-zA-Z]+)"/g)].map((m) => m[1]));

// iOS-only platform cases (no Android counterpart by design) – explicit, reviewed list. Regexes over story ids.
const iosOnly = [
  /^siri-/,          // Siri & App Intents exposure UI → Android has its own "Assistant, widgets & shortcuts" stories
  /^widget-.*live-activity/i, // Live Activities → ongoing notification on Android
];
// Android-only cases rendered natively (not in the iOS export) would be listed in androidOnly.json.

const shots = stories.flatMap((s) => s.variants.map((v) => ({ id: s.id, shot: v.shot, kind: s.kind.type })));
const gap = shots.filter((x) => !kinds.has(x.kind) && !iosOnly.some((r) => r.test(x.id)));
const byKind = {};
for (const x of shots) (byKind[x.kind] ??= { total: 0, ok: 0 }).total++, kinds.has(x.kind) && byKind[x.kind].ok++;
for (const [k, v] of Object.entries(byKind).sort()) console.log(`${k.padEnd(11)} ${String(v.ok).padStart(3)}/${v.total}${kinds.has(k) ? '' : '  (kind not rendered yet)'}`);
const excluded = shots.filter((x) => iosOnly.some((r) => r.test(x.id))).length;
console.log(`\n${shots.length} iOS shots: ${shots.length - gap.length - excluded} renderable, ${excluded} iOS-only, ${gap.length} missing`);
if (process.argv.includes('--verbose')) gap.forEach((x) => console.log(`MISSING ${x.shot} (${x.kind})`));
process.exit(gap.length ? 1 : 0);
