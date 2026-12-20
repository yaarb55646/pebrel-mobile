import { test } from 'node:test';
import assert from 'node:assert/strict';
import { request } from 'node:https';
import { createHash, randomUUID } from 'node:crypto';
import { mkdtemp, writeFile, readFile, mkdir, link, readdir } from 'node:fs/promises';
import { join, resolve } from 'node:path';
import { loadConfig } from './server.mjs';
import { startSharedReader } from './router.mjs';

test('paired phones exchange small files at the shared Pi entrance without a conversation write', async () => {
  const directory = await mkdtemp(resolve('tmp/pi-files-'));
  const root = join(directory, 'transfer');
  const config = {...loadConfig(process.env.PI_READER_TEST_CONFIG), directory, filesRoot: root};
  const live = {pane:'1', generation:'a', context:{sessionManager:{getSessionId:()=>'one'}}};
  const reader = await startSharedReader(config, () => live);
  const bytes = Buffer.from([0, 1, 2, 255]);
  const digest = createHash('sha256').update(bytes).digest('hex');
  const call = (path, body, token=config.token, extra={}) => new Promise((accept, reject) => {
    const req = request({host:config.address, port:config.port, ca:config.cert,
      path:'/v1/files'+path, method:body ? 'POST':'GET', headers:{Authorization:'Bearer '+token,
        ...(body ? {'Content-Type':'application/octet-stream','Content-Length':body.length,'X-Content-SHA256':digest}:{}),
        ...extra}}, res => {
      const chunks=[];
      res.on('data', chunk=>chunks.push(chunk));
      res.on('end', ()=>accept({status:res.statusCode, bytes:Buffer.concat(chunks), headers:res.headers}));
    });
    req.on('error', reject);
    req.end(body);
  });
  try {
    assert.equal((await call('', undefined, 'wrong')).status, 401);
    assert.equal((await call('')).status, 200);
    const url = '?id='+randomUUID()+'&name='+encodeURIComponent('图片 1.png');
    assert.equal((await call(url,bytes,'wrong')).status,401);
    assert.equal((await call(url,bytes,config.token,{Origin:'https://other.invalid'})).status,403);
    assert.equal((await call(url,bytes,config.token,{'X-Content-SHA256':'0'.repeat(64)})).status,400);
    const upload = await call(url,bytes);
    assert.equal(upload.status,200);
    const result = JSON.parse(upload.bytes);
    assert.equal(result.sha256,digest);
    assert.ok(result.path.startsWith(join(root,'Inbox')));
    assert.deepEqual(await readFile(result.path),bytes);
    assert.equal((await call(url,bytes)).status,409);
    for (const name of ['../file.txt','C:\\bad.txt','CON.txt','bad.exe','note.txt:other']) {
      assert.equal((await call('?id='+randomUUID()+'&name='+encodeURIComponent(name),bytes)).status,400);
    }
    assert.equal((await call(url,bytes,config.token,{'Content-Length':10*1024*1024+1, Connection:'close'})).status,413);
    const path = join(root,'Outbox','demo.html');
    await writeFile(path,bytes);
    await mkdir(join(root,'Outbox','nested'));
    await link(result.path,join(root,'Outbox','hardlink.txt'));
    const list = JSON.parse((await call('')).bytes);
    assert.equal(list.files.length,1);
    assert.equal(list.files[0].name,'demo.html');
    const get = '?file='+list.files[0].id;
    const download = await call(get);
    assert.equal(download.status,200);
    assert.equal(download.headers['x-content-sha256'],digest);
    assert.deepEqual(download.bytes,bytes);
    await writeFile(path,'updated demo');
    assert.equal((await call(get)).status,409);
    assert.equal((await call('?file=..%2Fconfig.json')).status,400);
    assert.equal((await call('?path=secret.txt')).status,400);
    const block = list.chunkBytes;
    assert.equal(block,65536);
    const large = Buffer.alloc(block * 8 + 101, 42);
    const sha256 = createHash('sha256').update(large).digest('hex');
    const id = randomUUID();
    const send = (offset, part = large.subarray(offset,offset+block), hash = sha256, total = large.length) =>
      call(`?id=${id}&name=photo.jpg&total=${total}&offset=${offset}`,part,config.token,{'X-Content-SHA256':hash});
    assert.equal((await send(block)).status,409);
    assert.equal((await send(0,bytes)).status,400);
    assert.equal((await send(0,bytes,sha256,10*1024*1024+1)).status,413);
    assert.equal((await send(0)).status,200);
    assert.equal((await send(0,Buffer.alloc(block,15))).status,409);
    assert.equal((await send(block,undefined,'0'.repeat(64))).status,409);
    for (let offset=0; offset<block*8; offset+=block) {
      const ack = await send(offset);
      assert.equal(ack.status,200);
      assert.deepEqual(JSON.parse(ack.bytes),{id,sha256,size:large.length,received:offset+block});
      assert.ok(!(await readdir(join(root,'Inbox'))).includes(id));
    }
    const done = await send(block*8);
    assert.equal(done.status,200);
    assert.deepEqual((await send(block*8)).bytes,done.bytes);
    assert.deepEqual(await readFile(JSON.parse(done.bytes).path),large);
    assert.equal((await send(block*8, Buffer.alloc(101,3))).status,409);
    const abandoned = [randomUUID(),randomUUID(),randomUUID()];
    const part = (key, offset) => call(`?id=${key}&name=sample.txt&total=${large.length}&offset=${offset}`,
      large.subarray(offset,offset+block),config.token,{'X-Content-SHA256':sha256});
    for (const key of abandoned) assert.equal((await part(key,0)).status,200);
    assert.equal((await part(abandoned[0],block)).status,409);
    assert.equal((await part(abandoned[2],block)).status,200);
    assert.ok(!(await readdir(join(root,'Inbox'))).some(name => abandoned.includes(name)));
  } finally { await reader.close(); }
});
