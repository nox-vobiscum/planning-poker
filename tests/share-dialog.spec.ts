import { expect, test, type Browser, type Locator, type Page } from '@playwright/test';
import { createNamedRoom, newRoomCode, persistentRoomsEnabled, roomUrlFor } from './utils/env';
import { ensureMenuOpen, waitHostRole } from './utils/helpers';
import { readQr } from './utils/qr-reader';

const PIN = '482915';
type Shared = { copied: string[]; sent: unknown[] };

/** A page that records what is copied and sent instead of touching the system. */
async function openPage(browser: Browser, options: Parameters<Browser['newContext']>[0] = {}, canSend = false) {
  const context = await browser.newContext(options);
  const page = await context.newPage();
  const logs: string[] = [];
  page.on('console', message => logs.push(message.text()));
  await page.addInitScript(canSend => {
    const shared: { copied: string[]; sent: unknown[] } = { copied: [], sent: [] };
    (window as any).__shared = shared;
    Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText: async (text: string) => { shared.copied.push(text); } } });
    Object.defineProperty(navigator, 'share', { configurable: true, value: canSend ? async (data: unknown) => { shared.sent.push(data); } : undefined });
  }, canSend);
  return { context, page, logs, shared: () => page.evaluate(() => (window as any).__shared as Shared) };
}

const dialogOf = (page: Page, name = 'Share room') => page.getByRole('dialog', { name });

/** The text in the QR code as drawn on the screen (canvas pixels, 4 modules of light border). */
async function scanned(dialog: Locator): Promise<string> {
  const rows = await dialog.locator('canvas').evaluate((canvas: HTMLCanvasElement) => {
    const { data, width } = canvas.getContext('2d')!.getImageData(0, 0, canvas.width, canvas.height);
    const darkAt = (x: number, y: number) => data[(y * width + x) * 4]! < 128;
    let border = 0;
    while (!darkAt(border, border)) border++;
    const cell = border / 4, count = width / cell - 8;
    return Array.from({ length: count }, (_, y) => Array.from({ length: count }, (_, x) =>
      (darkAt(border + x * cell + cell / 2, border + y * cell + cell / 2) ? '1' : '0')).join(''));
  });
  return readQr(rows).text;
}

async function permanentRoom(page: Page) {
  const res = await page.request.post('/api/persistent-rooms', { data: { name: 'Produktteam Wien', pin: PIN } });
  expect(res.status()).toBe(201);
  const { code, joinGrant } = await res.json();
  return { code: code as string, grant: joinGrant as string };
}
async function enter(page: Page, code: string, grant: string, name = 'Host', knowsPin = false) {
  await page.addInitScript(({ room, grant, pin }) => {
    sessionStorage.setItem('pp-join-grant:' + room, JSON.stringify({ grant, at: Date.now() }));
    if (pin) sessionStorage.setItem('pp-pin-session:' + room, pin);
  }, { room: code.toLowerCase(), grant, pin: knowsPin ? PIN : '' });
  await page.goto(roomUrlFor(name, code) + '&lang=en');
  await expect(page.locator('body')).toHaveClass(/pp-is-permanent/);
}

test('desktop: link, QR code, copy feedback and focus', async ({ browser }) => {
  const code = await createNamedRoom('Sprint <42>');
  const { context, page, shared } = await openPage(browser, { viewport: { width: 1280, height: 800 } });
  try {
    await page.goto(roomUrlFor('Host', code) + '&lang=en');
    await waitHostRole(page);
    const trigger = page.locator('#copyRoomLink');
    await expect(trigger).toHaveAccessibleName('Share room');
    await trigger.click();
    const dialog = dialogOf(page);
    const link = new RegExp(`^https?://[^/]+/invite\\?roomCode=${code}$`);
    await expect(dialog.locator('.share-room')).toHaveText(`Sprint <42> · Room ID ${code}`);
    await expect(dialog.locator('.share-link')).toHaveText(link);
    expect(await scanned(dialog)).toMatch(link);
    await expect(dialog.getByRole('group')).toHaveCount(0); // no PIN choice in a temporary room
    await expect(dialog.getByRole('button', { name: 'Send via' })).toHaveCount(0);
    await expect(dialog).toContainText('can join right away');

    const copy = dialog.locator('[data-share="copy"]');
    await expect(copy).toBeFocused();
    await copy.click();
    await expect(copy).toHaveAccessibleName('Link copied');
    await expect(dialog.getByRole('status')).toHaveText('Link copied');
    expect((await shared()).copied).toEqual([await dialog.locator('.share-link').textContent()]);
    await expect(copy).toHaveAccessibleName('Copy link'); // returns by itself
    await expect(dialog.getByRole('status')).toBeEmpty();

    // Focus stays inside and returns to the button, whose name never changes.
    await page.keyboard.press('Tab');
    await expect(dialog.getByRole('button', { name: 'Close' })).toBeFocused();
    await page.keyboard.press('Shift+Tab');
    await expect(copy).toBeFocused();
    await page.keyboard.press('Escape');
    await expect(dialog).toBeHidden();
    await expect(trigger).toBeFocused();
    await expect(trigger).toHaveAccessibleName('Share room');
    await expect(page.locator('.app-header')).not.toHaveAttribute('inert', '');

    await page.keyboard.press('Enter');
    await expect(dialog).toBeVisible();
    await page.mouse.click(5, 5);
    await expect(dialog).toBeHidden();
  } finally { await context.close(); }
});

