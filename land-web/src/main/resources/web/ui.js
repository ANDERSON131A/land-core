function row(k,v){return '<div class="spread"><span>'+k+'</span><b>'+v+'</b></div>'}
function info(head,body,warn=false){return '<div class="info '+(warn?'warn':'')+'"><b class="row '+(warn?'red':'mint')+'">'+icon(warn?'warn':'check')+head+'</b><p>'+body+'</p></div>'}
function toast(s){clearTimeout(alarm);$('toast').innerText=s;$('toast').hidden=false;alarm=setTimeout(()=>$('toast').hidden=true,3200)}

const messages={
 BID_BELOW_FLOOR:'出價低於底價。',BID_QUANTITY_INVALID:'請調整申請格數。',AUCTION_CLOSED:'競標已結束。',
 LOT_CHANGED:'地段已變更。',OVERFLOW:'數值過大，請重新輸入。',
 DUPLICATE_CASE:'這個區域已有案件。',
 COOLDOWN:'仍在冷卻期，請稍後再試。',
 INVALID_TRANSITION:'目前無法執行這個操作。',
 OFFER_STALE:'條款已變更，請檢查最新案件。',
 OUT_OF_BOUNDS:'選區超出世界邊界，請縮小半徑或移動中心。',
 INSUFFICIENT_FUNDS:'可用金幣不足，請縮小半徑。',
 SELF_OVERLAP:'與自己的領地重疊，請改選擴張或移動中心。',
 NO_FREE_CELLS:'選區內沒有可購買的空地。',
 QUOTE_EXPIRED:'報價已過期，請重新確認。',
 STALE_REVISION:'地權已變更，請重新確認。',
 INVALID_INPUT:'輸入無效，請檢查數值與範圍。'
};

function renderFeed(){
 all('[data-f]').forEach(el=>el.classList.toggle('on',el.dataset.f===filter));
 const logs=$('logs');
 logs.replaceChildren();
 function entry(key,kind,message){
   if(filter!=='all'&&filter!==kind)return;
   const line=document.createElement('div');
   line.className='logrow';
   line.innerHTML='<time></time><span class="tag '+kind+'"></span><span></span>';
   line.firstChild.textContent=key;
   line.children[1].textContent={mine:'我的',npc:'鄰居',sys:'系統',deal:'協商'}[kind];
   line.lastChild.textContent=message;
   logs.append(line);
 }
 for(const e of [...game.events].reverse()){
   const description={
     TerritoryCreated:`新建領地 · 取得 ${fmt(e.area)} 格`,
     TerritoryExpanded:`擴張領地 · 新增可用 ${fmt(e.area)} 格`,
     PurchaseBooked:`購地費 ${fmt(e.amount)} 枚`,
     ConflictDetected:`重疊 ${fmt(e.area)} 格 · 保留原主權利`,
     TerritoryMerged:`合併領地 · 吸收 ${fmt(e.area)} 格`
   };
   const owner=lands.find(p=>p.id===e.territoryId);
   const kind=description[e.type]?(owner?.mine?'mine':'npc'):e.type.includes('Activity')?'npc':'deal';
   entry('#'+e.sequence,kind,(owner?owner.label+' · ':'')+(description[e.type]||eventLabels[e.type]||e.type));
 }
 for(const p of lands)entry('目前',p.mine?'mine':'npc',`${p.label}　中心 (${p.x}, ${p.z}) · 持有 ${fmt(p.area)} 格`);
 entry('D01 08:00','sys','青川平原 · 沙盒已建立');
}

