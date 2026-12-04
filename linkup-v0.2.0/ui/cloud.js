import {receiveFile, transferLimits, uploadWithProgress, withinTransfer} from './transfer-io.js';

export class CloudError extends Error{constructor(message,status=0){super(message);this.status=status;}}
async function checked(response){
 if(!response.ok)throw new CloudError(`HTTP ${response.status}`,response.status);
 return response;
}

export function assertPublicKey(key){
 key=key.trim();
 if(/^sb_secret_/i.test(key))throw new Error('Используйте только publishable или anon ключ Supabase');
 const parts=key.split('.');
 if(parts.length===3){
  let claims;
  try{claims=JSON.parse(atob(parts[1].replace(/-/g,'+').replace(/_/g,'/')));}
  catch{throw new Error('Некорректный ключ Supabase');}
  if(claims?.role!=='anon')throw new Error('Используйте только publishable или anon ключ Supabase');
 }
}

function https(url){
 const parsed=new URL(url);
 if(parsed.protocol!=='https:'||parsed.username||parsed.password)throw new Error('Требуется HTTPS');
 return parsed;
}

function secureFetch(url, options={}, googleResume=false){
 const endpoint=https(url);
 // Google uses the redirect status 308 for an incomplete upload even without Location.
 // The native shells' CSP enforces HTTPS on redirects as well.
 return fetch(url,{...options,redirect:googleResume&&endpoint.origin==='https://www.googleapis.com'?'follow':'error'});
}
// Keep disconnect, caller cancellation and the deadline active until the body is read.
async function requestWithin(url, options, lifetime, consume, timeout, googleResume=false){
 const {signal:caller,...request}=options;
 const controller=new AbortController();
 const sources=[...new Set([lifetime,caller].filter(Boolean))];
 let cause;
 const abort=error=>{if(!controller.signal.aborted){cause=error;controller.abort();}};
 const stop=()=>abort(new Error('Подключение закрыто или запрос отменён'));
 if(sources.some(signal=>signal.aborted))stop();
 if(controller.signal.aborted)throw cause;
 for(const signal of sources)signal.addEventListener('abort',stop,{once:true});
 let rejectAbort;
 const stopped=new Promise((_,reject)=>{rejectAbort=()=>reject(cause);});
 controller.signal.addEventListener('abort',rejectAbort,{once:true});
 const timer=setTimeout(()=>abort(new CloudError('Сервер не ответил вовремя',408)),timeout);
 try{
  return await Promise.race([secureFetch(url,{...request,signal:controller.signal},googleResume).then(consume),stopped]);
 }finally{
  clearTimeout(timer);
  controller.signal.removeEventListener('abort',rejectAbort);
  for(const signal of sources)signal.removeEventListener('abort',stop);
 }
}
const responseJson=async response=>(await checked(response)).json();
const checkOnly=async response=>{
 await checked(response);
 // Header-only operations have no reason to retain a response body.
 response.body?.cancel().catch(()=>{});
 return response;
};
const validSession=s=>typeof s?.user?.id==='string'&&s.user.id.length>0
 &&typeof s.access_token==='string'&&s.access_token.length>0
 &&typeof s.refresh_token==='string'&&s.refresh_token.length>0;
