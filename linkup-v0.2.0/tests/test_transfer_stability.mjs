import test from 'node:test';
import assert from 'node:assert/strict';
import {createServer} from 'node:http';
import {once} from 'node:events';
import {Drive, YandexDrive, Supabase} from '../ui/cloud.js';
import * as state from '../ui/transfer-state.js';
import {receiveFile,withinTransfer} from '../ui/transfer-io.js';

const id='11111111-1111-4111-8111-111111111111';
const account='33333333-3333-4333-8333-333333333333';
const row={id,user_id:account,kind:'file',deleted_at:'2026-12-02T00:00:00Z',drive_id:'owned-file'};
const json=(data,status=200)=>new Response(JSON.stringify(data),{status});

test('attachment deletion checks the app-folder match before issuing a DELETE', async t=>{
    let deleted=false;
    t.mock.method(globalThis,'fetch',async(url,options)=>{
        if(options.method==='DELETE'){deleted=true;return new Response(null,{status:204});}
        assert.equal(new URL(url).searchParams.get('spaces'),'appDataFolder');
        return json({files:[{id:'owned-file'}]});
    });
    const disk=new Drive('fixture');await disk.connect('synthetic');
    await assert.rejects(disk.removeAttachment(id,'unrelated-file'),/идентификатор/i);
    assert.equal(deleted,false);
    assert.equal(await disk.removeAttachment(id,'owned-file'),true);
    assert.equal(deleted,true);
});

test('Yandex does not acknowledge asynchronous deletion before the file disappears',async t=>{
    let exists=true, deletes=0;
    t.mock.method(globalThis,'fetch',async(url,options)=>{
        assert.equal(new URL(url).searchParams.get('path'),'app:/'+id);
        if(options.method==='DELETE'){deletes++;return new Response(null,{status:202});}
        return exists?json({type:'file'}):new Response(null,{status:404});
    });
    const disk=new YandexDrive('fixture');await disk.connect('synthetic');
    assert.equal(await disk.removeAttachment(id,'yd:'+id),false);
    assert.equal(deletes,1);
    exists=false;
    assert.equal(await disk.removeAttachment(id,'yd:'+id),true);
    assert.equal(deletes,1);
});

test('cleanup selection survives restart and never selects a different account or provider',()=>{
    let random=19873;
    const choice=()=>((random=(Math.imul(random,1664525)+1013904223)>>>0)>>>24)&1;
    for(let i=0;i<256;i++){
        const sameOwner=choice(), tombstone=choice(), isFile=choice(), complete=choice(), yandex=choice();
        const entry={...row,user_id:sameOwner?account:'another',deleted_at:tombstone?row.deleted_at:null,
            storage_deleted_at:complete?row.deleted_at:null,kind:isFile?'file':'text',drive_id:yandex?'yd:'+id:'owned-file'};
        const expected=Boolean(sameOwner&&tombstone&&isFile&&!complete&&!yandex);
        assert.equal(state.needsAttachmentCleanup(JSON.parse(JSON.stringify(entry)),account,'google'),expected);
    }
});

test('storage cleanup is conditional on the original authenticated tombstone',async t=>{
    let request;
    t.mock.method(globalThis,'fetch',async(url,{method,headers,body})=>{
        request={query:new URL(url).searchParams,method,headers,body:JSON.parse(body)};
        return new Response(null,{status:204});
    });
    const client=new Supabase('https://example.test','public',
        {user:{id:account},access_token:'fixture',expires_at:Date.now()/1000+900},()=>{});
    await client.cleanup(id);
    assert.equal(request.query.get('user_id'),'eq.'+account);
    assert.equal(request.query.get('deleted_at'),'not.is.null');
    assert.equal(request.query.get('storage_deleted_at'),'is.null');
    assert.equal(request.method,'PATCH');
});

