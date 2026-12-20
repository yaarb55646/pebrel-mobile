// Translate rpiv's public events; never patch its questionnaire implementation.
import type { ExtensionAPI } from '@earendil-works/pi-coding-agent';
import { randomUUID } from 'node:crypto';

type Question = { multiSelect?: boolean; options: {label:string}[] };
type Answer = {questionIndex:number; kind:string; answer?:string; selected?:string[]};
export function toInboundAnswers(questions: Question[], answers: Answer[]) {
  if (!Array.isArray(answers) || answers.length !== questions.length) throw Error('invalid_params');
  return questions.map((q,i) => {
    const a=answers[i];
    if (!a || a.questionIndex !== i) throw Error('invalid_params');
    if (a.kind === 'custom' && typeof a.answer === 'string' && a.answer.trim() && Buffer.byteLength(a.answer)<=8192)
      return {questionIndex:i,text:a.answer};
    if (a.kind === 'option' && !q.multiSelect) {
      const index=q.options.findIndex(o=>o.label===a.answer);
      if (index>=0) return {questionIndex:i,optionIndexes:[index]};
    }
    if (a.kind==='multi' && q.multiSelect && Array.isArray(a.selected) && a.selected.length && new Set(a.selected).size===a.selected.length) {
      const indexes=a.selected.map(label=>q.options.findIndex(o=>o.label===label));
      if (indexes.every(i=>i>=0)) return {questionIndex:i,optionIndexes:indexes};
    }
    throw Error('invalid_params');
  });
}

export default function(pi: ExtensionAPI) {
  const published=new Map<string,{id:string;session:string;questions:Question[]}>();
  const requests=new Map<string,{id:string;call:string}>();
  let session='';
  function reset() {
    for (const q of published.values()) pi.events.emit('pebrel:question:close',{id:q.id,session:q.session});
    published.clear(); requests.clear();
  }
  pi.on('session_start',(_e,ctx)=>{reset();session=ctx.sessionManager.getSessionId();});
  pi.on('session_tree',()=>reset());
  pi.on('session_shutdown',()=>{reset();session='';});
  pi.events.on('rpiv:ask-user:prompt',(data:any)=>{
    if (!session || typeof data?.toolCallId!=='string' || !Array.isArray(data.questions) ||
        data.questions.length<1 || data.questions.length>4 || published.has(data.toolCallId) || published.size>=4) return;
    const q={id:randomUUID(),session,questions:data.questions};
    published.set(data.toolCallId,q);
    pi.events.emit('pebrel:question:open',{...q,toolCallId:data.toolCallId});
  });
  pi.events.on('pebrel:question:answer',(data:any)=>{
    const found=[...published].find(([_call,q])=>q.id===data?.id);
    const reject=()=>pi.events.emit('pebrel:question:receipt',{id:data?.id,request:data?.request,accepted:false});
    if (!found || data.session!==found[1].session || typeof data.request!=='string' || !data.request || requests.size>=64) {reject();return;}
    const [call,q]=found;
    let answers;
    try {answers=toInboundAnswers(q.questions,data.answers);} catch {reject();return;}
    requests.set(data.request,{id:q.id,call});
    pi.events.emit('rpiv:ask-user:answer',{toolCallId:call,requestId:data.request,answers});
  });
  pi.events.on('rpiv:ask-user:answer-result',(data:any)=>{
    const pending=requests.get(data?.requestId);
    if (!pending || pending.call!==data.toolCallId) return;
    requests.delete(data.requestId);
    pi.events.emit('pebrel:question:receipt',{id:pending.id,request:data.requestId,accepted:data.ok===true});
  });
  pi.events.on('rpiv:ask-user:blocked',(data:any)=>{
    if (data?.active!==false) return;
    const q=published.get(data.toolCallId);
    if (!q) return;
    published.delete(data.toolCallId);
    pi.events.emit('pebrel:question:close',{id:q.id,session:q.session});
  });
}
