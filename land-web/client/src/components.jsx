'use strict';
import { render } from 'preact';
import { useEffect, useRef, useState } from 'preact/hooks';
import { effect } from '@preact/signals';
import './styles.css';
import { paths } from './icons.jsx';
import {
  game, quote, busy, mode, playing, speed, demo, center, radius, selected,
  plots, current, hover, toastText, dialog, inspect, events, filter, lands, applyState,
} from './store.js';
import { createGame, readGame, removeGame, preview, confirmQuote, advance } from './api.js';
import { attach, locate, changeZoom, cam } from './render/renderer.js';
import { beginTour, exitTour, nextStage, tickTour } from './tv.js';
import { start, resume, refresh, setMode, updateGame, openConfirm, confirmBuy,
  tickManual, stepDay, pick, toast, messages, fmt } from './actions.js';

const Ic = ({ k, className }) => (
  <span className={'group' + (className ? ' ' + className : '')} aria-hidden="true">
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d={paths[k]} /></svg>
  </span>
);
const Svg = ({ k, sw = 1.8 }) => (
  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width={sw} stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d={paths[k]} /></svg>
);

const when = v => v ? v.slice(5, 16).replace('T', ' ') : '';
const stateText = s => ({
  COUNTERED: '議價中', AUCTION: '競標中', SETTLED: '競標已結算',
  WAITING_ELIGIBILITY: '等待持有期滿', NOTICE: '公告中', ACCEPTED_PENDING: '已同意 · 等待公告期滿',
  AWAITING_REPLY: '等待回覆', PROTECTED: '離線保護中', CARETAKER: '代管中 · 僅可修繕',
  ACTIVE: '已授權建造', REJECTED: '已拒絕', WITHDRAWN: '已撤回', INVALIDATED: '地權變更 · 已失效',
}[s] ?? s);
const rowName = a => a === 'me' ? '我' : a;
const bidderColor = a => ({ me: '#ffda6a', Rin: '#bc9aff', Yuki: '#66d7ff', Nao: '#ff8d73' })[a] || '#fff';
const actionLabel = t => ({ counter: '還價', accept: '同意', reject: '拒絕', veto: '一票否決',
  withdraw: '撤回提案', confirmEligibility: '確認發起' }[t] ?? t);

const TERMINAL = new Set(['ACTIVE', 'REJECTED', 'WITHDRAWN', 'INVALIDATED', 'SETTLED']);

// ---------------------------------------------------------------- top bar
function TopBar() {
  const g = game.value;
  return (
    <header><div class="nav">
      <div class="navWrap">
        <div class="brand"><svg viewBox="0 0 36 40"><path fill="#87f4c0" d="M18 0 35 9 18 18 1 9Z" /><path fill="#41c999" d="M1 11 17 19.5V38L1 29Z" /><path fill="#239779" d="M35 11 19 19.5V38L35 29Z" /><path fill="#124435" d="m1 20 5 2.6v-4l4 2v5l7 3.7V38L1 29Z" /><path fill="#13332e" d="m19 27 5-2.7v3l5-2.5v-5l6-3V29l-16 9Z" /><path fill="#37b997" d="m11 8 4-2 4 2-4 2zm9 4 4-2 3 1.5-4 2z" /></svg>ANCRAFT</div>
        <i class="divide" /><h1>領地模擬器</h1>
      </div>
      <div class="controls">
        <div class="row time"><Ic k="sun" /><b id="day">{g ? '第 ' + (Math.floor((g.hour + 8) / 24) + 1) + ' 天' : ''}</b><span id="clock">{g ? g.now.slice(11, 16) : ''}</span></div>
        <button id="play" class="icon" title={playing.value ? '暫停' : '繼續'} onClick={() => playing.value = !playing.value}><Svg k={playing.value ? 'pause' : 'play'} sw={3.5} /></button>
        <div class="seg" id="speeds">{[1, 5, 20].map(s =>
          <button key={s} data-speed={s} class={speed.value === s ? 'on' : ''} onClick={() => { speed.value = s; playing.value = true; }}>{s}×</button>)}</div>
        <button id="step" onClick={stepDay}><Ic k="skip" />+1 天</button>
      </div>
      <div class="row buttons">
        <button id="tvBtn" title="全自動循環播放" onClick={() => beginTour('full')}><Svg k="tv" />全自動</button>
        <button id="demoBtn" title="循環演示五個情境" class="mint" onClick={() => beginTour('demo')}><Ic k="loop" /><span class="hideMd">情境演示</span></button>
        <button id="reset" title="重置與切換情境" onClick={() => dialog.value = { type: 'reset' }}><Ic k="reset" /><span class="hideMd">重置</span></button>
        <button id="settings" title="模擬規則" onClick={() => dialog.value = { type: 'policy' }}><Ic k="settings" /><span class="hideMd">規則</span></button>
      </div>
    </div></header>
  );
}

