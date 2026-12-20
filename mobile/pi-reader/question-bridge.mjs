// Small adapter for rpiv's existing questionnaire; the terminal remains an equal participant.
import { randomUUID } from 'node:crypto';

export const QUESTION_OPEN = 'pebrel:question:open';
export const QUESTION_CLOSE = 'pebrel:question:close';
export const QUESTION_ANSWER = 'pebrel:question:answer';
export const QUESTION_RECEIPT = 'pebrel:question:receipt';

export function validateAnswers(questions, answers) {
  if (!Array.isArray(answers) || answers.length !== questions.length) throw Error('invalid_params');
  return questions.map((q, i) => {
    const a = answers[i];
    if (!a || a.questionIndex !== i) throw Error('invalid_params');
    const base = { questionIndex:i, question:q.question, kind:a.kind };
    if (a.kind === 'custom' && typeof a.answer === 'string' && a.answer.trim() && Buffer.byteLength(a.answer) <= 8192) {
      return { ...base, answer:a.answer };
    }
    if (a.kind === 'option' && !q.multiSelect) {
      const option = q.options.find(o => o.label === a.answer);
      if (option) return { ...base, answer:option.label, ...(option.preview ? {preview:option.preview} : {}) };
    }
    if (a.kind === 'multi' && q.multiSelect && Array.isArray(a.selected) && a.selected.length > 0 &&
        new Set(a.selected).size === a.selected.length && a.selected.every(s => q.options.some(o => o.label === s))) {
      return { ...base, answer:null, selected:[...a.selected] };
    }
    throw Error('invalid_params');
  });
}

export function createQuestionBridge(pi, session, toolCallId, params, signal) {
  const id = randomUUID();
  let finish, remove, closed = false;
  const close = () => {
    if (closed) return;
    closed = true;
    remove?.();
    signal?.removeEventListener('abort', abort);
    pi.events.emit(QUESTION_CLOSE, {id, session});
  };
  const abort = () => finish?.({answers:[], cancelled:true});
  return {
    close,
    attach(done) {
      finish = result => {
        if (closed) return;
        close();
        done(result);
      };
      remove = pi.events.on(QUESTION_ANSWER, event => {
        if (closed || event?.id !== id || event.session !== session) return;
        try {
          const answers = validateAnswers(params.questions, event.answers);
          finish({answers, cancelled:false});
          pi.events.emit(QUESTION_RECEIPT, {id, request:event.request, accepted:true});
        } catch {
          pi.events.emit(QUESTION_RECEIPT, {id, request:event.request, accepted:false});
        }
      });
      signal?.addEventListener('abort', abort, {once:true});
      // Defer publication until the UI factory returned and Pi installed the overlay.
      queueMicrotask(() => {
        if (signal?.aborted) abort();
        if (!closed) pi.events.emit(QUESTION_OPEN, {id, session, toolCallId, questions:params.questions});
      });
      return finish;
    },
  };
}
