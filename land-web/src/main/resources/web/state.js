'use strict';
const $=id=>document.getElementById(id), all=s=>[...document.querySelectorAll(s)], fmt=n=>n.toLocaleString('en-US'), clamp=(a,l,h)=>Math.max(l,Math.min(h,a));
const paths={loop:'M3 12a7 7 0 0 1 7-7h10m-4-4 4 4-4 4M21 12a7 7 0 0 1-7 7H4m4-4-4 4 4 4',sun:'M17 12a5 5 0 1 1-10 0 5 5 0 1 1 10 0M12 1v3m0 16v3M1 12h3m16 0h3M4 4l2 2m12 12 2 2M4 20l2-2M18 6l2-2',skip:'M5 5l10 7-10 7ZM19 5v14',reset:'M3 11a9 9 0 1 1 2 7M3 4v7h7',settings:'M3 7h6m4 0h8M3 17h12m4 0h2M13 7a2 2 0 1 1-4 0 2 2 0 1 1 4 0M19 17a2 2 0 1 1-4 0 2 2 0 1 1 4 0',pointer:'M4 3l16 8-7 2-2 7zM14 14l6 6',map:'M3 5l6-2 6 3 6-2v15l-6 2-6-3-6 2ZM9 3v15m6-12v15',plus:'M5 12h14M12 5v14',minus:'M5 12h14',focus:'M8 4H4v4m12-4h4v4M4 16v4h4m8 0h4v-4M15 12a3 3 0 1 1-6 0 3 3 0 1 1 6 0',layers:'M2 7l10-5 10 5-10 5zM2 12l10 5 10-5M2 17l10 5 10-5',coin:'M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M12 7l4 5-4 5-4-5Z',pulse:'M2 12h5l3-9 4 18 3-9h5',x:'M5 5l14 14M5 19 19 5',warn:'M12 3 2 21h20ZM12 10v4m0 3v.2',check:'M4 12l5 5L20 6',play:'M7 4l12 8-12 8Z',pause:'M8 5v14M16 5v14',arrow:'M4 12h16m-6-6 6 6-6 6'};
function icon(k){return '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="'+(k==='pause'?3.5:1.8)+'" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="'+paths[k]+'"/></svg>'}
all('[data-i]').forEach(el=>el.outerHTML='<span class="group '+el.className+'">'+icon(el.dataset.i)+'</span>');
const mint='#64ffca', W=61,H=40,canvas=$('map'),ctx=canvas.getContext('2d');
const cam={x:0,z:0,zoom:1};
let cw,ch,unit,hover,drag,dirty=true;
let game,lands=[],plots=[],selected,mode='new',center={x:0,z:0},radius=5;
let quote,busy=true,alarm,filter='all';
const current=()=>plots.find(p=>p.id===selected);

function applyState(data){
 game=data;
 const colors={Mika:'#ffb160',Kuro:'#c19aff',Sora:'#77c8ff',Rin:'#bc9aff',Yuki:'#66d7ff',Nao:'#ff8d73'};
 let index=0;
 lands=data.lands.map(p=>({
   ...p,col:p.mine?mint:colors[p.owner],
   label:p.mine?'我的 #'+String(++index).padStart(2,'0'):p.owner
 }));
 plots=lands.filter(p=>p.mine);
 selected=data.territoryId||plots.find(p=>p.id===selected)?.id||plots[0]?.id;
 renderCoreChip();
 dirty=true;
}

// 每次伺服器回應都更新：全自動的每個階段、每筆出價與結算都是核心重算的結果。
function renderCoreChip(){
 const text=`核心 v${game.revision} · 事件 ${game.events.length} · 沙盒 ${game.id.slice(0,8)}`;
 all('.coreChip').forEach(el=>el.textContent=text);
}
