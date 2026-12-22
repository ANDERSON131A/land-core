'use strict';
// Decorative terrain atlas, painted once. Same pixel language as the retired
// prototype: river, roads, tree field, farms and the four seeded homesteads.

import { W, H } from '../constants.js';

export const T = 10;
export const terrain = document.createElement('canvas');
terrain.width = (2 * W + 1) * T;
terrain.height = (2 * H + 1) * T;

let k = 7182;
const rng = () => ((k = Math.imul(k, 1664525) + 1013904223) >>> 0) / 4294967296;

export function paintTerrain() {
  const g = terrain.getContext('2d');
  const river = z => 18 + 6 * Math.sin(z * 0.11) + 3 * Math.sin(z * 0.31 + 2);
  const road = z => -14 + 9 * Math.sin(z * 0.07 + 1) + 4 * Math.cos(z * 0.23);
  for (let z = -H; z <= H; z++) {
    for (let x = -W; x <= W; x++) {
      const dx = Math.abs(x - river(z)), dr = Math.abs(x - road(z));
      g.fillStyle = dx < 2.2 ? '#2f6d8f' : dx < 3.6 ? '#3b7d95' : dr < 1.6 ? '#8a7a52' : '#39653d';
      g.fillRect((x + W) * T, (z + H) * T, T, T);
      if (dx < 3.6 && rng() < .3) { g.fillStyle = '#4a8fa8'; g.fillRect((x + W) * T, (z + H) * T + rng() * 8, T, 2); }
      if (rng() < .12) { g.fillStyle = rng() < .5 ? '#2f5c34' : '#417a46'; g.fillRect((x + W) * T + rng() * 8, (z + H) * T + rng() * 8, 3, 3); }
    }
  }
  for (let z = -H; z <= H; z++) {
    const bx = Math.round(road(z));
    if (rng() < .5) { g.fillStyle = '#6b5b38'; g.fillRect((bx + W) * T + 2, (z + H) * T + 2, T - 4, T - 4); }
  }
  function tree(tx, tz) {
    const px = (tx + W) * T, pz = (tz + H) * T;
    for (let tier = 0; tier < 10; tier++) {
      const w = T - tier;
      g.fillStyle = ['#1d4227', '#24502e', '#2b5c35'][tier % 3];
      g.fillRect(px + tier / 2, pz + tier * 1.1, w, 2);
    }
    g.fillStyle = '#4a3524';
    g.fillRect(px + T / 2 - 1, pz + 11, 2, 3);
  }
  const homesteads = [[0, 0], [18, -1], [-24, -10], [-21, 14]];
  const nearHome = (x, z) => homesteads.some(([hx, hz]) => Math.abs(x - hx) < 7 && Math.abs(z - hz) < 6);
  for (let i = 0; i < 700; i++) {
    const tx = Math.round((rng() * 2 - 1) * W), tz = Math.round((rng() * 2 - 1) * H);
    const dxr = Math.abs(tx - river(tz)), dxrd = Math.abs(tx - road(tz));
    if (dxr < 4 || dxrd < 3 || nearHome(tx, tz)) continue;
    if (rng() < .82) tree(tx, tz);
    else { g.fillStyle = '#2f5c34'; g.fillRect((tx + W) * T + 2, (tz + H) * T + 3, 6, 5); }
  }
  const farms = [[30, -20], [-38, 8], [12, 26], [-8, -30], [36, 20]];
  for (const [fx, fz] of farms) {
    g.fillStyle = '#566d3a';
    g.fillRect((fx + W) * T, (fz + H) * T, 10 * T, 6 * T);
    g.strokeStyle = '#6b5b38';
    g.strokeRect((fx + W) * T + 1, (fz + H) * T + 1, 10 * T - 2, 6 * T - 2);
    for (let row = 1; row < 6; row++) {
      g.fillStyle = row % 2 ? '#61794063' : '#4c613476';
      g.fillRect((fx + W) * T + 2, (fz + H) * T + row * T, 10 * T - 4, 2);
    }
  }
  function house(hx, hz, wall, roof) {
    const px = (hx + W) * T, pz = (hz + H) * T;
    g.fillStyle = wall; g.fillRect(px + 1.5 * T, pz + 2.5 * T, 7 * T, 5 * T);
    g.fillStyle = roof;
    g.beginPath(); g.moveTo(px + T, pz + 2.5 * T); g.lineTo(px + 5 * T, pz + T); g.lineTo(px + 9 * T, pz + 2.5 * T); g.closePath(); g.fill();
    g.fillStyle = '#2a2119'; g.fillRect(px + 4.4 * T, pz + 5 * T, 1.4 * T, 2.5 * T);
    g.fillStyle = '#ffd87633'; g.fillRect(px + 2.2 * T, pz + 4 * T, 1.6 * T, 1.6 * T);
  }
  house(0, 0, '#7a6a4f', '#a1543a');
  house(18, -1, '#7a6a4f', '#b8683f');
  house(-24, -10, '#6f6049', '#9c4f36');
  house(-21, 14, '#71624a', '#a85a3c');
}
