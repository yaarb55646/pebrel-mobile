// Exercises the installed rpiv TUI component through the actual HTTPS reader, without a model request.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import { cpSync, mkdtempSync, writeFileSync, readFileSync, mkdirSync } from 'node:fs';
import { resolve, join } from 'node:path';
import { EventEmitter } from 'node:events';
import { request } from 'node:https';
import { randomUUID } from 'node:crypto';
import { installBridge } from './install-question-bridge.mjs';
import { initInteractions, attachInteractions, answerQuestion } from './interactions.mjs';
import { loadConfig, startReader } from './server.mjs';

test('official rpiv native questionnaire accepts a pinned HTTPS custom answer', {timeout:20000}, async () => {
  const base = process.env.PI_READER_TEST_PACKAGE;
  const agent = process.env.PI_READER_TEST_AGENT;
  assert.ok(base && agent, 'set installed Pi package and agent directory');
  const root = mkdtempSync(resolve('tmp/pi-question-native-'));
  const relative = 'npm/node_modules/@juicesharp/rpiv-ask-user-question';
  const plugin = join(root, relative);
  cpSync(join(agent, relative), plugin, {recursive:true});
  // The installed package may already carry our owned patch; the installer supports that case.
  assert.match(installBridge(root), /installed/);
  assert.match(installBridge(root), /installed/);
  const { createJiti } = createRequire(join(base, 'package.json'))('jiti');
  const packages = join(agent, 'npm/node_modules');
  const installed = createRequire(join(base,'package.json'));
  const jiti = createJiti(import.meta.url, {moduleCache:false, alias:{
    '@earendil-works/pi-coding-agent':join(base, 'dist/index.js'),
    '@earendil-works/pi-tui':join(base, 'node_modules/@earendil-works/pi-tui/dist/index.js'),
    '@juicesharp/rpiv-config':join(packages, '@juicesharp/rpiv-config/index.ts'),
    'typebox/value':installed.resolve('typebox/value'),
    'typebox':installed.resolve('typebox'),
  }});
  const mod = await jiti.import(join(plugin, 'ask-user-question.ts'));
  const bus = new EventEmitter(); let tool;
  const pi = {registerTool(t) { tool=t; }, on() {}, events:{
    emit:(name,data)=>bus.emit(name,data),
    on:(name,fn)=>{bus.on(name,fn);return ()=>bus.off(name,fn);},
  }};
  mod.registerAskUserQuestionTool(pi);
  const official = await jiti.import(join(root,'extensions/pebrel-question-bridge.ts'));
  const sessionHooks=[];
  official.default({...pi,on:(name,fn)=>{if(name==='session_start')sessionHooks.push(fn);}});
  const context = {cwd:root, hasUI:true, mode:'interactive', sessionManager:{getSessionId:()=> 's', getBranch:()=>[]},
    ui:{onTerminalInput:()=>()=>{}, custom:async(factory, options)=>new Promise((done,reject)=>{
      try {
        const component = factory({requestRender(){}, terminal:{rows:40,columns:100}},
          {fg:(_c,s)=>s,bg:(_c,s)=>s,bold:s=>s}, {getKeys:()=>[],matches:()=>false}, done);
        assert.equal(typeof component.handleInput, 'function');
        options.onHandle?.({setHidden(){}});
      } catch(error) { reject(error); }
    })}};
  const live = {pane:'42',generation:'g',state:'running',context};
  for (const fn of sessionHooks) await fn({},context);
  initInteractions(live);attachInteractions(pi,()=>live);
  live.actions = body=>answerQuestion(pi,live,body);
  const config=loadConfig(process.env.PI_READER_TEST_CONFIG);
  const service=await startReader(config,()=>live);
  const http=(path,body)=>new Promise((resolve,reject)=>{
    const req=request({hostname:config.address,port:config.port,ca:config.cert,
      method:body?'POST':'GET', path:path+'?pane=42&session=s&generation=g',
      headers:{Authorization:`Bearer ${config.token}`,'Content-Type':'application/json'}},res=>{
      let data='';res.on('data',d=>data+=d);res.on('end',()=>resolve({status:res.statusCode,body:JSON.parse(data)}));
    });req.on('error',reject);req.end(body?JSON.stringify(body):undefined);
  });
  try {
    const opened = new Promise(resolve=>bus.once('pebrel:question:open',resolve));
    const completion = tool.execute('call',{questions:[{header:'Testing',question:'How should we verify?',
      options:[{label:'Unit',description:'Unit tests'},{label:'Device',description:'Device tests'}]}]},
      new AbortController().signal,()=>{},context);
    await opened;
    const page=await http('/v1/conversation');
    assert.equal(page.body.state,'waiting_input');
    const body={id:randomUUID(),action:'answer',question_id:page.body.question.id,
      answers:[{questionIndex:0,kind:'custom',answer:'离线测试\n保留输入草稿'}]};
    const response=await http('/v1/actions',body);
    assert.equal(response.status,200);assert.equal(response.body.delivery,'answered');
    const result=await completion;
    assert.equal(result.details.answers[0].kind,'custom');
    assert.equal(result.details.answers[0].answer,body.answers[0].answer);
    assert.equal(result.details.cancelled,false);
    assert.equal((await http('/v1/actions',body)).status,200); // lost-response retry, no second callback
    assert.equal((await http('/v1/actions',{...body,id:randomUUID()})).body.error,'prompt_changed');
    assert.equal((await http('/v1/conversation')).body.question,null);
  } finally { await service.close(); }
  const target=join(root,'extensions/pebrel-question-bridge.ts');
  writeFileSync(target, readFileSync(target,'utf8')+'\n// local edit\n');
  assert.throws(()=>installBridge(root), /Locally modified/);
});
