import { QUESTION_OPEN, QUESTION_CLOSE, QUESTION_ANSWER, QUESTION_RECEIPT, validateAnswers } from './question-bridge.mjs';

export function initInteractions(live) {
  live.phase = 'idle';
  live.tools = new Map();
  live.questions = new Map();
  live.delivery = '';
  live.failed = false;
  live.waiting = 0;
  live.runStarted = null;
  live.runElapsed = null;
}

export function attachInteractions(pi, owner) {
  pi.events.on(QUESTION_OPEN, question => {
    const live = owner();
    if (live && question.session === live.context.sessionManager.getSessionId() &&
        live.questions.size < 4 && Buffer.byteLength(JSON.stringify(question)) <= 48 * 1024) {
      live.questions.set(question.id, question);
    }
  });
  pi.events.on(QUESTION_CLOSE, question => {
    const live = owner();
    if (live && question.session === live.context.sessionManager.getSessionId()) live.questions.delete(question.id);
  });
  pi.on('agent_start', () => { const live = owner(); if (live) {
    live.state = 'running'; live.phase = 'working'; live.failed = false;
    live.runStarted = performance.now(); live.runElapsed = null;
  } });
  pi.on('message_end', event => {
    const live = owner();
    if (live && event.message?.role === 'assistant') live.failed = event.message.stopReason === 'error';
  });
  pi.on('ui_prompt_start', () => { const live = owner(); if (live) live.waiting++; });
  pi.on('ui_prompt_end', () => { const live = owner(); if (live) live.waiting = Math.max(0, live.waiting - 1); });
  pi.on('message_update', event => {
    const live = owner();
    if (!live) return;
    const type = event.assistantMessageEvent?.type ?? '';
    if (type.startsWith('thinking_')) live.phase = 'thinking';
    if (type.startsWith('text_')) live.phase = 'responding';
  });
  pi.on('tool_execution_start', event => {
    const live = owner();
    if (live) { live.tools.set(event.toolCallId, event.toolName); live.phase = 'tool'; }
  });
  pi.on('tool_execution_end', event => {
    const live = owner();
    if (live) { live.tools.delete(event.toolCallId); if (!live.tools.size) live.phase = 'working'; }
  });
  pi.on('agent_settled', event => {
    const live = owner();
    if (live) {
      live.state = live.failed ? 'failed' : 'finished';
      live.phase = event?.aborted ? 'stopped' : live.state;
      live.tools.clear();
      live.questions.clear();
      live.waiting = 0;
      if (live.runStarted !== null) live.runElapsed = Math.max(0,performance.now()-live.runStarted);
    }
  });
}

export function interactionSnapshot(live) {
  const question = live.questions?.values().next().value;
  return { state:question || live.waiting ? 'waiting_input' : live.state,
    phase:question || live.waiting ? 'question' : live.phase ?? '',
    active_tool:live.tools?.values().next().value ?? '',
    question:question ? {id:question.id, questions:question.questions} : null,
    queued:live.context.hasPendingMessages?.() === true,
    elapsed_seconds:live.runStarted == null ? null : Math.floor((live.runElapsed ?? Math.max(0,performance.now()-live.runStarted))/1000),
    delivery:live.delivery ?? '' };
}

export async function answerQuestion(pi, live, body) {
  const question = live.questions.get(body.question_id);
  if (!question) throw Error('prompt_changed');
  const answers = validateAnswers(question.questions, body.answers);
  return new Promise((resolve, reject) => {
    const remove = pi.events.on(QUESTION_RECEIPT, result => {
      if (result.id !== question.id || result.request !== body.id) return;
      clearTimeout(timer); remove();
      if (result.accepted) resolve({delivery:'answered'});
      else reject(Error('prompt_changed'));
    });
    const timer = setTimeout(() => { remove(); reject(Error('delivery_unknown')); }, 2000);
    pi.events.emit(QUESTION_ANSWER, {id:question.id, session:question.session, request:body.id, answers});
  });
}
