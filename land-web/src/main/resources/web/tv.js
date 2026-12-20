'use strict';
let playing=false,speed=1,demo=null,timer=0;
const tours=['east','empty','veto','away','invite'];
const names=['東側協商','持有門檻','老領主否決','長期離線','鄰居主動提案'];
const titles=['我選好了一塊地','Mika 想和我共建','回覆 Mika','Kuro 想和我共建',
 '回覆 Kuro','接著換我擴張','我提出建造申請','協商結果'];

function renderTime(){
 $('day').textContent='第 '+(Math.floor((game.hour+8)/24)+1)+' 天';
 $('clock').textContent=game.now.slice(11,16);
 $('play').title=playing?'暫停':'繼續';
 $('play').setAttribute('aria-label',$('play').title);
 $('play').innerHTML=icon(playing?'pause':'play');
 all('[data-speed]').forEach(el=>el.classList.toggle('on',+el.dataset.speed===speed));
 $('step').innerHTML=demo?'下一步':icon('skip')+'+1 天';
 for(const key of ['step','nextStage','exitDemo','exitTV','program','repeatRound','skipStage'])$(key).disabled=busy;
}

async function updateGame(operation){
 if(busy)return;
 busy=true;
 render();
 try{
   const data=await operation();
   applyState(data);
   if(data.code&&data.code!=='COMMITTED')toast(messages[data.code]||data.code);
   renderFeed();
 }catch(e){playing=false;toast(e.message)}
 busy=false;
 await refresh();
}

function showStage(){
 const k=game.stage;
 const summary=game.cases.map(c=>`${c.incoming?'來案':'申請'} ${c.person} · ${c.area} 格 · ${states[c.state]}`);
 let caption=summary.join('　／　');
 if(quote?.quoteId)caption=`半徑 ${radius} 格 · 新增可用 ${quote.purchasable} 格 · 重疊 ${quote.frozen} 格 · 費用 ${fmt(quote.purchaseCost)} 枚`;
 const index=tours.indexOf(game.scenario);
 $('demoTitle').textContent=`情境演示 ${index+1} / ${tours.length}　${names[index]}`;
 $('demoMsg').textContent=caption;
 $('round').textContent=`第 ${game.round} 輪`;
 $('tvTime').textContent='系統代操雙方 · 循環播放';
 $('tvPhase').textContent=`0${k+1} / 08　原版協商`;
 $('tvHead').textContent=titles[k];
 $('tvText').textContent=caption;
 const step=[0,1,1,2,2,3,3,4][k];
 $('tvSteps').innerHTML=['選地與購買','回覆 Mika','回覆 Kuro','擴張並提出協商','取得協商結果']
   .map((title,i)=>`<div class="row ${i<step?'done':i===step?'now':''}"><b>${i<step?'✓':i+1}</b>${title}</div>`).join('');
 $('tvData').innerHTML=`<span class="gold">${fmt(game.balance)} 金幣</span><span class="mint">持有 ${current()?.area||0} 格</span>`;
 $('progress').firstElementChild.style.width=100*(k+1)/titles.length+'%';
}

async function nextStage({restart=false,jump=null}={}){
 if(busy||!demo)return;
 busy=true;
 renderTime();
 timer=0;
 try{
   const tv=demo.program!=='demo';
   const market=tv&&demo.program!=='classic';
   const previous=game.id;
   const newRound=restart||previous===demo.manual.id||game.stage===(market?15:tv?7:3);
   let data;
   if(newRound){
     const round=previous===demo.manual.id?1:restart?game.round:game.round+1;
     data=await createGame(tv?'empty':tours[(round-1)%tours.length],demo.program,round);
     if(previous!==demo.manual.id)removeGame(previous).catch(()=>{});
   }else data=await advance({stage:jump??game.stage+1});
   applyState(data);
   if(newRound&&jump!==null&&jump>game.stage)applyState(await advance({stage:jump}));
   document.body.classList.toggle('ticker',market);
   document.body.classList.toggle('auctionTV',market&&game.stage>=5);
   mode=game.stage===0&&(tv||game.scenario==='empty')?'new':
     (game.stage===0&&game.scenario!=='invite'||tv&&game.stage===(market?4:5))?'expand':'manage';
   center={x:0,z:0};
   radius=tv&&mode==='new'?5:12;
   cam.zoom=1.05;
   const region=game.auctions[0]?.region[0];
   locate(region?{x:region.x+(region.w-1)/2,z:region.z+(region.h-1)/2}:center);
   renderFeed();
   await refresh();
   showStage();
   if(market)showMarketStage();
 }catch(e){
   playing=false;
   $('demoMsg').textContent=$('tvText').textContent=e.message;
 }finally{
   busy=false;
   renderTime();
 }
}

function beginTour(program){
 if(busy||demo)return;
 demo={program,manual:game,playing,speed,mode,selected,center,radius,filter,cam:{...cam}};
 selectionVersion++;
 playing=true;
 speed=5;
 filter='all';
 document.body.classList.add('demo');
 document.body.classList.toggle('tv',program!=='demo');
 $('demoBar').hidden=program!=='demo';
 if(program!=='demo')$('program').value=program;
 document.querySelector('.planner').inert=true;
 window.scrollTo(0,0);
 nextStage();
}

function exitTour(){
 if(!demo||busy)return;
 const last=game.id;
 applyState(demo.manual);
 ({playing,speed,mode,selected,center,radius,filter}=demo);
 Object.assign(cam,demo.cam);
 timer=0;
 demo=null;
 document.body.classList.remove('demo','tv','ticker','auctionTV');
 document.querySelector('.planner').inert=false;
 $('demoBar').hidden=true;
 if(location.hash==='#tv')history.replaceState(null,'',location.pathname+location.search);
 if(document.fullscreenElement)document.exitFullscreen();
 renderFeed();
 refresh();
 if(last!==game.id)removeGame(last).catch(()=>toast('演示沙盒未能關閉'));
}

function tick(dt){
 if(!game||busy||!playing||$('dialog').open)return;
 timer+=dt*speed;
 if(demo){
   const duration=demo.program==='classic'?4.2:demo.program==='demo'?2.6:
     [2.8,3.6,3.6,3.6,4,3.6,4.5,3.6,3.6,3.6,4.5,4.5,3.1,3.1,3.1,8][game.stage];
   if(timer>=duration*5)nextStage();
 }else if(timer>=1){
   const hours=Math.floor(timer);
   timer-=hours;
   updateGame(()=>advance({hour:game.hour+hours}));
 }
}

$('play').onclick=()=>{playing=!playing;renderTime()};
all('[data-speed]').forEach(el=>el.onclick=()=>{speed=+el.dataset.speed;playing=true;renderTime()});
$('step').onclick=()=>demo?nextStage():updateGame(()=>advance({hour:game.hour+24}));
$('nextStage').onclick=()=>nextStage();
$('program').onchange=e=>{demo.program=e.target.value;nextStage({restart:true})};
$('repeatRound').onclick=()=>nextStage({restart:true});
$('skipStage').onclick=()=>nextStage({restart:game.stage>=12,jump:game.stage<5||game.stage>=12?5:12});
$('demoBtn').onclick=()=>beginTour('demo');
$('tvBtn').onclick=()=>beginTour('full');
$('exitDemo').onclick=$('exitTV').onclick=exitTour;
$('screen').onclick=()=>document.fullscreenElement?document.exitFullscreen():document.documentElement.requestFullscreen();
window.addEventListener('hashchange',()=>{
 if(location.hash==='#tv')beginTour('full');
 else if(demo&&demo.program!=='demo')exitTour();
});
