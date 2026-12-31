const { test, expect } = require('@playwright/test');
const path = require('node:path');
const origin = 'https://fixture.invalid:8443';
const ticket = 'A'.repeat(22);

async function setup(page, caps = ['pointer', 'media', 'text', 'calculator']) {
  const messages = [];
  let peer;
  await page.route('**/*', route => {
    const name = new URL(route.request().url()).pathname.slice(1) || 'index.html';
    if (!['index.html','app.js','glass.css','app.webmanifest','192.png','512.png'].includes(name))
      return route.abort();
    return route.fulfill({ path: path.join(__dirname, '../Host/web', name) });
  });
  await page.routeWebSocket('wss://fixture.invalid:8443/v1', ws => {
    peer = ws;
    ws.onMessage(raw => {
      const msg = JSON.parse(raw);
      messages.push(msg);
      if (msg[1] === 'pair') ws.send('[1,"verify","012345"]');
      if (msg[1] === 'ready') ws.send(JSON.stringify([1,'online','Fixture',caps,900]));
      if (msg[2] === 'status') ws.send('[1,"status",895]');
    });
  });
  await page.goto(origin + '/#' + ticket);
  expect(page.url()).toBe(origin + '/');
  await page.locator('#connect').tap();
  await expect(page.locator('#digits')).toHaveText('012345');
  await expect(page.locator('#controls')).toBeHidden();
  expect(messages).toEqual([[1, 'pair', ticket, 'My phone']]);
  peer.send('[1,"approved","nonce"]');
  await expect(page.locator('#state')).toHaveText('Connected');
  expect(messages[1]).toEqual([1,'ready','nonce']);
  return {messages, peer};
}

test('pair, touch, scroll, type, media, launch and stop', async ({page}) => {
  const {messages} = await setup(page);
  await page.locator('#pad').tap();
  for (const id of ['pad', 'wheel']) {
    const el = page.locator('#' + id);
    const box = await el.boundingBox();
    await page.mouse.move(box.x + 10, box.y + 35);
    await page.mouse.down();
    await page.mouse.move(box.x + 18, box.y + 15);
    await page.mouse.up();
  }
  await page.locator('#text').fill('Hi');
  await page.locator('#send').tap();
  await page.locator('[data-media="toggle"]').tap();
  await page.locator('#calc').tap();
  await page.locator('#stop').tap();
  await expect(page.locator('#state')).toHaveText('Offline');
  await expect.poll(() => messages.length).toBe(9);
  expect(messages.slice(2)).toEqual([
    [1,1,'click'],[1,2,'move',12,-30],[1,3,'scroll',1],[1,4,'text','Hi'],
    [1,5,'media','toggle'],[1,6,'launch','calculator'],[1,7,'bye']
  ]);
});

test('capability limits and remote disconnect', async ({page}) => {
  const {peer} = await setup(page, ['media']);
  for (const id of ['pad','text','calc']) await expect(page.locator('#' + id)).toBeHidden();
  await peer.close();
  await expect(page.locator('#state')).toHaveText('Offline');
  await expect(page.locator('#ticket')).toHaveValue('');
  await page.locator('#connect').tap();
  await expect(page.locator('#notice')).toContainText('22-character');
  await page.locator('#ticket').fill('B'.repeat(22));
  await page.locator('#connect').tap();
  await expect(page.locator('#digits')).toHaveText('012345');
  await expect(page.locator('#controls')).toBeHidden();
  await page.locator('#stop').tap();
});

test('narrow, landscape, reduced motion, offline', async ({page}) => {
  await page.emulateMedia({reducedMotion:'reduce'});
  await setup(page);
  for (const [width,height] of [[320,568],[390,844],[844,390]]) {
    await page.setViewportSize({width,height});
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    expect(await page.locator('#click').evaluate(e => getComputedStyle(e).transitionDuration)).toBe('0s');
  }
  await page.evaluate(() => dispatchEvent(new Event('offline')));
  await expect(page.locator('#controls')).toBeHidden();
});
