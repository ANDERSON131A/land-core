'use strict';
import {
  game, quote, busy, mode, playing, speed, filter, demo, center, radius,
  selected, plots, current, toastText, dialog, inspect, lands, applyState,
} from './store.js';
import { createGame, readGame, removeGame, preview, confirmQuote, advance } from './api.js';
import { locate, cam } from './render/renderer.js';
import { beginTour } from './tv.js';
import { tourHooks } from './hooks.js';
import { storage } from './storage.js';

let toastAlarm = null;
export function toast(msg) {
  toastText.value = msg;
  clearTimeout(toastAlarm);
  toastAlarm = setTimeout(() => { toastText.value = null; }, 3200);
}

export const fmt = n => Number(n ?? 0).toLocaleString('en-US');

export const messages = {
  BID_BELOW_FLOOR: '出價低於底價。', BID_QUANTITY_INVALID: '請調整申請格數。', AUCTION_CLOSED: '競標已結束。',
  LOT_CHANGED: '地段已變更。', OVERFLOW: '數值過大，請重新輸入。',
  DUPLICATE_CASE: '這個區域已有案件。', COOLDOWN: '仍在冷卻期，請稍後再試。',
  INVALID_TRANSITION: '目前無法執行這個操作。', OFFER_STALE: '條款已變更，請檢查最新案件。',
  OUT_OF_BOUNDS: '選區超出世界邊界，請縮小半徑或移動中心。',
  INSUFFICIENT_FUNDS: '可用金幣不足，請縮小半徑。',
  CONFLICT_BLOCKED: '此範圍無法依目前政策購買，請調整範圍。',
  NO_FREE_CELLS: '選區內沒有可購買的空地。',
  QUOTE_EXPIRED: '報價已過期，請重新確認。',
  STALE_REVISION: '地權已變更，請重新確認。',
  INVALID_INPUT: '輸入無效，請檢查數值與範圍。',
};

export async function start(scenario, policy) {
  const old = game.value?.id;
  busy.value = true;
  try {
    const data = await createGame(scenario, 'manual', 1, policy);
    applyState(data);
    storage.set('landcore.sandbox', JSON.stringify({ id: data.id }));
    playing.value = false; speed.value = 1; filter.value = 'all'; quote.value = null; inspect.value = null;
    cam.x = 0; cam.z = 0; cam.zoom = 1;
    radius.value = plots.value.length ? 12 : 5;
    mode.value = data.bargaining || scenario === 'invite' ? 'manage' : plots.value.length ? 'expand' : 'new';
    locate({ x: 0, z: 0 });
    if (location.hash === '#tv') beginTour('full');
    if (old) removeGame(old).catch(() => toast('舊沙盒未能關閉'));
  } catch (e) {
    toast(e.message);
    if (!game.value) busy.value = true;
  }
  busy.value = false;
}

/** 手動沙盒 ID 存 sessionStorage：重整或重開分頁重連讀回現況；查無才新建。 */
export async function resume() {
  const saved = storage.get('landcore.sandbox');
  if (!saved) return false;
  let id;
  try { id = JSON.parse(saved).id; } catch { storage.remove('landcore.sandbox'); return false; }
  try {
    const data = await readGame(id);
    if (data.program !== 'manual') throw new Error('transient sandbox');
    applyState(data);
    busy.value = false;
    radius.value = 12;
    mode.value = plots.value.length ? 'expand' : 'new';
    if (location.hash === '#tv') beginTour('full');
    return true;
  } catch {
    storage.remove('landcore.sandbox');
    return false;
  }
}

let refreshTimer = null, refreshVersion = 0;
export function refresh() {
  clearTimeout(refreshTimer);
  refreshTimer = setTimeout(refreshNow, 150);   // 半徑拉桿連動時只送最後一次預覽
}

export async function refreshNow() {
  const version = ++refreshVersion;
  quote.value = null;
  if (mode.value === 'manage' || !game.value) return;
  const at = mode.value === 'new' ? center.value : current();
  if (!at) return;
  const min = mode.value === 'new' ? game.value.minRadius : current().nextRadius;
  radius.value = Math.max(min, Math.min(game.value.maxRadius, radius.value));
  const intent = mode.value === 'new' ? { ...at, radius: radius.value } : { territoryId: selected.value, radius: radius.value };
  try {
    const response = await preview(intent);
    if (version !== refreshVersion) return;
    quote.value = { ...response, requestId: crypto.randomUUID() };
  } catch (e) {
    if (version === refreshVersion) toast(e.message);
  }
}