test('phone: one menu entry opens the dialog and the system share sheet gets the link', async ({ browser }) => {
  const { context, page, shared } = await openPage(browser, { viewport: { width: 390, height: 844 }, hasTouch: true, isMobile: true }, true);
  try {
    const code = newRoomCode('SHARE');
    await page.goto(roomUrlFor('Host', code) + '&lang=de');
    await waitHostRole(page);
    await ensureMenuOpen(page);
    await expect(page.locator('#ppMenuInvite button')).toHaveCount(1);
    await expect(page.locator('#ppMenuShare')).toContainText('Raum teilen …');
    await page.locator('#ppMenuShare').click();
    const dialog = dialogOf(page, 'Raum teilen');
    await expect(dialog).toBeVisible();
    await expect(page.locator('#appMenuOverlay')).toBeHidden();
    await expect(dialog.locator('.share-room')).toHaveText(`Raum-ID ${code}`);
    await dialog.getByRole('button', { name: 'Senden über …' }).click();
    const link = await dialog.locator('.share-link').textContent();
    expect((await shared()).sent).toEqual([{ title: 'Planning Poker', url: link }]);
    await dialog.getByRole('button', { name: 'Schließen' }).click();
    await expect(page.locator('#menuButton')).toBeFocused();
  } finally { await context.close(); }
});

for (const [width, height] of [[320, 568], [375, 667], [568, 320], [667, 375], [844, 390]] as const) {
  test(`everything fits without scrolling at ${width}x${height}`, async ({ browser }) => {
    const { context, page } = await openPage(browser, { viewport: { width, height }, hasTouch: true, isMobile: true }, true);
    try {
      if (await persistentRoomsEnabled()) {
        const { code, grant } = await permanentRoom(page);
        await enter(page, code, grant, 'Host', true); // the tallest variant: PIN choice and both buttons
      } else await page.goto(roomUrlFor('Host', newRoomCode('FIT')) + '&lang=de');
      await waitHostRole(page);
      if (width <= 600) { await ensureMenuOpen(page); await page.locator('#ppMenuShare').click(); }
      else await page.locator('#copyRoomLink').click();
      const box = page.locator('.pp-dialog');
      await expect(box.locator('canvas')).toBeInViewport({ ratio: 1 });
      for (const button of await box.locator('button:visible').all()) {
        await expect(button).toBeInViewport({ ratio: 1 });
        expect((await button.boundingBox())!.height).toBeGreaterThanOrEqual(43.9);
      }
      expect(await box.evaluate(el => el.scrollHeight - el.clientHeight)).toBeLessThanOrEqual(0);
    } finally { await context.close(); }
  });
}

