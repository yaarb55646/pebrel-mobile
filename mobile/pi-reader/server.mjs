import { createServer } from 'node:https';
import { createHash, timingSafeEqual, X509Certificate } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { isIP } from 'node:net';
import { project, revision } from './projection.mjs';
import { handleAction } from './actions.mjs';
import { interactionSnapshot } from './interactions.mjs';
import { fileEndpoint } from './files.mjs';

export function loadConfig(directory) {
  const config = JSON.parse(readFileSync(join(directory, 'config.json'), 'utf8'));
  if (!isIP(config.address) || !Number.isInteger(config.port) || config.port < 1024 || config.port > 65535
      || !/^[A-Za-z0-9_-]{43}$/.test(config.token)) throw new Error('invalid reader configuration');
  const cert = readFileSync(join(directory, 'cert.pem')), key = readFileSync(join(directory, 'key.pem'));
  const certificate = new X509Certificate(cert);
  if (!certificate.checkIP(config.address)) throw new Error('certificate address mismatch');
  const pin = 'sha256/' + createHash('sha256').update(certificate.publicKey.export({type:'spki',format:'der'})).digest('base64');
  return { ...config, cert, key, pin, directory };
}

export function readerInvitation(config) {
  return 'pebrel-pi:' + Buffer.from(JSON.stringify({version:1,
    url:`https://${config.address.includes(':') ? `[${config.address}]` : config.address}:${config.port}`,
    pin:config.pin,token:config.token})).toString('base64url');
}

export async function startReader(config, owner, forward) {
  const files = forward && fileEndpoint(config);
  const expected = createHash('sha256').update(`Bearer ${config.token}`).digest();
  function reply(res, status, body) {
    res.writeHead(status, {'Content-Type':'application/json; charset=utf-8', 'Cache-Control':'no-store'});
    res.end(JSON.stringify(body));
  }
  const server = createServer({key:config.key,cert:config.cert,minVersion:'TLSv1.2',maxHeaderSize:8192}, (req,res) => {
    const supplied = createHash('sha256').update(req.headers.authorization ?? '').digest();
    if (!timingSafeEqual(expected, supplied)) { reply(res,401,{error:'pi_reader_auth'}); return; }
    let url;
    try { url = new URL(req.url ?? '/', 'https://reader.invalid'); }
    catch { reply(res,400,{error:'invalid_params'}); return; }
    if (files && url.pathname === '/v1/files') {
      void files(req,res,url.searchParams,reply);
      return;
    }
    const action = url.pathname === '/v1/actions' && req.method === 'POST';
    if (!action && req.method !== 'GET') { reply(res,405,{error:'pi_reader_read_only'}); return; }
    if (!action && url.pathname !== '/v1/conversation') { reply(res,404,{error:'not_found'}); return; }
    if (forward) { void forward(req,res,url,reply); return; }
    const live = owner();
    if (!live) { reply(res,409,{error:'conversation_ended'}); return; }
    const manager = live.context.sessionManager, session = manager.getSessionId();
    if (url.searchParams.get('pane') !== live.pane || url.searchParams.get('session') !== session) {
      reply(res,409,{error:'conversation_identity_changed'}); return;
    }
    if (url.searchParams.has('generation') && url.searchParams.get('generation') !== live.generation) {
      reply(res,409,{error:'conversation_identity_changed'}); return;
    }
    if (action) {
      void handleAction(req,res,live,owner,session,url.searchParams.get('generation'),reply);
      return;
    }
    const rawBefore = url.searchParams.get('before');
    if (rawBefore !== null && !/^\d{1,10}$/.test(rawBefore)) { reply(res,400,{error:'invalid_params'}); return; }
    try {
      const page = project(manager, rawBefore === null ? undefined : Number(rawBefore));
      const value = { protocol:'pebrel.pi.reader', version:1, pane:live.pane, session,
        generation:live.generation, cwd:live.context.cwd, can_send:!!live.actions,
        ...interactionSnapshot(live), ...page };
      const rev = revision(value);
      reply(res,200,{...value,revision:rev});
    } catch (error) {
      reply(res,409,{error: ['conversation_changed','pi_reader_limit'].includes(error.message)
        ? error.message : 'conversation_unavailable'});
    }
  });
  server.requestTimeout = files ? 90000 : 5000; server.headersTimeout = 5000; server.keepAliveTimeout = 3000;
  server.maxConnections = 8;
  await new Promise((resolve,reject) => {
    server.once('error',reject);
    server.listen(config.port,config.address,resolve);
  });
  server.on('error', () => {}); // lifecycle owner reports startup failures; never crash Pi
  return {
    port:server.address().port,
    invitation: readerInvitation(config),
    close: async () => {
      server.closeAllConnections();
      await new Promise(resolve => server.close(resolve));
    },
  };
}
