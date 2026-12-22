import { render } from 'preact';
import { useEffect, useRef, useState } from 'preact/hooks';
import { applyTheme } from './theme.js';
import { attach, locate, changeZoom, invalidate, cam } from './render/renderer.js';
import {
  game, quote, busy, mode, playing, speed, demo, center, radius, selected,
  plots, current, hover, toastText, dialog, inspect, events, filter, lands,
} from './store.js';
import {
  start, resume, refresh, setMode, updateGame, openConfirm, confirmBuy,
  tickManual, stepDay, pick, toast, messages, fmt,
} from './actions.js';
import { beginTour, exitTour, nextStage, tickTour } from './tv.js';

applyTheme();

const icons = {
  play: 'M7 4l12 8-12 8Z', pause: 'M8 5v14M16 5v14', skip: 'M5 5l10 7-10 7ZM19 5v14',
  reset: 'M3 11a9 9 0 1 1 2 7M3 4v7h7', settings: 'M3 7h6m4 0h8M3 17h12m4 0h2M13 7a2 2 0 1 1-4 0 2 2 0 1 1 4 0M19 17a2 2 0 1 1-4 0 2 2 0 1 1 4 0',
  plus: 'M5 12h14M12 5v14', minus: 'M5 12h14', focus: 'M8 4H4v4m12-4h4v4M4 16v4h4m8 0h4v-4M15 12a3 3 0 1 1-4 0 3 3 0 0 1 4 0',
  coin: 'M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M12 7l4 5-4 5-4-5Z', warn: 'M12 3 2 21h20ZM12 10v4m0 3v.2',
  tv: 'M2 5h20v12H4a2 2 0 0 1-2-2Zm6 16h8M10 9l5 3-5 3Z', loop: 'M3 12a7 7 0 0 1 7-7h10m-4-4 4 4-4 4M21 12a7 7 0 0 1-7 7H4m4-4-4 4 4 4',
};
const Icon = ({ d }) =>
  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d={d} /></svg>;

const when = v => v ? v.slice(5, 16).replace('T', ' ') : '';
const stateText = state => ({
  COUNTERED: '議價中', AUCTION: '競標中', SETTLED: '競標已結算',
  WAITING_ELIGIBILITY: '等待持有期滿', NOTICE: '公告中', ACCEPTED_PENDING: '已同意 · 等待公告期滿',
  AWAITING_REPLY: '等待回覆', PROTECTED: '離線保護中', CARETAKER: '代管中 · 僅可修繕',
  ACTIVE: '已授權建造', REJECTED: '已拒絕', WITHDRAWN: '已撤回', INVALIDATED: '地權變更 · 已失效',
}[state] ?? state);

let canvasEl = null;
const pickAction = at => pick(at);
const tickAction = dt => {
  if (demo.value) tickTour(dt);
  else if (playing.value) tickManual(dt);
};

function dayLabel() {
  const g = game.value;
  return g ? '第 ' + (Math.floor((g.hour + 8) / 24) + 1) + ' 天' : '';
}
function clockLabel() {
  const g = game.value;
  return g ? g.now.slice(11, 16) : '';
}

// ---------------------------------------------------------------- top bar
function TopBar() {
  const off = () => { playing.value = !playing.value; };
  return (
    <header><div class="nav">
      <div class="navWrap">
        <div class="brand"><svg viewBox="0 0 36 40"><path fill="#87f4c0" d="M18 0 35 9 18 18 1 9Z" /><path fill="#41c999" d="M1 11 17 19.5V38L1 29Z" /><path fill="#239779" d="M35 11 19 19.5V38L35 29Z" /></svg>ANCRAFT</div>
        <i class="divide" /><h1>領地模擬器</h1>
      </div>
      <div class="controls">
        <div class="row time"><b id="day">{dayLabel()}</b><span id="clock">{clockLabel()}</span></div>
        <button id="play" class="icon" onClick={off} title={playing.value ? '暫停' : '繼續'}><Icon d={playing.value ? icons.pause : icons.play} /></button>
        <div class="seg" id="speeds">{[1, 5, 20].map(s =>
          <button key={s} data-speed={s} class={speed.value === s ? 'on' : ''} onClick={() => { speed.value = s; playing.value = true; }}>{s}×</button>)}</div>
        <button id="step" onClick={stepDay}><Icon d={icons.skip} />+1 天</button>
      </div>
      <div class="row buttons">
        <button id="tvBtn" title="全自動循環播放" onClick={() => beginTour('full')}><Icon d={icons.tv} />全自動</button>
        <button id="demoBtn" title="循環演示五個情境" class="mint" onClick={() => beginTour('demo')}><Icon d={icons.loop} /><span class="hideMd">情境演示</span></button>
        <button id="reset" title="重置與切換情境" onClick={() => dialog.value = { type: 'reset' }}><Icon d={icons.reset} /><span class="hideMd">重置</span></button>
        <button id="settings" title="模擬規則" onClick={() => dialog.value = { type: 'policy' }}><Icon d={icons.settings} /><span class="hideMd">規則</span></button>
      </div>
    </div></header>
  );
}

