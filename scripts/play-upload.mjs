#!/usr/bin/env node
// Upload a release bundle to Google Play (internal testing) with the Play Developer API and a service account,
// like the App Store Connect API key flow on iOS. Only run after the owner's "mehet".
// usage: node scripts/play-upload.mjs [--track internal] [--notes "What's new (en-US)"] [--dry-run]
// Needs: keystore/play-service-account.json (git-ignored), app/build/outputs/bundle/release/app-release.aab
//        (./gradlew :app:bundleRelease, signed with the upload key from keystore.properties).
import fs from 'node:fs'; import path from 'node:path'; import crypto from 'node:crypto'; import { fileURLToPath } from 'node:url';

const root = path.join(path.dirname(fileURLToPath(import.meta.url)), '..');
const args = process.argv.slice(2);
const opt = (k, d) => { const i = args.indexOf(k); return i >= 0 ? args[i + 1] : d; };
const track = opt('--track', 'internal');
const notes = opt('--notes', null);
const PKG = 'com.istvanmakary.homatic';
const aab = path.join(root, 'app/build/outputs/bundle/release/app-release.aab');
const sa = JSON.parse(fs.readFileSync(path.join(root, 'keystore/play-service-account.json'), 'utf8'));
if (!fs.existsSync(aab)) { console.error(`missing ${aab} – run ./gradlew :app:bundleRelease`); process.exit(2); }

const b64url = (b) => Buffer.from(b).toString('base64url');
async function token() {
  const now = Math.floor(Date.now() / 1000);
  const input = `${b64url(JSON.stringify({ alg: 'RS256', typ: 'JWT' }))}.${b64url(JSON.stringify({
    iss: sa.client_email, scope: 'https://www.googleapis.com/auth/androidpublisher', aud: 'https://oauth2.googleapis.com/token', iat: now, exp: now + 3600 }))}`;
  const sig = crypto.createSign('RSA-SHA256').update(input).sign(sa.private_key);
  const r = await fetch('https://oauth2.googleapis.com/token', { method: 'POST', body: new URLSearchParams({
    grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer', assertion: `${input}.${b64url(sig)}` }) });
  if (!r.ok) throw new Error(`token: HTTP ${r.status} ${await r.text()}`);
  return (await r.json()).access_token;
}

const API = `https://androidpublisher.googleapis.com/androidpublisher/v3/applications/${PKG}`;
async function call(t, method, url, body, headers = {}) {
  const r = await fetch(url, { method, headers: { authorization: `Bearer ${t}`, ...headers }, body });
  const text = await r.text();
  if (!r.ok) throw new Error(`${method} ${url.replace(API, '')}: HTTP ${r.status} ${text}`);
  return text ? JSON.parse(text) : {};
}

const t = await token();
const edit = await call(t, 'POST', `${API}/edits`, '{}', { 'content-type': 'application/json' });
console.log(`edit ${edit.id}`);
const up = await call(t, 'POST', `https://androidpublisher.googleapis.com/upload/androidpublisher/v3/applications/${PKG}/edits/${edit.id}/bundles?uploadType=media`,
  fs.readFileSync(aab), { 'content-type': 'application/octet-stream' });
console.log(`uploaded versionCode ${up.versionCode} (sha256 ${up.sha256})`);
const release = { status: 'completed', versionCodes: [String(up.versionCode)] };
if (notes) release.releaseNotes = [{ language: 'en-US', text: notes.slice(0, 500) }];
await call(t, 'PUT', `${API}/edits/${edit.id}/tracks/${track}`, JSON.stringify({ track, releases: [release] }), { 'content-type': 'application/json' });
if (args.includes('--dry-run')) { await call(t, 'DELETE', `${API}/edits/${edit.id}`); console.log('dry run: edit discarded'); process.exit(0); }
await call(t, 'POST', `${API}/edits/${edit.id}:commit`);
console.log(`committed to ${track}`);
