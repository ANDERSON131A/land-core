'use strict';
const bidderColor=actor=>({me:'#ffda6a',Rin:'#bc9aff',Yuki:'#66d7ff',Nao:'#ff8d73'})[actor]||'#fff';
const bidderName=actor=>actor==='me'?'我':actor;

$('lab').onclick=()=>{
 $('title').textContent='議價與離線競標';
 $('foot').replaceChildren();
 $('body').innerHTML=`<p>選擇實驗將重置本局。金額、預留與授權由核心結算。</p><div class="scenario">
   <button data-lab="offer">我向 Mika 出價<small>擴張後提出建造申請，推進時間查看回覆。</small></button>
   <button data-lab="incoming">鄰居向我出價<small>審閱 Kuro 的申請，決定接受、還價或拒絕。</small></button>
   <button data-lab="auction">離線競標 · 51 格<small>改標或撤標，按「+1 天」結算，也能模擬原主回歸。</small></button>
   <button data-lab="east">還原原始玩法<small>關閉議價與競標，回到東側協商。</small></button></div>`;
 all('[data-lab]').forEach(el=>el.onclick=()=>{$('dialog').close();start(el.dataset.lab)});
 $('dialog').showModal();
};

function priceDialog(type,payload,previous){
 const bid=type==='bid';
 $('title').textContent=bid?'調整競標':type==='counter'?'還價':'提出報價';
 $('body').innerHTML=`<form id="priceForm" class="priceForm">
   <label>每格金幣<input id="unitPrice" type="number" min="1" step="1" required></label>
   ${bid?'<label>申請格數<input id="quantity" type="number" min="1" step="1" required></label>':''}
   ${type==='start'?'<label>同意離線時轉入競標<input id="carry" type="checkbox"></label>':''}
   <p>${bid?'改標會取得新順位。按實際獲配格數付款，其餘退回。':'申請方付款，公告期滿並取得雙方同意後才生效。'}</p></form>`;
 $('unitPrice').value=previous?.unitPrice??3;
 if(bid)$('quantity').value=previous?.quantity??1;
 $('foot').innerHTML='<button class="primary" form="priceForm">確認送出</button>';
 $('priceForm').onsubmit=e=>{
   e.preventDefault();
   const data={...payload,unitPrice:$('unitPrice').valueAsNumber};
   if(bid)data.quantity=$('quantity').valueAsNumber;
   if(type==='start')data.carryToAuction=$('carry').checked;
   if(!Number.isSafeInteger(data.unitPrice)||bid&&!Number.isSafeInteger(data.quantity)){
     $('error').textContent='請使用可精確表示的整數。';return;
   }
   $('dialog').close();
   updateGame(()=>negotiate(type,data));
 };
 $('dialog').showModal();
};
$('dialog').onclose=()=>{$('error').textContent='';$('foot').replaceChildren()};

function marketCard(el,c){
 const lot=game.auctions.find(a=>a.caseId===c.id);
 if(c.offer&&!lot){
   const o=c.offer;
   const description=document.createElement('div');
   description.className='quote';
   description.textContent=`${bidderName(o.proposer)} 報價 · 每格 ${fmt(o.unitPrice)} 枚 · 第 ${o.version} 版`;
   if(o.held)description.textContent+=` · 預留 ${fmt(o.held)} 枚`;
   el.insertBefore(description,el.lastChild);
 }
 if(!lot)return;
 const open=lot.status==='OPEN',mine=lot.rows.find(r=>r.mine);
 const book=document.createElement('div');
 book.className='book';
 const label=open?'收標 '+dateLabel(lot.closesAt):lot.status==='CANCELLED'?'原主回歸 · 競標取消，預留已釋放':
   `已結算 · ${lot.owner} 收入 ${fmt(lot.ownerIncome)} 枚 · 未分配 ${lot.unallocated} 格`;
 book.innerHTML=`<b>${label}</b><div class="bookrow sub"><span>玩家</span><span>每格</span><span>申請</span><span>${open?'預配':'獲配'}</span><span>${open?'預付':'實付'}</span></div>`+
   lot.rows.map(r=>`<div class="bookrow" style="color:${bidderColor(r.actor)}"><span>${bidderName(r.actor)}</span><span>${r.unitPrice}</span><span>${r.quantity}</span><span>${r.won}</span><span>${r.paid}</span></div>`).join('');
 if(mine)book.innerHTML+=`<p class="gold">${open?'我的預留 '+fmt(mine.held):'我實付 '+fmt(mine.paid)+' · 退回 '+fmt(mine.refund)} 枚</p>`;
 el.append(book);
 if(!open)return;
 const buttons=document.createElement('div');
 buttons.className='row';
 book.append(buttons);
 function action(key,label,fn){
   const b=document.createElement('button');
   b.disabled=busy;b.dataset.fin=key;b.textContent=label;b.onclick=fn;buttons.append(b);
 }
 const auctionId=lot.id;
 action('bid',mine?'調整競標':'投標',()=>priceDialog('bid',{auctionId,source:c.source},mine));
 if(mine)action('drop','撤標',()=>updateGame(()=>negotiate('withdrawBid',{auctionId})));
 if(game.scenario==='auction')action('return','模擬原主回歸',()=>updateGame(()=>advance({event:'ownerReturn'})));
}