// ---------------------------------------------------------------- map
function MapPanel() {
  const ref = useRef(null);
  useEffect(() => {
    attach(ref.current, { pick, tick: dt => { if (demo.value) tickTour(dt); else if (playing.value) tickManual(dt); } });
  }, []);
  const g = game.value;
  const at = hover.value ?? (mode.value === 'new' ? center.value : current());
  const lot = g?.auctions?.[0];
  return (
    <section class="panel mapBox">
      <div class="view">
        <canvas id="map" ref={ref} aria-label="青川平原，點擊空地選址，點自己的領地擴張，拖曳移動地圖" />
        <div class="float place"><Ic k="map" className="mint" />青川平原<i class="divide" /><span class="mono" id="coords">{at ? 'X ' + at.x + '　Z ' + at.z : ''}</span></div>
        <div id="lotTime">{lot && !lot.settledAt ? '收標 ' + when(lot.closesAt) : ''}</div>
        <div id="lastOffers" />
        <div class="north">N<svg viewBox="0 0 20 24"><path fill="white" d="M10 1 1 22 10 17 19 22Z" /><path fill="#91a5ac" d="M10 1V17L19 22Z" /></svg></div>
        <div class="float hint"><Ic k="pointer" />點空地選址<span class="extra"> · 點自己的領地擴張</span> · 拖曳平移</div>
        <div class="float tools">
          <button class="icon" id="out" title="縮小" onClick={() => changeZoom(cam.zoom / 1.25)}><Ic k="minus" /></button>
          <span id="zoom">{Math.round(cam.zoom * 100)}%</span>
          <button class="icon" id="in" title="放大" onClick={() => changeZoom(cam.zoom * 1.25)}><Ic k="plus" /></button>
          <i class="divide" />
          <button class="icon" id="focus" title="定位選區" onClick={() => { cam.zoom = 1; locate(mode.value === 'new' ? center.value : current() ?? { x: 0, z: 0 }); }}><Ic k="focus" /></button>
        </div>
        {inspect.value && (
          <div class="float inspect">
            <b>{inspect.value.label}</b>
            {inspect.value.type === 'territory'
              ? <p>持有 {inspect.value.area} 格 · {inspect.value.presence === 'OFFLINE' ? '離線' : '在線'}{inspect.value.trait ? ' · ' + inspect.value.trait : ''}</p>
              : <p>申請範圍 {inspect.value.area} 格</p>}
          </div>
        )}
      </div>
      <div id="lotLegend" />
      <div class="legend">
        <span><i class="sw" style={{ '--c': '#59f5bd' }} />我的領地</span>
        <span><i class="sw" style={{ background: 'linear-gradient(125deg,#b9a2ff 33%,#ffb160 33% 66%,#77c8ff 66%)', border: 0 }} />其他玩家</span>
        <span><i class="sw dash" style={{ '--c': '#fff' }} />預覽範圍</span>
        <span><i class="sw hatch" />爭議區</span>
        <span><i class="sw ownhatch" />自有重疊</span>
        <span><i class="sw" style={{ '--c': '#7ce6ff' }} />來案</span>
        <span><i class="sw" style={{ '--c': '#ffd16e' }} />授權區</span>
      </div>
    </section>
  );
}

