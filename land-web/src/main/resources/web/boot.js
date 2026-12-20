'use strict';
async function start(scenario){
 const old=game?.id;
 busy=true;
 for(const control of all('button:not(#close),select,input'))control.disabled=true;
 selectionVersion++;
 try{
   const data=await createGame(scenario);
   applyState(data);
   sessionStorage.setItem('landcore.sandbox',JSON.stringify({id:data.id}));
   playing=false;
   timer=0;
   speed=1;
   filter='all';
   cam.zoom=1;
   for(const control of all('button,select,input'))control.disabled=false;
   busy=false;
   renderFeed();
   setMode(scenario==='invite'||data.bargaining?'manage':plots.length?'expand':'new');
   if(location.hash==='#tv')beginTour('full');
   if(old)removeGame(old).catch(()=>toast('舊沙盒未能關閉'));
 }catch(e){
   busy=false;
   toast(e.message);
   for(const control of all('button,select,input'))control.disabled=false;
   if(!game){
     busy=true;
     for(const control of all('button:not(#close):not(#reset),select,input'))control.disabled=true;
   }
   if(game)render();
 }
}
new ResizeObserver(resize).observe(canvas);
let previousTime=performance.now();
function frame(t){
 tick(Math.min(.25,(t-previousTime)/1000));
 previousTime=t;
 if(dirty)draw(t);
 requestAnimationFrame(frame);
}
resize();
requestAnimationFrame(frame);
// 手動沙盒 ID 保存在 sessionStorage：重新整理或重開分頁時重連讀回現況；
// 查無沙盒（服務重啟過）才建立新的。「重置」按鈕走 start() 刪除重建。
async function resume(){
 const saved=sessionStorage.getItem('landcore.sandbox');
 if(!saved)return false;
 let id;
 try{id=JSON.parse(saved).id}catch(e){sessionStorage.removeItem('landcore.sandbox');return false}
 try{
   const data=await readGame(id);
   if(data.program!=='manual')throw new Error('transient sandbox');
   busy=true;
   for(const control of all('button:not(#close),select,input'))control.disabled=true;
   selectionVersion++;
   applyState(data);
   for(const control of all('button,select,input'))control.disabled=false;
   busy=false;
   renderFeed();
   setMode(plots.length?'expand':'new');
   if(location.hash==='#tv')beginTour('full');
   return true;
 }catch(e){
   sessionStorage.removeItem('landcore.sandbox');
   return false;
 }
}
resume().then(restored=>{if(!restored)start('east')});