test('streamed download distinguishes missing headers, a stalled body, and total duration',async t=>{
    t.mock.method(globalThis,'fetch',async(url,options)=>{
        if(url.includes('no-headers')){
            return new Promise((_,reject)=>options.signal.addEventListener('abort',()=>reject(Error('aborted')),{once:true}));
        }
        let count=0;
        return new Response(new ReadableStream({
            async pull(controller){
                await new Promise(resolve=>setTimeout(resolve,url.includes('stall')&&count===1?150:12));
                if(options.signal.aborted)return;
                if(++count===7)controller.close();else controller.enqueue(Uint8Array.of(count));
            }
        }));
    });
    const disk=new Drive('fixture');await disk.connect('synthetic');
    disk.transferTimeouts={connect:40,idle:45,total:250};
    const bytes=[];
    await disk.download('steady',chunk=>bytes.push(...chunk));
    assert.deepEqual(bytes,[1,2,3,4,5,6]);
    await assert.rejects(disk.download('no-headers',()=>{}),{phase:'connect'});
    await assert.rejects(disk.download('stall',()=>{}),{phase:'idle'});
    disk.transferTimeouts.total=48;
    await assert.rejects(disk.download('steady',()=>{}),{phase:'total'});
});

test('Drive resumes from the confirmed byte range after a lost response and keeps the reserved ID',async t=>{
    const location='https://www.googleapis.com/upload/test-session';
    const ranges=[];
    t.mock.method(globalThis,'fetch',async(url,options)=>{
        const endpoint=new URL(url);
        if(endpoint.pathname.endsWith('/generateIds'))return json({ids:['reserved-id']});
        if(endpoint.searchParams.has('spaces'))return json({files:[]});
        if(endpoint.pathname.endsWith('/reserved-id'))return new Response(null,{status:404});
        if(endpoint.searchParams.has('uploadType')){
            assert.equal(JSON.parse(options.body).id,'reserved-id');
            return new Response(null,{headers:{Location:location}});
        }
        assert.equal(url,location);
        ranges.push(options.headers['Content-Range']);
        if(ranges.length===1)return new Response(null,{status:503});
        if(ranges.length===2)return new Response(null,{status:308,headers:{Range:'bytes=0-262143'}});
        assert.equal(options.body.size,5);
        return json({id:'reserved-id'});
    });
    const drive=new Drive('fixture');await drive.connect('fixture');
    const blob=new Blob([new Uint8Array(262149)]);
    assert.equal(await drive.upload(blob,{id,uploadId:await drive.reserveId()},()=>{}),'reserved-id');
    assert.deepEqual(ranges,['bytes 0-262148/262149','bytes */262149','bytes 262144-262148/262149']);
});

test('a provisional attachment is retried after temporary absence and isolated from an unrelated scoped file',async t=>{
    let file, deleted=0;
    t.mock.method(globalThis,'fetch',async(url,{method})=>{
        if(new URL(url).searchParams.has('spaces'))return json({files:file?[file]:[]});
        if(method==='DELETE'){deleted++;file=null;return new Response(null,{status:204});}
        return new Response(null,{status:404});
    });
    const disk=new Drive('fixture');disk.scopeHash='owner-scope';await disk.connect('fixture');
    const {expected,provisional}=state.attachmentCleanupTarget('pending:google:reserved-id');
    assert.equal(await disk.removeAttachment(id,expected,provisional),false);
    file={id:'reserved-id',appProperties:{linkup_scope:'other-scope'}};
    await assert.rejects(disk.removeAttachment(id,expected,provisional),/идентификатор/i);
    assert.equal(deleted,0);
    file={id:'reserved-id',appProperties:{linkup_scope:'owner-scope'}};
    assert.equal(await disk.removeAttachment(id,expected,provisional),true);
    assert.equal(deleted,1);
    assert.equal(await disk.removeAttachment(id,expected),true);
});

test('revoking access during lookup stops deletion, then the original disk can retry', async t=>{
    let release, started, deleteCalls=0;
    const lookup=new Promise(resolve=>{started=resolve;});
    t.mock.method(globalThis,'fetch',async(url,options)=>{
        if(options.method==='DELETE'){deleteCalls++;return new Response(null,{status:204});}
        if(!release){
            return new Promise(resolve=>{release=resolve;started();});
        }
        return json({files:[{id:'owned-file'}]});
    });
    const disk=new Drive('fixture');await disk.connect('fixture');
    const queued=disk.removeAttachment(id,'owned-file');
    await lookup;
    disk.disconnect();
    await assert.rejects(queued,/отменён|закрыто/);
    release(json({files:[{id:'owned-file'}]}));
    await assert.rejects(disk.removeAttachment(id,'owned-file'));
    assert.equal(deleteCalls,0);
    const original=new Drive('fixture');await original.connect('fixture');
    assert.equal(await original.removeAttachment(id,'owned-file'),true);
    assert.equal(deleteCalls,1);
});

