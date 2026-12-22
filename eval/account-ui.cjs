const {chromium}=require('playwright-core');
const assert=require('node:assert/strict');
const users=JSON.parse(require('node:fs').readFileSync(0,'utf8'));
(async()=>{
  const browser=await chromium.launch({executablePath:process.env.BROWSER,headless:true});
  try {
    const p=await browser.newPage({viewport:{width:1220,height:940},locale:'zh-CN'});
    const errors=[];
    p.setDefaultTimeout(7000);
    p.on('pageerror',e=>errors.push(e.message));
    await p.goto('http://127.0.0.1:'+Number(process.argv[2]));
    async function signIn(u) {
      for (const [key,value] of Object.entries(u)) await p.fill('[name='+key+']',value);
      await p.click('#login button');
      await p.waitForSelector('.customer');
    }
    await signIn(users[0]);
    assert.equal(await p.inputValue('#channel'),'VAR');
    assert(!await p.locator('[data-page=follow]').isVisible());
    await p.locator('.customer').first().click();
    await p.waitForSelector('.order');
    assert.equal(await p.locator('[data-act=draft]').count(),0);
    await p.click('[data-act=close]');
    await p.click('#account');
    await p.click('[data-act=logout]');
    await signIn(users[1]);
    await p.click('#account');
    await p.click('[data-act=audit]');
    await p.waitForSelector('.audit-item');
    assert(!((await p.locator('dialog').innerText()).includes(users[0].username)));
    await p.click('[data-act=close]');
    await p.click('#account');
    await p.click('[data-act=logout]');
    await p.waitForSelector('#login');
    assert.equal(await p.locator('.customer,.order,.audit-item').count(),0);
    assert.deepEqual(errors,[]);
    console.log('PASS browser login, analyst read-only, organization audit, logout and account switching');
  } finally {await browser.close()}
})().catch(e=>{console.error(e.message);process.exitCode=1});
