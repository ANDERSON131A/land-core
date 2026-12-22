function resize(){
 const b=canvas.getBoundingClientRect(),dpr=Math.min(2,devicePixelRatio||1);
 cw=b.width;ch=b.height;canvas.width=Math.round(cw*dpr);canvas.height=Math.round(ch*dpr);ctx.setTransform(dpr,0,0,dpr,0,0);dirty=true
}
function fitCam(){
 unit=Math.max(cw/(W*2+1),ch/(H*2+1),Math.min(cw/76,ch/46)*cam.zoom);
 if(document.body.classList.contains('auctionTV'))unit=Math.max(unit,Math.min(cw/27,ch/23));
 const dx=Math.max(0,W+.5-cw/(2*unit)),dz=Math.max(0,H+.5-ch/(2*unit));cam.x=clamp(cam.x,-dx,dx);cam.z=clamp(cam.z,-dz,dz);
 $('zoom').textContent=Math.round(cam.zoom*100)+'%';
 const at=hover||((mode==='new')?center:current());$('coords').textContent='X '+at.x+'　Z '+at.z
}
const X=x=>cw/2+(x-cam.x)*unit,Y=z=>ch/2+(z-cam.z)*unit;
function coords(e){let b=canvas.getBoundingClientRect();return {x:Math.round((e.clientX-b.left-cw/2)/unit+cam.x),z:Math.round((e.clientY-b.top-ch/2)/unit+cam.z)}}
function draw(t){
 fitCam();const g=ctx;g.imageSmoothingEnabled=false;
 g.drawImage(terrain,X(-W-.5),Y(-H-.5),terrain.width*unit/T,terrain.height*unit/T);
 g.fillStyle='#0d251e24';g.fillRect(0,0,cw,ch);
 g.beginPath();for(let x=-W;x<=W;x++){g.moveTo(X(x-.5),0);g.lineTo(X(x-.5),ch)}
 for(let z=-H;z<=H;z++){g.moveTo(0,Y(z-.5));g.lineTo(cw,Y(z-.5))}
 g.lineWidth=.65;g.strokeStyle=unit>7?'#14281837':'#14281820';g.stroke();
 function square(b,col,preview=false){
 const x=X(b.x-.5),y=Y(b.z-.5),s=unit*b.w;
 if(preview){g.fillStyle=col+'13';g.fillRect(x,y,s,s)}
 g.lineWidth=4;g.strokeStyle='#0a1c2280';g.strokeRect(x,y,s,s);
 g.strokeStyle=col;g.lineWidth=preview?2.25:2.5;if(preview)g.setLineDash([8,5]);g.strokeRect(x,y,s,s);g.setLineDash([]);
 if(preview)for(let i of [0,s])for(let j of [0,s]){g.fillStyle='#122923';g.fillRect(x+i-5,y+j-5,10,10);g.fillStyle=col;g.fillRect(x+i-4,y+j-4,8,8)}
 }
 function hatch(r,yes=false){
 let x=X(r.x-.5),y=Y(r.z-.5),w=unit*r.w,h=unit*r.h;
 g.save();g.beginPath();g.rect(x,y,w,h);g.clip();g.fillStyle=yes?'#efb62e7d':'#c31e32b8';g.fillRect(x,y,w,h);
 g.strokeStyle=yes?'#ffe482':'#ff9c89';g.lineWidth=2.3;g.beginPath();for(let i=0;i<=w+h;i+=9){g.moveTo(x+i,y);g.lineTo(x+i-h,y+h)}g.stroke();g.strokeStyle=yes?'#ffdfa0':'#ff9585';g.lineWidth=3;g.strokeRect(x,y,w,h);g.restore()
 }
 function ownHatch(r){
 let x=X(r.x-.5),y=Y(r.z-.5),w=unit*r.w,h=unit*r.h;
 g.save();g.beginPath();g.rect(x,y,w,h);g.clip();g.fillStyle='#2b6f6fa6';g.fillRect(x,y,w,h);
 g.strokeStyle='#9fe8e0';g.lineWidth=2.3;g.beginPath();for(let i=0;i<=w+h;i+=9){g.moveTo(x+i,y);g.lineTo(x+i-h,y+h)}g.stroke();g.strokeStyle='#c8f5ef';g.lineWidth=3;g.strokeRect(x,y,w,h);g.restore()
 }
 function tag(x,y,txt,col,off){
 let fs=cw<540?10:12;g.font='bold '+fs+'px system-ui,sans-serif';g.textBaseline='middle';let w=g.measureText(txt).width+30,h=fs+12;
 g.beginPath();g.roundRect(x-w/2,y-h/2,w,h,6);g.fillStyle='#111a20f2';g.fill();g.lineWidth=1.2;g.strokeStyle=col;g.stroke();
 g.fillStyle=off?'#a0aaaf':col;g.beginPath();g.arc(x-w/2+11,y,3.3,0,Math.PI*2);g.fill();g.fillStyle='#fff';g.fillText(txt,x-w/2+20,y+.4)
 }
 function avatar(x,y,col){
 let k=clamp(Math.round(unit*.18),1,3);g.save();g.translate(Math.round(x),Math.round(y));g.scale(k,k);
 function r(x,y,w,h,c){g.fillStyle=c;g.fillRect(x,y,w,h)}
 r(-5,0,10,2,'#13231372');r(-3,-4,6,5,'#1d2c37');r(-4,-7,8,5,'#283736');r(-3,-6,6,4,col);r(-4,-5,1,2,'#ffbf86');r(3,-5,1,2,'#ffbf86');r(-4,-13,8,7,'#30261f');r(-3,-11,6,4,'#ffcd98');r(-2,-10,1,1,'#26354c');r(1,-10,1,1,'#26354c');r(-3,-13,6,1,'#77503b');g.restore()
 }
 for(const p of lands){
   g.fillStyle=p.col+'42';g.strokeStyle=p.col;g.lineWidth=2.5;
   g.beginPath();
   for(const r of p.owned)g.rect(X(r.x-.5),Y(r.z-.5),unit*r.w,unit*r.h);
   g.fill();square(p.target,p.col);
   for(const r of p.frozen)hatch(r);
 }
 if(quote?.quoteId){
   square(quote.target,'#ffffff',true);
   for(const r of quote.conflicts)hatch(r);
   for(const r of quote.ownRects||[])ownHatch(r);
 if(mode==='new'){let x=X(center.x),y=Y(center.z);g.fillStyle='#fff';g.fillRect(x-8,y-1,16,2);g.fillRect(x-1,y-8,2,16)}
 }
 for(const c of game?.cases||[]){
   for(const r of c.requested){
     if(c.state==='ACTIVE'||c.state==='CARETAKER')hatch(r,true);
     else if(c.incoming&&c.actions.length){
       g.save();g.beginPath();
       const x=X(r.x-.5),y=Y(r.z-.5),w=unit*r.w,h=unit*r.h;
       g.rect(x,y,w,h);g.clip();g.fillStyle='#225e94bb';g.fillRect(x,y,w,h);
       g.strokeStyle='#7ce6ff';g.lineWidth=2;g.beginPath();
       for(let u=-h;u<=w;u+=8){g.moveTo(x+u,y);g.lineTo(x+u+h,y+h)}g.stroke();g.restore();
     }
   }
 }
 for(const p of lands){
   const off=p.presence==='OFFLINE';
   if(!off)avatar(X(p.x+1.2),Y(p.z+1.4),p.col);
   tag(X(p.x),Math.max(Y(p.z-p.r-.5),Math.min(76,Y(p.z))),p.label+(off?' · 離線':''),p.col,off);
 }
 for(const lot of game?.auctions||[]){
   const tv=document.body.classList.contains('auctionTV');
   if(tv){g.fillStyle='#07171399';g.fillRect(0,0,cw,ch)}
   for(const [i,row] of lot.rows.entries()){
     const revealed=!tv||!lot.settledAt||i<game.stage-11;
     for(const r of row.scope){
       const x=X(r.x-.5),y=Y(r.z-.5),w=unit*r.w,h=unit*r.h;
       g.fillStyle=revealed?bidderColor(row.actor):'#3f5056';
       g.fillRect(x,y,w,h);
       g.strokeStyle='#10242177';g.lineWidth=1;
       for(let dx=0;dx<r.w;dx++)for(let dz=0;dz<r.h;dz++)g.strokeRect(x+dx*unit,y+dz*unit,unit,unit);
     }
     if(tv&&revealed&&row.scope.length){
       const r=row.scope[0],side=i%2?1:-1;
       tag(X(r.x)+side*Math.min(cw*.28,unit*5),Math.max(65,Y(r.z)),`${bidderName(row.actor)} · ${row.won} 格`,bidderColor(row.actor),false);
     }
   }
   if(tv)for(const r of lot.region){
     g.strokeStyle='#fff';g.lineWidth=2;g.setLineDash(lot.settledAt?[]:[7,4]);
     g.strokeRect(X(r.x-.5),Y(r.z-.5),unit*r.w,unit*r.h);g.setLineDash([]);
   }
 }
 if(hover&&!drag){g.lineWidth=1.5;g.strokeStyle='#ffffffda';g.strokeRect(X(hover.x-.5),Y(hover.z-.5),unit,unit)}
 dirty=false
}
function locate(b){cam.x=b.x;cam.z=b.z;hover=null;dirty=true}
function changeZoom(v,e){
 let old=unit,pos=e?coords(e):null;
 cam.zoom=clamp(Math.round(v*100)/100,.65,4);fitCam();
 if(pos){cam.x+=(pos.x-cam.x)*(1-old/unit);cam.z+=(pos.z-cam.z)*(1-old/unit)}
 dirty=true
}
canvas.onpointerdown=e=>{if(e.button!==0||drag)return;canvas.setPointerCapture(e.pointerId);drag={id:e.pointerId,a:e.clientX,b:e.clientY,x:cam.x,z:cam.z,moved:false}};
canvas.onpointermove=e=>{
 if(drag&&drag.id===e.pointerId){
 let dx=e.clientX-drag.a,dz=e.clientY-drag.b;if(Math.abs(dx)+Math.abs(dz)>4)drag.moved=true;
 if(drag.moved){cam.x=drag.x-dx/unit;cam.z=drag.z-dz/unit;fitCam()}}
 hover=coords(e);dirty=true
};
canvas.onpointerup=e=>{
 if(!drag||drag.id!==e.pointerId)return;
 let moved=drag.moved;drag=null;dirty=true;if(moved)return;
 if(busy||demo)return;
 const at=coords(e);
 const plot=plots.find(p=>p.owned.some(r=>at.x>=r.x&&at.z>=r.z&&at.x<r.x+r.w&&at.z<r.z+r.h));
 if(plot){
   selected=plot.id;
   const incoming=game.cases.find(c=>c.incoming&&c.actions.length&&c.requested.some(r=>
     at.x>=r.x&&at.z>=r.z&&at.x<r.x+r.w&&at.z<r.z+r.h));
   setMode(incoming?'manage':'expand');return;
 }
 center=at;setMode('new',true);
};
canvas.onpointercancel=()=>{drag=null;dirty=true};canvas.onpointerleave=()=>{hover=null;dirty=true};
canvas.onwheel=e=>{e.preventDefault();changeZoom(cam.zoom*(e.deltaY<0?1.15:1/1.15),e)};
$('out').onclick=()=>changeZoom(cam.zoom/1.25);$('in').onclick=()=>changeZoom(cam.zoom*1.25);
$('focus').onclick=()=>{cam.zoom=1;locate(mode==='new'?center:current())};
