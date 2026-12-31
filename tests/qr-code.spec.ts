import { expect, test, type Page } from '@playwright/test';
import { newRoomCode, roomUrlFor } from './utils/env';
import { readQr } from './utils/qr-reader';

/**
 * qr.js against an independent reader. The codes were also checked with ZBar when the generator was repaired; the
 * reader here follows the specification, so the regression test needs no extra package.
 */
const LINK = 'https://planning-poker.at/invite?roomCode=K7M2P';

/** Draws one pixel per module and returns the rows of modules. */
async function draw(page: Page, text: string, ecl = 'M', quiet = 0): Promise<string[]> {
  return page.evaluate(({ text, ecl, quiet }) => {
    const canvas = document.createElement('canvas');
    (window as any).SimpleQR.drawTo(canvas, text, { cell: 1, quiet, ecl });
    const { data, width, height } = canvas.getContext('2d')!.getImageData(0, 0, canvas.width, canvas.height);
    return Array.from({ length: height }, (_, y) =>
      Array.from({ length: width }, (_, x) => (data[(y * width + x) * 4]! < 128 ? '1' : '0')).join(''));
  }, { text, ecl, quiet });
}

test.beforeEach(async ({ page }) => {
  await page.goto(roomUrlFor('Host', newRoomCode('QR')) + '&lang=en');
  await page.waitForFunction(() => !!(window as any).SimpleQR);
});

test('invitation links with and without PIN can be read back', async ({ page }) => {
  for (const text of [LINK, LINK + '#pin=482913', 'http://localhost:8080/invite?roomCode=K7M2P', 'http://a.at']) {
    expect(readQr(await draw(page, text))).toMatchObject({ text, level: 'M' });
  }
});

test('every version and error correction level can be read back', async ({ page }) => {
  const long = (LINK + '#pin=482913' + 'abcdefghijklmnopqrstuvwxyz0123456789-_'.repeat(6)).slice(0, 271);
  // Largest number of characters per version, from the specification
  const capacity = {
    L: [17, 32, 53, 78, 106, 134, 154, 192, 230, 271], M: [14, 26, 42, 62, 84, 106, 122, 152, 180, 213],
    Q: [11, 20, 32, 46, 60, 74, 86, 108, 130, 151], H: [7, 14, 24, 34, 44, 58, 64, 84, 98, 119],
  };
  for (const [level, sizes] of Object.entries(capacity)) {
    for (const [index, size] of sizes.entries()) {
      const text = long.slice(0, size);
      expect(readQr(await draw(page, text, level)), `${level} with ${size} characters`).toEqual({ text, version: index + 1, level });
    }
  }
});

test('a text that does not fit is refused instead of drawn unreadable', async ({ page }) => {
  await expect(draw(page, 'x'.repeat(214))).rejects.toThrow(/too long/);
});

test('the light border has the requested width', async ({ page }) => {
  const rows = await draw(page, LINK, 'M', 4);
  expect(readQr(rows.slice(4, -4).map(row => row.slice(4, -4))).text).toBe(LINK);
  expect([...rows.slice(0, 4), ...rows.slice(-4)].join('')).not.toContain('1');
  expect(rows.every(row => /^0000.*0000$/.test(row))).toBe(true);
});