export function setMode(next, fromMap = false) {
  const changed = mode.value !== next;
  mode.value = next;
  if (mode.value === 'new') {
    if (!fromMap) { center.value = plots.value.length ? { x: 4, z: 17 } : { x: 0, z: 0 }; locate(center.value); }
    if (changed || !fromMap) radius.value = 5;
  } else {
    const at = current();
    if (at) locate({ x: at.x, z: at.z });
    radius.value = 12;
  }
  refresh();
}

export async function updateGame(operation) {
  if (busy.value) return;
  busy.value = true;
  try {
    const data = await operation();
    applyState(data);
    if (data.code && data.code !== 'COMMITTED') toast(messages[data.code] || data.code);
  } catch (e) {
    playing.value = false;
    toast(e.message);
  }
  busy.value = false;
  await refreshNow();
}

export function openConfirm() {
  if (quote.value?.quoteId) dialog.value = { type: 'confirm' };
}

export async function confirmBuy() {
  const q = quote.value;
  dialog.value = null;
  if (busy.value || !q?.quoteId) return;
  busy.value = true;
  try {
    const receipt = await confirmQuote(q);
    applyState(receipt);
    if (receipt.code === 'COMMITTED') {
      toast(`取得 ${fmt(q.purchasable)} 格 · 支付 ${fmt(q.purchaseCost)} 枚`);
      mode.value = q.frozen ? 'manage' : 'expand';
    } else {
      toast(messages[receipt.code] || receipt.code);
      await refreshNow();
    }
  } catch (e) {
    toast(e.message);
  }
  busy.value = false;
}

let timer = 0;
export function tickManual(dt) {
  if (!game.value || busy.value || dialog.value) return;
  timer += dt * speed.value;
  if (timer >= 1) {
    const hours = Math.floor(timer);
    timer -= hours;
    updateGame(() => advance({ hour: game.value.hour + hours }));
  }
}

export function stepDay() {
  if (demo.value) tourHooks.nextStage();
  else updateGame(() => advance({ hour: game.value.hour + 24 }));
}

// --- map picking -----------------------------------------------------------

export function pick(at) {
  if (busy.value || demo.value) return;
  const plot = plots.value.find(p => p.owned.some(r => at.x >= r.x && at.z >= r.z && at.x < r.x + r.w && at.z < r.z + r.h));
  if (plot) {
    selected.value = plot.id;
    const incoming = (game.value.cases ?? []).find(c => c.incoming && c.actions.length && c.requested.some(r =>
      at.x >= r.x && at.z >= r.z && at.x < r.x + r.w && at.z < r.z + r.h));
    setMode(incoming ? 'manage' : 'expand');
    return;
  }
  const neighbor = lands.value.find(p => !p.mine &&
    at.x >= p.target.x && at.z >= p.target.z && at.x < p.target.x + p.target.w && at.z < p.target.z + p.target.h);
  if (neighbor) {
    const traitText = neighbor.trait === 'FIRM' ? '堅持自己的界線'
      : neighbor.trait === 'AWAY' ? '長期離線中'
      : neighbor.trait === 'KIND' ? '願意考慮共建' : null;
    inspect.value = { type: 'territory', label: neighbor.label, area: neighbor.area,
      presence: neighbor.presence, trait: traitText, x: at.x, z: at.z };
    setTimeout(() => { if (inspect.value?.x === at.x && inspect.value?.z === at.z) inspect.value = null; }, 4000);
    return;
  }
  const incoming = (game.value.cases ?? []).find(c => c.incoming && c.actions.length &&
    c.requested.some(r => at.x >= r.x && at.z >= r.z && at.x < r.x + r.w && at.z < r.z + r.h));
  if (incoming) {
    selected.value = incoming.target ?? incoming.source;
    inspect.value = { type: 'case', caseId: incoming.id, label: `${incoming.person} → 我`, area: incoming.area };
    setMode('manage');
    return;
  }
  center.value = at;
  setMode('new', true);
}
