'use strict';
async function api(path,body,method='POST'){
 const response=await fetch('/api/sandboxes'+path,{
   method,headers:{'Content-Type':'application/json'},body:JSON.stringify(body)
 });
 if(!response.ok)throw new Error(response.status===404?'沙盒已關閉，請重置。':'服務連線失敗，請重試。');
 return response.json();
}

const createGame=(scenario,program='manual',round=1)=>api('',{scenario,program,round});
const readGame=id=>api('/'+id,undefined,'GET');
const removeGame=id=>api('/'+id,undefined,'DELETE');
const preview=intent=>api('/'+game.id+'/preview',intent);
const confirmQuote=({quoteId,requestId})=>api('/'+game.id+'/commands',{quoteId,requestId});
const negotiate=(type,details)=>api('/'+game.id+'/commands',{type,...details,requestId:crypto.randomUUID()});
const advance=target=>api('/'+game.id+'/advance',target);