export class Supabase{
 constructor(url,key,session,onSession){const endpoint=https(url);assertPublicKey(key);
 if(endpoint.pathname!=='/'||endpoint.search||endpoint.hash)throw new Error('Некорректный адрес проекта');
 this.cancellation=new AbortController();this.requestTimeout=30000;this.url=endpoint.origin;this.key=key;this.session=session;this.onSession=onSession;this.ws=null;this.timer=null;this.seq=0;}
 async auth(path,body,signal){
  return requestWithin(`${this.url}/auth/v1/${path}`,{signal,method:'POST',
   headers:{apikey:this.key,'Content-Type':'application/json'},body:JSON.stringify(body)},
   this.cancellation.signal,responseJson,this.requestTimeout);
 }
 setSession(s){if(this.cancellation.signal.aborted)throw new Error('Подключение закрыто');this.session=s?{...s,expires_at:s.expires_at||Math.floor(Date.now()/1000)+(s.expires_in||3600)}:null;this.onSession(this.session);}
 async login(email,password,signal){
  const session=await this.auth('token?grant_type=password',{email,password},signal);
  if(!validSession(session))throw new CloudError('Некорректная сессия Supabase',502);
  this.setSession(session);
  return session.user;
 }
 async token(){
  if(!this.session)throw new CloudError('Войдите в Supabase',401);
  if(this.session.expires_at>Date.now()/1000+60)return this.session.access_token;
  if(!this.refreshing){
   const original=this.session;
   this.refreshing=this.auth('token?grant_type=refresh_token',{refresh_token:original.refresh_token}).then(session=>{
    if(!validSession(session)||session.user.id!==original.user.id||this.session!==original){
     throw new CloudError('Supabase вернул другую сессию',502);
    }
    this.setSession(session);
    if(this.ws?.readyState===1)this.send('realtime:linkup','access_token',{access_token:session.access_token});
    return session.access_token;
   }).finally(()=>this.refreshing=null);
  }
  return this.refreshing;
 }
 async request(path,opts={},consume=checkOnly){
  const token=await this.token();
  return requestWithin(`${this.url}/rest/v1/${path}`,{...opts,headers:{apikey:this.key,
   Authorization:`Bearer ${token}`,'Content-Type':'application/json',...opts.headers}},
   this.cancellation.signal,async response=>consume(await checked(response)),this.requestTimeout);
 }
 async list(){
  const rows=[];
  const seen=new Set();
  let cursor='';
  for(;;){
   const next=cursor?'&id=gt.'+encodeURIComponent(cursor):'';
   const batch=await this.request('linkup_items?select=*&order=id.asc&limit=500'+next,{},responseJson);
   if(!Array.isArray(batch)||batch.length>500)throw new CloudError('Некорректный список Transfer',502);
   for(const row of batch){
    const id=row?.id;
    if(id==null||seen.has(id))throw new CloudError('Повтор страницы Transfer',502);
    seen.add(id);
    rows.push(row);
   }
   if(batch.length<500)return rows;
   cursor=String(batch[batch.length-1].id);
  }
 }
 async insert(row){await this.request('linkup_items?on_conflict=id',{method:'POST',headers:{Prefer:'resolution=ignore-duplicates,return=minimal'},body:JSON.stringify(row)});}
 ownerItem(id){
  return 'linkup_items?'+new URLSearchParams({id:'eq.'+id,user_id:'eq.'+this.session.user.id});
 }
 async tombstone(id){await this.request(this.ownerItem(id)+'&deleted_at=is.null',{method:'PATCH',body:JSON.stringify({deleted_at:new Date().toISOString(),text_content:null})});}
 async cleanup(id){await this.request(this.ownerItem(id)+'&deleted_at=not.is.null&storage_deleted_at=is.null',{method:'PATCH',body:JSON.stringify({storage_deleted_at:new Date().toISOString()})});}
 send(topic,event,payload){if(this.ws?.readyState===1){const ref=String(++this.seq);this.ws.send(JSON.stringify({topic,event,payload,ref}));return ref;}}
 async subscribe(onChange,onState){this.close();const generation=this.generation;try{const token=await this.token();if(this.generation!==generation)return;const u=new URL(this.url);u.protocol='wss:';u.pathname='/realtime/v1/websocket';u.search=new URLSearchParams({apikey:this.key,vsn:'1.0.0'});const ws=this.ws=new WebSocket(u);ws.onopen=()=>{if(this.ws!==ws)return;const join=this.send('realtime:linkup','phx_join',{config:{broadcast:{self:false},presence:{key:''},postgres_changes:[{event:'*',schema:'public',table:'linkup_items',filter:`user_id=eq.${this.session.user.id}`}]},access_token:token});this.joinRef=join;this.timer=setInterval(()=>this.send('phoenix','heartbeat',{}),25000);};ws.onmessage=e=>{if(this.ws!==ws)return;try{const m=JSON.parse(e.data);if(m.event==='postgres_changes')onChange();if(m.event==='phx_reply'&&m.ref===this.joinRef){onState(m.payload?.status==='ok');onChange();}if(m.event==='phx_error'||m.event==='phx_close')ws.close();}catch{}};ws.onclose=()=>{if(this.ws!==ws)return;clearInterval(this.timer);this.ws=null;onState(false);};ws.onerror=()=>ws.close();}catch{onState(false);}}
 disconnect(){this.cancellation.abort();this.close();}
 close(){this.generation=(this.generation||0)+1;clearInterval(this.timer);if(this.ws){const ws=this.ws;this.ws=null;ws.close();}}
}
const UUID=/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/i;
const validDriveId=id=>typeof id==='string' && /^[a-zA-Z0-9_-]+$/.test(id);
const driveFiles='https://www.googleapis.com/drive/v3/files';
const driveUpload='https://www.googleapis.com/upload/drive/v3/files';
const mismatch=()=>new Error('Идентификатор файла не совпадает с записью облака');

