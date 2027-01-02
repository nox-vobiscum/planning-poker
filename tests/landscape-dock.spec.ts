import { expect, test, type Browser, type Page } from '@playwright/test';
import { newRoomCode, roomUrlFor } from './utils/env';
import { waitHostRole } from './utils/helpers';

/** Phones held sideways: cards, voting state and action in one row at the bottom, also above 768 px width. */
const PHONES = [[568, 320], [667, 375], [844, 390], [932, 430]] as const;

type Options = { names?: string[]; theme?: string; colorScheme?: 'dark' | 'light' };
async function openRoom(browser: Browser, width: number, height: number, options: Options = {}) {
  const { names = ['Anna', 'Christian', 'Christiane'], theme = 'dark', colorScheme = 'dark' } = options;
  const code = newRoomCode('SIDE'), pages: Page[] = [];
  for (const name of names) {
    const context = await browser.newContext({ viewport: { width, height }, hasTouch: true, colorScheme });
    await context.addInitScript(theme => localStorage.setItem('planningpoker-theme', theme), theme);
    const page = await context.newPage();
    await page.goto(roomUrlFor(name, code) + '&lang=de');
    if (!pages.length) await waitHostRole(page);
    else await expect(page.locator('#waitingHint')).toBeVisible();
    pages.push(page);
  }
  return { host: pages[0]!, guest: pages[1]!, close: () => Promise.all(pages.map(page => page.context().close())) };
}
const pick = (page: Page, value: string) => page.locator(`#cardGrid button[data-value="${value}"]`).click();
const rect = (page: Page, selector: string) => page.locator(selector).evaluate(el => {
  const { left, right, top, bottom, height } = el.getBoundingClientRect();
  return { left, right, top, bottom, height };
});

for (const [width, height] of PHONES) {
  test(`${width}x${height}: one row while voting and after the reveal`, async ({ browser }) => {
    const room = await openRoom(browser, width, height);
    const { host, guest } = room;
    try {
      const reveal = host.locator('#revealButton');
      await expect(reveal).toBeInViewport({ ratio: 1 });
      await expect(reveal.locator('.label-short')).toBeVisible();
      await expect(reveal.locator('.label-short')).toHaveText('Aufdecken');
      await expect(reveal.locator('.label-wide')).toBeHidden();
      await expect(reveal).toHaveAccessibleName('Karten aufdecken');
      const dock = await rect(host, '.vote-dock');
      expect(dock.bottom).toBeCloseTo(height, 0);
      expect(dock.height).toBeLessThanOrEqual(60);
      const grid = await rect(host, '#cardGrid'), action = await rect(host, '#revealButton');
      expect(grid.right).toBeLessThanOrEqual(action.left);
      expect(Math.abs((grid.top + grid.bottom) / 2 - (action.top + action.bottom) / 2)).toBeLessThanOrEqual(2);
      for (const box of await host.locator('#cardGrid button').evaluateAll(els => els.map(el => el.getBoundingClientRect().toJSON()))) {
        expect(box.width).toBeGreaterThanOrEqual(44);
        expect(box.height).toBeGreaterThanOrEqual(43.9);
      }

      // The own card is marked and stays visible while the row is swiped to either end.
      await pick(host, '5');
      for (const end of [0, 10_000]) {
        await host.locator('#cardGrid').evaluate((el, left) => { el.scrollLeft = left; }, end);
        const row = await rect(host, '#cardGrid'), card = await rect(host, '#cardGrid button.selected');
        expect(card.left).toBeGreaterThanOrEqual(row.left - 1);
        expect(card.right).toBeLessThanOrEqual(row.right + 1);
      }
      await expect(host.locator('#yourVote')).toBeHidden();

      expect((await rect(guest, '.vote-dock')).height).toBeLessThanOrEqual(60);
      await expect(guest.locator('#waitingHint .label-short')).toBeVisible();
      await expect(guest.locator('#waitingHint .label-short')).toHaveText('Host deckt auf');
      await expect(guest.locator('#votedHint')).toHaveText('1 / 3 abgestimmt');

      await pick(guest, '13');
      await expect(host.locator('#votedHint')).toHaveText('2 / 3 abgestimmt');
      await reveal.click();
      await expect(host.locator('#resetButton')).toBeInViewport({ ratio: 1 });
      const result = await rect(host, '#resultRow'), side = await rect(host, '.room-side');
      expect(result.right <= side.left || result.bottom <= side.top, 'result and participants do not overlap').toBe(true);
      const parts = await host.locator('#resultRow :is(.stat, .dist-head, #distChips > *)').evaluateAll(els =>
        els.map(el => el.getBoundingClientRect().right));
      expect(Math.max(...parts)).toBeLessThanOrEqual(result.right);
      expect(await host.evaluate(() => document.documentElement.scrollWidth - innerWidth)).toBeLessThanOrEqual(0);
      // The last content can be scrolled clear of the dock.
      await host.evaluate(() => scrollTo(0, document.documentElement.scrollHeight));
      await expect.poll(async () => (await rect(host, '.app-footer')).bottom - (await rect(host, '.vote-dock')).top).toBeLessThanOrEqual(1);
      await expect(guest.locator('.vote-dock')).toBeHidden();
    } finally { await room.close(); }
  });
}