const eventLabels={
 OfferPlaced:'提出報價',OfferReplaced:'更新報價',OfferReleased:'釋放預留',OfferPaid:'支付授權費',
 AuctionOpened:'開始收標',AuctionJoined:'加入競標',AuctionSettled:'競標結算',AuctionCancelled:'競標已取消',
 BidPlaced:'投標',BidReplaced:'改標',BidWithdrawn:'撤標',BidSettled:'標單已結算',NegotiationSettled:'分地完成',
 LotChanged:'地段已變更',
 NegotiationOpened:'公告開始',EligibilityPending:'等待持有期滿',InboxNotified:'收到新提案',
 NoticeEnded:'公告結束，等待回覆',ProtectionStarted:'離線保護中',ProtectionEnded:'離線保護結束',
 GrantIssued:'核發授權',GrantRevoked:'撤銷授權',CaretakerStarted:'開始有限代管',NegotiationInvalidated:'案件已失效',
 ActivityRecorded:'更新上下線狀態',NegotiationStarted:'發起協商',NegotiationAccepted:'同意提案',
 NegotiationRejected:'拒絕提案',NegotiationWithdrawn:'撤回提案',NegotiationActivated:'共建生效',
 NegotiationVetoed:'老領主否決'
};
const states={
 COUNTERED:'議價中',AUCTION:'競標中',SETTLED:'競標已結算',
 WAITING_ELIGIBILITY:'等待持有期滿',NOTICE:'公告中',ACCEPTED_PENDING:'已同意 · 等待公告期滿',
 AWAITING_REPLY:'等待回覆',PROTECTED:'離線保護中',CARETAKER:'代管中 · 僅可修繕',
 ACTIVE:'已授權建造',REJECTED:'已拒絕',WITHDRAWN:'已撤回',INVALIDATED:'地權變更 · 已失效'
};
const actionLabels={counter:'還價',accept:'同意',reject:'拒絕',veto:'一票否決',withdraw:'撤回',confirmEligibility:'確認發起',start:'發起協商'};
const dateLabel=value=>value.slice(5,16).replace('T',' ');
function renderCases(p){
 const list=$('manage');
 list.replaceChildren();
 function card(title,status,details,actions,payload,offer){
   const el=document.createElement('div');
   el.className='case';
   el.innerHTML='<b></b><p class="mint"></p><div class="sub"></div><div class="row"></div>';
   el.children[0].textContent=title;
   el.children[1].textContent=status;
   el.children[2].textContent=details;
   for(const type of actions){
     const button=document.createElement('button');
     button.dataset.action=type;
     button.disabled=busy;
     button.textContent=actionLabels[type];
     if(['start','accept','confirmEligibility'].includes(type))button.className='primary';
     button.onclick=()=>{
       if(type==='counter'||type==='start'&&game.bargaining)priceDialog(type,payload,offer);
       else updateGame(()=>negotiate(type,payload));
     };
     el.lastChild.append(button);
   }
   list.append(el);
   return el;
 }
 for(const conflict of p.conflicts){
   card(`我 → ${conflict.person} · ${conflict.area} 格`,'尚未協商','申請建造權，地權仍屬於原主。',['start'],
     {source:p.id,target:conflict.target});
 }
 for(const c of game.cases){
   if((c.incoming?c.target:c.source)!==p.id)continue;
   const direction=c.incoming?c.person+' → 我':'我 → '+c.person;
   let details='建造權 · 地權不變';
   if(c.state==='WAITING_ELIGIBILITY')details='持有期滿 '+dateLabel(c.eligibleAt);
   else if(c.noticeEndsAt&&['NOTICE','ACCEPTED_PENDING'].includes(c.state))details='公告截止 '+dateLabel(c.noticeEndsAt);
   else if(c.state==='CARETAKER')details='原主回歸後解除代管';
   const payload={caseId:c.id,version:c.version,offerVersion:c.offer?.version};
   const el=card(`${direction} · ${c.area} 格`,states[c.state],details,c.actions,payload,c.offer);
   marketCard(el,c);
 }
 if(!list.childElementCount)list.innerHTML=info('尚無案件','擴張遇到重疊區域時，可向鄰居申請建造權。');
}

function setMode(next,fromMap=false){
 const changed=mode!==next;
 mode=next;
 if(mode==='new'){
   if(!fromMap){center=plots.length?{x:4,z:17}:{x:0,z:0};locate(center)}
   if(changed||!fromMap)radius=5;
 }else{
   locate(current());
   radius=12;
 }
 refresh();
}

function render(){
 dirty=true;
 renderTime();
 const fresh=mode==='new',p=current();
 $('balance').textContent=fmt(game.balance);
 $('lab').textContent=game.bargaining?`預留 ${fmt(game.held)} · 實驗`:'議價實驗';
 $('lab').disabled=busy;
 $('status').textContent='v'+game.revision;
 all('[data-mode]').forEach(el=>{
   el.classList.toggle('on',el.dataset.mode===mode);
   el.disabled=busy||(!plots.length&&el.dataset.mode!=='new');
 });
 $('picker').hidden=fresh;
 $('plot').replaceChildren(...plots.map(a=>new Option(`${a.label}　·　半徑 ${a.r}　·　持有 ${a.days} 天`,a.id)));
 if(p)$('plot').value=p.id;
 const manage=mode==='manage';
 for(const key of ['radiusBox','stats','warning','action'])$(key).hidden=manage;
 $('manage').hidden=!manage;
 for(const key of ['radius','plot','reset','demoBtn','tvBtn','settings','inbox'])$(key).disabled=busy;
 const incoming=game.cases.filter(c=>c.incoming&&c.actions.includes('accept'));
 $('inbox').hidden=!incoming.length||!!demo;
 if(incoming.length){
   $('inbox').textContent=`收到 ${incoming[0].person} 的提案 · ${incoming.length} 件待回覆 →`;
   $('inbox').onclick=()=>{selected=incoming[0].target;setMode('manage')};
 }
 $('count').textContent=game.cases.length?' · '+game.cases.length:'';
 if(manage){renderCases(p);return}
 const min=fresh?game.minRadius:p.nextRadius,max=game.maxRadius;
 $('radius').min=min;$('radius').max=max;$('radius').value=radius;
 $('radius').style.setProperty('--pct',100*(radius-min)/Math.max(1,max-min)+'%');
 $('rVal').textContent=radius;$('low').textContent=min+' 格';$('high').textContent=max+' 格';
 $('less').disabled=busy||radius<=min;$('more').disabled=busy||radius>=max;
 $('buy').disabled=busy||!quote?.quoteId;
 $('buy').innerHTML=(fresh?'確認新建':'確認擴張')+icon('arrow');
 const at=fresh?center:p;
 $('stats').innerHTML=row('中心座標',`<span class="mono">X ${at.x}　Z ${at.z}</span>`);
 $('cost').textContent='—';
 $('warning').replaceChildren();
 if(!quote)return;
 if(!quote.quoteId){
   $('warning').innerHTML=info('無法確認',messages[quote.code]||quote.code,true);
   return;
 }
 $('stats').innerHTML+=row('目標範圍',`${quote.target.w} × ${quote.target.h} 格`)+
   row('新增可用',`<span class="mint">${fmt(quote.purchasable)} 格</span>`)+
   (quote.ownOverlap?row('自有重疊',`<span class="mono">${fmt(quote.ownOverlap)} 格 · 不計費</span>`):'')+
   row('重疊凍結',`<span class="red">${fmt(quote.frozen)} 格</span>`)+
   row('購買力門檻',fmt(quote.purchasingPower)+' 枚');
 $('cost').textContent=fmt(quote.purchaseCost);
 $('warning').innerHTML=(quote.frozen?info('與其他領地重疊','僅購買無爭議區域，重疊部分保留原主權利。',true):'')+
   (quote.ownOverlap?info('含自有重疊 '+fmt(quote.ownOverlap)+' 格','這些格子已是你的土地，不重複計費；新範圍完全包住舊領地時會自動合併。'):'')+
   (!quote.frozen&&!quote.ownOverlap?info('可購買','沒有重疊，確認後取得地權。'):'');
}