async function digest(value){
 const buffer=await crypto.subtle.digest('SHA-256',new TextEncoder().encode(value));
 return Array.from(new Uint8Array(buffer),byte=>byte.toString(16).padStart(2,'0')).join('');
}

export async function bindDiskScope(disk,project,account){
 disk.scopeHash=await digest(JSON.stringify([project,account]));
}

export class Drive{
 constructor(clientId){
  this.cancellation=new AbortController();this.requestTimeout=30000;this.transferTimeouts=transferLimits();
  this.clientId=clientId;this.token=null;this.expiry=0;
 }
 get ready(){return Boolean(this.token&&this.expiry>Date.now()+30000);}
 disconnect(){this.cancellation.abort();this.token=null;}
 async connect(token){if(!this.clientId)throw Error('Укажите Google OAuth Client ID');if(!token)throw Error('Введите OAuth access token');this.token=token.trim();this.expiry=Date.now()+55*60000;}
 authHeaders(){
  if(!this.ready)throw new CloudError('Подключите Google Drive',401);
  return {Authorization:'Bearer '+this.token};
 }
 async request(url,opts={},consume=checkOnly){
  try{return await requestWithin(url,{...opts,headers:{...this.authHeaders(),...opts.headers}},
   this.cancellation.signal,async response=>consume(await checked(response)),this.requestTimeout);}
  catch(e){if(e.status===401)this.token=null;throw e;}
 }
 async find(id,signal){
  if(!UUID.test(id))throw new Error('Некорректный ID файла');
  const q=`trashed = false and appProperties has { key='linkup_id' and value='${id}' }`;
  const params=new URLSearchParams({spaces:'appDataFolder',q,fields:'files(id,appProperties),nextPageToken,incompleteSearch',pageSize:'2'});
  const data=await this.request(driveFiles+'?'+params,{signal},responseJson);
  if(!Array.isArray(data.files)||data.incompleteSearch||data.nextPageToken||data.files.length>1||
      (data.files.length&& !validDriveId(data.files[0]?.id)))throw mismatch();
  const fileScope=data.files[0]?.appProperties?.linkup_scope;
  if(fileScope&&fileScope!==this.scopeHash)throw mismatch();
  return data.files[0]?.id??null;
 }
 async reservedFile(id,itemId,signal){
  if(!validDriveId(id))throw mismatch();
  try{
   const params=new URLSearchParams({fields:'id,spaces,appProperties,trashed'});
   const file=await this.request(driveFiles+'/'+id+'?'+params,{signal},responseJson);
   if(file.id!==id||file.trashed||!file.spaces?.includes('appDataFolder')||
       file.appProperties?.linkup_id!==itemId||file.appProperties?.linkup_scope!==this.scopeHash)throw mismatch();
   return id;
  }catch(error){if(error.status===404)return null;throw error;}
 }
 async upload(file,item,update,signal){
  return withinTransfer(this.cancellation.signal,this.transferTimeouts,async transfer=>{
   const found=await this.find(item.id,transfer.signal);
   if(found)return found;
   if(item.uploadId&&await this.reservedFile(item.uploadId,item.id,transfer.signal))return item.uploadId;
   const appProperties={linkup_id:item.id};
   if(this.scopeHash)appProperties.linkup_scope=this.scopeHash;
   const meta={name:item.file_name,parents:['appDataFolder'],appProperties};
   if(item.uploadId)meta.id=item.uploadId;
   if(file.size===0){
    const boundary='linkup_'+crypto.randomUUID();
    const body=new Blob([`--${boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n${JSON.stringify(meta)}\r\n--${boundary}\r\nContent-Type: application/octet-stream\r\n\r\n`,file,`\r\n--${boundary}--`]);
    return this.request(driveUpload+'?uploadType=multipart&fields=id',{signal:transfer.signal,method:'POST',
     headers:{'Content-Type':`multipart/related; boundary=${boundary}`},body},responseJson).then(data=>{
     if(!validDriveId(data.id)||(item.uploadId&&data.id!==item.uploadId))throw mismatch();
     return data.id;
    });
   }
   const mime=item.mime_type||'application/octet-stream';
   const headers={'Content-Type':'application/json; charset=UTF-8','X-Upload-Content-Type':mime,'X-Upload-Content-Length':String(file.size)};
   const start=await this.request(driveUpload+'?uploadType=resumable&fields=id',
    {signal:transfer.signal,method:'POST',headers,body:JSON.stringify(meta)});
   const location=start.headers.get('Location');
   if(!location||https(location).origin!=='https://www.googleapis.com')throw Error('Drive не вернул доверенный адрес загрузки');
   transfer.progress();
   const chunk=8*1024*1024;
   const send=async (range,body,offset)=>{
    if(transfer.signal.aborted)throw new Error('Передача отменена');
    const headers={...this.authHeaders(),'Content-Type':mime,'Content-Range':range};
    const response=body&&typeof XMLHttpRequest==='function'
     ?await uploadWithProgress(location,body,transfer,{headers,update:loaded=>{
      update(Math.min(99,Math.floor((offset+loaded)/file.size*100)));
     }})
     :await secureFetch(location,{signal:transfer.signal,method:'PUT',headers,body},true);
    if(response.status===401)this.token=null;
    return response;
   };
   let offset=0, repeated=false;
   while(offset<file.size){
    const end=Math.min(offset+chunk,file.size);
    let response;
    try{
     response=await send(`bytes ${offset}-${end-1}/${file.size}`,file.slice(offset,end),offset);
     if(response.status>=500){response.body?.cancel().catch(()=>{});response=null;}
    }catch(error){if(!(error instanceof TypeError)||transfer.signal.aborted)throw error;}
    if(!response)response=await send(`bytes */${file.size}`);
    if(response.status===308){
     const match=/^bytes=0-(\d+)$/.exec(response.headers.get('Range')||'');
     const next=match?Number(match[1])+1:0;
     if(!Number.isSafeInteger(next)||next<offset||next>end||next>=file.size)throw Error('Drive не подтвердил загрузку');
     if(next===offset){
      if(repeated)throw Error('Drive не сохранил новый блок. Повторите синхронизацию');
      repeated=true;
      continue;
     }
     repeated=false;
     offset=next;
     transfer.progress();
     update(Math.floor(offset/file.size*100));
     continue;
    }
    const data=await responseJson(response);
    if(!validDriveId(data.id)||(item.uploadId&&data.id!==item.uploadId))throw mismatch();
    update(100);
    return data.id;
   }
   throw Error('Загрузка не завершена');
  },signal);
 }
 async reserveId(){
  const data=await this.request(driveFiles+'/generateIds?count=1&space=appDataFolder',{},responseJson);
  if(!Array.isArray(data.ids)||data.ids.length!==1||!validDriveId(data.ids[0]))throw mismatch();
  return data.ids[0];
 }
 async download(id,sink){
  if(!validDriveId(id))throw Error('Этот файл хранится на другом диске');
  try{
   return await withinTransfer(this.cancellation.signal,this.transferTimeouts,async transfer=>{
    const response=await secureFetch(driveFiles+'/'+id+'?alt=media',{signal:transfer.signal,headers:this.authHeaders()});
    return receiveFile(await checked(response),transfer,sink);
   });
  }catch(error){if(error.status===401)this.token=null;throw error;}
 }
 async remove(id){
  if(!validDriveId(id))throw Error('Некорректный ID файла');
  try{await this.request(driveFiles+'/'+id,{method:'DELETE'});}catch(e){if(e.status!==404)throw e;}
 }
 async removeAttachment(id,expected,provisional=false){
  const found=await this.find(id);
  if(!found){
   if(!expected)return false;
   // The app-folder index may lag the write. A provisional 404 cannot prove that a concurrent write failed.
   if(provisional){
    if(!await this.reservedFile(expected,id))return false;
    await this.remove(expected);
    return true;
   }
   if(!validDriveId(expected))throw mismatch();
   try{await this.request(driveFiles+'/'+expected+'?fields=id');}
   catch(error){if(error.status===404)return true;throw error;}
   throw mismatch();
  }
  if(expected&&found!==expected)throw mismatch();
  await this.remove(found);
  return true;
 }
}

