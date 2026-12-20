// Generate a pixel-art atlas once, independently of the simulation clock.
const terrain=document.createElement('canvas'),T=10;
terrain.width=(2*W+1)*T;terrain.height=(2*H+1)*T;
function paint(){
const g=terrain.getContext('2d');let k=7182;
const rng=()=>((k=Math.imul(k,1664525)+1013904223>>>0)/4294967296),pick=a=>a[Math.floor(rng()*a.length)];
function R(x,y,w,h,c){g.fillStyle=c;g.fillRect(Math.round(x),Math.round(y),w,h)}
function dot(x,y,c){R(x,y,2,2,c)}
const grass=['#7faa50','#81ad50','#7ba64c','#83ae54','#86b054'],deep=['#6c9a4a','#699749','#719c4c','#6a984b'],water=['#3c96ae','#409cb7','#3993ae','#3996b3'],path=['#d7b76b','#d9b870','#cfac61','#cfa962'];
function river(z){return Math.round(-38+10*Math.sin(z*.096+1.3)+.34*z)}
function road(x){return Math.round(4+3*Math.sin(x*.175)+.06*x)}
function type(x,z){
 let d=Math.abs(x-river(z)),s=3+Math.round(Math.cos(z*.33));
 if(d<s)return 0;if(d===s)return 1;if(d===s+1)return 2;
 if(Math.abs(z-road(x))<=1||Math.abs(x-17-Math.round(2*Math.cos(.21*z)))<=1&&z>0||Math.abs(x+23-Math.round(Math.sin(z*.26)))<=1&&z<4)return 3;
 return 4
}
function tile(x,z){
 const t=type(x,z),u=x*T,v=z*T,f=Math.sin(x/5)+Math.sin(z/4)+Math.cos((x-z)/6);
 let c=pick([water,['#63b5bb','#57acb6'],['#e0c97d','#e4ce87'],path,f<-.15?deep:grass][t]);
 R(u,v,T,T,c);
 for(let i=0;i<4;i++){let a=u+Math.floor(rng()*5)*2,b=v+Math.floor(rng()*5)*2;R(a,b,rng()>.84?4:2,2,rng()>.5?'#fff8c613':'#15372412')}
 if(t<2&&rng()>.68)R(u+2,v+4,6,1,'#bdecea78');
 if(t===4&&rng()>.73){R(u+2,v+4,2,3,'#3f723951');R(u+5,v+3,2,4,'#4772376e');R(u+4,v+2,2,2,'#bae35e88')}
 if(t===4&&rng()>.958){dot(u+5,v+5,'#587938');dot(u+5,v+3,pick(['#f7d458','#ffecad','#fff8dc','#e9885b']))}
}
function tree(x,y,s){
 g.save();g.translate(Math.round(x),Math.round(y));g.scale(s,s);
 R(-8,-2,19,7,'#20382155');R(-4,5,12,2,'#213e2255');R(-2,-6,5,9,'#553e28');R(-2,-3,2,5,'#886239');
 let p=pick([['#1e5136','#27673b','#418348','#6b9e40','#8fb74a'],['#1c4b36','#23633c','#30794b','#459348','#66ab4c'],['#244f2e','#346932','#51883a','#78a83b','#a3bf4a']]);
 const tiers=[[-5,1,11],[-9,-2,19],[-11,-5,23],[-9,-9,19],[-7,-12,15],[-9,-13,19],[-7,-16,15],[-5,-19,11],[-3,-22,7],[-1,-25,3]];
 tiers.forEach(([a,b,w],i)=>{R(a,b,w,3,p[0]);R(a,b,w-2,2,p[1]);R(a+1,b,Math.ceil(.6*w),2,p[i>5?3:2]);if(i>1)R(a+1,b,Math.ceil(w*.26),1,p[4]);if(i%2&&w>5)R(0,b+1,3,2,p[2])});
 g.restore()
}
function house(x,z,roof){
 g.save();g.translate(x*T,z*T);
 R(-23,-9,52,31,'#22351f55');R(-21,-3,43,23,'#5e4029');R(-18,-4,37,22,'#edc784');R(-15,5,8,8,'#734832');R(-14,6,6,5,'#a5deed');R(8,5,8,8,'#694533');R(9,6,6,5,'#95cfea');R(-4,5,9,15,'#614431');R(-3,6,5,13,'#926440');R(-6,20,14,3,'#bc9356');
 R(-23,-21,47,24,'#4d3529');R(-25,-2,51,4,'#4f3930');
 for(let i=0;i<6;i++){R(-23,-22+i*4,47,3,roof[i%2]);R(-23,-19+i*4,47,1,roof[2]);for(let j=0;j<5;j++)R(-21+j*9+i%2*3,-22+i*4,1,3,'#613a3155')}
 R(-25,-24,51,3,roof[3]);R(10,-30,7,11,'#645749');R(9,-31,9,3,'#aca096');g.restore()
}
function farm(x,z,w,h){
 x*=T;z*=T;R(x-2,z-2,w+4,h+4,'#7d6236');R(x,z,w,h,'#9f753b');
 for(let i=1;i<w-1;i+=5){R(x+i,z,3,h,i%20===11?'#519aa3':'#daad39');if(i%20!==11)for(let j=0;j<h;j+=4)R(x+i,z+j,3,2,pick(['#ebd253','#e7b944','#f3dc68']))}
 for(let i=-2;i<=w;i+=10)for(let j of [-2,h-2]){R(x+i,z+j,4,5,'#6e4929');R(x+i,z+j,4,2,'#d5aa60')}
}
g.translate(W*T+5,H*T+5);
g.save();g.translate(-5,-5);
for(let z=-H;z<=H;z++)for(let x=-W;x<=W;x++)tile(x,z);g.restore();
for(let x=-W;x<=W;x++)if(type(x,road(x))<3){let z=road(x);R(x*T-5,z*T-15,10,30,'#664c38');for(let i=-5;i<5;i+=5)R(x*T+i,z*T-14,4,28,'#b58b56');for(let j of [-15,13]){R(x*T-5,z*T+j,10,3,'#6b4c31');R(x*T-4,z*T+j,4,2,'#ebba6c')}}
const villages=[[0,0],[18,-1],[-24,-10],[-21,14]];
for(let z=-H;z<=H;z++)for(let x=-W;x<=W;x++){
 if(type(x,z)!==4||villages.some(([a,b])=>Math.abs(x-a)<6&&Math.abs(z-b)<5)||Math.abs(x)<9&&Math.abs(z)<7)continue;
 let f=Math.sin(x*.33)+Math.cos(z*.38)+.6*Math.cos((x-z)*.55)+Math.sin((z+x)*.25);
 if(rng()<(f>1?.54:f>.3?.21:.034))tree(x*10+rng()*5,z*10, pick([.68,.8,.92,1,1.15]));
 else if(rng()<.018){R(x*10,z*10,9,6,'#57634c');R(x*10,z*10-2,8,6,'#8f9985');R(x*10,z*10-2,6,2,'#c1c3a6')}
}
farm(20,-6,43,32);farm(-29,-10,42,23);farm(-18,15,39,35);farm(30,12,55,34);farm(5,-18,48,32);
house(-1,0,['#a64e30','#c26939','#80391f','#e9884f']);house(17,-1,['#c84c2c','#db6434','#97321e','#fa9049']);house(-24,-10,['#675484','#856698','#564674','#ac90bf']);house(-20,13,['#526b83','#6084a0','#354965','#8faec5']);
}
paint();
