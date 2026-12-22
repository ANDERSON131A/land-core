'use strict';
// Imperative canvas renderer. Reads signals each frame, redraws only when
// dirty; pointer moves mark dirty only when the hovered cell changes.

import { terrain, paintTerrain, T } from './terrain.js';
import { W, H } from '../constants.js';
import { theme, playerColors } from '../theme.js';
import { lands, quote, game, mode, center, hover, demo, inspect } from '../store.js';

paintTerrain();

export const cam = { x: 0, z: 0, zoom: 1 };
let ctx, canvas, cw, ch, unit, last = 0, lastDraw = 0, dirty = true;
let lastHover = null, drag = null;

export function invalidate() { dirty = true; }
export function locate(b) { cam.x = b.x; cam.z = b.z; hover.value = null; dirty = true; }

const X = x => cw / 2 + (x - cam.x) * unit;
const Y = z => ch / 2 + (z - cam.z) * unit;
const coords = e => {
  const b = canvas.getBoundingClientRect();
  return { x: Math.round((e.clientX - b.left - cw / 2) / unit + cam.x), z: Math.round((e.clientY - b.top - ch / 2) / unit + cam.z) };
};

function fitCam() {
  unit = Math.max(cw / (2 * W + 1), ch / (2 * H + 1), Math.min(cw / 76, ch / 46) * cam.zoom);
  if (document.body.classList.contains('auctionTV')) unit = Math.max(unit, Math.min(cw / 27, ch / 23));
  const dx = Math.max(0, W + .5 - cw / (2 * unit)), dz = Math.max(0, H + .5 - ch / (2 * unit));
  cam.x = Math.max(-dx, Math.min(dx, cam.x));
  cam.z = Math.max(-dz, Math.min(dz, cam.z));
}

export function changeZoom(value, e) {
  const previous = unit;
  cam.zoom = Math.round(Math.max(.65, Math.min(4, value)) * 100) / 100;
  fitCam();
  if (e) {
    const at = coords(e);
    cam.x += (at.x - cam.x) * (1 - previous / unit);
    cam.z += (at.z - cam.z) * (1 - previous / unit);
  }
  dirty = true;
}

export function attach(target, actions) {
  canvas = target;
  ctx = canvas.getContext('2d');
  const resize = () => {
    const b = canvas.getBoundingClientRect(), dpr = Math.min(2, devicePixelRatio || 1);
    cw = b.width; ch = b.height;
    canvas.width = Math.round(cw * dpr); canvas.height = Math.round(ch * dpr);
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    dirty = true;
  };
  new ResizeObserver(resize).observe(canvas);
  resize();

  canvas.onpointerdown = e => {
    if (e.button !== 0 || drag) return;
    canvas.setPointerCapture(e.pointerId);
    drag = { id: e.pointerId, a: e.clientX, b: e.clientY, x: cam.x, z: cam.z, moved: false };
  };
  canvas.onpointermove = e => {
    if (drag && drag.id === e.pointerId) {
      const dx = e.clientX - drag.a, dz = e.clientY - drag.b;
      if (Math.abs(dx) + Math.abs(dz) > 4) drag.moved = true;
      if (drag.moved) { cam.x = drag.x - dx / unit; cam.z = drag.z - dz / unit; fitCam(); }
    }
    const at = coords(e);
    if (!lastHover || lastHover.x !== at.x || lastHover.z !== at.z) { lastHover = at; hover.value = at; dirty = true; }
  };
  canvas.onpointerup = e => {
    if (!drag || drag.id !== e.pointerId) return;
    const moved = drag.moved; drag = null; dirty = true;
    if (moved || busyGuard()) return;
    actions.pick(coords(e));
  };
  canvas.onpointercancel = () => { drag = null; dirty = true; };
  canvas.onpointerleave = () => { hover.value = null; lastHover = null; dirty = true; };
  canvas.onwheel = e => { e.preventDefault(); changeZoom(cam.zoom * (e.deltaY < 0 ? 1.15 : 1 / 1.15), e); };

  const loop = t => {
    if (!document.hidden) {
      actions.tick(Math.min(.25, (t - last) / 1000));
      if (dirty && t - lastDraw > 33) { draw(t); lastDraw = t; }
    }
    last = t;
    requestAnimationFrame(loop);
  };
  requestAnimationFrame(loop);
}

function busyGuard() {
  const app = document.getElementById('app');
  return app.dataset.busy === '1' || !!demo.value;
}

