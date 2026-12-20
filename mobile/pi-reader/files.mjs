import { createHash } from 'node:crypto';
import { homedir } from 'node:os';
import { join } from 'node:path';
import { lstat, mkdir, open, opendir, realpath, rename, rm } from 'node:fs/promises';

const limit = 10 * 1024 * 1024;
const chunkBytes = 64 * 1024;
const sha = value => createHash('sha256').update(value).digest('hex');
const hashPattern = /^[0-9a-f]{64}$/;
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const safeName = name => typeof name === 'string' && name.length <= 120 &&
  /^[\p{L}\p{M}\p{N}_ ()+.,-]+\.(png|jpe?g|webp|gif|bmp|heic|avif|svg|html?|pdf|txt|md|csv|json|xml|css|js|ts|py|kt|rs|zip|log|docx?|xlsx?|pptx?)$/iu.test(name) &&
  !/^[ .]|^(con|prn|aux|nul|com[0-9¹²³]|lpt[0-9¹²³]) *\./i.test(name);

async function directory(path) {
  await mkdir(path, {recursive:true, mode:0o700});
  const stat = await lstat(path);
  if (!stat.isDirectory() || stat.isSymbolicLink() || await realpath(path) !== path) throw Error('folder');
  return path;
}

// A phone can select a version listed by this computer, never an arbitrary path.
function describe(name, stat) {
  if (!stat.isFile() || stat.nlink !== 1 || stat.size > limit) return null;
  const id = sha(JSON.stringify([name,stat.dev,stat.ino,stat.size,stat.mtimeMs,stat.ctimeMs]));
  return {name, id, size:stat.size, modified:Math.floor(stat.mtimeMs)};
}
async function list(outbox) {
  const entries = [];
  let count = 0;
  for await (const dirent of await opendir(outbox)) {
    if (++count > 1024) throw Error('too many entries');
    const name = dirent.name;
    if (!dirent.isFile() || !safeName(name)) continue;
    const stat = await lstat(join(outbox,name)).catch(()=>null);
    const info = stat && describe(name, stat);
    if (info) entries.push(info);
  }
  return entries.sort((a,b)=>b.modified-a.modified).slice(0,100);
}

async function download(res, reply, outbox, file) {
  if (!file) return reply(res,409,{error:'file_changed'});
  const handle = await open(join(outbox,file.name),'r');
  try {
    const same = async () => describe(file.name,await handle.stat())?.id === file.id;
    if (!await same()) return reply(res,409,{error:'file_changed'});
    const bytes = Buffer.alloc(file.size);
    let offset = 0;
    while (offset < bytes.length) {
      const {bytesRead} = await handle.read(bytes,offset,bytes.length-offset,offset);
      if (!bytesRead) break;
      offset += bytesRead;
    }
    if (offset !== bytes.length || !await same()) return reply(res,409,{error:'file_changed'});
    res.writeHead(200,{'Content-Type':'application/octet-stream','Content-Length':bytes.length,
      'X-Content-SHA256':sha(bytes),'Cache-Control':'no-store','X-Content-Type-Options':'nosniff'});
    res.end(bytes);
  } finally { await handle.close(); }
}

