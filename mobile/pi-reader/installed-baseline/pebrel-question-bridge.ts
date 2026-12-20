/**
 * Pebrel 手机端问答桥接（官方事件版）
 *
 * 背景：@juicesharp/rpiv-ask-user-question 2.16.0 起自带外部答题契约：
 *   - 出站 rpiv:ask-user:prompt  { questions, toolCallId }
 *   - 出站 rpiv:ask-user:blocked { active, toolCallId }
 *   - 入站 rpiv:ask-user:answer  { toolCallId, requestId, answers }
 *   - 出站 rpiv:ask-user:answer-result { ok, code, requestId, toolCallId }
 *
 * 因此不再需要改写插件源码（旧做法是靠 pebrel-question-bridge.mjs 往
 * ask-user-question.ts 里插 5 行，pi install 升级即被覆盖）。本扩展只做协议翻译，
 * 让手机阅读页继续用原有 pebrel:question:* 事件。
 *
 *   rpiv:ask-user:prompt        → pebrel:question:open
 *   pebrel:question:answer      → rpiv:ask-user:answer
 *   rpiv:ask-user:answer-result → pebrel:question:receipt
 *   rpiv:ask-user:blocked(false)→ pebrel:question:close
 */
import { existsSync, readFileSync } from 'node:fs';
import { appendFileSync } from 'node:fs';
import { randomUUID } from 'node:crypto';
import { join } from 'node:path';
import { homedir } from 'node:os';
import type { ExtensionAPI } from '@earendil-works/pi-coding-agent';

const OPEN = 'pebrel:question:open';
const CLOSE = 'pebrel:question:close';
const ANSWER = 'pebrel:question:answer';
const RECEIPT = 'pebrel:question:receipt';

const PROMPT = 'rpiv:ask-user:prompt';
const BLOCKED = 'rpiv:ask-user:blocked';
const INBOUND = 'rpiv:ask-user:answer';
const RESULT = 'rpiv:ask-user:answer-result';

type Option = { label: string };
type Question = { question?: string; header?: string; multiSelect?: boolean; options?: Option[] };
type PebrelAnswer = { questionIndex: number; kind?: string; answer?: string; selected?: string[] };
type InboundEntry = { questionIndex: number; optionIndexes?: number[]; text?: string };
type Open = { id: string; toolCallId: string; questions: Question[] };

/**
 * 手机端的答案格式（标签式）转成官方入站格式（索引式）。
 * 与旧桥接的 validateAnswers 保持同等严格：任何一项对不上就整份拒绝。
 */
export function toInboundAnswers(questions: readonly Question[], answers: readonly PebrelAnswer[]): InboundEntry[] {
  if (!Array.isArray(answers) || answers.length !== questions.length) throw new Error('invalid_params');
  return answers.map((a, i) => {
    if (!a || a.questionIndex !== i) throw new Error('invalid_params');
    const question = questions[i];
    const options = question?.options ?? [];
    if (a.kind === 'custom') {
      if (typeof a.answer !== 'string' || !a.answer.trim()) throw new Error('invalid_params');
      return { questionIndex: i, text: a.answer };
    }
    if (a.kind === 'option') {
      const index = options.findIndex((o) => o.label === a.answer);
      if (index < 0) throw new Error('invalid_params');
      return { questionIndex: i, optionIndexes: [index] };
    }
    if (a.kind === 'multi') {
      if (!Array.isArray(a.selected) || a.selected.length === 0) throw new Error('invalid_params');
      if (new Set(a.selected).size !== a.selected.length) throw new Error('invalid_params');
      const indexes = a.selected.map((label) => options.findIndex((o) => o.label === label));
      if (indexes.some((index) => index < 0)) throw new Error('invalid_params');
      return { questionIndex: i, optionIndexes: indexes };
    }
    throw new Error('invalid_params');
  });
}

/** 诊断日志：仅在 PEBREL_QUESTION_BRIDGE_LOG 指向文件时写入，用于排查桥接链路 */
const logFile = process.env.PEBREL_QUESTION_BRIDGE_LOG;
function trace(direction: string, detail: Record<string, unknown>): void {
  if (!logFile) return;
  try {
    appendFileSync(logFile, `${new Date().toISOString()} ${direction} ${JSON.stringify(detail)}\n`);
  } catch {
    // 诊断失败绝不能影响问答
  }
}