export class YandexDrive {
 constructor(clientId){
  this.cancellation=new AbortController();this.requestTimeout=30000;this.transferTimeouts=transferLimits();
  this.clientId=clientId;this.token=null;
 }
 get ready(){return !!this.token;}
 disconnect(){this.cancellation.abort();this.token=null;}
 async connect(token){if(!this.clientId)throw Error('Укажите Client ID OAuth-приложения Яндекс');if(!token)throw Error('Введите OAuth access token');this.token=token.trim();}
 async api(path,opts={},consume=checkOnly){if(!this.ready)throw new CloudError('Подключите Яндекс Диск',401);try{return await requestWithin('https://cloud-api.yandex.net/v1/disk'+path,{...opts,headers:{Authorization:`OAuth ${this.token}`,...opts.headers}},this.cancellation.signal,async response=>consume(await checked(response)),this.requestTimeout);}catch(e){if(e.status===401)this.token=null;throw e;}}
 async identity(signal){const data=await this.api('',{signal},responseJson);if(!data.user?.uid)throw Error('Не удалось определить аккаунт Яндекс Диска');return 'yandex:'+this.clientId+':'+data.user.uid;}
 path(id){if(!UUID.test(id))throw Error('Некорректный ID файла');return 'app:/'+id;}
 async objectId(id){
  if(!UUID.test(id))throw mismatch();
  if(!this.scopeHash)return id;
  const hash=await digest(JSON.stringify([this.scopeHash,id]));
  return hash.slice(0,8)+'-'+hash.slice(8,12)+'-'+hash.slice(12,16)+'-'+hash.slice(16,20)+'-'+hash.slice(20,32);
 }
 async reserveId(id){return 'yd:'+await this.objectId(id);}
 async find(id,signal){
  try{
   const data=await this.api('/resources?'+new URLSearchParams({path:this.path(id),fields:'type'}),{signal},responseJson);
   if(data.type!=='file')throw mismatch();
   return 'yd:'+id;
  }catch(e){if(e.status===404)return null;throw e;}
 }
 async upload(file,item,update,signal){
  return withinTransfer(this.cancellation.signal,this.transferTimeouts,async transfer=>{
   const id=await this.objectId(item.id);
   if(item.legacyUpload&&id!==item.id){
    const legacy=await this.find(item.id,transfer.signal);
    if(legacy)return legacy;
   }
   const found=await this.find(id,transfer.signal);
   if(found)return found;
   const q=new URLSearchParams({path:this.path(id),overwrite:'false'});
   const data=await this.api('/resources/upload?'+q,{signal:transfer.signal},responseJson);
   const endpoint=https(data.href);
   if(endpoint.port||!/^uploader[a-z0-9-]*\.disk\.yandex\.net$/i.test(endpoint.hostname)){
    throw Error('Яндекс Диск не вернул доверенный адрес загрузки');
   }
   // The delegated binary endpoint gets no OAuth header.
   const response=typeof XMLHttpRequest==='function'
    ?await uploadWithProgress(endpoint.href,file,transfer,{update:loaded=>{
     update(Math.min(99,Math.floor(loaded/file.size*100)));
    }})
    :await secureFetch(endpoint.href,{method:'PUT',body:file,signal:transfer.signal});
   await checkOnly(response);
   update(100);
   return 'yd:'+id;
  },signal);
 }
 async download(id,sink){
  if(!id.startsWith('yd:'))throw Error('Этот файл хранится в Google Drive');
  return withinTransfer(this.cancellation.signal,this.transferTimeouts,async transfer=>{
   const q=new URLSearchParams({path:this.path(id.slice(3))});
   const data=await this.api('/resources/download?'+q,{signal:transfer.signal},responseJson);
   const response=await secureFetch(data.href,{signal:transfer.signal});
   return receiveFile(await checked(response),transfer,sink);
  });
 }
 async removeAttachment(id,expected,provisional=false){
  const scoped=await this.objectId(id);
  if(expected&&expected!=='yd:'+id&&expected!=='yd:'+scoped)throw mismatch();
  const object=expected?expected.slice(3):scoped;
  if(!await this.find(object))return Boolean(expected)&&!provisional;
  const q=new URLSearchParams({path:this.path(object),permanently:'true'});
  try{
   const response=await this.api('/resources?'+q,{method:'DELETE'});
   if(response.status===202)return !await this.find(object);
   return true;
  }catch(error){if(error.status===404)return true;throw error;}
 }
}
