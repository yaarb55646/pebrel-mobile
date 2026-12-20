import {existsSync,readFileSync,writeFileSync,mkdirSync,unlinkSync} from 'node:fs';
import {join} from 'node:path';
import {createHash} from 'node:crypto';

const hash=value=>createHash('sha256').update(value.toString().replace(/\r\n/g,'\n')).digest('hex');
export function officialBridge(agent,mode,folder) {
  const target=join(agent,'extensions/pebrel-question-bridge.ts');
  const receipt=join(agent,'extensions/pebrel-question-bridge.receipt.json');
  const incoming=readFileSync(new URL('official-question-bridge.ts',import.meta.url));
  const baseline=readFileSync(new URL('installed-baseline/pebrel-question-bridge.ts',import.meta.url));
  const saved=existsSync(receipt)?JSON.parse(readFileSync(receipt,'utf8')):null;
  const current=existsSync(target)?readFileSync(target):null;
  if (current && ![hash(incoming),hash(baseline),saved?.hash].includes(hash(current)))
    throw Error('Locally modified official question bridge kept. Back it up before updating.');
  if (mode==='remove') {
    if (current) unlinkSync(target);
    if (existsSync(receipt)) unlinkSync(receipt);
    return 'Official event question bridge removed; questionnaire source unchanged.';
  }
  // Fail closed rather than guessing compatibility with arbitrary future packages.
  const metadata=JSON.parse(readFileSync(join(folder,'package.json'),'utf8'));
  if (metadata.version!=='2.16.0') throw Error('Official event adapter verified for rpiv 2.16.0 only.');
  const events=readFileSync(join(folder,'events.ts'),'utf8');
  for (const event of ['prompt','blocked','answer','answer-result'])
    if (!events.includes(`rpiv:ask-user:${event}`)) throw Error('Official question event contract missing.');
  if (readFileSync(join(folder,'ask-user-question.ts'),'utf8').includes('pebrel-question-bridge'))
    throw Error('Legacy source patch still active; restore it before using the official adapter.');
  if (mode==='check') return 'Official event question bridge compatible (rpiv 2.16.0).';
  mkdirSync(join(agent,'extensions'),{recursive:true});
  writeFileSync(target,incoming);
  writeFileSync(receipt,JSON.stringify({version:1,hash:hash(incoming)},null,2));
  return 'Official event question bridge installed (rpiv 2.16.0); restart Pi to activate.';
}
