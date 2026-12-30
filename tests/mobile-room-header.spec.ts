import { expect, test, type Browser, type Page } from '@playwright/test';
import { createNamedRoom, newRoomCode, roomUrlFor } from './utils/env';

/** Exact text width, because scrollWidth is rounded and misses a cut of less than one pixel. */
const nameState = (page: Page) => page.locator('#roomChipName').evaluate(el => {
  const range = document.createRange();
  range.selectNodeContents(el);
  return {
    fontSize: parseFloat(getComputedStyle(el).fontSize),
    cut: range.getBoundingClientRect().width > el.getBoundingClientRect().width + 0.05 || el.scrollHeight > el.clientHeight + 1,
  };
});

async function openRoom(browser: Browser, names: string[], room: string, width: number) {
  const contexts = [];
  const pages = [];
  for (const name of names) {
    const context = await browser.newContext({ viewport: { width, height: 800 } });
    contexts.push(context);
    const page = await context.newPage();
    pages.push(page);
    await page.goto(roomUrlFor(name, room) + '&lang=en');
    await expect(page.locator('#liveParticipantList .participant-row')).toHaveCount(pages.length);
  }
  return { host: pages[0]!, last: pages[pages.length - 1]!, close: () => Promise.all(contexts.map(c => c.close())) };
}

for (const width of [320, 360, 390, 600]) {
  test(`phone header holds logo, room name, history and menu in one row at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 800 });
    const room = `Produktteam-Wien-${width}`; // same length class as the name in the approved preview
    await page.goto(roomUrlFor('Host', await createNamedRoom(room)) + '&lang=en');
    await expect(page.locator('#roomChipName')).toHaveText(room);
    await expect(page.locator('.main-info')).toBeHidden();
    await expect.poll(async () => (await nameState(page)).cut).toBe(false);
    const boxes = await page.evaluate(() => ['.app-brand', '#roomChip', '#historyButton', '#menuButton'].map(s => {
      const r = document.querySelector(s)!.getBoundingClientRect();
      return { left: r.left, right: r.right, middle: r.top + r.height / 2, height: r.height };
    }));
    boxes.slice(1).forEach((box, i) => {
      expect(box.left).toBeGreaterThanOrEqual(boxes[i]!.right);
      expect(Math.abs(box.middle - boxes[0]!.middle)).toBeLessThanOrEqual(1);
      expect(box.height).toBeGreaterThanOrEqual(44);
    });
    expect(await page.evaluate(() => document.documentElement.scrollWidth - innerWidth)).toBeLessThanOrEqual(0);
  });
}

test('a short room name keeps the full size, an extreme one shrinks to 12 px and opens in full on tap', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 800 });
  await page.goto(roomUrlFor('Host', await createNamedRoom('SPRINT-42')) + '&lang=en');
  await expect.poll(() => nameState(page)).toEqual({ fontSize: 16, cut: false });

  const long = 'W'.repeat(40);
  const code = await createNamedRoom(long);
  await page.goto(roomUrlFor('Host', code) + '&lang=en');
  await expect.poll(() => nameState(page)).toEqual({ fontSize: 12, cut: true });

  const chip = page.locator('#roomChip');
  const details = page.locator('#roomChipDetails');
  await expect(details).toBeHidden();
  await chip.click();
  await expect(chip).toHaveAttribute('aria-expanded', 'true');
  await expect(page.locator('#roomChipFullName')).toHaveText(long);
  await expect(page.locator('#roomChipCode')).toHaveText(code);
  await expect(page.locator('#roomChipYou')).toHaveText('Host');
  await expect(details.locator('.room-chip-quick')).toBeVisible();
  await expect(details.locator('.room-chip-saved')).toBeHidden();
  expect(await page.evaluate(() => document.documentElement.scrollWidth - innerWidth)).toBeLessThanOrEqual(0);
  await page.keyboard.press('Escape');
  await expect(details).toBeHidden();
  await expect(chip).toBeFocused();
  await chip.click();
  await page.mouse.click(160, 780); // below the details
  await expect(details).toBeHidden();
});

test('phones copy the invite link from the menu', async ({ browser }) => {
  const context = await browser.newContext({ viewport: { width: 390, height: 800 } });
  try {
    const page = await context.newPage();
    // The clipboard is stubbed so that the test needs no browser-specific permission.
    await page.addInitScript(() => Object.defineProperty(navigator, 'clipboard', {
      value: { writeText: async (text: string) => { (window as unknown as { copied: string }).copied = text; } },
    }));
    const room = newRoomCode('COPY');
    await page.goto(roomUrlFor('Host', room) + '&lang=en');
    await expect(page.locator('body')).toHaveClass(/is-host/);
    await page.locator('#menuButton').click();
    await page.locator('#ppMenuShare').click();
    await page.getByRole('dialog', { name: 'Share room' }).getByRole('button', { name: 'Copy link' }).click();
    await expect.poll(() => page.evaluate(() => (window as unknown as { copied: string }).copied)).toContain(`/invite?roomCode=${room}`);
  } finally { await context.close(); }
});

test('the own row carries the You tag on phones and the silhouette on wider screens', async ({ browser }) => {
  const room = await openRoom(browser, ['Anna', 'Ben'], newRoomCode('YOU'), 390);
  try {
    const own = room.last.locator('.participant-row.is-you');
    await expect(own).toHaveCount(1);
    await expect(own.locator('.name')).toHaveText('Ben');
    await expect(own.locator('.participant-icon')).toHaveAttribute('data-you-tag', 'You');
    await expect(own.locator('.participant-icon .pp-status-icon')).toBeHidden();
    await room.last.setViewportSize({ width: 1024, height: 800 });
    await expect(own.locator('.participant-icon .pp-status-icon')).toBeVisible();
  } finally { await room.close(); }
});

test('phones list participants in one column as soon as a name would be cut off', async ({ browser }) => {
  const room = await openRoom(browser, ['Anna', 'Ben', 'Luca'], newRoomCode('NAMES'), 390);
  const columns = () => room.host.locator('#liveParticipantList').evaluate(el => getComputedStyle(el).gridTemplateColumns.split(' ').length);
  try {
    expect(await columns()).toBe(2);
    const guest = await browser.newContext();
    try {
      await (await guest.newPage()).goto(roomUrlFor('Christiane-Alexandra', new URL(room.host.url()).searchParams.get('roomCode')!));
      await expect(room.host.locator('#liveParticipantList .participant-row')).toHaveCount(4);
      expect(await columns()).toBe(1);
      const cut = await room.host.locator('#liveParticipantList .name').evaluateAll(names => names.filter(n => n.scrollWidth > n.clientWidth || n.scrollHeight > n.clientHeight + 1).length);
      expect(cut).toBe(0);
      // Turning the phone gives the names enough width again.
      await room.host.setViewportSize({ width: 740, height: 390 });
      await expect.poll(columns).toBe(2);
    } finally { await guest.close(); }
  } finally { await room.close(); }
});

test('history close button stays on the screen at 320px', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 800 });
  await page.goto(roomUrlFor('Host', newRoomCode('HISTX')) + '&lang=de');
  await page.locator('#cardGrid button').first().click();
  await page.locator('#revealButton').click();
  await page.locator('#historyButton').click();
  await expect(page.locator('#historyExportBtn')).toBeVisible();
  const right = await page.locator('#historyCloseBtn').evaluate(el => el.getBoundingClientRect().right);
  expect(right).toBeLessThanOrEqual(320 - 8);
});