for (const [width, height] of [[320, 640], [390, 844], [768, 1024]] as const) {
  test(`${width}x${height} upright: guests see no empty bar after the reveal`, async ({ browser }) => {
    const room = await openRoom(browser, width, height, { names: ['Anna', 'Christian'] });
    const { host, guest } = room;
    try {
      await expect(guest.locator('.vote-dock')).toBeVisible();
      await pick(host, '5');
      await pick(guest, '8');
      await expect(host.locator('#votedHint')).toHaveText('2 / 2 abgestimmt');
      await host.locator('#revealButton').click();
      await expect(guest.locator('#resultRow')).toBeVisible();
      await expect(guest.locator('.vote-dock')).toBeHidden();
      await expect(guest.locator('body')).not.toHaveClass(/has-dock/);
      await expect(host.locator('#resetButton')).toBeInViewport({ ratio: 1 });
      await host.locator('#resetButton').click();
      await expect(guest.locator('.vote-dock')).toBeVisible();
      await expect(guest.locator('#cardGrid button[data-value="8"]')).toBeInViewport({ ratio: 1 });
    } finally { await room.close(); }
  });
}

test('with a topic both new-round buttons share the row', async ({ browser }) => {
  const room = await openRoom(browser, 568, 320, { names: ['Anna'] });
  try {
    await room.host.evaluate(() => (document.querySelector('#topicRow') as HTMLElement).click());
    await room.host.locator('#topicRow input').first().fill('Login');
    await room.host.keyboard.press('Enter');
    await expect(room.host.locator('#topicDisplay')).toHaveText('Login');
    await pick(room.host, '3');
    await room.host.locator('#revealButton').click();
    await expect(room.host.locator('#resetNewTopicButton')).toBeInViewport({ ratio: 1 });
    const same = await rect(room.host, '#resetButton'), fresh = await rect(room.host, '#resetNewTopicButton');
    expect(Math.abs(same.top - fresh.top)).toBeLessThanOrEqual(1);
    expect(same.right).toBeLessThan(fresh.left);
    expect(await room.host.locator('.vote-actions .button:visible').evaluateAll(els =>
      els.every(el => el.scrollWidth <= el.clientWidth && el.scrollHeight <= el.clientHeight + 1))).toBe(true);
  } finally { await room.close(); }
});

for (const [width, height, position] of [
  [390, 844, 'fixed'], [768, 1024, 'fixed'], [1024, 768, 'static'], [1024, 480, 'static'], [1280, 480, 'static'],
] as const) {
  test(`${width}x${height} keeps its layout`, async ({ browser }) => {
    const room = await openRoom(browser, width, height, { names: ['Anna'] });
    try {
      await expect(room.host.locator('.vote-dock')).toHaveCSS('position', position);
      await expect(room.host.locator('#revealButton .label-wide')).toBeVisible();
      await expect(room.host.locator('#revealButton .label-short')).toBeHidden();
      await pick(room.host, '5');
      await expect(room.host.locator('#yourVote')).toBeVisible();
      const cards = await rect(room.host, '#cardGrid'), action = await rect(room.host, '#revealButton');
      expect(cards.bottom <= action.top || action.bottom <= cards.top, 'cards and action use separate rows').toBe(true);
    } finally { await room.close(); }
  });
}

for (const [theme, colorScheme] of [['dark', 'dark'], ['dark', 'light'], ['light', 'dark'], ['system', 'light'], ['system', 'dark']] as const) {
  test(`the voted check mark stands out: ${theme} theme on a ${colorScheme} system`, async ({ browser }) => {
    const room = await openRoom(browser, 390, 844, { names: ['Anna', 'Ben'], theme, colorScheme });
    try {
      await pick(room.host, '5');
      const mark = room.host.locator('#liveParticipantList .mini-chip.done');
      await expect(mark).toHaveText('✓');
      const contrast = await mark.evaluate(el => {
        const paint = document.createElement('canvas').getContext('2d', { willReadFrequently: true })!;
        const read = (colours: string[]) => {
          colours.forEach(colour => { paint.fillStyle = colour; paint.fillRect(0, 0, 1, 1); });
          return paint.getImageData(0, 0, 1, 1).data;
        };
        const luminance = (rgb: Uint8ClampedArray) => [.2126, .7152, .0722].reduce((sum, weight, i) => {
          const value = rgb[i]! / 255;
          return sum + weight * (value <= .03928 ? value / 12.92 : ((value + .055) / 1.055) ** 2.4);
        }, 0);
        const layers: string[] = [];
        for (let node: Element | null = el; node; node = node.parentElement) layers.unshift(getComputedStyle(node).backgroundColor);
        const back = luminance(read(layers)), front = luminance(read([getComputedStyle(el, '::before').backgroundColor]));
        return (Math.max(back, front) + .05) / (Math.min(back, front) + .05);
      });
      expect(contrast).toBeGreaterThanOrEqual(4.5);
    } finally { await room.close(); }
  });
}