// ---------------------------------------------------------------- planner
function Planner() {
  const g = game.value;
  const p = current();
  const manage = mode.value === 'manage';
  const fresh = mode.value === 'new';
  const q = quote.value;
  const min = fresh ? (g?.minRadius ?? 1) : p?.nextRadius ?? g?.minRadius ?? 1;
  const max = g?.maxRadius ?? 24;
  const at = fresh ? center.value : p ?? center.value;
  const inbox = (g?.cases ?? []).filter(c => c.incoming && c.actions.includes('accept'));
  return (
    <section class="panel planner">
      <div class="spread"><h2 class="row"><Ic k="layers" className="mint" />領地規劃</h2>
        <button id="lab" class="minor" onClick={() => dialog.value = { type: 'lab' }} disabled={busy.value || !!demo.value}>
          {g?.bargaining ? `預留 ${fmt(g.held)} · 實驗` : '議價實驗'}
        </button>
        <span class="group wallet" title="可用金幣"><Ic k="coin" /><span id="balance">{fmt(g?.balance ?? 0)}</span></span>
      </div>
      {inbox.length > 0 && !demo.value && (
        <button id="inbox" onClick={() => { const c = inbox[0]; selected.value = c.target;
          inspect.value = { type: 'case', caseId: c.id, label: c.person + ' → 我', area: c.area }; setMode('manage'); }}>
          收到 {inbox[0].person} 的提案 · {inbox.length} 件待回覆 →
        </button>
      )}
      <div class="seg tabs" id="tabs">
        {[['new', '新建'], ['expand', '擴張'], ['manage', '協商']].map(([m, label]) =>
          <button key={m} data-mode={m} class={mode.value === m ? 'on' : ''} disabled={busy.value || (!plots.value.length && m !== 'new')}
            onClick={() => setMode(m)}>{label}{m === 'manage' && (g?.cases ?? []).length ? <span id="count"> · {g.cases.length}</span> : null}</button>)}
      </div>
      {!manage && <>
        <div id="picker" hidden={fresh}>
          <select id="plot" aria-label="選擇發起領地" value={p?.id ?? ''}
            onChange={e => { selected.value = e.target.value; setMode('expand'); }}>
            {plots.value.map(a => <option key={a.id} value={a.id}>{a.label}　·　半徑 {a.r}　·　持有 {a.days} 天</option>)}
          </select>
        </div>
        <div id="radiusBox">
          <div class="spread"><b>領地半徑</b>
            <div class="steppers">
              <button id="less" title="減少半徑" onClick={() => { radius.value--; refresh(); }}><Ic k="minus" /></button>
              <strong id="rVal">{radius.value}</strong>
              <button id="more" title="增加半徑" onClick={() => { radius.value++; refresh(); }}><Ic k="plus" /></button>
            </div></div>
          <input id="radius" type="range" aria-label="領地半徑" min={min} max={max} value={radius.value}
            style={{ '--pct': 100 * (radius.value - min) / Math.max(1, max - min) + '%' }}
            onInput={e => { radius.value = +e.target.value; refresh(); }} />
          <div class="spread scale"><span id="low">{min} 格</span><span id="high">{max} 格</span></div>
        </div>
        <div id="stats" class="details section">
          <div class="spread"><span>中心座標</span><b class="mono">X {at.x}　Z {at.z}</b></div>
          {q?.quoteId && <>
            <div class="spread"><span>目標範圍</span><b>{q.target.w} × {q.target.h} 格</b></div>
            <div class="spread"><span>新增可用</span><b class="mint">{fmt(q.purchasable)} 格</b></div>
            {q.ownOverlap > 0 && <div class="spread"><span>自有重疊</span><b class="mono">{fmt(q.ownOverlap)} 格 · 不計費</b></div>}
            {q.frozen > 0 && <div class="spread"><span>新增重疊</span><b class="red">{fmt(q.frozen)} 格</b></div>}
            <div class="spread"><span>購買力門檻</span><b>{fmt(q.purchasingPower)} 枚</b></div>
          </>}
        </div>
        <div id="warning">
          {q && !q.quoteId && <div class="info warn"><b class="row red"><Ic k="warn" />無法確認</b><p>{messages[q.code] || q.code}</p></div>}
          {q?.quoteId && <>
            {q.frozen > 0 && <div class="info warn"><b class="row red"><Ic k="warn" />與其他領地重疊</b><p>僅購買無爭議區域，重疊部分保留原主權利。</p></div>}
            {q.ownOverlap > 0 && <div class="info"><b class="row mint"><Ic k="check" />含自有重疊 {fmt(q.ownOverlap)} 格</b><p>這些格子已是你的土地，不重複計費；新範圍完全包住舊領地時會自動合併。</p></div>}
            {!q.frozen && !q.ownOverlap && <div class="info"><b class="row mint"><Ic k="check" />{fresh ? '可以建立領地' : '可以擴張'}</b><p>沒有重疊，確認後取得地權。</p></div>}
          </>}
        </div>
        <div id="action" class="action">
          <div class="spread"><span class="sub">本次費用</span><b class="amount gold group"><Ic k="coin" /><span id="cost">{q?.quoteId ? fmt(q.purchaseCost) : '—'}</span></b></div>
          <button class="primary wide" id="buy" disabled={busy.value || !q?.quoteId} onClick={openConfirm}>
            {fresh ? '確認新建' : '確認擴張'}{q?.frozen > 0 ? ' · 並協商' : ''} <Svg k="arrow" />
          </button>
        </div>
      </>}
      {manage && <Manage p={p} />}
    </section>
  );
}

function Manage({ p }) {
  const g = game.value;
  const cases = g?.cases ?? [];
  return (
    <div id="manage" class="section">
      {p && <>
        <div class="spread"><span>持有土地</span><b>{fmt(p.area)} 格</b></div>
        {p.conflicts.map(c => (
          <div key={c.target} class="case">
            <b>我 → {c.person} · {c.area} 格</b>
            <p>尚未協商</p>
            <div class="sub">申請建造權，地權仍屬於原主。</div>
            <div class="row"><button disabled={busy.value} onClick={() => game.value.bargaining
              ? dialog.value = { type: 'price', payload: { source: p.id, target: c.target } }
              : updateGame(() => negotiate('start', { source: p.id, target: c.target }))}>發起協商</button></div>
          </div>
        ))}
        {cases.filter(c => (c.incoming ? c.target : c.source) === p.id).map(c => {
          const direction = c.incoming ? c.person + ' → 我' : '我 → ' + c.person;
          let details = '建造權 · 地權不變';
          if (c.state === 'WAITING_ELIGIBILITY') details = '持有期滿 ' + when(c.eligibleAt);
          else if (c.noticeEndsAt && ['NOTICE', 'ACCEPTED_PENDING'].includes(c.state)) details = '公告截止 ' + when(c.noticeEndsAt);
          else if (c.state === 'CARETAKER') details = '原主回歸後解除代管';
          const payload = { caseId: c.id, version: c.version, offerVersion: c.offer?.version };
          const inLot = (g.auctions ?? []).find(a => a.caseId === c.id);
          return (
            <div key={c.id} class={'case' + (c.incoming ? ' incoming' : '') + (inspect.value?.caseId === c.id ? ' chosen' : '')}>
              <b>{direction} · {c.area} 格</b>
              <p class="mint">{stateText(c.state)}</p>
              <div class="sub">{details}</div>
              {c.offer && !inLot && <div class="quote">{rowName(c.offer.proposer)} 報價 · 每格 {fmt(c.offer.unitPrice)} 枚 · 第 {c.offer.version} 版{c.offer.held ? ` · 預留 ${fmt(c.offer.held)} 枚` : ''}</div>}
              {inLot && <MarketBook c={c} lot={inLot} />}
              <div class="row">
                {c.actions.map(type => (
                  <button key={type} class={['accept', 'confirmEligibility'].includes(type) ? 'primary' : ''} disabled={busy.value}
                    onClick={() => {
                      if (type === 'accept' && c.offer) updateGame(() => negotiate('accept', payload));
                      else if (type === 'counter') dialog.value = { type: 'price', payload, previous: c.offer };
                      else updateGame(() => negotiate(type, payload));
                    }}>{actionLabel(type)}</button>
                ))}
                {!c.incoming && !TERMINAL.has(c.state) &&
                  <button class="minor" disabled={busy.value} onClick={() => updateGame(() => negotiate('withdraw', payload))}>撤回提案</button>}
              </div>
            </div>
          );
        })}
        <button id="again" class="minor" onClick={() => setMode('expand')}>繼續擴張</button>
      </>}
      {!p && <div class="info"><b class="row mint"><Ic k="check" />尚無領地</b><p>先新建一塊領地。</p></div>}
    </div>
  );
}

