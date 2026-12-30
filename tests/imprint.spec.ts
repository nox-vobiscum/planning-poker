import { test, expect } from '@playwright/test';
import { newRoomCode, roomUrlFor } from './utils/env';

test('imprint is public, bilingual and linked from the shared footer', async ({ page }) => {
  await page.goto('/imprint?lang=en');
  await expect(page).toHaveTitle("Imprint | RBS' Planning Poker");
  await expect(page.locator('link[rel="canonical"]')).toHaveAttribute('href', 'https://planning-poker.at/imprint');
  await expect(page.locator('meta[name="robots"]')).toHaveCount(0);
  await expect(page.locator('h1')).toHaveText('Imprint');
  await expect(page.locator('main').getByText('Roland B. Seper', { exact: false })).toBeVisible();
  await expect(page.getByRole('link', { name: 'kontakt@rbsnet.at' })).toHaveAttribute('href', 'mailto:kontakt@rbsnet.at');
  await expect(page.locator('.tbx-tools a')).toHaveText(['easyTimer', 'NoxPoll', 'Planning Poker']);
  await expect(page.locator('.tbx-legal a')).toHaveText(['Imprint', 'Privacy']);

  await page.locator('#menuButton').click();
  await page.locator('#menuLangDE').click();
  await page.keyboard.press('Escape');
  await expect(page).toHaveTitle("Impressum | RBS' Planning Poker");
  await expect(page.locator('h1')).toHaveText('Impressum');
  await expect(page.getByRole('heading', { name: 'Medieninhaber und Betreiber' })).toBeVisible();
  await expect(page.locator('main')).toContainText('§ 25 Mediengesetz');
  await expect(page.locator('.tbx-legal a')).toHaveText(['Impressum', 'Datenschutz']);
});

test('imprint offers the contextual return to an active room', async ({ page }) => {
  const room = newRoomCode('IMPRINT');
  await page.goto(roomUrlFor('Returner', room));
  await expect.poll(() => page.evaluate(() => JSON.parse(sessionStorage.getItem('pp-room-return') || 'null')?.roomCode)).toBe(room);
  await page.goto('/imprint');
  await expect(page.locator('#roomReturnLink')).toBeVisible();
  await expect(page.locator('#roomReturnLink')).toContainText(room);
  await expect(page.locator('#roomReturnLink')).toHaveAttribute('href', `/room?roomCode=${room}&participantName=Returner`);
});

test('shared footer links to the imprint and the page remains usable on mobile', async ({ page }) => {
  for (const path of ['/', '/about', `/invite?roomCode=${newRoomCode()}`, `/room?roomCode=${newRoomCode()}&participantName=Check`]) {
    await page.goto(path);
    await expect(page.locator('.tbx-legal a[href="/imprint"]')).toHaveCount(1);
    await expect(page.locator('.tbx-legal a[href="/privacy"]')).toHaveCount(1);
  }
  await page.setViewportSize({ width: 320, height: 568 });
  await page.goto('/imprint?lang=en');
  await expect(page.locator('.app-header')).toBeVisible();
  await expect(page.locator('h1')).toBeVisible();
  const newTabLinks = await page.locator('.app-footer a[target="_blank"]').evaluateAll(links =>
    links.map(link => [link.getAttribute('href'), link.getAttribute('rel')]));
  expect(newTabLinks).toEqual([
    ['https://easytimer.at/', 'noopener noreferrer'],
    ['https://noxpoll.at/', 'noopener noreferrer'],
    ['https://rolandseper.at', 'noopener noreferrer'],
    ['https://rbsnet.at', 'noopener noreferrer'],
  ]);
  await page.locator('.app-footer').scrollIntoViewIfNeeded();
  await expect(page.locator('.app-footer')).toBeInViewport();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});
