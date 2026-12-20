import { test } from 'node:test';
import assert from 'node:assert/strict';
import { request } from 'node:https';
import { randomUUID } from 'node:crypto';
import { loadConfig, startReader } from './server.mjs';

test('authenticated actions are bounded, session-bound and deduplicated', async () => {
  const config=loadConfig(process.env.PI_READER_TEST_CONFIG);
  const calls=[];
  let live={pane:'42',generation:'g',state:'running',context:{cwd:'fixture',sessionManager:{getSessionId:()=> 's',getBranch:()=>[]}},
    actions:body=>{calls.push(body);return {delivery:body.action==='stop'?'stopped':'queued'};}};
  const server=await startReader(config,()=>live);
  const send=(body,options={})=>new Promise((resolve,reject)=>{
    const req=request({hostname:config.address,port:config.port,path:'/v1/actions?pane=42&session=s&generation='+(options.generation??'g'),
      method:'POST',ca:config.cert,headers:{Authorization:`Bearer ${options.token??config.token}`,'Content-Type':'application/json; charset=utf-8',...options.headers}},res=>{
      let data='';res.on('data',d=>data+=d);res.on('end',()=>resolve({status:res.statusCode,body:JSON.parse(data)}));
    });req.on('error',reject);req.end(JSON.stringify(body));
  });
  try {
    const body={id:randomUUID(),action:'send',text:'Review the current function and explain the error handling.'};
    assert.equal((await send(body,{token:'wrong'})).status,401);
    assert.equal((await send(body,{generation:'old'})).status,409);
    assert.equal((await send(body,{headers:{Origin:'https://example.com'}})).status,400);
    assert.equal(calls.length,0);
    const results=await Promise.all([send(body),send(body)]);
    assert.ok(results.every(r=>r.status===200&&r.body.delivery==='queued'));assert.equal(calls.length,1);
    assert.equal((await send({...body,text:'Changed'})).status,409);assert.equal(calls.length,1);
    assert.equal((await send({id:randomUUID(),action:'send',text:'中'.repeat(4000)})).status,400);
    assert.equal((await send({id:randomUUID(),action:'stop'})).body.delivery,'stopped');assert.equal(calls.length,2);
    const duringReplacement = await new Promise((resolve,reject)=>{
      const req=request({hostname:config.address,port:config.port,path:'/v1/actions?pane=42&session=s&generation=g',
        method:'POST',ca:config.cert,headers:{Authorization:`Bearer ${config.token}`,'Content-Type':'application/json'}},res=>{
        let data='';res.on('data',d=>data+=d);res.on('end',()=>resolve({status:res.statusCode,body:JSON.parse(data)}));
      });req.on('error',reject);req.write('{');
      setTimeout(()=>{ live.generation='replacement';req.end(JSON.stringify({...body,id:randomUUID()}).slice(1)); },25);
    });
    assert.equal(duringReplacement.status,409);assert.equal(calls.length,2);
    live.generation='next';
    assert.equal((await send(body)).status,409);
    live=null;assert.equal((await send(body)).status,409);
  } finally {await server.close();}
});