function MarketBook({ c, lot }) {
  const open = lot.status === 'OPEN';
  const mine = lot.rows.find(r => r.mine);
  return (
    <div class="book">
      <b>{open ? '收標 ' + when(lot.closesAt) : lot.status === 'CANCELLED' ? '原主回歸 · 競標取消，預留已釋放'
        : `已結算 · ${lot.owner} 收入 ${fmt(lot.ownerIncome)} 枚 · 未分配 ${lot.unallocated} 格`}</b>
      <div class="bookrow sub"><span>玩家</span><span>每格</span><span>申請</span><span>{open ? '預配' : '獲配'}</span><span>{open ? '預付' : '實付'}</span></div>
      {lot.rows.map(r => (
        <div key={r.actor} class="bookrow"><span>{rowName(r.actor)}</span><span>{r.unitPrice}</span><span>{r.quantity}</span><span>{r.won}</span><span>{r.paid}</span></div>))}
      {mine && <p class="gold">{open ? `我的預留 ${fmt(mine.held)}` : `我實付 ${fmt(mine.paid)} · 退回 ${fmt(mine.refund)}`} 枚</p>}
      {open && <div class="row">
        <button onClick={() => dialog.value = { type: 'price', payload: { auctionId: lot.id, source: c.source }, previous: mine }}>
          {mine ? '調整競標' : '投標'}</button>
        {mine && <button onClick={() => updateGame(() => negotiate('withdrawBid', { auctionId: lot.id }))}>撤標</button>}
        {game.value.scenario === 'auction' &&
          <button onClick={() => updateGame(() => advance({ event: 'ownerReturn' }))}>模擬原主回歸</button>}
      </div>}
    </div>
  );
}

// ---------------------------------------------------------------- feed
function Feed() {
  const g = game.value;
  const rows = events.value.filter(e => filter.value === 'all' || kindOf(e) === filter.value).slice(-180);
  return (
    <section class="panel feed">
      <div class="spread feedtop">
        <div class="row"><Ic k="pulse" className="mint" /><h2>模擬動態</h2>
          <span class="online sub" id="status">{playing.value ? '運行中' : '已暫停'} · 核心 v{g?.revision ?? 0}</span></div>
        <div class="group filters" id="filters">{['all', 'mine', 'npc', 'deal'].map(f =>
          <button key={f} data-f={f} class={filter.value === f ? 'on' : ''} onClick={() => filter.value = f}>
            {f === 'all' ? '全部' : f === 'mine' ? '我的' : f === 'npc' ? '其他玩家' : '協商'}</button>)}</div>
      </div>
      <div id="logs" aria-live="polite">
        {rows.map(e => {
          const owner = lands.value.find(p => p.id === e.territoryId);
          return (
            <div key={e.sequence} class="logrow"><time>#{e.sequence}</time>
              <span class={'tag ' + kindOf(e)}>{kindOf(e) === 'mine' ? '我的' : kindOf(e) === 'npc' ? '鄰居' : '協商'}</span>
              <span>{(owner ? owner.label + ' · ' : '') + describe(e)}</span></div>
          );
        })}
        <div class="logrow"><time>D01 08:00</time><span class="tag deal">系統</span><span>青川平原 · 沙盒已建立</span></div>
      </div>
    </section>
  );
}

function kindOf(e) {
  const landTypes = { TerritoryCreated: 1, TerritoryExpanded: 1, PurchaseBooked: 1, TerritoryMerged: 1, ConflictDetected: 1 };
  if (landTypes[e.type]) return lands.value.find(p => p.id === e.territoryId)?.mine ? 'mine' : 'npc';
  return 'deal';
}

function describe(e) {
  const area = fmt(e.area), amount = fmt(e.amount);
  return {
    TerritoryCreated: `新建領地 · 取得 ${area} 格`,
    TerritoryExpanded: `擴張領地 · 新增可用 ${area} 格`,
    PurchaseBooked: `購地費 ${amount} 枚`,
    ConflictDetected: `重疊 ${area} 格 · 保留原主權利`,
    TerritoryMerged: `合併領地 · 吸收 ${area} 格`,
    OfferPlaced: '提出報價', OfferReplaced: '更新報價', OfferReleased: '釋放預留', OfferPaid: `支付授權費 ${amount} 枚`,
    AuctionOpened: '開始收標', AuctionSettled: `競標結算 · 原主收入 ${amount} 枚`,
    BidPlaced: '投標', BidReplaced: '改標', BidWithdrawn: '撤標', BidSettled: '標單已結算',
    NegotiationSettled: '分地完成', NegotiationOpened: '公告開始', InboxNotified: '收到新提案',
    NoticeEnded: '公告結束，等待回覆', ProtectionStarted: '離線保護中', ProtectionEnded: '離線保護結束',
    GrantIssued: '核發授權', GrantRevoked: '撤銷授權', CaretakerStarted: '開始有限代管',
    NegotiationInvalidated: '案件已失效', NegotiationStarted: '發起協商', NegotiationAccepted: '同意提案',
    NegotiationRejected: '拒絕提案', NegotiationWithdrawn: '撤回提案', NegotiationActivated: '共建生效',
    NegotiationVetoed: '老領主否決',
  }[e.type] ?? e.type;
}

