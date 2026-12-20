import { createHash } from 'node:crypto';

// A live generation owns the deduplication ledger. Never evict accepted IDs while
// it is live: a repeated request must not execute a second prompt after a timeout.
export async function handleAction(req, res, live, owner, session, generation, reply) {
  const fail = (status, error) => reply(res, status, {error});
  if (req.headers.origin || req.headers['content-type']?.split(';')[0].trim() !== 'application/json') return fail(400, 'invalid_params');
  if (!live.actions) return fail(405, 'pi_reader_read_only');
  if (!generation || generation !== live.generation) return fail(409, 'conversation_identity_changed');
  try {
    let bytes = 0; const chunks = [];
    for await (const chunk of req) {
      bytes += chunk.length;
      if (bytes > 48 * 1024) { fail(413, 'pi_reader_limit'); return; }
      chunks.push(chunk);
    }
    const raw = Buffer.concat(chunks).toString('utf8');
    const body = JSON.parse(raw);
    if (!body || !/^[a-f0-9-]{36}$/.test(body.id) || !['send', 'stop', 'answer'].includes(body.action) ||
        (body.action === 'answer' && (typeof body.question_id !== 'string' || body.question_id.length > 128 || !Array.isArray(body.answers))) ||
        (body.action === 'send' && (typeof body.text !== 'string' || !body.text.trim() || Buffer.byteLength(body.text) > 8192))) {
      return fail(400, 'invalid_params');
    }
    if (owner() !== live || live.generation !== generation || live.context.sessionManager.getSessionId() !== session) {
      return fail(409, 'conversation_identity_changed');
    }
    const ledger = live.actionLedger ??= new Map();
    const digest = createHash('sha256').update(raw).digest('hex');
    let entry = ledger.get(body.id);
    if (entry && entry.digest !== digest) return fail(409, 'invalid_params');
    if (!entry) {
      if (ledger.size >= 1024) return fail(429, 'pi_reader_limit');
      entry = {digest}; ledger.set(body.id, entry);
      // Invoke now, before any await allows the owning session to be replaced.
      const failure = error => ({error:['prompt_changed','invalid_params','delivery_unknown'].includes(error?.message) ? error.message : 'action_failed'});
      try { entry.result = Promise.resolve(live.actions(body)).then(value => ({ok:true, ...value}), failure); }
      catch (error) { entry.result = Promise.resolve(failure(error)); }
    }
    const result = await entry.result;
    reply(res, result.error ? 409 : 200, {id:body.id, generation, ...result});
  } catch { if (!res.headersSent) fail(400, 'invalid_params'); }
}
