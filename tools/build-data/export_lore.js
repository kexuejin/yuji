#!/usr/bin/env node
/**
 * 从上游 GPL bundle 导出知识层（ATLAS_LORE_DATA）为标准 JSON。
 * 这是江山时序数据管线的「知识导出」步骤；只读上游，不修改它。
 *
 * 用法: node tools/build-data/export_lore.js <vendorRoot> <outDir>
 *   vendorRoot: 上游仓库根（含 js/）
 *   outDir:     输出目录（lore.json）
 */
'use strict';
const fs = require('fs');
const vm = require('vm');
const path = require('path');

const [, , vendorArg, outArg] = process.argv;
if (!vendorArg || !outArg) {
  console.error('usage: node export_lore.js <vendorRoot> <outDir>');
  process.exit(2);
}
const ROOT = path.resolve(vendorArg);
const OUT = path.resolve(outArg);
fs.mkdirSync(OUT, { recursive: true });

const ctx = { window: {} };
vm.createContext(ctx);
for (const f of ['lore_core.js', 'lore_detail.js']) {
  const p = path.join(ROOT, 'js', f);
  vm.runInContext(fs.readFileSync(p, 'utf8'), ctx, { filename: f });
}

const lore = ctx.window.ATLAS_LORE_DATA;
if (!lore) throw new Error('ATLAS_LORE_DATA not found in lore bundles');

// 只导出我们需要的键；跳过可能受第三方许可约束的层（当前全部为上游 GPL 自整理）。
const KEYS = [
  'CHINESE_ERA_SPANS', 'REGIONAL_ERA_TRACKS', 'GUQIN_TRACKS',
  'STRATEGIC_PASSES', 'PLACE_GAZETTEER', 'PERSON_PROFILES',
  'POLITY_PROFILES', 'PLACE_LANDMARK_EVENTS', 'CITY_LORE',
  'POLITY_SUMMARIES', 'PERSON_DETAILS', 'PASS_DETAILS', 'HISTORICAL_JOURNEYS',
];
const out = {};
for (const k of KEYS) {
  if (lore[k] === undefined) {
    console.error(`WARN: missing key ${k}`);
    continue;
  }
  out[k] = lore[k];
}
const dest = path.join(OUT, 'lore.json');
fs.writeFileSync(dest, JSON.stringify(out));
const counts = Object.fromEntries(Object.entries(out).map(([k, v]) => [k, Array.isArray(v) ? v.length : 'obj']));
console.log('Wrote', dest);
console.log('Counts:', JSON.stringify(counts));
