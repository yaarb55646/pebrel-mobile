import { test } from 'node:test';
import assert from 'node:assert/strict';
import { request } from 'node:https';
import { readFileSync } from 'node:fs';
import { resolve as pathResolve } from 'node:path';
import { project } from './projection.mjs';
import { loadConfig, startReader } from './server.mjs';

const message = (id, value) => ({type:'message',id,message:value});
test('text, thinking and tools keep identities and failure results', () => {
  const entries = [
    message('system',{role:'system',content:'not user content'}),
    message('user',{role:'user',content:'中文🙂'}),
    message('assistant',{role:'assistant',content:[{type:'thinking',thinking:'reported thought'},
      {type:'text',text:'answer'},{type:'toolCall',id:'call',name:'read',arguments:{path:'missing'}}]}),
    message('result',{role:'toolResult',toolCallId:'call',toolName:'read',content:[{type:'text',text:'missing file'}],isError:true}),
  ];
  const page = project({getBranch:()=>entries});
  assert.deepEqual(page.messages.map(x=>x.role),['user','thinking','assistant','tool']);
  assert.equal(page.messages.at(-1).detail,'missing file');
  assert.equal(page.messages.at(-1).error,true);
  assert.equal(page.messages.at(-1).complete,true);
  assert.ok(page.messages.every(x=>Number.isInteger(x.position)));
});
test('pagination, repeated text and UTF-8 remain bounded', () => {
  const entries = Array.from({length:190},(_,i)=>message(String(i),{role:'user',content:'repeat'}));
  const manager = {getBranch:()=>entries};
  const recent = project(manager), older = project(manager,recent.before);
  assert.equal(recent.messages.length,160); assert.equal(older.messages.length,30);
  assert.equal(new Set([...older.messages,...recent.messages].map(x=>x.id)).size,190);
  assert.throws(()=>project(manager,191),/conversation_changed/);
  const page = project({getBranch:()=>[message('long',{role:'user',content:'🙂中'.repeat(30000)})]});
  assert.ok(page.messages[0].truncated);
  assert.ok(Buffer.byteLength(page.messages[0].text)<=48*1024);
  assert.ok(!page.messages[0].text.includes('\uFFFD'));
});
test('final metadata distinguishes intermediate text and keeps all final text blocks', () => {
  const entries = [
    message('middle',{role:'assistant',stopReason:'toolUse',content:[{type:'thinking',thinking:'before'},
      {type:'text',text:'Intermediate explanation'},{type:'toolCall',id:'c',name:'ls',arguments:{}}]}),
    message('end',{role:'assistant',stopReason:'stop',content:[{type:'thinking',thinking:'after'},
      {type:'text',text:'Final first block'},{type:'text',text:'Final second block'}]}),
  ];
  const page=project({getBranch:()=>entries});
  const texts=page.messages.filter(m=>m.role==='assistant');
  assert.deepEqual(texts.map(m=>m.final_reply),[false,true,true]);
  assert.deepEqual(texts.map(m=>m.source),['middle','end','end']);
  assert.deepEqual(page.messages.map(m=>m.role),['thinking','assistant','tool','thinking','assistant','assistant']);
});
test('HTTPS authenticates, binds session/pane/generation and exposes no mutation endpoint', async () => {
  const directory = process.env.PI_READER_TEST_CONFIG;
  assert.ok(directory, 'prepare isolated test certificate with setup.ps1 -ConfigureOnly');
  const config = loadConfig(pathResolve(directory));
  let owner = {pane:'42',generation:'branch-a',state:'idle',context:{cwd:'/fixture',sessionManager:{
    getSessionId:()=> 'session-a', getBranch:()=>[message('u',{role:'user',content:'question'})]}}};
  const service = await startReader(config,()=>owner);
  const get = (query, auth=config.token, method='GET') => new Promise((resolve,reject)=> {
    const call = request({hostname:config.address,port:config.port,path:'/v1/conversation?'+query,
      method,ca:readFileSync(pathResolve(directory,'cert.pem')),headers:{Authorization:`Bearer ${auth}`}},r=> {
      let text='';r.on('data',d=>text+=d);r.on('end',()=>resolve({status:r.statusCode,value:JSON.parse(text)}));
    });call.on('error',reject);call.end();
  });
  try {
    assert.equal((await get('pane=42&session=session-a','wrong')).status,401);
    assert.equal((await get('pane=41&session=session-a')).status,409);
    assert.equal((await get('pane=42&session=other')).status,409);
    assert.equal((await get('pane=42&session=session-a',config.token,'POST')).status,405);
    const valid = await get('pane=42&session=session-a');
    assert.equal(valid.value.messages[0].text,'question');
    assert.equal(valid.value.protocol,'pebrel.pi.reader');
    assert.equal((await get('pane=42&session=session-a&before=-1')).status,400);
    owner.generation = 'branch-b';
    assert.equal((await get('pane=42&session=session-a&generation=branch-a')).status,409);
    owner = null;
    assert.equal((await get('pane=42&session=session-a')).value.error,'conversation_ended');
    assert.ok(service.invitation.startsWith('pebrel-pi:'));
  } finally { await service.close(); }
  await assert.rejects(()=>get('pane=42&session=session-a'));
});