// ---------------------------------------------------------------- tv panel
const tvTrace = {};
function updateTrace(lot) {
  if (!lot) return;
  for (const r of lot.rows) tvTrace[r.actor] = r.unitPrice;
}

const demoNames = ['東側協商', '從空地開始', '老領主否決', '長期離線', '鄰居主動提案'];
const demoTours = ['east', 'empty', 'veto', 'away', 'invite'];

function demoTitle() {
  const i = demoTours.indexOf(game.value?.scenario);
  return `情境演示 ${i + 1} / ${demoTours.length}　${demoNames[i]}`;
}

function tvPhaseText() {
  const d = demo.value;
  if (!d || d.program === 'demo') return d ? '' : '';
  const g = game.value;
  const k = g?.stage ?? 0, base = d.program === 'auction' ? 5 : 0;
  const caption = ['選地', '雙向議價', '雙向議價', '雙向議價', '擴張與協商'];
  return `${k + 1 - base} / ${16 - base}　${caption[k] || (k < 12 ? '多人競標' : k < 15 ? '結標分配' : '結算完成')}`;
}

function tvHeadText() {
  const d = demo.value;
  if (!d) return '';
  const g = game.value;
  const k = g?.stage ?? 0;
  if (d.program === 'demo') return ['我選好了一塊地', 'Mika 想和我共建', '回覆 Mika', 'Kuro 想和我共建', '回覆 Kuro', '接著換我擴張', '我提出建造申請', '協商結果'][k] ?? '';
  const lot = g?.auctions?.[0];
  if (lot) {
    const done = lot.status === 'SETTLED';
    const reveal = done ? k - 11 : 0;
    return done ? (k === 15 ? '結算完成' : `第 ${reveal} 名 · ${rowName(lot.rows[reveal - 1].actor)}`)
      : k === 5 ? '公告期滿，開始收標' : '即時競標順位';
  }
  const incoming = (g?.cases ?? []).find(c => c.incoming);
  return ['先在青川平原落腳', 'Kuro 想和我共建', 'Kuro 更新了報價', stateText(incoming?.state) ?? '', '接著換我擴張'][Math.min(k, 4)] ?? '';
}

function tvTextContent() {
  const d = demo.value;
  if (!d) return '';
  const g = game.value;
  const k = g?.stage ?? 0;
  const summary = (g?.cases ?? []).map(c => `${c.incoming ? '來案' : '申請'} ${c.person} · ${c.area} 格 · ${stateText(c.state)}`);
  if (d.program === 'demo' || d.program === 'classic') return summary.join('　／　') || '推進時間查看結果';
  const lot = g?.auctions?.[0];
  if (!lot) {
    const incoming = (g?.cases ?? []).find(c => c.incoming);
    const paid = (g?.events ?? []).find(e => e.caseId === incoming?.id && e.type === 'OfferPaid');
    if (paid) return `成交，收到 ${fmt(paid.amount)} 枚`;
    return incoming ? `Kuro 申請西側 ${incoming.area} 格 · ${stateText(incoming.state)}` : '';
  }
  const done = lot.status === 'SETTLED';
  const mine = lot.rows.find(r => r.mine);
  const reveal = done ? k - 11 : lot.rows.length;
  return done ? (k === 15 ? `${lot.owner} 收入 ${fmt(lot.ownerIncome)} 枚，保留地權。得標者只取得建造權。`
    : `獲配 ${lot.rows[reveal - 1].won} 格 · 實付 ${lot.rows[reveal - 1].paid} 枚 · 退回 ${lot.rows[reveal - 1].refund} 枚`)
    : `目前我預計獲配 ${mine?.won ?? 0} 格。高價優先，同價依接受序號排列。`;
}

