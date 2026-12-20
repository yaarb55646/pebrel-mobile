// A Pi-owned shared entrance. Only loopback workers are registered; every hop uses
// the existing TLS identity and bearer secret. No detached process or new pairing.
import {mkdir,readdir,readFile,writeFile,rename,unlink} from 'node:fs/promises';
import {join} from 'node:path';
import {randomUUID} from 'node:crypto';
import {request} from 'node:https';
import {checkServerIdentity} from 'node:tls';
import {startReader,readerInvitation} from './server.mjs';

function alive(pid) {
  try {process.kill(pid,0);return true;} catch(error) {return error.code==='EPERM';}
}

export async function startSharedReader(config,owner,{electionMs=3000}={}) {
  const directory=join(config.directory,'workers');
  await mkdir(directory,{recursive:true,mode:0o700});
  // Crashed processes cannot unregister. Prune before registering, so repeated
  // restarts do not exhaust the bounded routing inventory.
  for (const name of (await readdir(directory)).filter(f=>/^[a-f0-9-]{36}\.json$/.test(f)).slice(0,4096)) {
    try {
      const previous=JSON.parse(await readFile(join(directory,name),'utf8'));
      if (Number.isInteger(previous.pid) && previous.pid>0 && !alive(previous.pid)) await unlink(join(directory,name));
    } catch { /* An incomplete/unreadable registration is never routed. */ }
  }
  const live=owner();
  if (!live) throw Error('conversation_ended');
  const session=live.context.sessionManager.getSessionId();
  const worker=await startReader({...config,address:'127.0.0.1',port:0},owner);
  const id=randomUUID(),file=join(directory,id+'.json'),temp=file+'.tmp';
  const record={version:1,id,pid:process.pid,pane:live.pane,session,port:worker.port};
  try {await writeFile(temp,JSON.stringify(record),{mode:0o600});await rename(temp,file);}
  catch(error) {await worker.close();throw error;}
  let front,closed=false,election;
  const calls=new Set();
  async function route(req,res,url,reply) {
    try {
      const pane=url.searchParams.get('pane'),session=url.searchParams.get('session');
      if (!/^\d{1,20}$/.test(pane??'') || !session || session.length>256) return reply(res,400,{error:'invalid_params'});
      const files=(await readdir(directory)).filter(f=>/^[a-f0-9-]{36}\.json$/.test(f));
      if (files.length>128) return reply(res,503,{error:'conversation_unavailable'});
      const matches=[];
      for (const name of files) {
        let r;
        try {
          const text=await readFile(join(directory,name),'utf8');
          if (text.length>2048) continue;
          r=JSON.parse(text);
        } catch {continue;}
        if (r.version!==1 || !Number.isInteger(r.pid) || r.pid<1 || !Number.isInteger(r.port) || r.port<1024 || r.port>65535) continue;
        if (!alive(r.pid)) {await unlink(join(directory,name)).catch(()=>{});continue;}
        if (r.pane===pane && r.session===session) matches.push(r);
      }
      // Ambiguous registration never falls back to a focused or arbitrary session.
      if (matches.length!==1) return reply(res,409,{error:matches.length?'conversation_identity_changed':'conversation_ended'});
      const chunks=[];let bytes=0;
      for await (const chunk of req) {
        bytes+=chunk.length;
        if (bytes>48*1024) return reply(res,413,{error:'pi_reader_limit'});
        chunks.push(chunk);
      }
      if (closed) return reply(res,503,{error:'conversation_unavailable'});
      await new Promise(resolve=>{
        let ended=false;
        const finish=(status,body)=>{
          if (ended) return;
          ended=true;calls.delete(call);
          if (!res.destroyed) reply(res,status,body);
          resolve();
        };
        const call=request({host:'127.0.0.1',port:matches[0].port,path:req.url,method:req.method,
          ca:config.cert,checkServerIdentity:(_host,cert)=>checkServerIdentity(config.address,cert),
          agent:false,headers:{Authorization:`Bearer ${config.token}`,
            ...(req.headers['content-type']?{'Content-Type':req.headers['content-type']}:{}),
            ...(req.headers.origin?{Origin:req.headers.origin}:{})}},response=>{
          const parts=[];let size=0;
          response.on('data',chunk=>{size+=chunk.length;if(size>1024*1024)call.destroy(Error('limit'));else parts.push(chunk);});
          response.on('error',()=>finish(503,{error:'conversation_unavailable'}));
          response.on('end',()=>{
            try {finish(response.statusCode,JSON.parse(Buffer.concat(parts).toString('utf8')));}
            catch {finish(503,{error:'conversation_unavailable'});}
          });
        });
        calls.add(call);
        call.setTimeout(10000,()=>call.destroy(Error('timeout')));
        call.on('error',()=>finish(503,{error:req.method==='POST'?'delivery_unknown':'conversation_unavailable'}));
        res.once('close',()=>{if(!ended)call.destroy(Error('client closed'));});
        call.end(Buffer.concat(chunks));
      });
    } catch {if(!res.headersSent&&!res.destroyed)reply(res,503,{error:'conversation_unavailable'});}
  }
  async function elect() {
    if (closed || front) return;
    try {
      const next=await startReader(config,()=>null,route);
      if (closed) await next.close();else front=next;
    } catch(error) {if(error.code!=='EADDRINUSE')throw error;}
  }
  try {await elect();} catch(error) {await unlink(file).catch(()=>{});await worker.close();throw error;}
  const timer=setInterval(()=>{
    if (!election && !front && !closed) {
      election=elect().catch(()=>{}).finally(()=>{election=undefined;});
    }
  },electionMs);
  timer.unref();
  return {invitation:readerInvitation(config),close:async()=>{
    if(closed)return;closed=true;clearInterval(timer);
    await election;
    for(const call of calls)call.destroy(Error('closed'));
    await unlink(file).catch(()=>{});
    if(front)await front.close();
    await worker.close();
  }};
}
