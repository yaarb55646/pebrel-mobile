// Only this known rpiv source is patched. Unknown updates are left intact, never guessed at.
import { readFileSync, writeFileSync, existsSync, copyFileSync, unlinkSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { createHash } from 'node:crypto';
import { officialBridge } from './install-official-bridge.mjs';

const originalHash = '19baceab96004070111e87c35985ebeea1a376e414e9b90b92708ed822ffddd6';
const hash = value => createHash('sha256').update(value).digest('hex');
export function patchQuestionSource(source) {
  if (hash(source) !== originalHash) throw Error('Unsupported or locally modified rpiv questionnaire. Original kept.');
  let text = source.toString('utf8');
  function replace(from, to) {
    if (text.split(from).length !== 2) throw Error('Question bridge anchor mismatch');
    text = text.replace(from, to);
  }
  replace('import type { ExtensionAPI,', 'import { createQuestionBridge } from "./pebrel-question-bridge.mjs";\nimport type { ExtensionAPI,');
  replace('\tSession: SessionModule["QuestionnaireSession"];',
    '\tSession: SessionModule["QuestionnaireSession"];\n\tremoteDone: (done: (result: QuestionnaireResult) => void) => (result: QuestionnaireResult) => void;');
  replace('\t\t\tdone,\n\t\t\tkeybindings,', '\t\t\tdone: config.remoteDone(done),\n\t\t\tkeybindings,');
  replace('\t\t\tconst canReopenWhileHidden = removeOverlayInputListener !== undefined;',
    '\t\t\tconst canReopenWhileHidden = removeOverlayInputListener !== undefined;\n' +
    '\t\t\tconst remote = createQuestionBridge(pi, ctx.sessionManager.getSessionId(), _toolCallId, typed, _signal);');
  replace('\t\t\t\t\t\tSession: QuestionnaireSession,', '\t\t\t\t\t\tSession: QuestionnaireSession,\n\t\t\t\t\t\tremoteDone: remote.attach,');
  replace('\t\t\t\tremoveOverlayInputListener?.();', '\t\t\t\tremote.close();\n\t\t\t\tremoveOverlayInputListener?.();');
  return text;
}

export function installBridge(agentDirectory, mode = 'install') {
  if (!['install','check','remove'].includes(mode)) throw Error('Unknown bridge installation mode');
  const folder = join(agentDirectory, 'npm/node_modules/@juicesharp/rpiv-ask-user-question');
  const metadata=join(folder,'package.json');
  if (existsSync(metadata) && JSON.parse(readFileSync(metadata,'utf8')).version==='2.16.0')
    return officialBridge(agentDirectory,mode,folder);
  const target = join(folder, 'ask-user-question.ts');
  if (!existsSync(target)) return 'Question plugin not installed; reader installed without remote questionnaires.';
  if (existsSync(join(agentDirectory,'extensions/pebrel-question-bridge.ts')))
    throw Error('Independent bridge exists but questionnaire version is not supported; files kept.');
  const receiptPath = join(folder, 'pebrel-question-bridge-receipt.json');
  const backup = join(folder, 'pebrel-question-original.ts.bak');
  const helper = join(folder, 'pebrel-question-bridge.mjs');
  const receipt = existsSync(receiptPath) ? JSON.parse(readFileSync(receiptPath, 'utf8')) : null;
  const current = readFileSync(target), currentHash = hash(current);
  const owned = receipt && currentHash === receipt.patched;
  if (receipt && existsSync(helper) && hash(readFileSync(helper)) !== receipt.helper) {
    throw Error('Locally modified question bridge kept. Back it up before installing.');
  }
  if (mode === 'remove') {
    if (!receipt) return 'No installed question bridge.';
    if (!owned || !existsSync(backup) || hash(readFileSync(backup)) !== originalHash) {
      throw Error('Question plugin changed; automatic restore refused. All files kept.');
    }
    copyFileSync(backup, target);
    for (const file of [helper, receiptPath, backup]) if (existsSync(file)) unlinkSync(file);
    return 'Original questionnaire restored.';
  }
  if (currentHash !== originalHash && !owned) throw Error('Unknown questionnaire version; original kept. Supported: rpiv 2.7.1.');
  const original = owned ? readFileSync(backup) : current;
  const patched = patchQuestionSource(original);
  if (mode === 'check') return 'Question bridge compatible.';
  if (!owned && existsSync(helper) && !receipt) throw Error('Unowned bridge file kept.');
  if (!owned && existsSync(backup) && !receipt) throw Error('Unowned questionnaire backup kept.');
  const code = readFileSync(new URL('question-bridge.mjs', import.meta.url));
  if (!owned) writeFileSync(backup, original);
  writeFileSync(helper, code);
  writeFileSync(target, patched);
  writeFileSync(receiptPath, JSON.stringify({original:originalHash, patched:hash(patched), helper:hash(code)}, null, 2));
  return 'Question bridge installed (rpiv 2.7.1); restart Pi to activate.';
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  try { console.log(installBridge(resolve(process.argv[2]), process.argv[3] ?? 'install')); }
  catch (error) { console.error(error.message); process.exitCode = 1; }
}
