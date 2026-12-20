// Runs the actual installed Pi loader offline; no model request is submitted.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { mkdtempSync, mkdirSync, writeFileSync, readFileSync, existsSync } from 'node:fs';
import { resolve, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { request } from 'node:https';
import { randomUUID } from 'node:crypto';
import { loadConfig } from './server.mjs';

for (const discovery of ['explicit', 'installed']) test(`real Pi ${discovery} extension switches sessions and releases port`, async () => {
  const cli = process.env.PI_READER_TEST_CLI;
  const configDir = process.env.PI_READER_TEST_CONFIG;
  assert.ok(cli && configDir, 'supply installed Pi CLI and isolated test config');
  mkdirSync(resolve('tmp'),{recursive:true});
  const root = mkdtempSync(resolve('tmp/pi-independent-'));
  const config = loadConfig(configDir), session = randomUUID(), fixture = join(root,'session.jsonl');
  const capture = join(root,'captured.json'), sink = join(root,'offline-input.ts');
  writeFileSync(sink, `import {writeFileSync} from 'node:fs'; export default function(pi) {
    pi.on('input', async (event) => { writeFileSync(${JSON.stringify(capture)},JSON.stringify(event)); return {action:'handled'}; });
  }`);
  const records = [{type:'session',version:3,id:session,timestamp:new Date().toISOString(),cwd:root},
    {type:'message',id:'a',parentId:null,message:{role:'user',content:'Explain the test function',timestamp:Date.now()}},
    {type:'message',id:'b',parentId:'a',message:{role:'assistant',content:[{type:'text',text:'Abandoned answer'}],timestamp:Date.now()}},
    {type:'message',id:'c',parentId:'a',message:{role:'assistant',content:[{type:'text',text:'Active branch answer'}],timestamp:Date.now()}}];
  writeFileSync(fixture,records.map(x=>JSON.stringify(x)).join('\n')+'\n');
  const extensionArgs = discovery === 'explicit'
    ? ['--no-extensions','-e',fileURLToPath(new URL('index.ts',import.meta.url))] : [];
  const agentDirectory = discovery === 'explicit' ? join(root,'isolated-config') : resolve(configDir,'..');
  const child = spawn(process.execPath,[cli,'--mode','rpc','--offline','--no-skills',
    '--no-mcp','--no-prompt-templates','--no-context-files','--no-themes','--no-tools',
    '--session',fixture,...extensionArgs,'-e',sink],
    {cwd:root,windowsHide:true,stdio:['pipe','pipe','pipe'],env:{...process.env,
      PI_CODING_AGENT_DIR:agentDirectory,PEBREL_PI_READER_DIR:configDir,PEBREL_PANE_ID:'42'}});
  const pending = new Map(); let output='',error='';
  child.stderr.on('data',d=>error+=d);
  child.stdout.on('data',d=> {
    output+=d;
    while(output.includes('\n')) {
      const at=output.indexOf('\n'),line=output.slice(0,at);output=output.slice(at+1);
      try { const value=JSON.parse(line);pending.get(value.id)?.(value); } catch {}
    }
  });
  const rpc = (type) => new Promise((resolve,reject)=> {
    const id=randomUUID(), timer=setTimeout(()=>{pending.delete(id);reject(Error('RPC timeout'));},10000);
    pending.set(id,value=>{clearTimeout(timer);pending.delete(id);resolve(value);});
    child.stdin.write(JSON.stringify({id,type})+'\n');
  });
  const get = (id) => new Promise((resolve,reject)=> {
    const call=request({hostname:config.address,port:config.port,
      path:'/v1/conversation?pane=42&session='+encodeURIComponent(id),
      ca:readFileSync(join(configDir,'cert.pem')),headers:{Authorization:`Bearer ${config.token}`}},res=> {
      let body='';res.on('data',d=>body+=d);res.on('end',()=>resolve({status:res.statusCode,value:JSON.parse(body)}));
    });call.on('error',reject);call.setTimeout(2000,()=>call.destroy(Error('timeout')));call.end();
  });
  try {
    let page;
    for(let i=0;i<100;i++) {
      if(child.exitCode!==null) throw Error('Pi startup failed: '+error.slice(-400));
      try { page=await get(session);break; } catch { await new Promise(r=>setTimeout(r,100)); }
    }
    assert.equal(page?.status,200);
    assert.deepEqual(page.value.messages.map(x=>x.text),['Explain the test function','Active branch answer']);
    const firstGeneration=page.value.generation;
    const input={id:randomUUID(),action:'send',text:'Review the function and explain how cancellation should release its resources.'};
    const receipt=await new Promise((resolve,reject)=>{
      const req=request({hostname:config.address,port:config.port,
        path:`/v1/actions?pane=42&session=${session}&generation=${firstGeneration}`,method:'POST',ca:config.cert,
        headers:{Authorization:`Bearer ${config.token}`,'Content-Type':'application/json'}},res=>{
        let data='';res.on('data',d=>data+=d);res.on('end',()=>resolve(JSON.parse(data)));
      });req.on('error',reject);req.end(JSON.stringify(input));
    });
    assert.equal(receipt.ok,true);
    for(let i=0;i<40&&!existsSync(capture);i++) await new Promise(r=>setTimeout(r,50));
    const captured=JSON.parse(readFileSync(capture,'utf8'));
    assert.equal(captured.text,input.text);assert.equal(captured.source,'extension');
    const switchResult=await rpc('new_session');assert.equal(switchResult.success,true);
    assert.equal((await get(session)).status,409);
    const state=await rpc('get_state');
    const next=await get(state.data.sessionId);
    assert.equal(next.status,200);assert.equal(next.value.messages.length,0);
    assert.notEqual(next.value.generation,firstGeneration);
  } finally {
    if(child.exitCode===null) { child.kill();await new Promise(resolve=>child.once('exit',resolve)); }
  }
  await assert.rejects(()=>get(session));
});