// Only the elected entrance holds partial uploads. Nothing appears in Inbox until the last block.
function blockReceiver() {
  const pending = new Map(), completed = new Map();
  function retain(map, id, value) {
    clearTimeout(map.get(id)?.timer);
    value.timer = setTimeout(() => map.delete(id), 5 * 60 * 1000);
    value.timer.unref();
    map.set(id, value);
  }
  return async (req,res,params,reply,inbox,info) => {
    const {id,name,size,expected} = info;
    const offset = Number(params.get('offset')), total = Number(params.get('total'));
    if (total > limit) return reply(res,413,{error:'file_limit'});
    if (!params.has('offset') || !params.has('total') || params.size !== 4 ||
        !Number.isSafeInteger(total) || total <= chunkBytes ||
        !Number.isSafeInteger(offset) || offset < 0 || offset >= total || offset % chunkBytes ||
        size !== Math.min(total-offset,chunkBytes)) return reply(res,400,{error:'invalid_params'});
    const chunks = [];
    let length = 0;
    for await (const chunk of req) {
      length += chunk.length;
      if (length > size) throw Error('too large');
      chunks.push(chunk);
    }
    if (length !== size) return reply(res,400,{error:'file_mismatch'});
    const bytes = Buffer.concat(chunks);
    const conflict = () => reply(res,409,{error:'file_conflict'});
    const saved = completed.get(id);
    if (saved) {
      if (saved.name !== name || saved.size !== total || saved.sha256 !== expected ||
          offset + size !== total || sha(bytes) !== saved.last) return conflict();
      return reply(res,200,saved.receipt);
    }
    let state = pending.get(id);
    if (!state) {
      if (offset !== 0) return conflict();
      // Let a fresh selection replace abandoned buffers even if the phone closed the panel.
      if (pending.size >= 2) {
        const oldest = [...pending].find(([,value]) => !value.saving);
        if (!oldest) return reply(res,503,{error:'file_busy'});
        clearTimeout(oldest[1].timer);
        pending.delete(oldest[0]);
      }
      state = {name,total,expected,received:0,parts:[]};
    }
    if (state.name !== name || state.total !== total || state.expected !== expected ||
        state.saving || offset > state.received) return conflict();
    // A manual retry can repeat exactly the last unacknowledged block, never change it.
    if (offset < state.received) {
      if (offset + size !== state.received || !state.parts.at(-1).equals(bytes)) return conflict();
    } else {
      state.parts.push(bytes);
      state.received += size;
    }
    pending.delete(id);
    retain(pending,id,state);
    const receipt = {id,size:total,sha256:expected};
    if (state.received < total) return reply(res,200,{...receipt,received:state.received});
    state.saving = true;
    clearTimeout(state.timer);
    try {
      const result = await publish(state.parts,inbox,{...info,size:total});
      if (result.status === 200) {
        if (completed.size >= 64) {
          const oldest = completed.keys().next().value;
          clearTimeout(completed.get(oldest).timer);
          completed.delete(oldest);
        }
        retain(completed,id,{name,size:total,sha256:expected,last:sha(bytes),receipt:result.body});
      }
      reply(res,result.status,result.body);
    } finally { pending.delete(id); }
  };
}

async function upload(req,res,params,reply,inbox,blocks) {
  const id = params.get('id'), name = params.get('name');
  const size = Number(req.headers['content-length']);
  const expected = req.headers['x-content-sha256'];
  if (size > limit) return reply(res,413,{error:'file_limit'});
  if (!uuid.test(id) || !safeName(name) ||
      !Number.isSafeInteger(size) || size < 0 || !hashPattern.test(expected) ||
      req.headers['content-type'] !== 'application/octet-stream') return reply(res,400,{error:'invalid_params'});
  const info = {id,name,size,expected};
  if (params.size !== 2) return blocks(req,res,params,reply,inbox,info);
  const result = await publish(req,inbox,info);
  reply(res,result.status,result.body);
}

async function publish(source,inbox,{id,name,size,expected}) {
  const folder = join(inbox,id);
  try { await mkdir(folder,{mode:0o700}); }
  catch (error) {
    if (error.code === 'EEXIST') return {status:409,body:{error:'file_conflict'}};
    throw error;
  }
  const path = join(folder,name), temp = join(folder,'.uploading');
  let saved = false;
  try {
    const handle = await open(temp,'wx',0o600);
    const hash = createHash('sha256');
    let count = 0;
    try {
      for await (const chunk of source) {
        count += chunk.length;
        if (count > size) throw Error('too large');
        hash.update(chunk);
        await handle.writeFile(chunk);
      }
    } finally { await handle.close(); }
    if (count !== size || hash.digest('hex') !== expected) return {status:400,body:{error:'file_mismatch'}};
    await rename(temp,path);
    saved = true;
    return {status:200,body:{id,path,size,sha256:expected}};
  } finally {
    if (!saved) await rm(folder,{recursive:true,force:true});
  }
}

// File transfer belongs to the paired computer. It never forwards a message to a Pi worker.
export function fileEndpoint(config) {
  const root = config.filesRoot ?? join(homedir(),'Pebrel-Transfer');
  const blocks = blockReceiver();
  let active = 0;
  return async (req,res,params,reply) => {
    if (req.headers.origin !== undefined) return reply(res,403,{error:'invalid_origin'});
    if (active >= 2) return reply(res,503,{error:'file_busy'});
    active++;
    try {
      await directory(root);
      const outbox = await directory(join(root,'Outbox'));
      if (req.method === 'POST') {
        await upload(req,res,params,reply,await directory(join(root,'Inbox')),blocks);
      } else if (req.method !== 'GET') reply(res,405,{error:'invalid_method'});
      else if (!params.size) reply(res,200,{version:1,chunkBytes,outbox,files:await list(outbox)});
      else if (params.size===1 && hashPattern.test(params.get('file'))) {
        const files = await list(outbox);
        await download(res,reply,outbox,files.find(f=>f.id===params.get('file')));
      } else reply(res,400,{error:'invalid_params'});
    } catch {
      if (!res.headersSent && !res.destroyed) reply(res,503,{error:'file_unavailable'});
    } finally { active--; }
  };
}
