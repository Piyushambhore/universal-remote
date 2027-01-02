const { test, expect } = require('@playwright/test');
const fs = require('node:fs');
const path = require('node:path');
const dir = path.join(__dirname, '../site');
const live = process.env.DEMO_URL;
const url = live || 'https://demo.invalid';
const policy = fs.readFileSync(path.join(dir, '_headers'), 'utf8').split('\n')[1].split(': ')[1];
const allowed = ['index.html', 'privacy.html', '404.html', 'demo.js', 'remote.png', 'midnight.css'];

async function mockSite(page) {
  if (live) return;
  await page.route('**/*', route => {
    const reqUrl = new URL(route.request().url());
    const name = reqUrl.pathname === '/' ? 'index.html' : reqUrl.pathname.slice(1);
    if (!allowed.includes(name)) return route.abort();
    const types = {
      html: 'text/html; charset=utf-8',
      js: 'text/javascript; charset=utf-8',
      css: 'text/css; charset=utf-8',
      png: 'image/png'
    };
    const ext = name.split('.').pop();
    return route.fulfill({
      path: path.join(dir, name),
      contentType: types[ext] || 'application/octet-stream',
      headers: { 'Content-Security-Policy': policy }
    });
  });
}

test('public demo stays synthetic and explains all routes', async ({ page }) => {
  const net = [];
  page.on('websocket', () => net.push('ws'));
  page.on('request', req => {
    if (['xhr', 'fetch', 'eventsource', 'ping'].includes(req.resourceType())) net.push(req.url());
  });
  await mockSite(page);
  const response = await page.goto(url);
  expect(response.status()).toBe(200);
  expect(response.headers()['content-security-policy']).toContain("connect-src 'none'");

  await expect(page.getByRole('heading', { level: 1 })).toContainText('Local Wi-Fi remote control');
  await expect(page.getByText('Demo only')).toBeVisible();
  await expect(page.getByText(/No device connected/)).toBeVisible();
  await expect(page.getByRole('link', { name: 'Connection troubleshooting ↗' })).toHaveAttribute('href', /docs\/LAN-TROUBLESHOOTING\.md$/);
  await expect(page.getByText(/Windows Remote Desktop is optional/)).toBeVisible();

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

  for (const phone of ['iPhone', 'Android']) {
    for (const host of ['macOS', 'Windows']) {
      await page.locator('#phone').selectOption({ label: phone });
      await page.locator('#host').selectOption({ label: host });
      await expect(page.locator('#route')).toHaveText(phone + ' → ' + host);
      await expect(page.locator('#browser')).toContainText(phone === 'Android' ? 'Android' : 'Safari');
      await expect(page.locator('#install')).toContainText(host === 'Windows' ? 'MSI' : 'Accessibility');
    }
  }

  await page.locator('#cpu').selectOption('win');
  await expect(page.locator('#recommended')).toHaveAttribute('href', /win-x64\.msi$/);
  await expect(page.locator('#hero-cta')).toHaveAttribute('href', /win-x64\.msi$/);
  await page.locator('#cpu').selectOption('arm');
  await expect(page.locator('#recommended')).toHaveAttribute('href', /osx-arm64\.dmg$/);
  await page.locator('#cpu').selectOption('intel');
  await expect(page.locator('#recommended')).toBeHidden();

  await expect(page.locator('#history a')).toHaveCount(10);
  const prefix = 'https://github.com/Piyushambhore/universal-remote/releases/download/v0.9.5/';
  for (const asset of [
    'Universal-Remote-0.9.5-win-x64.msi',
    'Universal-Remote-0.9.5-osx-arm64.dmg',
    'Universal-Remote-0.9.5-win-x64.zip',
    'Universal-Remote-0.9.5-osx-arm64.tar.gz',
    'Universal-Remote-0.9.5-android-test.apk',
    'SHA256SUMS.txt'
  ]) {
    const count = await page.locator('a[href="' + prefix + asset + '"]').count();
    expect(count).toBeGreaterThanOrEqual(1);
  }

  for (const [width, height] of [[320, 568], [390, 844], [768, 1024], [1440, 900]]) {
    await page.setViewportSize({ width, height });
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  }
  expect(net).toEqual([]);
});

test('privacy policy loads isolated with accurate disclosures', async ({ page }) => {
  await mockSite(page);
  const res = await page.goto(url + '/privacy.html');
  expect(res.status()).toBe(200);
  expect(res.headers()['content-security-policy']).toContain("connect-src 'none'");
  await expect(page.getByRole('heading', { level: 1 })).toContainText('Your network stays yours');
  await expect(page.getByText(/DPAPI/)).toBeVisible();
  await expect(page.getByText(/allowBackup="false"/)).toBeVisible();
  await expect(page.getByText(/6-digit code/)).toBeVisible();
  await expect(page.getByText(/resume the same authenticated session within 60 seconds/)).toBeVisible();
  for (const [width, height] of [[320, 568], [390, 844], [1440, 900]]) {
    await page.setViewportSize({ width, height });
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  }
});

test('mobile download CTA survives automatic detection and resetting the CPU picker', async ({ page }, testInfo) => {
  await mockSite(page);
  await page.goto(url);
  const android = testInfo.project.name === 'Android Chrome model';
  const cta = page.locator('#hero-cta');
  const initialHref = android ? /android-test\.apk$/ : '#setup';
  const initialLabel = android ? 'Download Android APK ↓' : 'Set up iPhone PWA →';

  await expect(cta).toHaveAttribute('href', initialHref);
  await expect(cta).toHaveText(initialLabel);
  await page.locator('#cpu').selectOption('win');
  await expect(cta).toHaveAttribute('href', /win-x64\.msi$/);
  await page.locator('#cpu').selectOption('');
  await expect(page.locator('#recommended')).toBeHidden();
  await expect(cta).toHaveAttribute('href', initialHref);
  await expect(cta).toHaveText(initialLabel);
});

test('unknown desktop CPU keeps the current release CTA', async ({ page }) => {
  await page.addInitScript(() => {
    Object.defineProperty(navigator, 'userAgent', { value: 'Mozilla/5.0 (X11; Linux x86_64)' });
  });
  await mockSite(page);
  await page.goto(url);
  const cta = page.locator('#hero-cta');
  await expect(cta).toHaveAttribute('href', '#downloads');
  await expect(cta).toHaveText('Download v0.9.5 ↓');
  await page.locator('#cpu').selectOption('arm');
  await expect(cta).toHaveAttribute('href', /osx-arm64\.dmg$/);
  await page.locator('#cpu').selectOption('other');
  await expect(cta).toHaveText('Download v0.9.5 ↓');
});
