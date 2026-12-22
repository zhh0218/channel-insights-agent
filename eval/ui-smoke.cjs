// Run only against a disposable, offline, all-channel workspace. Creates one simulated CRM task.
const { chromium } = require('playwright-core');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const base = process.env.BASE_URL || 'http://127.0.0.1:18082';
const dir = '.state/ui';
const url = new URL(base);
if (!['127.0.0.1','localhost'].includes(url.hostname)) throw Error('Local smoke test only');

(async () => {
  const workspace = async () => (await fetch(base + '/api/workspace')).json();
  const before = await workspace();
  assert.equal(before.scope, 'ALL');
  assert.equal(before.intentMode, 'offline');
  assert.equal(before.dataAgentEnabled, false);
  fs.mkdirSync(dir, {recursive:true});
  const browser = await chromium.launch({executablePath:process.env.BROWSER, headless:true});
  try {
    const p = await browser.newPage({viewport:{width:1440,height:970},locale:'zh-CN'});
    const errors = [];
    p.on('pageerror',e=>errors.push(e.message));
    p.on('response',r=>{if (r.status() >= 400) errors.push(r.status()+' '+r.url())});
    p.setDefaultTimeout(7000);
    const click = async selector => {
      await p.locator(selector).first().click();
      await p.waitForSelector('body:not([aria-busy])');
    };
    const snap = (name,fullPage=false) => p.screenshot({path:dir+'/'+name+'.png',fullPage});
    await p.goto(base);
    await click('[data-act=reset]');
    await p.waitForSelector('.customer[data-key="167"]');
    await snap('overview',true);
    await click('[data-act=chart][data-key=common]');
    assert.equal(await p.locator('[data-key=common]').getAttribute('aria-pressed'),'true');
    await click('[data-act=ask][data-key="只看专业自行车店"]');
    assert.equal(await p.locator('.customer').first().innerText(),'Sunny Place Bikes');
    assert.equal(await p.inputValue('#channel'),'BIKE');
    await click('.scope [data-act=trace]');
    assert.match(await p.locator('dialog').innerText(),/703 行/);
    await click('[data-act=close]');
    await p.fill('#message','第一名为什么不买了？');
    await p.press('#message','Enter');
    await p.waitForSelector('.order');
    await click('.order summary');
    assert.equal(await p.locator('.order tbody tr').count(),13);
    await snap('evidence');
    await click('dialog [data-act=draft]');
    await p.fill('[name=owner]','销售一组');
    await p.fill('[name=dueDate]',before.today);
    await p.fill('[name=note]','请核实近期补货节奏和库存。');
    await snap('draft');
    await click('button[value=save]');
    assert.equal((await workspace()).tasks.length,before.tasks.length);
    await click('a[href="#follow"]');
    await click('[data-act=edit]');
    await click('button[value=review]');
    assert.match(await p.locator('dialog').innerText(),/销售一组/);
    await click('[data-act=confirm]');
    await p.waitForSelector('.task-row');
    const after=await workspace();
    assert.equal(after.tasks.length,before.tasks.length+1);
    assert.equal(after.tasks[0].resellerKey,531);
    await snap('tasks');
    await click('a[href="#history"]');
    await click('.history-row');
    await p.waitForSelector('[data-act=reset]');
    await click('[data-act=reset]');
    for (const width of [1280,1024,390,360]) {
      await p.setViewportSize({width,height:850});
      const overflow=await p.evaluate(()=>[document.documentElement,...document.querySelectorAll('.table-scroll,.metric,.chart-card,.controls')].some(e=>e.scrollWidth>e.clientWidth+1));
      assert.equal(overflow,false,'content overflow at '+width);
      if(width===390) await snap('mobile',true);
    }
    await click('.floating');
    await click('[data-act=ask][data-key="给第一名安排回访"]');
    await click('[data-act=cancel]');
    await click('[data-act=withdraw]');
    assert.equal((await workspace()).tasks.length,after.tasks.length);
    assert.deepEqual(errors,[]);
    console.log('PASS  dashboard, chart, filter, chat, evidence, draft, review, confirm, history, small screens and withdrawal');
  } finally {await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1});