function tvStepsHtml() {
  const d = demo.value;
  if (!d) return '';
  const g = game.value;
  const k = g?.stage ?? 0;
  if (d.program === 'classic' || d.program === 'demo') {
    const step = [0, 1, 1, 2, 2, 3, 3, 4][k] ?? 0;
    const titles = ['選地與購買', '回覆 Mika', '回覆 Kuro', '擴張並提出協商', '取得協商結果'];
    return titles.map((title, i) =>
      `<div class="row ${i < step ? 'done' : i === step ? 'now' : ''}"><b>${i < step ? '✓' : i + 1}</b>${title}</div>`).join('');
  }
  const lot = g?.auctions?.[0];
  if (!lot) {
    const q = quote.value;
    const incoming = (g?.cases ?? []).find(c => c.incoming);
    const lines = q?.quoteId
      ? [['新增可用', q.purchasable + ' 格'], ['重疊', q.frozen + ' 格'], ['費用', fmt(q.purchaseCost) + ' 枚']]
      : [['申請人', incoming?.person ?? '—'], ['授權範圍', (incoming?.area ?? 0) + ' 格'], ['申請方預留', fmt(incoming?.offer?.held ?? 0) + ' 枚']];
    return lines.map(([key, value]) => `<div class="spread"><span>${key}</span><b>${value}</b></div>`).join('');
  }
  const doneLot = lot.status === 'SETTLED';
  const rows = lot.rows;
  const reveal = doneLot ? k - 11 : rows.length;
  return '<div class="spread tbtitle"><b>' + (doneLot ? '分配明細' : '即時順位') + '</b><small>單位為格、金幣</small></div>' +
    '<div class="trow th"><span>投標者</span><span>每格</span><span>申請</span><span>' + (doneLot ? '獲配' : '預配') + '</span><span>' + (doneLot ? '實付' : '預付') + '</span></div>' +
    rows.map((r, i) => {
      const prior = tvTrace[r.actor];
      const moved = prior !== undefined && prior !== r.unitPrice;
      return '<div class="trow ' + (i >= reveal ? 'future ' : '') + (moved ? 'move' : '') + '" style="--player:' + bidderColor(r.actor) + '">' +
        '<span><small>' + (i + 1) + '</small><b>' + rowName(r.actor) + '</b></span>' +
        '<span>' + (moved ? '<s>' + prior + '</s>' : '') + r.unitPrice + '</span><span>' + r.quantity + '</span><strong>' + r.won + '</strong><span>' + r.paid + '</span></div>';
    }).join('') +
    '<div class="stack">' + rows.map((r, i) =>
      '<i style="width:' + (100 * r.won / lot.area) + '%;background:' + (i >= reveal ? '#404d56' : bidderColor(r.actor)) + '"></i>').join('') + '</div>';
}

function tvDataHtml() {
  const d = demo.value;
  const g = game.value;
  if (!d || d.program === 'demo' || d.program === 'classic') {
    if (!d || d.program === 'demo') return '';
    return `<span class="gold">${fmt(g?.balance ?? 0)} 金幣</span><span class="mint">持有 ${(lands.value.find(l => l.mine)?.area ?? 0)} 格</span>`;
  }
  const lot = g?.auctions?.[0];
  if (!lot) return `<span class="gold">${fmt(g?.balance ?? 0)} 金幣</span>`;
  const done = lot.status === 'SETTLED';
  const mine = lot.rows.find(r => r.mine);
  return (done
    ? `<span>我實付 <b>${mine?.paid ?? 0}</b></span><span>退回 <b>${mine?.refund ?? 0}</b></span>`
    : `<span>我預留 <b>${fmt(g?.held ?? 0)}</b></span>`) +
    `<span>可用 <b>${fmt(g?.balance ?? 0)}</b></span><span>持有 <b>${lands.value.find(l => l.mine)?.area ?? 0} 格</b></span>`;
}

// ---------------------------------------------------------------- dialogs
function Dialogs() {
  const d = dialog.value;
  return (
    <dialog id="dialog" open={!!d}>
      {d?.type === 'confirm' && <ConfirmBody q={quote.value} />}
      {d?.type === 'reset' && <ResetBody />}
      {d?.type === 'policy' && <PolicyBody />}
      {d?.type === 'lab' && <LabBody />}
      {d?.type === 'price' && <PriceBody payload={d.payload} previous={d.previous} />}
    </dialog>
  );
}

function head(title) {
  return (<div class="spread"><h2 id="title">{title}</h2>
    <button class="icon bare" id="close" aria-label="關閉" onClick={() => dialog.value = null}><Ic k="x" /></button></div>);
}

function ConfirmBody({ q }) {
  if (!q) return null;
  const at = mode.value === 'new' ? center.value : current();
  return (<>
    {head(`確認${mode.value === 'new' ? '新建' : '擴張'}`)}
    <div class="body" id="body">
      <div class="details">
        <div class="spread"><span>中心座標</span><b class="mono">X {at?.x}　Z {at?.z}</b></div>
        <div class="spread"><span>半徑</span><b>{radius.value} 格</b></div>
        <div class="spread"><span>新增可用</span><b class="mint">{fmt(q.purchasable)} 格</b></div>
        {q.ownOverlap > 0 && <div class="spread"><span>自有重疊（不計費）</span><b class="mono">{fmt(q.ownOverlap)} 格</b></div>}
        {q.frozen > 0 && <div class="spread"><span>新增爭議</span><b class="red">{fmt(q.frozen)} 格</b></div>}
        <div class="spread"><span>本次扣款</span><b class="gold">{fmt(q.purchaseCost)} 枚</b></div>
        <div class="spread"><span>扣款後餘額</span><b>{fmt((game.value?.balance ?? 0) - q.purchaseCost)} 枚</b></div>
      </div>
      <p class="sub">報價 {q.quoteId} · 於 {when(q.expiresAt)} 前有效；確認時核心會重新核對版本與餘額。</p>
    </div>
    <div class="foot" id="foot">
      <button onClick={() => dialog.value = null}>取消</button>
      <button class="primary" onClick={confirmBuy}>確認支付</button>
    </div>
  </>);
}

function ResetBody() {
  const scenes = [
    ['east', '東側協商', '從中央領地向東擴張，向 Mika 申請建造權。'],
    ['invite', '鄰居主動提案', '審閱 Mika 的申請，選擇同意或拒絕。'],
    ['veto', '老領主否決', '允許提前發起，較早成立的領地享有否決權。'],
    ['away', '鄰居長期離線', '觀察離線保護及有限代管。'],
    ['empty', '從空地開始', '點擊地圖選址，建立第一塊領地。'],
  ];
  return (<>
    {head('重置與切換情境')}
    <div class="body" id="body">
      <p>選擇情境將清除本局紀錄。</p>
      <div class="scenario">{scenes.map(([key, title, desc]) =>
        <button key={key} onClick={() => { dialog.value = null; start(key); }}><b>{title}</b><small>{desc}</small></button>)}
      </div>
      <p class="sub">政策覆寫可在「規則」對話框調整，套用後會以同樣政策重開新局。</p>
    </div>
  </>);
}