let selectionVersion=0;
async function refresh(){
 const version=++selectionVersion;
 quote=null;
 if(mode==='manage'){render();return}
 const min=mode==='new'?game.minRadius:current().nextRadius;
 radius=clamp(radius,min,game.maxRadius);
 render();
 if(mode==='expand'&&current().atLimit){
   $('warning').innerHTML=info('已達最大半徑','請選擇其他領地或新建。');
   return;
 }
 const intent=mode==='new'?{...center,radius}:{territoryId:selected,radius};
 try{
   const response=await preview(intent);
   if(version!==selectionVersion)return;
   quote={...response,requestId:crypto.randomUUID()};
   render();
 }catch(e){if(version===selectionVersion)toast(e.message)}
}

$('buy').onclick=async()=>{
 if(busy||!quote?.quoteId)return;
 busy=true;
 render();
 try{
   const receipt=await confirmQuote(quote);
   if(receipt.id)applyState(receipt);
   busy=false;
   renderFeed();
   if(receipt.code==='COMMITTED'){
     toast(`取得 ${fmt(quote.purchasable)} 格 · 支付 ${fmt(quote.purchaseCost)} 枚`);
     setMode(quote.frozen?'manage':'expand');
   }else{
     toast(messages[receipt.code]||receipt.code);
     refresh();
   }
 }catch(e){
   busy=false;
   render();
   toast(e.message);
 }
};

all('[data-mode]').forEach(el=>el.onclick=()=>setMode(el.dataset.mode));
all('[data-f]').forEach(el=>el.onclick=()=>{filter=el.dataset.f;renderFeed()});
$('plot').onchange=e=>{selected=e.target.value;setMode(mode)};
$('less').onclick=()=>{radius--;refresh()};
$('more').onclick=()=>{radius++;refresh()};
$('radius').oninput=e=>{radius=+e.target.value;refresh()};
$('close').onclick=()=>$('dialog').close();
$('reset').onclick=()=>{
 $('foot').replaceChildren();
 $('title').textContent='重置與切換情境';
 $('body').innerHTML=`<p>選擇情境將清除本局紀錄。</p><div class="scenario">
   <button data-scene="east">東側協商<small>從中央領地向東擴張，向 Mika 申請建造權。</small></button>
   <button data-scene="invite">鄰居主動提案<small>審閱 Mika 的申請，選擇同意或拒絕。</small></button>
   <button data-scene="veto">老領主否決<small>允許提前發起，較早成立的領地享有否決權。</small></button>
   <button data-scene="away">鄰居長期離線<small>觀察離線保護及有限代管。</small></button>
   <button data-scene="empty">從空地開始<small>點擊地圖選址，建立第一塊領地。</small></button></div>`;
 all('[data-scene]').forEach(el=>el.onclick=()=>{$('dialog').close();start(el.dataset.scene)});
 $('dialog').showModal();
};
$('settings').onclick=()=>{
 $('foot').replaceChildren();
 $('title').textContent='模擬規則';
 $('body').innerHTML=info('引擎政策',`領地半徑 ${game.minRadius}–${game.maxRadius} 格，每格 ${game.pricePerCell} 枚。報價與購買力門檻由 LandCore 計算。`)+
   info('協商政策',`持有 ${game.minHoldDays} 天 · ${game.earlyMode==='STRICT'?'期滿後發起':'可提前發起'} · 公告 ${game.noticeDays} 天 · 離線 ${game.caretakerDays} 天後可代管。`)+
   info('模擬設定','1× 每 24 秒經過一天。手動遊戲與自動演示使用獨立沙盒。');
 $('dialog').showModal();
};