test.describe('permanent rooms', () => {
  test.beforeEach(async () => { test.skip(!await persistentRoomsEnabled(), 'permanent rooms are switched off on this server'); });

  test('host: starts without PIN, and the PIN shows up nowhere until it is chosen', async ({ browser }) => {
    const { context, page, logs, shared } = await openPage(browser, { viewport: { width: 1280, height: 800 } }, true);
    try {
      const { code, grant } = await permanentRoom(page);
      await enter(page, code, grant, 'Host', true);
      await waitHostRole(page);
      await page.locator('#copyRoomLink').click();
      const dialog = dialogOf(page);
      const without = dialog.getByRole('button', { name: 'Without PIN', exact: true });
      const withPin = dialog.getByRole('button', { name: 'With PIN', exact: true });
      const plain = `/invite?roomCode=${code}`;
      const expectNoPin = async () => {
        await expect(without).toHaveAttribute('aria-pressed', 'true');
        await expect(withPin).toHaveAttribute('aria-pressed', 'false');
        expect((await scanned(dialog)).endsWith(plain)).toBe(true);
        expect((await page.evaluate(() => document.documentElement.outerHTML)).includes(PIN)).toBe(false);
      };
      await expectNoPin();
      await dialog.getByRole('button', { name: 'Copy link without PIN' }).click();

      await withPin.click();
      await expect(withPin).toHaveAttribute('aria-pressed', 'true');
      await expect(dialog).toContainText('only inside your team');
      expect((await scanned(dialog)).endsWith(`${plain}#pin=${PIN}`)).toBe(true);
      await dialog.getByRole('button', { name: 'Copy link with PIN' }).click();
      const copied = (await shared()).copied;
      expect(copied).toHaveLength(2);
      expect(copied[0]!.endsWith(plain)).toBe(true);
      expect(copied[1]!.endsWith(`${plain}#pin=${PIN}`)).toBe(true);
      // Even then only in the link itself: not in attributes (labels, titles) or in the page title.
      expect(await page.evaluate(pin => document.title.includes(pin) || Array.from(document.querySelectorAll('*'))
        .some(el => Array.from(el.attributes).some(attr => attr.value.includes(pin))), PIN)).toBe(false);

      await without.click();
      await expectNoPin();
      // The choice is not remembered: the dialog opens without PIN again.
      await withPin.click();
      await page.keyboard.press('Escape');
      await page.locator('#copyRoomLink').click();
      await expectNoPin();
      expect(logs.some(line => line.includes(PIN))).toBe(false);
    } finally { await context.close(); }
  });

  test('host: an unknown PIN is asked for once; cancelling returns to the link without PIN', async ({ browser }) => {
    const { context, page } = await openPage(browser, { viewport: { width: 1280, height: 800 } });
    try {
      const { code, grant } = await permanentRoom(page);
      await enter(page, code, grant);
      await waitHostRole(page);
      await page.locator('#copyRoomLink').click();
      const dialog = dialogOf(page), prompt = dialogOf(page, 'Share link with PIN');
      const withPin = dialog.getByRole('button', { name: 'With PIN', exact: true });
      await withPin.click();
      await expect(prompt).toBeVisible();
      await page.keyboard.press('Escape');
      await expect(dialog.getByRole('button', { name: 'Without PIN', exact: true })).toHaveAttribute('aria-pressed', 'true');
      await withPin.click();
      await prompt.getByRole('button', { name: 'Cancel' }).click();
      await expect(dialog).toBeVisible();
      await withPin.click();
      await prompt.locator('input.pp-pin-input').fill('918273');
      await prompt.getByRole('button', { name: 'Continue' }).click();
      await expect(prompt).toContainText('Wrong PIN');
      await prompt.locator('input.pp-pin-input').fill(PIN);
      await prompt.getByRole('button', { name: 'Continue' }).click();
      await expect(withPin).toHaveAttribute('aria-pressed', 'true');
      expect((await scanned(dialog)).endsWith(`#pin=${PIN}`)).toBe(true);
      await page.keyboard.press('Escape');
      await expect(page.locator('#copyRoomLink')).toBeFocused();
      await page.locator('#copyRoomLink').click();
      await withPin.click(); // known now
      await expect(withPin).toHaveAttribute('aria-pressed', 'true');
    } finally { await context.close(); }
  });

  test('guests get the link without PIN; losing the host role withdraws the PIN from an open dialog', async ({ browser }) => {
    const host = await openPage(browser, { viewport: { width: 1280, height: 800 } });
    const guest = await openPage(browser, { viewport: { width: 1280, height: 800 } });
    try {
      const { code, grant } = await permanentRoom(host.page);
      await enter(host.page, code, grant, 'Host', true);
      await waitHostRole(host.page);
      const joined = await guest.page.request.post(`/api/persistent-rooms/${code}/join`, { data: { pin: PIN } });
      await enter(guest.page, code, (await joined.json()).joinGrant, 'Guest', true);
      await guest.page.locator('#copyRoomLink').click();
      const dialog = dialogOf(guest.page);
      await expect(dialog).toContainText('The host knows it');
      await expect(dialog.getByRole('button', { name: 'With PIN', exact: true })).toHaveCount(0);
      expect((await scanned(dialog)).includes(PIN)).toBe(false);

      const own = dialogOf(host.page);
      await host.page.locator('#copyRoomLink').click();
      await own.getByRole('button', { name: 'With PIN', exact: true }).click();
      expect((await scanned(own)).includes(PIN)).toBe(true);
      // The page behind the dialog is inert, so the hand-over is triggered by script.
      await host.page.evaluate(() => {
        window.confirm = () => true;
        const row = Array.from(document.querySelectorAll('.participant-row')).find(el => el.textContent!.includes('Guest'))!;
        (row.querySelector('.participant-more') as HTMLElement).click();
        (document.querySelector('#participantActionMenu .row-action.host') as HTMLElement).click();
      });
      await expect(own).toContainText('The host knows it');
      expect((await scanned(own)).includes(PIN)).toBe(false);
    } finally { await host.context.close(); await guest.context.close(); }
  });
});