function PolicyBody() {
  const g = game.value ?? {};
  const [draft, setDraft] = useState(() => ({
    pricePerCell: g.pricePerCell ?? 2, maxRadius: g.maxRadius ?? 24,
    minHoldDays: g.minHoldDays ?? 5, earlyMode: g.earlyMode ?? 'STRICT',
    noticeDays: g.noticeDays ?? 2, caretakerDays: g.caretakerDays ?? 14,
    bargaining: !!g.bargaining, auction: !!g.auctionEnabled,
    partialExpansion: g.partialExpansion !== false, requireFullPurchasingPower: g.requireFullPurchasingPower !== false,
  }));
  const set = (key, value) => setDraft(d => ({ ...d, [key]: value }));
  const Num = (key, label, min, max) => (
    <label>{label}<input type="number" min={min} max={max} step="1" value={draft[key] ?? ''}
      onInput={e => set(key, e.target.value === '' ? null : +e.target.value)} /></label>
  );
  const compact = () => {
    const out = {};
    if (draft.pricePerCell !== g.pricePerCell) out.pricePerCell = draft.pricePerCell;
    if (draft.maxRadius !== g.maxRadius) out.maxRadius = draft.maxRadius;
    if (draft.minHoldDays !== g.minHoldDays) out.minHoldDays = draft.minHoldDays;
    if (draft.earlyMode !== g.earlyMode) out.earlyMode = draft.earlyMode;
    if (draft.noticeDays !== g.noticeDays) out.noticeDays = draft.noticeDays;
    if (draft.caretakerDays !== g.caretakerDays) out.caretakerDays = draft.caretakerDays;
    if (draft.bargaining !== !!g.bargaining) out.bargaining = draft.bargaining;
    if (draft.auction !== !!g.auctionEnabled) out.auction = draft.auction;
    if (draft.partialExpansion !== (g.partialExpansion !== false)) out.partialExpansion = draft.partialExpansion;
    if (draft.requireFullPurchasingPower !== (g.requireFullPurchasingPower !== false)) out.requireFullPurchasingPower = draft.requireFullPurchasingPower;
    return out;
  };
  return (<>
    {head('模擬規則（政策覆寫）')}
    <div class="body" id="body">
      <div class="policyForm">
        <h3>領地</h3>
        {Num('pricePerCell', '每格價格（枚）', 0, 10000)}
        {Num('maxRadius', '半徑上限', 2, 128)}
        <label>部分擴張<select value={draft.partialExpansion ? 'partial' : 'block'}
          onChange={e => set('partialExpansion', e.target.value === 'partial')}>
          <option value="partial">先取得無爭議區</option><option value="block">重疊整筆拒絕</option>
        </select></label>
        <label>完整購買力門檻<select value={draft.requireFullPurchasingPower ? 'on' : 'off'}
          onChange={e => set('requireFullPurchasingPower', e.target.value === 'on')}>
          <option value="on">需要完整門檻</option><option value="off">只檢查實付</option>
        </select></label>
        <h3>協商</h3>
        {Num('minHoldDays', '發起領地持有天數', 0, 365)}
        <label>未達門檻<select value={draft.earlyMode} onChange={e => set('earlyMode', e.target.value)}>
          <option value="STRICT">期滿後發起</option><option value="EARLY_VETO">可提前發起</option>
        </select></label>
        {Num('noticeDays', '公告期（天）', 0, 90)}
        {Num('caretakerDays', '代管門檻（天）', 1, 365)}
        <h3>議價與競標</h3>
        <label class="check"><input type="checkbox" checked={draft.bargaining}
          onChange={e => set('bargaining', e.target.checked)} />開啟議價（還價、成交付款）</label>
        <label class="check"><input type="checkbox" checked={draft.auction}
          onChange={e => set('auction', e.target.checked)} />開啟離線競標</label>
        {draft.auction && <>{Num('offlineDays', '離線門檻（天）', 1, 365)}
          {Num('windowHours', '最低收標時數', 1, 336)}
          {Num('floorPrice', '每格底價', 1, 10000)}</>}
      </div>
      <p class="sub">套用會以此政策重開新局；未改的欄位沿用情境預設。報價與成交由核心重新計算。</p>
    </div>
    <div class="foot" id="foot">
      <button onClick={() => dialog.value = null}>取消</button>
      <button class="primary" onClick={() => { const o = compact(); dialog.value = null; start(g?.scenario ?? 'east', Object.keys(o).length ? o : undefined); }}>套用並重置</button>
    </div>
  </>);
}

function LabBody() {
  const labs = [
    ['offer', '我向 Mika 出價', '擴張後提出建造申請，推進時間查看回覆。'],
    ['incoming', '鄰居向我出價', '審閱 Kuro 的申請，決定接受、還價或拒絕。'],
    ['auction', '離線競標 · 51 格', '改標或撤標，按「+1 天」結算，也能模擬原主回歸。'],
    ['east', '還原原始玩法', '關閉議價與競標，回到東側協商。'],
  ];
  return (<>
    {head('議價與離線競標')}
    <div class="body" id="body">
      <p>選擇實驗將重置本局。金額、預留與授權由核心結算。</p>
      <div class="scenario">{labs.map(([key, title, desc]) =>
        <button key={key} onClick={() => { dialog.value = null; start(key); }}><b>{title}</b><small>{desc}</small></button>)}
      </div>
    </div>
  </>);
}

