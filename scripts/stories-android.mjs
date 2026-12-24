#!/usr/bin/env node
// Android gallery screenshots (Roborazzi on the JVM, no emulator), like ios-app's scripts/stories.mjs.
// usage: node scripts/stories-android.mjs [regex]          compare against snapshots/baseline → OK / CHANGED / NEW
//        node scripts/stories-android.mjs --accept [regex] copy the last run's CHANGED / NEW images into the baseline
//        node scripts/stories-android.mjs --record [regex] re-record (overwrites baselines of the matching shots)
// regex filters shot ids (e.g. '^kartyak-' or 'termosztat'). Diff images: app/build/outputs/roborazzi/*_compare.png
import { execFileSync } from 'node:child_process';
import fs from 'node:fs'; import path from 'node:path'; import { fileURLToPath } from 'node:url';

const root = path.join(path.dirname(fileURLToPath(import.meta.url)), '..');
const summary = path.join(root, 'app/build/test-results/roborazzi/debug/results-summary.json');
const args = process.argv.slice(2);
const accept = args.includes('--accept'), record = args.includes('--record');
const filter = args.find((a) => !a.startsWith('--')) ?? '';
const name = (p) => path.basename(p ?? '').replace(/\.png$/, '');

if (accept) {
  const s = JSON.parse(fs.readFileSync(summary, 'utf8'));
  const re = new RegExp(filter);
  let n = 0;
  for (const r of s.results) {
    if (!['changed', 'added'].includes(r.type) || !re.test(name(r.golden_file_path)) || !r.actual_file_path) continue;
    fs.copyFileSync(r.actual_file_path, r.golden_file_path);
    console.log(`accepted ${name(r.golden_file_path)}`); n++;
  }
  console.log(`${n} baseline(s) updated`);
  process.exit(0);
}

const task = record ? ':app:recordRoborazziDebug' : ':app:compareRoborazziDebug';
try {
  execFileSync(path.join(root, 'gradlew'), [task, `-Pstories=${filter}`, '-q', '--console=plain'],
    { cwd: root, stdio: ['ignore', 'inherit', 'inherit'], env: { ...process.env } });
} catch (e) { console.error(`gradle failed (${e.status}); results below may be partial`); }
if (record) { console.log('recorded'); process.exit(0); }
const s = JSON.parse(fs.readFileSync(summary, 'utf8'));
const label = { unchanged: 'OK', changed: 'CHANGED', added: 'NEW', recorded: 'RECORDED' };
for (const r of s.results.sort((a, b) => name(a.golden_file_path).localeCompare(name(b.golden_file_path)))) {
  if (r.type === 'unchanged' && !args.includes('--all')) continue;
  console.log(`${(label[r.type] ?? r.type).padEnd(8)} ${name(r.golden_file_path)}${r.compare_file_path ? `  → ${path.relative(root, r.compare_file_path)}` : ''}`);
}
const t = s.summary;
console.log(`\n${t.total} shots: ${t.unchanged} OK, ${t.changed} CHANGED, ${t.added} NEW`);
process.exit(t.changed > 0 ? 1 : 0);