function square(b, col, preview = false) {
  const x = X(b.x - .5), y = Y(b.z - .5), s = unit * b.w;
  if (preview) { ctx.fillStyle = col + '13'; ctx.fillRect(x, y, s, s); }
  ctx.lineWidth = 4; ctx.strokeStyle = '#0a1c2280'; ctx.strokeRect(x, y, s, s);
  ctx.strokeStyle = col; ctx.lineWidth = preview ? 2.25 : 2.5;
  if (preview) ctx.setLineDash([8, 5]);
  ctx.strokeRect(x, y, s, s); ctx.setLineDash([]);
  if (preview) for (const i of [0, s]) for (const j of [0, s]) {
    ctx.fillStyle = '#122923'; ctx.fillRect(x + i - 5, y + j - 5, 10, 10);
    ctx.fillStyle = col; ctx.fillRect(x + i - 4, y + j - 4, 8, 8);
  }
}

function hatch(r, yes = false) {
  let x = X(r.x - .5), y = Y(r.z - .5), w = unit * r.w, h = unit * r.h;
  ctx.save(); ctx.beginPath(); ctx.rect(x, y, w, h); ctx.clip();
  ctx.fillStyle = yes ? '#efb62e7d' : '#c31e32b8'; ctx.fillRect(x, y, w, h);
  ctx.strokeStyle = yes ? '#ffe482' : '#ff9c89'; ctx.lineWidth = 2.3; ctx.beginPath();
  for (let i = 0; i <= w + h; i += 9) { ctx.moveTo(x + i, y); ctx.lineTo(x + i - h, y + h); }
  ctx.stroke(); ctx.strokeStyle = yes ? '#ffdfa0' : '#ff9585'; ctx.lineWidth = 3; ctx.strokeRect(x, y, w, h); ctx.restore();
}

function ownHatch(r) {
  const x = X(r.x - .5), y = Y(r.z - .5), w = unit * r.w, h = unit * r.h;
  ctx.save(); ctx.beginPath(); ctx.rect(x, y, w, h); ctx.clip();
  ctx.fillStyle = '#2b6f6fa6'; ctx.fillRect(x, y, w, h);
  ctx.strokeStyle = '#9fe8e0'; ctx.lineWidth = 2.3; ctx.beginPath();
  for (let i = 0; i <= w + h; i += 9) { ctx.moveTo(x + i, y); ctx.lineTo(x + i - h, y + h); }
  ctx.stroke(); ctx.strokeStyle = '#c8f5ef'; ctx.lineWidth = 3; ctx.strokeRect(x, y, w, h); ctx.restore();
}

function tag(x, y, txt, col, off) {
  const fs = cw < 540 ? 10 : 12;
  ctx.font = 'bold ' + fs + 'px system-ui,sans-serif'; ctx.textBaseline = 'middle';
  const w = ctx.measureText(txt).width + 30, h = fs + 12;
  ctx.beginPath(); ctx.roundRect(x - w / 2, y - h / 2, w, h, 6);
  ctx.fillStyle = '#111a20f2'; ctx.fill(); ctx.lineWidth = 1.2; ctx.strokeStyle = col; ctx.stroke();
  ctx.fillStyle = off ? '#a0aaaf' : col; ctx.beginPath(); ctx.arc(x - w / 2 + 11, y, 3.3, 0, Math.PI * 2); ctx.fill();
  ctx.fillStyle = '#fff'; ctx.fillText(txt, x - w / 2 + 20, y + .4);
}

function avatar(x, y, col, t, seed) {
  const bob = Math.sin(t / 900 + seed) * unit * .06;
  const k = Math.max(1, Math.round(unit * .18));
  ctx.save(); ctx.translate(Math.round(x), Math.round(y + bob)); ctx.scale(k, k);
  const r = (px, py, w, h, c) => { ctx.fillStyle = c; ctx.fillRect(px, py, w, h); };
  r(-5, 0, 10, 2, '#13231372'); r(-3, -4, 6, 5, '#1d2c37'); r(-4, -7, 8, 5, '#283736');
  r(-3, -6, 6, 4, col); r(-4, -5, 1, 2, '#ffbf86'); r(3, -5, 1, 2, '#ffbf86');
  r(-4, -13, 8, 7, '#30261f'); r(-3, -11, 6, 4, '#ffcd98');
  ctx.restore();
}

const traitLine = { KIND: '想找人共建', FIRM: '堅持自己的界線', AWAY: '長期離線' };

