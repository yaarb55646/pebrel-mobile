import {test} from 'node:test';
import assert from 'node:assert/strict';
import {request} from 'node:https';
import {mkdtemp} from 'node:fs/promises';
import {resolve} from 'node:path';
import {randomUUID} from 'node:crypto';
import {loadConfig} from './server.mjs';
import {startSharedReader} from './router.mjs';
import {spawn} from 'node:child_process';
import {once} from 'node:events';

test('three Pi sessions share pairing, isolate writes, reject stale targets and survive leader exit', {timeout:20000},async()=>{
  const config={...loadConfig(process.env.PI_READER_TEST_CONFIG),directory:await mkdtemp(resolve('tmp/pi-router-'))};
  const owners=[1,2,3].map(i=>({pane:String(i),generation:'g'+i,state:'idle',context:{cwd:'/project'+i,
    sessionManager:{getSessionId:()=>'s'+i,getBranch:()=>[{type:'message',id:'a',message:{role:'user',content:'Pane '+i}}]}}}));
  const received=[];
  owners.forEach((o,i)=>o.actions=body=>{received.push([i+1,body.text]);return {delivery:'sent'};});
  const services=[];
  const http=(pane,session,body,generation='g'+pane,token=config.token)=>new Promise((resolve,reject)=>{
    const req=request({host:config.address,port:config.port,ca:config.cert,method:body?'POST':'GET',
      path:`/v1/${body?'actions':'conversation'}?pane=${pane}&session=${session}&generation=${generation}`,
      headers:{Authorization:`Bearer ${token}`,'Content-Type':'application/json'}},res=>{
      let data='';res.on('data',c=>data+=c);res.on('end',()=>resolve({status:res.statusCode,body:JSON.parse(data)}));
    });req.on('error',reject);req.end(body?JSON.stringify(body):undefined);
  });
  try {
    for(let i=0;i<3;i++)services.push(await startSharedReader(config,()=>owners[i],{electionMs:50}));
    assert.equal(new Set(services.map(s=>s.invitation)).size,1);
    for(let i=1;i<=3;i++)assert.equal((await http(i,'s'+i)).body.messages[0].text,'Pane '+i);
    assert.equal((await http(2,'s1')).status,409);
    assert.equal((await http(2,'s2',null,'g2','wrong')).status,401);
    const action={id:randomUUID(),action:'send',text:'Only pane two'};
    assert.equal((await http(2,'s2',action)).body.ok,true);
    assert.equal((await http(2,'s2',action)).body.ok,true);
    assert.deepEqual(received,[[2,'Only pane two']]);
    owners[1].generation='new';
    assert.equal((await http(2,'s2',{...action,id:randomUUID()})).status,409);
    await services[0].close();
    let page;
    for(let i=0;i<40;i++){
      try{page=await http(3,'s3');if(page.status===200)break;}catch{}
      await new Promise(r=>setTimeout(r,50));
    }
    assert.equal(page?.body.messages[0].text,'Pane 3');
    assert.equal((await http(1,'s1')).status,409);
    assert.deepEqual(received,[[2,'Only pane two']]);
  } finally {for(const service of services)await service.close();}
});

test('separate Pi processes recover after entrance process termination', {timeout:20000},async()=>{
  const config=loadConfig(process.env.PI_READER_TEST_CONFIG);
  const directory=await mkdtemp(resolve('tmp/pi-router-process-'));
  const children=[];
  const script=`import {loadConfig} from ${JSON.stringify(new URL('./server.mjs',import.meta.url).href)};
    import {startSharedReader} from ${JSON.stringify(new URL('./router.mjs',import.meta.url).href)};
    const config={...loadConfig(process.env.PI_READER_TEST_CONFIG),directory:process.env.TEST_WORKERS};
    const pane=process.env.TEST_PANE;
    const live={pane,generation:'g',state:'idle',context:{cwd:'/',sessionManager:{getSessionId:()=>pane,getBranch:()=>[]}}};
    await startSharedReader(config,()=>live,{electionMs:100});console.log('ready');`;
  const get=()=>new Promise((resolve,reject)=>{
    const req=request({host:config.address,port:config.port,ca:config.cert,
      path:'/v1/conversation?pane=2&session=2',headers:{Authorization:'Bearer '+config.token}},res=>{
      let body='';res.on('data',c=>body+=c);res.on('end',()=>resolve({status:res.statusCode,body:JSON.parse(body)}));
    });req.setTimeout(1000,()=>req.destroy(Error('timeout')));req.on('error',reject);req.end();
  });
  try {
    for (const pane of ['1','2']) {
      const child=spawn(process.execPath,['--input-type=module','-e',script],{windowsHide:true,stdio:['ignore','pipe','pipe'],
        env:{...process.env,TEST_WORKERS:directory,TEST_PANE:pane}});
      children.push(child);
      let error='';child.stderr.on('data',chunk=>error+=chunk);
      await new Promise((resolve,reject)=>{
        const timer=setTimeout(()=>reject(Error('worker startup timeout '+error)),5000);
        child.stdout.once('data',()=>{clearTimeout(timer);resolve();});
        child.once('exit',()=>{clearTimeout(timer);reject(Error('worker exited '+error));});
      });
    }
    assert.equal((await get()).body.session,'2');
    const stopped=once(children[0],'exit');children[0].kill();await stopped;
    let response;
    for(let i=0;i<40;i++) {
      try {response=await get();if(response.status===200)break;} catch {}
      await new Promise(r=>setTimeout(r,100));
    }
    assert.equal(response?.body.session,'2');
  } finally {
    for(const child of children) if(child.exitCode===null && child.signalCode===null) {
      const exited=once(child,'exit');child.kill();await exited;
    }
  }
});
