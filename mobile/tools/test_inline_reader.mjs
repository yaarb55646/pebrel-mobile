// Uses the exact HTML emitted by InlineRichMessageTest and the APK's bundled assets.
import { createRequire } from 'node:module';
import { readFile } from 'node:fs/promises';
import { resolve, join } from 'node:path';
import assert from 'node:assert/strict';
import { test } from 'node:test';

const { chromium } = createRequire(import.meta.url)('playwright');
const root = resolve('mobile/android/app/src/main/assets');
const htmlPath = resolve('mobile/android/app/build/reports/inline-reader/message.html');

for (const longReply of [false, true]) test(`embedded ${longReply ? 'long calculus reply' : 'formula fixture'} renders offline without dropping code or tail text`, async () => {
  const browser = await chromium.launch({ executablePath:process.env.PEBREL_CHROMIUM });
  try {
    const page = await browser.newPage({viewport:{width:360,height:640}});
    const blocked = [], heights = [];
    await page.exposeFunction('geometryReport', (token,height) => heights.push({token,height}));
    await page.addInitScript(() => { window.PebrelGeometry = {report:(token,height)=>window.geometryReport(token,height)}; });
    await page.route('**/*', async route => {
      const url = new URL(route.request().url());
      if (url.origin !== 'https://reader.pebrel.local') { blocked.push(url.origin); await route.abort(); return; }
      if (url.pathname === '/') { await route.fulfill({contentType:'text/html', body:await readFile(
        longReply ? htmlPath.replace('message.html','calculus.html') : htmlPath,'utf8')}); return; }
      const asset = url.pathname.slice(1);
      if (!/^reader\/(?:[a-z.-]+\.(?:js|css)|katex\/(?:katex\.min\.(?:js|css)|fonts\/KaTeX_[A-Za-z0-9-]+\.woff2)|mermaid\/mermaid\.min\.js)$/.test(asset)) {
        blocked.push(url.pathname); await route.abort(); return;
      }
      await route.fulfill({contentType:asset.endsWith('.css')?'text/css':asset.endsWith('.woff2')?'font/woff2':'application/javascript',
        body:await readFile(join(root,asset))});
    });
    await page.goto('https://reader.pebrel.local/');
    await page.waitForSelector('.katex');
    const count = await page.locator('.math-render .katex').count();
    if (longReply) assert.ok(count > 12); else assert.equal(count,4);
    assert.equal(await page.locator('.render-error').count(),0);
    assert.equal(await page.evaluate(()=>window.untrusted),undefined);
    await page.waitForFunction(()=>document.fonts.status==='loaded');
    await page.waitForFunction(()=>!!window.pebrelReportSize);
    await page.evaluate(()=>window.pebrelReportSize());
    assert.ok(heights.length>0);
    assert.ok(heights.every(v=>typeof v.token==='string' && v.height>0 && v.height<100000));
    const wider=heights.at(-1).height;
    await page.setViewportSize({width:240,height:640});
    await page.evaluate(()=>window.pebrelReportSize());
    assert.ok(heights.at(-1).height>=wider);
    if (longReply) {
      assert.ok((await page.locator('main').innerText()).includes('现在重点看手机端这几个地方'));
      const code = await page.locator('li code').allTextContents();
      assert.ok(code.includes('\\dfrac'));
      assert.ok(code.includes('\\mathrm{d}x'));
      await page.getByText('告诉我实际长什么样', {exact:false}).scrollIntoViewIfNeeded();
      assert.ok(await page.getByText('告诉我实际长什么样', {exact:false}).isVisible());
    } else {
      const link=await page.locator('a').filter({hasText:'Documentation'}).getAttribute('href');
      assert.match(link,/^pebrel-link:[a-f0-9]+:0$/);
    }
    assert.deepEqual(blocked,[]);
    console.log('Offline formulas:',count,'height reports:',heights.length,'height:',heights.at(-1).height);
  } finally { await browser.close(); }
});