function PriceBody({ payload, previous }) {
  const bid = !payload.caseId;
  const [price, setPrice] = useState(previous?.unitPrice ?? 3);
  const [qty, setQty] = useState(previous?.quantity ?? 1);
  const [err, setErr] = useState('');
  const submit = e => {
    e.preventDefault();
    if (!Number.isSafeInteger(price) || (bid && !Number.isSafeInteger(qty))) { setErr('請使用可精確表示的整數。'); return; }
    const data = { ...payload, unitPrice: price };
    if (bid) data.quantity = qty;
    dialog.value = null;
    updateGame(() => negotiate(bid ? 'bid' : 'counter', data));
  };
  return (<>
    {head(bid ? '調整競標' : '還價')}
    <div class="body" id="body">
      <form class="priceForm" onSubmit={submit}>
        <label>每格金幣<input id="unitPrice" type="number" min="1" step="1" required value={price} onInput={e => setPrice(e.target.valueAsNumber)} /></label>
        {bid && <label>申請格數<input id="bidQty" type="number" min="1" step="1" required value={qty} onInput={e => setQty(e.target.valueAsNumber)} /></label>}
        <p>{bid ? '改標會取得新順位。按實際獲配格數付款，其餘退回。' : '申請方付款，公告期滿並取得雙方同意後才生效。'}</p>
        <button class="primary" type="submit">確認送出</button>
      </form>
    </div>
    <div id="error">{err}</div>
  </>);
}

// ---------------------------------------------------------------- app
function App() {
  effect(() => updateTrace(game.value?.auctions?.[0]));
  const g = game.value;
  const d = demo.value;
  const isTv = !!d && d.program !== 'demo';
  const isDemo = !!d && d.program === 'demo';
  const lot = g?.auctions?.[0];
  return (
    <>
      <TopBar />
      {isTv && (
        <div class="spread panel" id="tvBar">
          <div class="row">
            <span class="chip group"><i class="dot" />全自動巡迴</span>
            <select id="program" aria-label="全自動播放模式" value={d.program}
              onChange={e => { demo.value = { ...d, program: e.target.value }; nextStage({ restart: true }); }}>
              <option value="full">議價＋競標</option><option value="auction">只看競標</option><option value="classic">原版協商</option>
            </select>
            <b id="round">第 {g?.round ?? 1} 輪</b>
            <span class="sub" id="tvTime">系統代操雙方 · 循環播放</span>
            <span class="chip group coreChip mono" title="伺服器端 LandCore 即時狀態：世界版本 · 累計事件數 · 沙盒 ID">核心 v{g?.revision ?? 0} · 事件 {g?.eventCount ?? 0} · 沙盒 {(g?.id ?? '').slice(0, 8)}</span>
          </div>
          <div class="row">
            <button id="repeatRound" class="marketOnly" title="重播本輪" onClick={() => nextStage({ restart: true })}>重播</button>
            <button id="skipStage" class="marketOnly" onClick={() => nextStage({ restart: (g?.stage ?? 0) >= 12, jump: (g?.stage ?? 0) < 5 || (g?.stage ?? 0) >= 12 ? 5 : 12 })}>看競標</button>
            <button id="nextStage" onClick={() => nextStage()}>下一步</button>
            <button id="screen" title="切換全螢幕" onClick={() => document.fullscreenElement ? document.exitFullscreen() : document.documentElement.requestFullscreen()}><Ic k="focus" />全螢幕</button>
            <button id="exitTV" onClick={exitTour}>返回手動</button>
          </div>
          <div id="progress"><i style={{ width: 100 * ((g?.stage ?? 0) + 1 - (d.program === 'auction' ? 5 : 0)) / (16 - (d.program === 'auction' ? 5 : 0)) + '%' }} /></div>
        </div>
      )}
      {isDemo && (
        <div class="spread panel" id="demoBar">
          <div><b class="mint" id="demoTitle">{demoTitle()}</b><div id="demoMsg"></div>
            <span class="chip group coreChip mono" title="伺服器端 LandCore 即時狀態">核心 v{g?.revision ?? 0} · 事件 {g?.eventCount ?? 0} · 沙盒 {(g?.id ?? '').slice(0, 8)}</span></div>
          <button id="exitDemo" onClick={exitTour}>返回手動</button>
        </div>
      )}
      <main><div class="work">
        <MapPanel />
        <section id="tvPanel" class="panel">
          <div id="tvPhase">{tvPhaseText()}</div>
          <h2 id="tvHead">{tvHeadText()}</h2>
          <p id="tvText">{tvTextContent()}</p>
          <div id="tvSteps" dangerouslySetInnerHTML={{ __html: tvStepsHtml() }} />
          <div id="tvData">{tvDataHtml()}</div>
        </section>
        <Planner />
      </div>
      <Feed />
      </main>
      <Dialogs />
      <div id="toast" hidden={!toastText.value}>{toastText.value}</div>
    </>
  );
}

effect(() => { /* trace updates ride along with game changes */ });

render(<App />, document.getElementById('app'));

(async () => {
  if (!(await resume())) await start('east');
})();
