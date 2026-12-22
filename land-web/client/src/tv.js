'use strict';
import { game, busy, playing, speed, demo, mode, center, radius, filter, selected, dialog, applyState } from './store.js';
import { createGame, removeGame, advance } from './api.js';
import { tourHooks } from './hooks.js';
import { updateGame, toast, fmt } from './actions.js';
import { locate } from './render/renderer.js';

const tours = ['east', 'empty', 'veto', 'away', 'invite'];
const names = ['東側協商', '持有門檻', '老領主否決', '長期離線', '鄰居主動提案'];
const titles = ['我選好了一塊地', 'Mika 想和我共建', '回覆 Mika', 'Kuro 想和我共建',
  '回覆 Kuro', '接著換我擴張', '我提出建造申請', '協商結果'];

export async function nextStage({ restart = false, jump = null } = {}) {
  if (busy.value || !demo.value) return;
  busy.value = true;
  timer = 0;
  try {
    const tv = demo.value.program !== 'demo';
    const market = tv && demo.value.program !== 'classic';
    const previous = game.value.id;
    const newRound = restart || previous === demo.value.manual.id || game.value.stage === (market ? 15 : tv ? 7 : 3);
    let data;
    if (newRound) {
      const round = previous === demo.value.manual.id ? 1 : restart ? game.value.round : game.value.round + 1;
      data = await createGame(tv ? 'empty' : tours[(round - 1) % tours.length], demo.value.program, round);
      if (previous !== demo.value.manual.id) removeGame(previous).catch(() => {});
    } else data = await advance({ stage: jump ?? game.value.stage + 1 });
    applyState(data);
    if (newRound && jump !== null && jump > game.value.stage) applyState(await advance({ stage: jump }));
    document.body.classList.toggle('ticker', market);
    document.body.classList.toggle('auctionTV', market && game.value.stage >= 5);
    mode.value = game.value.stage === 0 && (tv || game.value.scenario === 'empty') ? 'new'
      : (game.value.stage === 0 && game.value.scenario !== 'invite') || (tv && game.value.stage === (market ? 4 : 5)) ? 'expand' : 'manage';
    center.value = { x: 0, z: 0 };
    radius.value = tv && mode.value === 'new' ? 5 : 12;
    const region = game.value.auctions[0]?.region[0];
    locate(region ? { x: region.x + (region.w - 1) / 2, z: region.z + (region.h - 1) / 2 } : center.value);
  } catch (e) {
    playing.value = false;
    toast(e.message);
  } finally {
    busy.value = false;
  }
}

export function beginTour(program) {
  if (busy.value || demo.value) return;
  demo.value = { program, manual: game.value, playing: playing.value, speed: speed.value,
    mode: mode.value, selected: selected.value, center: center.value, radius: radius.value,
    filter: filter.value };
  playing.value = true;
  speed.value = 5;
  filter.value = 'all';
  document.body.classList.add('demo');
  document.body.classList.toggle('tv', program !== 'demo');
  document.querySelector('.planner')?.setAttribute('inert', '');
  window.scrollTo(0, 0);
  keepScreenOn(true);
  nextStage();
}

export function exitTour() {
  if (!demo.value || busy.value) return;
  const last = game.value.id;
  applyState(demo.value.manual);
  playing.value = demo.value.playing;
  speed.value = demo.value.speed;
  mode.value = demo.value.mode;
  selected.value = demo.value.selected;
  center.value = demo.value.center;
  radius.value = demo.value.radius;
  filter.value = demo.value.filter;
  timer = 0;
  demo.value = null;
  document.body.classList.remove('demo', 'tv', 'ticker', 'auctionTV');
  document.querySelector('.planner')?.removeAttribute('inert');
  if (location.hash === '#tv') history.replaceState(null, '', location.pathname + location.search);
  if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
  keepScreenOn(false);
  if (last !== game.value.id) removeGame(last).catch(() => toast('演示沙盒未能關閉'));
}

let lock = null;
async function keepScreenOn(on) {
  try {
    if (on) {
      lock = await navigator.wakeLock?.request('screen') ?? null;
      document.addEventListener('visibilitychange', relock);
    } else {
      lock?.release?.();
      lock = null;
      document.removeEventListener('visibilitychange', relock);
    }
  } catch { /* wake lock is best-effort */ }
}
function relock() {
  if (!document.hidden && demo.value && !lock) keepScreenOn(true);
}

export function tickTour(dt) {
  if (!game.value || busy.value || !playing.value || dialog.value || document.hidden) return;
  timer += dt * speed.value;
  if (demo.value.program === 'demo') {
    if (timer >= 2.6 * 5) nextStage();
  } else if (demo.value.program === 'classic') {
    if (timer >= 4.2 * 5) nextStage();
  } else {
    const durations = [2.8, 3.6, 3.6, 3.6, 4, 3.6, 4.5, 3.6, 3.6, 3.6, 4.5, 4.5, 3.1, 3.1, 3.1, 8];
    if (timer >= (durations[game.value.stage] ?? 4) * 5) nextStage();
  }
}

const rowName = actor => actor === 'me' ? '我' : actor;
let timer = 0;
const bidderColor = actor => ({ me: '#ffda6a', Rin: '#bc9aff', Yuki: '#66d7ff', Nao: '#ff8d73' })[actor] || '#fff';
const stateText = state => ({
  COUNTERED: '議價中', AUCTION: '競標中', SETTLED: '競標已結算',
  WAITING_ELIGIBILITY: '等待持有期滿', NOTICE: '公告中', ACCEPTED_PENDING: '已同意 · 等待公告期滿',
  AWAITING_REPLY: '等待回覆', PROTECTED: '離線保護中', CARETAKER: '代管中 · 僅可修繕',
  ACTIVE: '已授權建造', REJECTED: '已拒絕', WITHDRAWN: '已撤回', INVALIDATED: '地權變更 · 已失效',
}[state] ?? state);
const dateLabel = value => value.slice(5, 16).replace('T', ' ');
function landsOfMine() { return game.value.lands.find(l => l.mine)?.area ?? 0; }

tourHooks.nextStage = () => nextStage();
