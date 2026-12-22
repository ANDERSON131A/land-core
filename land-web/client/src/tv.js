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
    showStage();
    if (market) showMarketStage();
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
  if (program !== 'demo') {
    const select = document.getElementById('program');
    if (select) select.value = program;
  }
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

function showStage() {
  const k = game.value.stage;
  const summary = game.value.cases.map(c => `${c.incoming ? '來案' : '申請'} ${c.person} · ${c.area} 格 · ${stateText(c.state)}`);
  let caption = summary.join('　／　');
  const panel = document.getElementById('tvPanel');
  if (!panel) return;
  document.getElementById('round').textContent = `第 ${game.value.round} 輪`;
  document.getElementById('tvTime').textContent = '系統代操雙方 · 循環播放';
  document.getElementById('tvPhase').textContent = `0${k + 1} / 08　原版協商`;
  document.getElementById('tvHead').textContent = titles[k];
  document.getElementById('tvText').textContent = caption;
  const step = [0, 1, 1, 2, 2, 3, 3, 4][k];
  document.getElementById('tvSteps').innerHTML =
    ['選地與購買', '回覆 Mika', '回覆 Kuro', '擴張並提出協商', '取得協商結果']
      .map((title, i) => `<div class="spread ${i < step ? 'done' : i === step ? 'now' : ''}"><b>${i < step ? '✓' : i + 1}</b>${title}</div>`).join('');
  document.getElementById('tvData').innerHTML =
    `<span class="gold">${fmt(game.value.balance)} 金幣</span><span class="mint">持有 ${(landsOfMine() || 0)} 格</span>`;
  document.getElementById('progress').firstElementChild.style.width = 100 * (k + 1) / titles.length + '%';
}

function showMarketStage() {
  const k = game.value.stage, base = game.value.program === 'auction' ? 5 : 0, lot = game.value.auctions[0];
  const caption = ['選地', '雙向議價', '雙向議價', '雙向議價', '擴張與協商'];
  const incoming = game.value.cases.find(c => c.incoming);
  document.getElementById('tvPhase').textContent = `${k + 1 - base} / ${16 - base}　${caption[k] || (k < 12 ? '多人競標' : k < 15 ? '結標分配' : '結算完成')}`;
  const skip = document.getElementById('skipStage');
  skip.textContent = k < 5 ? '看競標' : k < 12 ? '看結算' : '再看競標';
  document.getElementById('progress').firstElementChild.style.width = 100 * (k + 1 - base) / (16 - base) + '%';
  if (!lot) {
    document.getElementById('tvHead').textContent =
      ['先在青川平原落腳', 'Kuro 想和我共建', 'Kuro 更新了報價', '接著換我擴張'][Math.min(k, 3)] ?? '擴張與協商';
    if (incoming && k < 4) {
      const o = incoming.offer;
      document.getElementById('tvText').textContent =
        `Kuro 申請西側 ${incoming.area} 格 · ${stateText(incoming.state)}` + (o ? ` · 每格 ${o.unitPrice} 枚` : '');
    }
    const paid = game.value.events.find(e => e.caseId === incoming?.id && e.type === 'OfferPaid');
    if (paid) document.getElementById('tvHead').textContent = `成交，收到 ${fmt(paid.amount)} 枚`;
    const lines = game.value.cases.length
      ? [['申請人', incoming?.person], ['授權範圍', (incoming?.area ?? 0) + ' 格'], ['申請方預留', fmt(incoming?.offer?.held ?? 0) + ' 枚']]
      : [['半徑', radius.value + ' 格'], ['費用', '—']];
    document.getElementById('tvSteps').innerHTML =
      lines.map(([key, value]) => `<div class="spread"><span>${key}</span><b>${value}</b></div>`).join('');
    return;
  }
  const done = lot.status === 'SETTLED', rows = lot.rows, mine = rows.find(r => r.mine);
  const reveal = done ? k - 11 : rows.length;
  document.getElementById('lotTime').textContent = done ? '結算完成' : '收標 ' + dateLabel(lot.closesAt);
  document.getElementById('tvHead').textContent = done
    ? (k === 15 ? '結算完成' : `第 ${reveal} 名 · ${rowName(rows[reveal - 1].actor)}`)
    : k === 5 ? '公告期滿，開始收標' : '即時競標順位';
  document.getElementById('tvText').textContent = done
    ? (k === 15 ? `${lot.owner} 收入 ${fmt(lot.ownerIncome)} 枚，保留地權。得標者只取得建造權。`
      : `獲配 ${rows[reveal - 1].won} 格 · 實付 ${rows[reveal - 1].paid} 枚 · 退回 ${rows[reveal - 1].refund} 枚`)
    : `目前我預計獲配 ${mine?.won ?? 0} 格。高價優先，同價依接受序號排列。`;
  document.getElementById('tvSteps').innerHTML =
    `<div class="spread"><b>${done ? '分配明細' : '即時順位'}</b><small>單位為格、金幣</small></div>` +
    rows.map((r, i) => `<div class="spread ${i >= reveal ? 'future' : ''}"><span><small>${i + 1}</small> <b>${rowName(r.actor)}</b></span><span>每格 ${r.unitPrice}</span><span>${r.quantity} 格</span><b>${r.won}</b><span>${r.paid} 枚</span></div>`).join('') +
    '<div class="stack">' + rows.map((r, i) =>
      `<i style="width:${100 * r.won / lot.area}%;background:${i >= reveal ? '#404d56' : bidderColor(r.actor)}"></i>`).join('') + '</div>';
  document.getElementById('tvData').innerHTML = (done
    ? `<span>我實付 <b>${mine.paid}</b></span><span>退回 <b>${mine.refund}</b></span>`
    : `<span>我預留 <b>${fmt(game.value.held)}</b></span>`) +
    `<span>可用 <b>${fmt(game.value.balance)}</b></span>`;
  document.getElementById('lotLegend').innerHTML =
    rows.slice(0, reveal).map(r => `<span style="color:${bidderColor(r.actor)}">● ${rowName(r.actor)} ${r.won} 格</span>`).join('');
  document.getElementById('lastOffers').innerHTML = done
    ? `<b>原主收款　${fmt(lot.ownerIncome)} 枚</b>`
    : '<b>有效出價</b>' + rows.map(r => `<span style="color:${bidderColor(r.actor)}">${rowName(r.actor)}　${r.unitPrice} 枚 × ${r.quantity} 格</span>`).join('');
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
