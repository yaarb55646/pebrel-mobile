// Pi owns the tree; the reader never guesses a session from files or timestamps.
import { createHash } from 'node:crypto';
const MAX_TEXT = 48 * 1024;
const MAX_PAGE = 128 * 1024;
function clipped(value) {
  const text = typeof value === 'string' ? value : '';
  const bytes = Buffer.from(text);
  if (bytes.length <= MAX_TEXT) return [text, false];
  let end = MAX_TEXT;
  while ((bytes[end] & 0xc0) === 0x80) end--;
  return [bytes.subarray(0, end).toString('utf8'), true];
}
function text(content) {
  return typeof content === 'string' ? content : (content ?? [])
    .filter(p => p?.type === 'text').map(p => p.text ?? '').join('\n');
}
function row(id, role, value, extra = {}) {
  const [body, truncated] = clipped(value);
  return { id, role, text: body, complete: true, truncated, ...extra };
}
function entryRows(entry) {
  if (entry.type !== 'message') return [];
  const m = entry.message ?? {}, id = entry.id;
  switch (m.role) {
    case 'user': return [row(id, 'user', text(m.content))];
    case 'assistant': {
      const rows = (Array.isArray(m.content) ? m.content : []).flatMap((p, index) => {
        const block = `${id}:${index}`;
        if (p.type === 'text') return [row(block, 'assistant', p.text, {source:id,
          final_reply:m.stopReason === 'stop' && !m.content.some(part => part.type === 'toolCall')})];
        if (p.type === 'thinking') return [row(block, 'thinking', p.thinking)];
        if (p.type === 'toolCall') return [row(block, 'tool', JSON.stringify(p.arguments ?? {}, null, 2),
          { name: p.name ?? 'tool', call: p.id, complete: false })];
        return [];
      });
      if (['error', 'aborted', 'length'].includes(m.stopReason)) {
        rows.push(row(`${id}:status`, 'tool', m.stopReason, { name: 'Pi', error: true }));
      }
      return rows;
    }
    case 'toolResult': {
      const [detail, truncated] = clipped(text(m.content));
      return [row(id, 'tool', '', { name: m.toolName ?? 'tool', result: m.toolCallId,
        detail, truncated, error: m.isError === true })];
    }
    case 'bashExecution': {
      const [detail, truncated] = clipped(m.output);
      return [row(id, 'tool', m.command, { name: 'bash', detail,
        truncated: truncated || m.truncated === true,
        error: m.cancelled === true || (typeof m.exitCode === 'number' && m.exitCode !== 0) })];
    }
    default: return [];
  }
}
export function project(manager, before) {
  const entries = manager.getBranch();
  const todos = latestTodos(entries);
  const end = before ?? entries.length;
  if (!Number.isSafeInteger(end) || end < 0 || end > entries.length) throw new Error('conversation_changed');
  let start = end, bytes = 0, count = 0;
  const groups = [];
  // Include whole native records; never cut a tool call's content into a new identity.
  while (start > 0 && count < 160 && bytes < MAX_PAGE) {
    const rows = entryRows(entries[start - 1]);
    for (const item of rows) item.position = start - 1;
    const size = Buffer.byteLength(JSON.stringify(rows));
    if (groups.length && (bytes + size > MAX_PAGE || count + rows.length > 160)) break;
    if (size > MAX_PAGE || rows.length > 160) throw new Error('pi_reader_limit');
    groups.push(rows); bytes += size; count += rows.length; start--;
    if (end - start >= 1024) break; // also bound pages containing only metadata
  }
  const messages = [], calls = new Map();
  for (const item of groups.reverse().flat()) {
    if (item.result && calls.has(item.result)) {
      Object.assign(calls.get(item.result), {detail:item.detail, complete:true, error:item.error,
        truncated:calls.get(item.result).truncated || item.truncated});
      continue;
    }
    if (item.call) calls.set(item.call, item);
    messages.push(item);
  }
  for (const item of messages) { delete item.call; delete item.result; }
  return { messages, todos, before: start > 0 ? start : null, range_start:start, truncated: messages.some(m => m.truncated) };
}

// rpiv 2.16 commits custom state even when invoked through codemode. Once present,
// those entries are authoritative; later tool results may repeat an older snapshot.
export function latestTodos(entries) {
  const valid = value => value && Number.isSafeInteger(value.nextId) && Array.isArray(value.tasks) &&
    value.tasks.every(t => t && Number.isSafeInteger(t.id) && typeof t.subject === 'string' &&
      ['pending','in_progress','completed','deleted'].includes(t.status) &&
      ['description','activeForm','owner'].every(k => t[k] === undefined || typeof t[k] === 'string') &&
      (t.blockedBy === undefined || Array.isArray(t.blockedBy) && t.blockedBy.every(Number.isSafeInteger)) &&
      (t.metadata === undefined || t.metadata !== null && typeof t.metadata === 'object'));
  const custom = [...entries].reverse().find(e => e.type === 'custom' && e.customType === 'rpiv-todo-state' && valid(e.data));
  if (custom) return todoRows(custom.data.tasks);
  for (let i = entries.length - 1; i >= 0; i--) {
    const m = entries[i].message;
    if (m?.role !== 'toolResult' || m.toolName !== 'todo' || m.isError || !Array.isArray(m.details?.tasks)) continue;
    return todoRows(m.details.tasks);
  }
  return [];
}
function todoRows(tasks) {
  return tasks.filter(t => t && ['pending','in_progress','completed'].includes(t.status) &&
      Number.isSafeInteger(t.id) && typeof t.subject === 'string').slice(0, 100)
      .map(t => ({id:t.id, subject:t.subject.slice(0, 512), status:t.status,
        activeForm:typeof t.activeForm === 'string' ? t.activeForm.slice(0, 512) : ''}));
}
export function revision(value) {
  return createHash('sha256').update(JSON.stringify(value)).digest('hex');
}
