const {test, expect} = require('@playwright/test');
const fs = require('node:fs');
const path = require('node:path');
const dir = path.join(__dirname, '../site');
const live = process.env.DEMO_URL;
const url = live || 'https://demo.invalid';
const policy = fs.readFileSync(path.join(dir,'_headers'),'utf8').split('\n')[1].split(': ')[1];

test('public demo stays synthetic and explains all four routes', async ({page}) => {
  const net = [];
  page.on('websocket', () => net.push('ws'));
  page.on('request', req => {
    if (['xhr','fetch','eventsource','ping'].includes(req.resourceType())) net.push(req.url());
  });
  if (!live) {
    await page.route('**/*', route => {
      const name = new URL(route.request().url()).pathname.slice(1) || 'index.html';
      if (!['index.html','demo.js','remote.png','midnight.css'].includes(name)) return route.abort();
      return route.fulfill({path:path.join(dir,name), headers:{'Content-Security-Policy':policy}});
    });
  }
  const response = await page.goto(url);
  expect(response.status()).toBe(200);
  expect(response.headers()['content-security-policy']).toContain("connect-src 'none'");
  await expect(page.getByText('Demo only')).toBeVisible();
  await expect(page.getByText(/No device connected/)).toBeVisible();
  await page.locator('#pad').tap();
  await expect(page.locator('#count')).toHaveText('1 click');
  await page.locator('#toggle').tap();
  await expect(page.locator('#play')).toHaveText('Playing');
  await page.locator('#more').tap();
  await expect(page.locator('#volume')).toHaveText('Volume 60%');
  await page.locator('input').fill('Demo text');
  await page.locator('#send').tap();
  await expect(page.locator('#note')).toHaveText('Demo text');
  await page.locator('#calc').tap();
  await expect(page.locator('#note')).toContainText('36');
  await page.locator('#reset').tap();
  for (const phone of ['iPhone','Android']) for (const host of ['macOS','Windows']) {
    await page.locator('#phone').selectOption({label:phone});
    await page.locator('#host').selectOption({label:host});
    await expect(page.locator('#route')).toHaveText(phone + ' → ' + host);
    await expect(page.locator('#browser')).toContainText(phone==='Android'?'Chrome':'Safari');
    await expect(page.locator('#install')).toContainText(host==='Windows'?'MSI':'Accessibility');
  }
  await page.locator('#cpu').selectOption('win');
  await expect(page.locator('#recommended')).toHaveAttribute('href', /win-x64\.msi$/);
  await page.locator('#cpu').selectOption('arm');
  await expect(page.locator('#recommended')).toHaveAttribute('href', /osx-arm64\.dmg$/);
  await page.locator('#cpu').selectOption('intel');
  await expect(page.locator('#recommended')).toBeHidden();
  await expect(page.locator('#history a')).toHaveCount(4);
  const prefix = 'https://github.com/Piyushambhore/universal-remote/releases/download/v0.7.0/';
  for (const asset of ['Universal-Remote-0.7.0-win-x64.msi','Universal-Remote-0.7.0-osx-arm64.dmg','Universal-Remote-0.7.0-win-x64.zip','Universal-Remote-0.7.0-osx-arm64.tar.gz','Universal-Remote-0.7.0-android-test.apk','SHA256SUMS.txt'])
    await expect(page.locator('a[href="' + prefix + asset + '"]')).toHaveCount(1);
  for (const [width,height] of [[320,568],[390,844],[1440,900]]) {
    await page.setViewportSize({width,height});
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  }
  expect(net).toEqual([]);
});
