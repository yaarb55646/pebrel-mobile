// Independent Pi extension. Do not replace Pebrel's managed pebrel.ts hook.
import { homedir } from 'node:os';
import { join } from 'node:path';
import { randomUUID } from 'node:crypto';
import { loadConfig } from './server.mjs';
import { startSharedReader } from './router.mjs';
import { initInteractions, attachInteractions, answerQuestion } from './interactions.mjs';

export default function (pi: any) {
  let live: any, service: any, failure = '';
  let pending: Promise<void> | undefined;
  attachInteractions(pi, () => live);
  const directory = process.env.PEBREL_PI_READER_DIR ?? join(
    process.env.PI_CODING_AGENT_DIR ?? join(homedir(), '.pi', 'agent'), 'mobile-reader');
  const pane = process.env.PEBREL_PANE_ID ?? process.env.NEBULA_PANE_ID;
  async function stop() {
    live = undefined;
    await pending;
    const current = service; service = undefined;
    if (current) await current.close();
  }
  pi.on('session_start', async (_event: any, ctx: any) => {
    await stop();
    failure = '';
    if (!pane || !/^\d+$/.test(pane)) { failure = '请在官方 Pebrel 终端中启动 Pi。'; return; }
    live = {context:ctx,pane,generation:randomUUID(),state:'idle'};
    initInteractions(live);
    const current = live;
    current.actions = (body: any) => {
      if (live !== current) throw new Error('session replaced');
      if (body.action === 'answer') return answerQuestion(pi, current, body);
      if (body.action === 'stop') {
        current.context.abort(); current.delivery = 'stopping'; return {delivery:'stopping'};
      }
      const queued = !current.context.isIdle();
      pi.sendUserMessage(body.text, {deliverAs:'followUp'});
      current.delivery = queued ? 'queued' : 'sent';
      return {delivery:queued ? 'queued' : 'sent'};
    };
    pending = (async () => {
      try { service = await startSharedReader(loadConfig(directory), () => live); }
      catch (error: any) {
        failure = error.code === 'EADDRINUSE'
          ? '阅读入口正在被旧版服务占用，请更新并重新启动所有 Pi。'
          : '阅读服务未启动。请先运行扩展的 setup.ps1，检查 Tailscale 地址与证书。';
      }
    })();
    await pending; pending = undefined;
  });
  pi.on('session_shutdown', stop);
  pi.on('session_tree', async (_event: any, ctx: any) => {
    if (live) {
      live.context = ctx; live.generation = randomUUID(); live.actionLedger = new Map();
      initInteractions(live);
    }
  });
  pi.registerCommand('mobile-reader', {
    description: '显示手机 Pi 对话配对信息',
    handler: async (_args: string, ctx: any) => {
      if (!service) { ctx.ui.notify(failure || '阅读服务尚未启动。', 'error'); return; }
      if (ctx.hasUI) await ctx.ui.editor('复制整段配对信息到手机 Pi 阅读页；勿公开分享', service.invitation);
      else ctx.ui.notify('请在交互终端中运行 /mobile-reader。', 'info');
    },
  });
}