function showMarketStage(){
 const k=game.stage,base=game.program==='auction'?5:0,lot=game.auctions[0];
 const caption=['選地','雙向議價','雙向議價','雙向議價','擴張與協商'];
 const incoming=game.cases.find(c=>c.incoming);
 $('tvPhase').textContent=`${k+1-base} / ${16-base}　${caption[k]||(k<12?'多人競標':k<15?'結標分配':'結算完成')}`;
 $('skipStage').textContent=k<5?'看競標':k<12?'看結算':'再看競標';
 $('progress').firstElementChild.style.width=100*(k+1-base)/(16-base)+'%';
 if(!lot){
   $('tvHead').textContent=['先在青川平原落腳','Kuro 想和我共建','Kuro 更新了報價',states[incoming?.state],'接著換我擴張'][k];
   if(incoming&&k<4){
     const o=incoming.offer;
     const paid=game.events.find(e=>e.caseId===incoming.id&&e.type==='OfferPaid');
     if(k===2&&o)$('tvHead').textContent=`我開價 ${game.sellerAsk} 枚，Kuro 回 ${o.unitPrice} 枚`;
     if(paid)$('tvHead').textContent=`成交，收到 ${fmt(paid.amount)} 枚`;
     $('tvText').textContent=`Kuro 申請西側 ${incoming.area} 格 · ${states[incoming.state]}`+
       (o?` · 每格 ${o.unitPrice} 枚`:'');
   }
   const summary=quote?.quoteId?[['新增可用',quote.purchasable+' 格'],['重疊',quote.frozen+' 格'],['費用',fmt(quote.purchaseCost)+' 枚']]:
     [['申請人',incoming?.person],['授權範圍',incoming?.area+' 格'],['申請方預留',fmt(incoming?.offer?.held??0)+' 枚']];
   $('tvSteps').innerHTML=summary.map(([key,value])=>row(key,value)).join('');
   return;
 }
 const done=lot.status==='SETTLED',rows=lot.rows,me=rows.find(r=>r.mine);
 const reveal=done?k-11:rows.length;
 $('tvTime').textContent=`${lot.owner} 東側地段 · ${lot.area} 格`;
 $('lotTime').textContent=done?'結算完成':'收標 '+dateLabel(lot.closesAt);
 $('tvHead').textContent=done?(k===15?'結算完成':`第 ${reveal} 名 · ${bidderName(rows[reveal-1].actor)}`):
   k===5?'公告期滿，開始收標':'即時競標順位';
 $('tvText').textContent=done?(k===15?`${lot.owner} 收入 ${fmt(lot.ownerIncome)} 枚，保留地權。得標者只取得建造權。`:
   `獲配 ${rows[reveal-1].won} 格 · 實付 ${rows[reveal-1].paid} 枚 · 退回 ${rows[reveal-1].refund} 枚`):
   `目前我預計獲配 ${me?.won??0} 格。高價優先，同價依接受序號排列。`;
 $('tvSteps').innerHTML=`<div class="spread tbtitle"><b>${done?'分配明細':'即時順位'}</b><small>單位為格、金幣</small></div>
   <div class="trow th"><span>投標者</span><span>每格</span><span>申請</span><span>${done?'獲配':'預配'}</span><span>${done?'實付':'預付'}</span></div>`+
   rows.map((r,i)=>`<div class="trow ${i>=reveal?'future':''}" style="--player:${bidderColor(r.actor)}"><span><small>${i+1}</small><b>${bidderName(r.actor)}</b></span><span>${r.unitPrice}</span><span>${r.quantity}</span><strong>${r.won}</strong><span>${r.paid}</span></div>`).join('')+
   '<div class="stack">'+rows.map((r,i)=>`<i style="width:${100*r.won/lot.area}%;background:${i>=reveal?'#404d56':bidderColor(r.actor)}"></i>`).join('')+'</div>';
 $('tvData').innerHTML=(done?`<span>我實付 <b>${me.paid}</b></span><span>退回 <b>${me.refund}</b></span>`:`<span>我預留 <b>${game.held}</b></span>`)+
   `<span>可用 <b>${fmt(game.balance)}</b></span><span>持有 <b>${current().area}</b> 格</span>`;
 $('lotLegend').innerHTML=rows.slice(0,reveal).map(r=>`<span style="color:${bidderColor(r.actor)}">● ${bidderName(r.actor)} ${r.won} 格</span>`).join('');
 $('lastOffers').innerHTML=done?`<b>原主收款　${fmt(lot.ownerIncome)} 枚</b>`:
   '<b>有效出價</b>'+rows.map(r=>`<span style="color:${bidderColor(r.actor)}">${bidderName(r.actor)}　${r.unitPrice} 枚 × ${r.quantity} 格</span>`).join('');
}