/**
 * 旧补丁是否真的在位（已生效），在位时不重复发布，避免手机端收到两份问卷。
 *
 * 只看文件不够：升级会留下 pebrel-question-bridge.mjs 的残留但新源码不再 import 它，
 * 那种情况旧桥接是死的，适配层必须接手。所以以插件源码是否引用为准。
 */
function legacyPatchPresent(): boolean {
  const agentDir = process.env.PI_CODING_AGENT_DIR ?? join(homedir(), '.pi', 'agent');
  const pluginDir = join(agentDir, 'npm', 'node_modules', '@juicesharp', 'rpiv-ask-user-question');
  if (!existsSync(join(pluginDir, 'pebrel-question-bridge.mjs'))) return false;
  try {
    const source = readFileSync(join(pluginDir, 'ask-user-question.ts'), 'utf8');
    return source.includes('pebrel-question-bridge');
  } catch {
    return false;
  }
}

export default function (pi: ExtensionAPI) {
  if (legacyPatchPresent()) return;

  const events = pi.events as unknown as {
    on(channel: string, handler: (data: any) => void): () => void;
    emit(channel: string, data: any): void;
  };

  /** toolCallId → 已发布的问卷；Pi 可并行跑多个工具调用，所以必须按 id 对齐 */
  const published = new Map<string, Open>();
  /** Pebrel 请求 id → 问卷 id，用于把 answer-result 回执对回手机端请求 */
  const requests = new Map<string, string>();
  let session = '';

  pi.on('session_start', async (_event, ctx) => {
    session = ctx.sessionManager.getSessionId();
    published.clear();
    requests.clear();
    trace('session_start', { session });
  });

  events.on(PROMPT, (data: any) => {
    if (!session) return;
    const questions = Array.isArray(data?.questions) ? data.questions : [];
    if (!questions.length) return;
    const toolCallId = typeof data?.toolCallId === 'string' ? data.toolCallId : '';
    if (!toolCallId) return;
    const existing = published.get(toolCallId);
    const id = existing?.id ?? randomUUID();
    published.set(toolCallId, { id, toolCallId, questions });
    if (!existing) events.emit(OPEN, { id, session, toolCallId, questions });
    trace('prompt→open', { toolCallId, id, questions: questions.length, published: !existing });
  });

  events.on(ANSWER, (data: any) => {
    const id = typeof data?.id === 'string' ? data.id : '';
    const request = typeof data?.request === 'string' ? data.request : '';
    const open = [...published.values()].find((candidate) => candidate.id === id);
    if (!open) {
      events.emit(RECEIPT, { id, request, accepted: false });
      return;
    }
    if (session && data?.session !== session) {
      events.emit(RECEIPT, { id, request, accepted: false });
      return;
    }
    let answers: InboundEntry[];
    try {
      answers = toInboundAnswers(open.questions, data?.answers ?? []);
    } catch {
      events.emit(RECEIPT, { id, request, accepted: false });
      return;
    }
    if (request) requests.set(request, open.id);
    events.emit(INBOUND, { toolCallId: open.toolCallId, requestId: request, answers });
    trace('answer→inbound', { toolCallId: open.toolCallId, request, entries: answers.length });
  });

  events.on(RESULT, (data: any) => {
    const request = typeof data?.requestId === 'string' ? data.requestId : '';
    const id = request ? requests.get(request) : published.get(String(data?.toolCallId ?? ''))?.id;
    if (!request || !id) return;
    requests.delete(request);
    events.emit(RECEIPT, { id, request, accepted: data?.ok === true });
    trace('result→receipt', { request, ok: data?.ok === true, code: data?.code ?? null });
  });

  events.on(BLOCKED, (data: any) => {
    if (data?.active !== false) return;
    const toolCallId = typeof data?.toolCallId === 'string' ? data.toolCallId : '';
    const open = published.get(toolCallId);
    if (!open) return;
    published.delete(toolCallId);
    events.emit(CLOSE, { id: open.id, session });
    trace('blocked→close', { toolCallId, id: open.id });
  });
}