test('local hide only schedules cleanup for an attachment that may already have reached the disk',()=>{
    const draft={id,scope:'project:account',kind:'file',state:'new',uploadProvider:null};
    const timestamp='2026-12-02T00:00:00Z';
    assert.equal(state.deleteLocally(draft,false,timestamp).abandonedUpload,undefined);
    assert.equal(state.deleteLocally({...draft,uploadProvider:'google'},false,timestamp).abandonedUpload,true);
    assert.equal(state.deleteLocally({...draft,state:'synced',uploadProvider:'google'},false,timestamp).abandonedUpload,undefined);
});

test('real socket streams bytes and closes an interrupted request without passing all bytes to the sink',
    {timeout: 6000},async()=>{
    let closedEarly;
    const disconnected=new Promise(resolve=>{closedEarly=resolve;});
    const server=createServer((request,response)=>{
        response.writeHead(200,{'Content-Type':'application/octet-stream'});
        response.flushHeaders();
        response.write(Buffer.from([0,5]));
        if(request.url==='/stop'){
            response.once('close',()=>closedEarly(!response.writableEnded));
            return;
        }
        setTimeout(()=>response.end(Buffer.from([89,255])),50);
    });
    try{
        server.listen(0,'127.0.0.1');
        await once(server,'listening');
        const base='http://127.0.0.1:'+server.address().port;
        const lifetime=new AbortController(), caller=new AbortController();
        const limits={connect:1500,idle:1500,total:3000};
        const read=(route,sink,signal)=>withinTransfer(lifetime.signal,limits,async transfer=>{
            const response=await fetch(base+route,{signal:transfer.signal});
            await receiveFile(response,transfer,sink);
        },signal);
        const complete=[];
        await read('/ok',chunk=>{complete.push(...chunk);});
        assert.deepEqual(complete,[0,5,89,255]);
        const beforeAbort=[];
        await assert.rejects(read('/stop',chunk=>{beforeAbort.push(...chunk);caller.abort();},caller.signal),/отменена/);
        assert.deepEqual(beforeAbort,[0,5]);
        assert.equal(await disconnected,true);
        assert.equal(lifetime.signal.aborted,false);
    }finally{
        server.closeAllConnections();
        server.close();
    }
});

test('browser Drive upload observes actual byte progress before the chunk is acknowledged',async t=>{
    const location='https://www.googleapis.com/upload/test-session';
    let sent, rawHeaders;
    class BrowserRequest {
        upload={};
        open(method,url){assert.equal(method,'PUT');assert.equal(url,location);}
        setRequestHeader(name,value){(rawHeaders??={})[name]=value;}
        send(blob){
            sent=blob.size;
            this.timer=setInterval(()=>{
                this.loaded=(this.loaded??0)+1;
                this.upload.onprogress({loaded:this.loaded});
                if(this.loaded===7){
                    clearInterval(this.timer);
                    this.upload.onload();
                    this.status=201;
                    this.responseText='{"id":"stored"}';
                    this.responseURL=location;
                    this.onload();
                }
            },12);
        }
        getResponseHeader(){return null;}
        abort(){clearInterval(this.timer);this.onabort();}
    }
    const original=globalThis.XMLHttpRequest;
    globalThis.XMLHttpRequest=BrowserRequest;
    t.after(()=>{globalThis.XMLHttpRequest=original;});
    t.mock.method(globalThis,'fetch',async url=>{
        if(new URL(url).searchParams.has('spaces'))return json({files:[]});
        if(new URL(url).searchParams.has('uploadType'))return new Response(null,{headers:{Location:location}});
        throw Error('Expected the browser progress stream for the chunk');
    });
    const disk=new Drive('fixture');await disk.connect('fixture');
    disk.transferTimeouts={connect:250,idle:45,total:350};
    const progress=[];
    assert.equal(await disk.upload(new Blob(['tooling']),{id},n=>progress.push(n)),'stored');
    assert.equal(sent,7);
    assert.equal(rawHeaders.Authorization,'Bearer fixture');
    assert.equal(rawHeaders['Content-Range'],'bytes 0-6/7');
    assert.ok(progress.some(value=>value>0&&value<100));
});