// ---------------------------------------------------------------- map panel
function MapPanel() {
  const ref = useRef(null);
  useEffect(() => {
    canvasEl = ref.current;
    attach(canvasEl, { pick: pickAction, tick: tickAction });
    return () => { canvasEl = null; };
  }, []);
  const g = game.value;
  const focus = () => { cam.zoom = 1; locate(mode.value === 'new' ? center.value : current() ?? { x: 0, z: 0 }); };
  return (
    <section class="panel mapBox">
      <div class="view">
        <canvas id="map" ref={ref} aria-label="青川平原，點擊空地選址，點自己的領地擴張，拖曳移動地圖" />
        <div class="float place"><i class="mint">▣</i>青川平原<i class="divide" /><span class="mono" id="coords">{hover.value ? `X ${hover.value.x}　Z ${hover.value.z}` : ''}</span></div>
        <div class="north">N</div>
        <div class="float hint">點空地選址<span class="extra"> · 點自己的領地擴張</span> · 拖曳平移</div>
        <div class="float tools">
          <button class="icon" id="out" title="縮小" onClick={() => changeZoom(cam.zoom / 1.25)}><Icon d={icons.minus} /></button>
          <span id="zoom">{Math.round(cam.zoom * 100)}%</span>
          <button class="icon" id="in" title="放大" onClick={() => changeZoom(cam.zoom * 1.25)}><Icon d={icons.plus} /></button>
          <i class="divide" /><button class="icon" id="focus" title="定位選區" onClick={focus}><Icon d={icons.focus} /></button>
        </div>
        {inspect.value && (
          <div class="float inspect">
            <b>{inspect.value.label}</b>
            <p>{inspect.value.type === 'territory'
              ? <>持有 {inspect.value.area} 格 · {inspect.value.presence === 'OFFLINE' ? '離線' : '在線'}{inspect.value.trait ? ` · ${inspect.value.trait}` : ''}</>
              : <>申請範圍 {inspect.value.area} 格</>}</p>
          </div>
        )}
      </div>
      <div id="lotLegend" />
      <div class="legend">
        <span><i class="sw" style={{ '--c': '#5ff0bd' }} />我的領地</span>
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
  const p = current();
  const manage = mode.value === 'manage';
  const q = quote.value;
  const fresh = mode.value === 'new';
  const min = fresh ? (game.value?.minRadius ?? 1) : p?.nextRadius ?? 1;
  const max = game.value?.maxRadius ?? 24;
  const at = fresh ? center.value : p ?? center.value;
  return (
    <section class="panel planner">
      <div class="spread"><h2>領地規劃</h2><span class="wallet" title="可用金幣">◎ <span id="balance">{fmt(game.value?.balance ?? 0)}</span></span></div>
      <div class="seg tabs">
        {['new', 'expand', 'manage'].map(m =>
          <button key={m} data-mode={m} class={mode.value === m ? 'on' : ''} disabled={busy.value || (!plots.value.length && m !== 'new')}
            onClick={() => setMode(m)}>{m === 'new' ? '新建' : m === 'expand' ? '擴張' : '協商'}</button>)}
      </div>
      {!manage && <>
        <div id="picker" hidden={fresh}>
          <select id="plot" aria-label="選擇發起領地" value={p?.id ?? ''}
            onChange={e => { selected.value = e.target.value; setMode(mode.value); }}>
            {plots.value.map(a => <option key={a.id} value={a.id}>{a.label}　·　半徑 {a.r}　·　持有 {a.days} 天</option>)}
          </select>
        </div>
        <div id="radiusBox">
          <div class="spread"><b>領地半徑</b>
            <div class="steppers">
              <button id="less" title="減少半徑" onClick={() => { radius.value--; refresh(); }}><Icon d={icons.minus} /></button>
              <strong id="rVal">{radius.value}</strong>
              <button id="more" title="增加半徑" onClick={() => { radius.value++; refresh(); }}><Icon d={icons.plus} /></button>
            </div></div>
          <input id="radius" type="range" aria-label="領地半徑" min={min} max={max} value={radius.value}
            onInput={e => { radius.value = +e.target.value; refresh(); }} />
          <div class="spread scale"><span>{min} 格</span><span>{max} 格</span></div>
        </div>
        <div id="stats" class="details section">
          <div class="spread"><span>中心座標</span><b class="mono">X {at.x}　Z {at.z}</b></div>
          {q?.quoteId && <>
            <div class="spread"><span>目標範圍</span><b>{q.target.w} × {q.target.h} 格</b></div>
            <div class="spread"><span>新增可用</span><b class="mint">{fmt(q.purchasable)} 格</b></div>
            {q.ownOverlap > 0 && <div class="spread"><span>自有重疊</span><b class="mono">{fmt(q.ownOverlap)} 格 · 不計費</b></div>}
            {q.frozen > 0 && <div class="spread"><span>重疊凍結</span><b class="red">{fmt(q.frozen)} 格</b></div>}
            <div class="spread"><span>購買力門檻</span><b>{fmt(q.purchasingPower)} 枚</b></div>
          </>}
        </div>
        <div id="warning">
          {!q && <div />}
          {q && !q.quoteId && <Info warn head="無法確認" body={messages[q.code] || q.code} />}
          {q?.quoteId && <>
            {q.frozen > 0 && <Info warn head="與其他領地重疊" body="僅購買無爭議區域，重疊部分保留原主權利。" />}
            {q.ownOverlap > 0 && <Info head={`含自有重疊 ${fmt(q.ownOverlap)} 格`} body="這些格子已是你的土地，不重複計費；新範圍完全包住舊領地時會自動合併。" />}
            {!q.frozen && !q.ownOverlap && <Info head="可購買" body="沒有重疊，確認後取得地權。" />}
          </>}
        </div>
        <div id="action" class="action">
          <div class="spread"><span class="sub">本次費用</span><b class="amount gold">◎ <span id="cost">{q?.quoteId ? fmt(q.purchaseCost) : '—'}</span></b></div>
          <button class="primary wide" id="buy" disabled={busy.value || !q?.quoteId} onClick={openConfirm}>
            {fresh ? '確認新建' : '確認擴張'} →
          </button>
        </div>
      </>}
      {manage && <Manage />}
    </section>
  );
}

function Info({ head, body, warn }) {
  return <div class={'info' + (warn ? ' warn' : '')}><b class={warn ? 'red' : 'mint'}>{warn ? '⚠' : '✓'} {head}</b><p>{body}</p></div>;
}

// ---------------------------------------------------------------- manage / cases
function Manage() {
  const p = current();
  const cases = game.value?.cases ?? [];
  return <div id="manage" class="section">
    {!p && <div class="info"><b class="mint">尚無領地</b><p>先新建或擴張一塊領地。</p></div>}
    {p && <>
      <div class="spread sub"><span>持有土地</span><b>{fmt(p.area)} 格</b></div>
      {p.conflicts.map(c => <CaseCard key={c.target} title={`我 → ${c.person} · ${c.area} 格`} status="尚未協商"
        details="申請建造權，地權仍屬於原主。" actions={['start']}
        payload={{ source: p.id, target: c.target }} />)}
      {cases.filter(c => (c.incoming ? c.target : c.source) === p.id).map(c => {
        const direction = c.incoming ? c.person + ' → 我' : '我 → ' + c.person;
        let details = '建造權 · 地權不變';
        if (c.state === 'WAITING_ELIGIBILITY') details = '持有期滿 ' + when(c.eligibleAt);
        else if (c.noticeEndsAt && ['NOTICE', 'ACCEPTED_PENDING'].includes(c.state)) details = '公告截止 ' + when(c.noticeEndsAt);
        else if (c.state === 'CARETAKER') details = '原主回歸後解除代管';
        const payload = { caseId: c.id, version: c.version, offerVersion: c.offer?.version };
        return <CaseCard key={c.id} title={`${direction} · ${c.area} 格`} status={stateText(c.state)} details={details}
          actions={c.actions} payload={payload} offer={c.offer} c={c} />;
      })}
      {!p.conflicts.length && !cases.some(c => (c.incoming ? c.target : c.source) === p.id) &&
        <div class="info"><b class="mint">尚無案件</b><p>擴張遇到重疊區域時，可向鄰居申請建造權。</p></div>}
    </>}
  </div>;
}

function CaseCard({ title, status, details, actions, payload, offer, c }) {
  const labels = { counter: '還價', accept: '同意', reject: '拒絕', veto: '一票否決', withdraw: '撤回', confirmEligibility: '確認發起', start: '發起協商' };
  return (
    <div class={'case' + (c?.incoming ? ' incoming' : '')}>
      <b>{title}</b>
      <p class="mint">{status}</p>
      <div class="sub">{details}</div>
      {offer && !c?.auctions && <div class="quote">{offer.proposer === 'me' ? '我' : offer.proposer} 報價 · 每格 {fmt(offer.unitPrice)} 枚 · 第 {offer.version} 版{offer.held ? ` · 預留 ${fmt(offer.held)} 枚` : ''}</div>}
      {c?.auctions && <MarketBook c={c} />}
      <div class="row">
        {actions.map(type => (
          <button key={type} class={['start', 'accept', 'confirmEligibility'].includes(type) ? 'primary' : ''}
            onClick={() => {
              if (type === 'counter' || (type === 'start' && game.value.bargaining)) dialog.value = { type: 'price', payload, offer };
              else updateGame(() => negotiate(type, payload));
            }}>{labels[type]}</button>
        ))}
      </div>
    </div>
  );
}

function MarketBook({ c }) {
  const lot = (game.value.auctions ?? []).find(a => a.caseId === c.id);
  if (!lot) return null;
  const open = lot.status === 'OPEN';
  const mine = lot.rows.find(r => r.mine);
  return (
    <div class="book">
      <b>{open ? '收標 ' + when(lot.closesAt) : lot.status === 'CANCELLED' ? '原主回歸 · 競標取消，預留已釋放'
        : `已結算 · ${lot.owner} 收入 ${fmt(lot.ownerIncome)} 枚 · 未分配 ${lot.unallocated} 格`}</b>
      <div class="bookrow sub"><span>玩家</span><span>每格</span><span>申請</span><span>{open ? '預配' : '獲配'}</span><span>{open ? '預付' : '實付'}</span></div>
      {lot.rows.map(r => (
        <div key={r.actor} class="bookrow"><span>{r.actor === 'me' ? '我' : r.actor}</span><span>{r.unitPrice}</span><span>{r.quantity}</span><span>{r.won}</span><span>{r.paid}</span></div>))}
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
  const rows = events.value.filter(e => filter.value === 'all' || kindOf(e) === filter.value).slice(-180);
  return (
    <section class="panel feed">
      <div class="spread feedtop"><div class="row"><h2>模擬動態</h2><span class="online sub" id="status">{playing.value ? '運行中' : '已暫停'} · 核心 v{game.value?.revision ?? 0}</span></div>
        <div class="group filters" id="filters">{['all', 'mine', 'npc', 'deal'].map(f =>
          <button key={f} data-f={f} class={filter.value === f ? 'on' : ''} onClick={() => filter.value = f}>
            {f === 'all' ? '全部' : f === 'mine' ? '我的' : f === 'npc' ? '其他玩家' : '協商'}</button>)}</div></div>
      <div id="logs" aria-live="polite">
        {rows.map(e => {
          const owner = lands.value.find(p => p.id === e.territoryId);
          return (
            <div key={e.sequence} class="logrow"><time>#{e.sequence}</time>
              <span class={'tag ' + kindOf(e)}>{kindOf(e) === 'mine' ? '我的' : kindOf(e) === 'npc' ? '鄰居' : '協商'}</span>
              <span>{(owner ? owner.label + ' · ' : '') + describe(e)}</span></div>
          );
        })}
      </div>
    </section>
  );
}

function kindOf(e) {
  const labels = { TerritoryCreated: 1, TerritoryExpanded: 1, PurchaseBooked: 1, TerritoryMerged: 1, ConflictDetected: 1 };
  if (labels[e.type]) return lands.value.find(p => p.id === e.territoryId)?.mine ? 'mine' : 'npc';
  return 'deal';
}

function describe(e) {
  const area = fmt(e.area), amount = fmt(e.amount);
  const text = {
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
  return text;
}

// ---------------------------------------------------------------- dialogs
function Dialogs() {
  const d = dialog.value;
  if (!d) return <dialog id="dialog" />;
  if (d.type === 'confirm') return <ConfirmDialog />;
  if (d.type === 'reset') return <ResetDialog />;
  if (d.type === 'policy') return <PolicyDialog />;
  if (d.type === 'price') return <PriceDialog payload={d.payload} previous={d.previous} />;
  return <dialog id="dialog" />;
}

function ConfirmDialog() {
  const q = quote.value;
  if (!q) return null;
  return (
    <dialog id="dialog" open>
      <div class="spread"><h2>確認{mode.value === 'new' ? '新建' : '擴張'}</h2><button class="icon bare" onClick={() => dialog.value = null}>✕</button></div>
      <div class="body">
        <div class="details">
          <div class="spread"><span>中心座標</span><b class="mono">X {(mode.value === 'new' ? center.value : current())?.x}　Z {(mode.value === 'new' ? center.value : current())?.z}</b></div>
          <div class="spread"><span>目標範圍</span><b>{q.target.w} × {q.target.h} 格</b></div>
          <div class="spread"><span>新增可用</span><b class="mint">{fmt(q.purchasable)} 格</b></div>
          {q.ownOverlap > 0 && <div class="spread"><span>自有重疊（不計費）</span><b class="mono">{fmt(q.ownOverlap)} 格</b></div>}
          {q.frozen > 0 && <div class="spread"><span>新增爭議</span><b class="red">{fmt(q.frozen)} 格</b></div>}
          <div class="spread"><span>本次扣款</span><b class="gold">{fmt(q.purchaseCost)} 枚</b></div>
          <div class="spread"><span>扣款後餘額</span><b>{fmt((game.value?.balance ?? 0) - q.purchaseCost)} 枚</b></div>
        </div>
        <p class="sub">報價 {q.quoteId} · 於 {q.expiresAt.slice(11, 16)} 前有效；確認時核心會重新核對版本與餘額。</p>
      </div>
      <div class="foot">
        <button onClick={() => dialog.value = null}>取消</button>
        <button class="primary" onClick={confirmBuy}>確認支付</button>
      </div>
    </dialog>
  );
}

function ResetDialog() {
  const scenes = [
    ['east', '東側協商', '從中央領地向東擴張，向 Mika 申請建造權。'],
    ['invite', '鄰居主動提案', '審閱 Mika 的申請，選擇同意或拒絕。'],
    ['veto', '老領主否決', '允許提前發起，較早成立的領地享有否決權。'],
    ['away', '鄰居長期離線', '觀察離線保護及有限代管。'],
    ['empty', '從空地開始', '點擊地圖選址，建立第一塊領地。'],
  ];
  return (
    <dialog id="dialog" open>
      <div class="spread"><h2>重置與切換情境</h2><button class="icon bare" onClick={() => dialog.value = null}>✕</button></div>
      <div class="body"><p>選擇情境將清除本局紀錄。</p>
        <div class="scenario">{scenes.map(([key, title, desc]) =>
          <button key={key} data-scene={key} onClick={() => { dialog.value = null; start(key); }}><b>{title}</b><small>{desc}</small></button>)}
        </div>
        <p class="sub">政策覆寫可在「規則」對話框調整，套用後會以同樣政策重開新局。</p>
      </div>
    </dialog>
  );
}

function PolicyDialog() {
  const [draft, setDraft] = useState(() => currentPolicy());
  const g = game.value;
  const set = (key, value) => setDraft(d => ({ ...d, [key]: value }));
  const Num = (key, label, min, max) => (
    <label>{label}<input type="number" min={min} max={max} step="1" value={draft[key] ?? ''}
      onInput={e => set(key, e.target.value === '' ? null : +e.target.value)} /></label>
  );
  return (
    <dialog id="dialog" open>
      <div class="spread"><h2>模擬規則（政策覆寫）</h2><button class="icon bare" onClick={() => dialog.value = null}>✕</button></div>
      <div class="body">
        <div class="policyForm">
          <h3>領地</h3>
          {Num('pricePerCell', '每格價格', 0, 10000)}
          {Num('maxRadius', '半徑上限', 2, 128)}
          <label>部分擴張<select value={draft.partialExpansion === false ? 'block' : 'partial'}
            onChange={e => set('partialExpansion', e.target.value === 'partial')}>
            <option value="partial">先取得無爭議區</option><option value="block">重疊整筆拒絕</option>
          </select></label>
          <h3>協商</h3>
          {Num('minHoldDays', '發起領地持有天數', 0, 365)}
          <label>未達門檻<select value={draft.earlyMode ?? 'STRICT'}
            onChange={e => set('earlyMode', e.target.value)}>
            <option value="STRICT">期滿後發起</option><option value="EARLY_VETO">可提前發起</option>
          </select></label>
          {Num('noticeDays', '公告期（天）', 0, 90)}
          {Num('caretakerDays', '代管門檻（天）', 1, 365)}
          <h3>議價與競標</h3>
          <label class="check"><input type="checkbox" checked={!!draft.bargaining}
            onChange={e => set('bargaining', e.target.checked)} />開啟議價（還價、成交付款）</label>
          <label class="check"><input type="checkbox" checked={!!draft.auction}
            onChange={e => set('auction', e.target.checked)} />開啟離線競標</label>
          {draft.auction && <>{Num('offlineDays', '離線門檻（天）', 1, 365)}{Num('windowHours', '最低收標時數', 1, 336)}{Num('floorPrice', '每格底價', 1, 10000)}</>}
        </div>
        <p class="sub">套用會以此政策重開新局；留空或未改的欄位沿用情境預設。報價與成交由核心重新計算。</p>
      </div>
      <div class="foot">
        <button onClick={() => dialog.value = null}>取消</button>
        <button class="primary" onClick={() => { dialog.value = null; start(g?.scenario ?? 'east', compact(draft)); }}>套用並重置</button>
      </div>
    </dialog>
  );
}

function currentPolicy() {
  const g = game.value ?? {};
  return {
    pricePerCell: g.pricePerCell ?? 2, maxRadius: g.maxRadius ?? 24,
    minHoldDays: g.minHoldDays ?? 5, earlyMode: g.earlyMode ?? 'STRICT',
    noticeDays: g.noticeDays ?? 2, caretakerDays: g.caretakerDays ?? 14,
    bargaining: !!g.bargaining, auction: !!g.auctionEnabled,
    partialExpansion: g.partialExpansion !== false, requireFullPurchasingPower: g.requireFullPurchasingPower !== false,
  };
}

function compact(draft) {
  const out = {};
  for (const [key, value] of Object.entries(draft)) {
    if (value === null || value === '' || value === undefined) continue;
    if (key === 'earlyMode' && value === 'STRICT') continue;
    if (key === 'partialExpansion' && value === true) continue;
    if (key === 'requireFullPurchasingPower' && value === true) continue;
    out[key] = value;
  }
  return Object.keys(out).length ? out : undefined;
}

function PriceDialog({ payload, previous }) {
  const bid = !payload.caseId;
  const [price, setPrice] = useState(previous?.unitPrice ?? 3);
  const [qty, setQty] = useState(previous?.quantity ?? 1);
  const submit = e => {
    e.preventDefault();
    if (!Number.isSafeInteger(price) || (bid && !Number.isSafeInteger(qty))) { toast('請使用可精確表示的整數。'); return; }
    const data = { ...payload, unitPrice: price };
    if (bid) data.quantity = qty;
    dialog.value = null;
    updateGame(() => negotiate(bid ? 'bid' : 'counter', data));
  };
  return (
    <dialog id="dialog" open>
      <div class="spread"><h2>{bid ? '調整競標' : '還價'}</h2><button class="icon bare" onClick={() => dialog.value = null}>✕</button></div>
      <div class="body"><form class="priceForm" onSubmit={submit}>
        <label>每格金幣<input type="number" min="1" step="1" required value={price} onInput={e => setPrice(e.target.valueAsNumber)} /></label>
        {bid && <label>申請格數<input type="number" min="1" step="1" required value={qty} onInput={e => setQty(e.target.valueAsNumber)} /></label>}
        <p class="sub">{bid ? '改標會取得新順位。按實際獲配格數付款，其餘退回。' : '申請方付款，公告期滿並取得雙方同意後才生效。'}</p>
        <button class="primary" type="submit">確認送出</button>
      </form></div>
    </dialog>
  );
}

// ---------------------------------------------------------------- app
function App() {
  const g = game.value;
  const demoValue = demo.value;
  return (
    <>
      <TopBar />
      {demoValue && demoValue.program !== 'demo' && (
        <div class="spread panel" id="tvBar">
          <div class="row">
            <span class="chip">● 全自動巡迴</span>
            <select id="program" aria-label="全自動播放模式" value={demoValue.program}
              onChange={e => { demo.value = { ...demo.value, program: e.target.value }; nextStage({ restart: true }); }}>
              <option value="full">議價＋競標</option><option value="auction">只看競標</option><option value="classic">原版協商</option>
            </select>
            <b id="round">第 {g?.round ?? 1} 輪</b><span class="sub" id="tvTime">系統代操雙方 · 循環播放</span>
            <span class="chip mono coreChip" title="伺服器端 LandCore 即時狀態：世界版本 · 累計事件數 · 沙盒 ID">核心 v{g?.revision ?? 0} · 事件 {g?.eventCount ?? 0} · 沙盒 {(g?.id ?? '').slice(0, 8)}</span>
          </div>
          <div class="row">
            <button class="marketOnly" onClick={() => nextStage({ restart: true })}>重播</button>
            <button id="skipStage" class="marketOnly" onClick={() => nextStage({ restart: game.value.stage >= 12, jump: game.value.stage < 5 || game.value.stage >= 12 ? 5 : 12 })}>看競標</button>
            <button id="nextStage" onClick={() => nextStage()}>下一步</button>
            <button id="screen" onClick={() => document.fullscreenElement ? document.exitFullscreen() : document.documentElement.requestFullscreen()}>全螢幕</button>
            <button id="exitTV" onClick={exitTour}>返回手動</button>
          </div>
          <div id="progress"><i style={{ width: 100 * ((g?.stage ?? 0) + 1) / 16 + '%' }} /></div>
        </div>
      )}
      {demoValue && demoValue.program === 'demo' && (
        <div class="spread panel" id="demoBar">
          <div><b class="mint" id="demoTitle">情境演示</b><div id="demoMsg"></div>
            <span class="chip mono coreChip">核心 v{g?.revision ?? 0} · 事件 {g?.eventCount ?? 0} · 沙盒 {(g?.id ?? '').slice(0, 8)}</span></div>
          <button id="exitDemo" onClick={exitTour}>返回手動</button>
        </div>
      )}
      <main><div class="work">
        <MapPanel />
        <section id="tvPanel" class="panel">
          <div id="tvPhase"></div><h2 id="tvHead"></h2><p id="tvText"></p>
          <div id="tvSteps"></div><div id="tvData"></div>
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

render(<App />, document.getElementById('app'));

(async () => {
  if (!(await resume())) await start('east');
})();
