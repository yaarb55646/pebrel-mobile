import { test } from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { latestTodos } from './projection.mjs';
import { createQuestionBridge, validateAnswers } from './question-bridge.mjs';
import { initInteractions, attachInteractions, answerQuestion, interactionSnapshot } from './interactions.mjs';

test('rpiv custom snapshots own codemode updates, clears and branch-local state', () => {
  const task = {id:1,subject:'Work',status:'pending'};
  const tool = tasks => ({type:'message',message:{role:'toolResult',toolName:'todo',details:{tasks}}});
  const state = tasks => ({type:'custom',customType:'rpiv-todo-state',data:{nextId:2,tasks}});
  const completed = {...task,status:'completed'};
  assert.equal(latestTodos([tool([task]),state([completed]),tool([task])])[0].status,'completed');
  assert.equal(latestTodos([state([completed])])[0].status,'completed');
  assert.deepEqual(latestTodos([state([task]),state([]),tool([task])]),[]);
  assert.deepEqual(latestTodos([state([{...task,status:'deleted'}])]),[]);
  assert.equal(latestTodos([state([task]),state([{id:'bad'}])])[0].status,'pending');
  assert.equal(latestTodos([tool([task])])[0].status,'pending');
  assert.deepEqual(latestTodos([]),[]);
});

function fixture() {
  const bus = new EventEmitter(), hooks = new Map();
  const pi = {events:{emit:(name,data) => bus.emit(name,data), on:(name,fn) => {
    bus.on(name,fn); return () => bus.off(name,fn);
  }}, on:(name,fn) => hooks.set(name,fn)};
  const live = {state:'idle', context:{hasPendingMessages:()=>false, sessionManager:{getSessionId:()=> 's'}}};
  initInteractions(live); attachInteractions(pi,()=>live);
  const questions = [
    {question:'Choose output',header:'Output',options:[{label:'Markdown'},{label:'Text'}]},
    {question:'Additional constraints?',header:'Constraints',multiSelect:true,options:[{label:'Offline'},{label:'Portable'}]},
  ];
  return {pi, live, hooks, questions};
}

test('activity appears before persisted text, then moves through tool/question/stop/failure', () => {
  const {live,hooks} = fixture();
  hooks.get('agent_start')({});
  assert.equal(interactionSnapshot(live).state,'running');
  hooks.get('message_update')({assistantMessageEvent:{type:'thinking_delta'}});
  assert.equal(interactionSnapshot(live).phase,'thinking');
  hooks.get('tool_execution_start')({toolCallId:'a',toolName:'read'});
  hooks.get('tool_execution_start')({toolCallId:'b',toolName:'bash'});
  hooks.get('tool_execution_end')({toolCallId:'a'});
  assert.equal(interactionSnapshot(live).active_tool,'bash');
  hooks.get('ui_prompt_start')({});
  assert.equal(interactionSnapshot(live).state,'waiting_input');
  hooks.get('ui_prompt_end')({});
  assert.equal(interactionSnapshot(live).state,'running');
  hooks.get('agent_settled')({aborted:true});
  assert.equal(interactionSnapshot(live).phase,'stopped');
  assert.equal(interactionSnapshot(live).active_tool,'');
  hooks.get('agent_start')({});
  hooks.get('message_end')({message:{role:'assistant',stopReason:'error'}});
  hooks.get('agent_settled')({aborted:false});
  assert.equal(interactionSnapshot(live).state,'failed');
});

test('elapsed belongs to the Pi turn, freezes at completion and resets on next start', () => {
  const {live,hooks} = fixture();
  assert.equal(interactionSnapshot(live).elapsed_seconds,null);
  hooks.get('agent_start')({});
  live.runStarted = performance.now()-6500;
  assert.equal(interactionSnapshot(live).elapsed_seconds,6);
  hooks.get('ui_prompt_start')({});
  assert.equal(interactionSnapshot(live).elapsed_seconds,6);
  hooks.get('agent_settled')({});
  live.runStarted -= 100000;
  assert.equal(interactionSnapshot(live).elapsed_seconds,6);
  hooks.get('agent_start')({});
  assert.equal(interactionSnapshot(live).elapsed_seconds,0);
});

test('mobile custom/multiple answers complete the existing terminal callback exactly once', async () => {
  const {pi,live,questions} = fixture();
  let results=[];
  const bridge=createQuestionBridge(pi,'s','call',{questions});
  const terminalDone=bridge.attach(result=>results.push(result));
  await Promise.resolve();
  const pending=interactionSnapshot(live).question;
  assert.equal(pending.questions.length,2);
  const body={id:'request',question_id:pending.id,answers:[
    {questionIndex:0,kind:'custom',answer:'中文\nPreserve line breaks'},
    {questionIndex:1,kind:'multi',selected:['Offline','Portable']}]};
  assert.equal((await answerQuestion(pi,live,body)).delivery,'answered');
  terminalDone({cancelled:true,answers:[]});
  assert.equal(results.length,1);
  assert.equal(results[0].answers[0].answer,'中文\nPreserve line breaks');
  assert.equal(interactionSnapshot(live).question,null);
  await assert.rejects(answerQuestion(pi,live,body),/prompt_changed/);
});

test('terminal wins and abort closes pending question; stale or malformed answers never finish it', async () => {
  const {pi,live,questions} = fixture();
  const controller=new AbortController();
  let results=[];
  const terminalDone=createQuestionBridge(pi,'s','call',{questions},controller.signal).attach(r=>results.push(r));
  await Promise.resolve();
  const pending=interactionSnapshot(live).question;
  await assert.rejects(answerQuestion(pi,live,{question_id:pending.id,answers:[]}),/invalid_params/);
  assert.equal(results.length,0);
  terminalDone({answers:[],cancelled:true});
  controller.abort();
  assert.equal(results.length,1);
  await assert.rejects(answerQuestion(pi,live,{question_id:pending.id,answers:[]}),/prompt_changed/);
  const next=new AbortController();
  createQuestionBridge(pi,'s','next',{questions},next.signal).attach(r=>results.push(r));
  await Promise.resolve();next.abort();
  assert.equal(results.length,2);assert.equal(interactionSnapshot(live).question,null);
});

test('answer validator rejects injected labels, wrong indices and oversized custom input', () => {
  const {questions}=fixture();
  const valid=[{questionIndex:0,kind:'option',answer:'Text'},{questionIndex:1,kind:'multi',selected:['Offline']}];
  assert.equal(validateAnswers(questions,valid)[0].question,'Choose output');
  for(const change of [ {answer:'Injected'}, {questionIndex:1}, {kind:'custom',answer:'中'.repeat(4000)}, {kind:'custom',answer:'  '} ]) {
    assert.throws(()=>validateAnswers(questions,[{...valid[0],...change},valid[1]]),/invalid_params/);
  }
});

test('Todo uses the last complete snapshot on the active branch including clear', () => {
  const result=tasks=>({message:{role:'toolResult',toolName:'todo',details:{tasks}}});
  const a=result([{id:1,subject:'First',status:'completed'}]);
  const b=result([{id:1,subject:'First',status:'completed'},{id:2,subject:'Second',status:'in_progress'},
    {id:3,subject:'Deleted',status:'deleted'}]);
  assert.deepEqual(latestTodos([a,b]).map(t=>t.status),['completed','in_progress']);
  assert.equal(latestTodos([a]).length,1);
  assert.deepEqual(latestTodos([a,b,result([])]),[]);
});