function draw(t) {
  fitCam();
  const g = ctx;
  g.imageSmoothingEnabled = false;
  g.drawImage(terrain, X(-W - .5), Y(-H - .5), terrain.width * unit / T, terrain.height * unit / T);
  g.fillStyle = '#0d251e24'; g.fillRect(0, 0, cw, ch);
  g.beginPath();
  for (let x = -W; x <= W; x++) { g.moveTo(X(x - .5), 0); g.lineTo(X(x - .5), ch); }
  for (let z = -H; z <= H; z++) { g.moveTo(0, Y(z - .5)); g.lineTo(cw, Y(z - .5)); }
  g.lineWidth = .65; g.strokeStyle = unit > 7 ? '#14281837' : '#14281820'; g.stroke();

  for (const p of lands.value) {
    g.fillStyle = p.col + '42'; g.strokeStyle = p.col; g.lineWidth = 2.5;
    g.beginPath();
    for (const r of p.owned) g.rect(X(r.x - .5), Y(r.z - .5), unit * r.w, unit * r.h);
    g.fill(); square(p.target, p.col);
    for (const r of p.frozen) hatch(r);
  }
  const q = quote.value;
  if (q?.quoteId) {
    square(q.target, '#ffffff', true);
    for (const r of q.conflicts) hatch(r);
    for (const r of q.ownRects ?? []) ownHatch(r);
    if (mode.value === 'new') {
      const c = center.value, x = X(c.x), y = Y(c.z);
      g.fillStyle = '#fff'; g.fillRect(x - 8, y - 1, 16, 2); g.fillRect(x - 1, y - 8, 2, 16);
    }
  }
  const watched = inspect.value;
  for (const c of game.value?.cases ?? []) {
    for (const r of c.requested) {
      if (c.state === 'ACTIVE' || c.state === 'CARETAKER') hatch(r, true);
      else if (c.incoming && c.actions.length) {
        g.save(); g.beginPath();
        const x = X(r.x - .5), y = Y(r.z - .5), w = unit * r.w, h = unit * r.h;
        g.rect(x, y, w, h); g.clip(); g.fillStyle = '#225e94bb'; g.fillRect(x, y, w, h);
        g.strokeStyle = '#7ce6ff'; g.lineWidth = 2; g.beginPath();
        for (let u = -h; u <= w; u += 8) { g.moveTo(x + u, y); g.lineTo(x + u + h, y + h); }
        g.stroke(); g.restore();
        if (watched && watched.caseId === c.id) {
          const from = lands.value.find(p => p.id === c.source) ?? { x: c.requested[0].x - 3, z: c.requested[0].z - 3 };
          g.save(); g.strokeStyle = '#7ce6ff'; g.lineWidth = 2; g.setLineDash([6, 6]);
          g.lineDashOffset = -t / 85;
          g.beginPath(); g.moveTo(X(from.x), Y(from.z)); g.lineTo(X(r.x) + w / 2, Y(r.z) + h / 2); g.stroke();
          g.setLineDash([]);
          tag(X(r.x) + w / 2, Math.max(20, Y(r.z) - 12), `${c.person} · ${c.area} 格`, '#7ce6ff', false);
          g.restore();
        }
      }
    }
  }
  for (const p of lands.value) {
    const off = p.presence === 'OFFLINE';
    if (!off) avatar(X(p.x + 1.2), Y(p.z + 1.4), p.col, t, p.x * 7 + p.z * 3);
    tag(X(p.x), Math.max(Y(p.z - p.r - .5), Math.min(76, Y(p.z))), p.label + (off ? ' · 離線' : ''), p.col, off);
  }
  for (const lot of game.value?.auctions ?? []) {
    const tv = document.body.classList.contains('auctionTV');
    if (tv) { g.fillStyle = '#07171399'; g.fillRect(0, 0, cw, ch); }
    for (const [i, row] of lot.rows.entries()) {
      const revealed = !tv || !lot.settledAt || i < (game.value?.stage ?? 0) - 11;
      for (const r of row.scope) {
        const x = X(r.x - .5), y = Y(r.z - .5);
        g.fillStyle = revealed ? (playerColors[row.actor] ?? theme.gold) : '#3f5056';
        g.fillRect(x, y, unit * r.w, unit * r.h);
        g.strokeStyle = '#10242177'; g.lineWidth = 1;
        for (let dx = 0; dx < r.w; dx++) for (let dz = 0; dz < r.h; dz++)
          g.strokeRect(x + dx * unit, y + dz * unit, unit, unit);
      }
      if (tv && revealed && row.scope.length) {
        const r = row.scope[0], side = i % 2 ? 1 : -1;
        tag(X(r.x) + side * Math.min(cw * .28, unit * 5), Math.max(65, Y(r.z)),
          `${row.actor === 'me' ? '我' : row.actor} · ${row.won} 格`, playerColors[row.actor] ?? theme.gold, false);
      }
    }
    if (tv) for (const r of lot.region) {
      g.strokeStyle = '#fff'; g.lineWidth = 2; g.setLineDash(lot.settledAt ? [] : [7, 4]);
      g.strokeRect(X(r.x - .5), Y(r.z - .5), unit * r.w, unit * r.h); g.setLineDash([]);
    }
  }
  const hv = hover.value;
  if (hv && !drag) { g.lineWidth = 1.5; g.strokeStyle = '#ffffffda'; g.strokeRect(X(hv.x - .5), Y(hv.z - .5), unit, unit); }
  dirty = false;
}

export { traitLine };
