import { test, expect } from '@playwright/test';
import { newRoomCode } from './utils/env';

// The privacy page promises: no visitor statistics and no embedded third-party content.
test('no page contacts another provider or sets analytics cookies', async ({ page, context, baseURL }) => {
  const own = new URL(baseURL!).host;
  const foreign: string[] = [];
  page.on('request', request => {
    const url = new URL(request.url());
    if (/^(https?|wss?):$/.test(url.protocol) && url.host !== own) foreign.push(request.url());
  });
  for (const path of ['/', '/about', '/faq', '/imprint', '/privacy', `/invite?roomCode=${newRoomCode()}`,
    `/room?roomCode=${newRoomCode()}&participantName=Private`]) {
    await page.goto(path);
    await expect(page.locator('html')).not.toContainText(/googletagmanager|gtag\(/);
  }
  expect(foreign).toEqual([]);
  expect((await context.cookies()).map(cookie => cookie.name)).toEqual(['JSESSIONID']);
});

test('analytics cookies of earlier versions are removed', async ({ page, context, baseURL }) => {
  const { hostname } = new URL(baseURL!);
  await context.addCookies(['_ga', '_ga_EXAMPLE', 'other_ga'].map(name => ({ name, value: '1', domain: hostname, path: '/' })));
  await page.goto('/');
  const names = (await context.cookies()).map(cookie => cookie.name);
  expect(names).toContain('other_ga');
  expect(names.filter(name => name.startsWith('_ga'))).toEqual([]);
});
