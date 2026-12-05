#!/usr/bin/env node
/**
 * Generate the CHGIS-leak geometry signature blacklist for build_data.py's
 * second-line compliance gate.
 *
 * The authoritative leak signal is OBJECT IDENTITY: some snapshot features in
 * regions[] are the very same objects as entries in prefectures[] (CHGIS-derived,
 * non-redistributable). Category cannot be used — legal region features also
 * use 州/省/路/道. This script walks the upstream js data, finds that identity
 * intersection, and emits a set of geometry signatures invariant to the
 * exporter's rounding / ring-closure / winding normalisation (a sorted set of
 * 1e-4-rounded coordinate pairs). build_data.py recomputes the same signature
 * on exported GeoJSON and rejects any match.
 *
 * Usage: node tools/build-data/gen_chgis_signatures.js [outJson]
 */
'use strict';
const fs = require('fs');
const path = require('path');
const vm = require('vm');

const ROOT = path.resolve(__dirname, '..', 'vendor', 'jiangshan-map');
const OUT = path.resolve(process.argv[2] || path.join(__dirname, 'chgis_leak_signatures.json'));
const ctx = { window: {} };
vm.createContext(ctx);
for (const f of ['map_data.js', 'china_geo_data.js', 'atlas_snapshots.js', 'i18n_dict.js']) {
  vm.runInContext(fs.readFileSync(path.join(ROOT, 'js', f), 'utf8'), ctx, { filename: f });
}
const S = ctx.window.ATLAS_SNAPSHOTS;
const keys = Object.keys(S);

const prefObjects = new Set();
for (const k of keys) for (const f of S[k].prefectures || []) prefObjects.add(f);
const leaked = new Set();
for (const k of keys) for (const f of S[k].regions || []) if (prefObjects.has(f)) leaked.add(f);

// Scale to integer tenth-thousandths before stringifying: this keeps the
// canonical form identical across JS and Python (JS renders 35 as "35",
// Python as "35.0"; integers avoid that mismatch entirely).
const scaled = (n) => Math.round(n * 1e4);
function signature(shape) {
  const pts = new Set();
  const walk = (c) => {
    if (!Array.isArray(c)) return;
    if (typeof c[0] === 'number') pts.add(`${scaled(c[0])},${scaled(c[1])}`);
    else for (const x of c) walk(x);
  };
  if (shape) walk(shape.coordinates);
  return [...pts].sort().join(';');
}
const crypto = require('crypto');
const sigs = [...leaked]
  .map((f) => {
    const canon = signature(f.shape);
    return crypto.createHash('sha256').update(canon).digest('hex');
  })
  .filter(Boolean)
  .sort();

fs.writeFileSync(
  OUT,
  JSON.stringify(
    {
      note: 'CHGIS-derived prefecture objects leaked into regions[] by identity; geometry signatures.',
      source: 'DeanChensj/jiangshan-map fixed commit 7debb31912ba3105205983a238b0318ceb8ec2e8',
      uniqueObjects: leaked.size,
      signatures: sigs,
    },
    null,
    2
  ) + '\n'
);
console.log(`Wrote ${sigs.length} signatures (from ${leaked.size} leaked objects) to ${OUT}`);

// A real leaked geometry fixture for test_gate.py's reverse self-test. Same source
// of truth as the blacklist, so the injected feature is guaranteed to match.
const sample = [...leaked][0];
const samplePath = path.join(__dirname, 'chgis_leak_sample.json');
fs.writeFileSync(
  samplePath,
  JSON.stringify(
    {
      note: 'One real CHGIS leak object; used by test_gate.py to prove the signature gate goes red.',
      category: sample.category,
      title: sample.title,
      geometry: sample.shape,
    },
    null,
    2
  ) + '\n'
);
console.log(`Wrote leak sample (${sample.category} · ${sample.title}) to ${samplePath}`);
