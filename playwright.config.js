const { defineConfig, devices } = require('@playwright/test');
module.exports = defineConfig({
  testDir: './browser',
  timeout: 20000,
  workers: 2,
  projects: [
    {name: 'Android Chrome model', use: {...devices['Pixel 7'], browserName:'chromium'}},
    {name: 'iOS Safari model', use: {...devices['iPhone 13'], browserName:'webkit'}}
  ]
});
