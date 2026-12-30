import { expect, test, type Page } from '@playwright/test';
import { newRoomCode, roomUrlFor } from './utils/env';

const phone = { viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true };

/** Replaces the browser API: `held` counts active locks, `refuse` simulates Low Power Mode. */
async function fakeWakeLock(page: Page) {
  await page.addInitScript(() => {
    const fake = { held: 0, refuse: false, current: null as null | (EventTarget & { release(): Promise<void> }) };
    (window as any).__wake = fake;
    Object.defineProperty(navigator, 'wakeLock', { configurable: true, value: {
      async request() {
        if (fake.refuse) throw new DOMException('refused', 'NotAllowedError');
        let active = true;
        const lock = Object.assign(new EventTarget(), { async release() {
          if (!active) return;
          active = false;
          fake.held--;
          lock.dispatchEvent(new Event('release'));
        } });
        fake.held++;
        fake.current = lock;
        return lock;
      },
    } });
  });
}
const held = (page: Page) => page.evaluate(() => (window as any).__wake.held);

test.describe('phone', () => {
  test.use(phone);

  test('the screen stays on by default and the menu row switches it off for good', async ({ page }, testInfo) => {
    await fakeWakeLock(page);
    await page.goto(roomUrlFor('Host', newRoomCode('WAKE')) + '&lang=de');
    await expect.poll(() => held(page)).toBe(1);

    await page.locator('#menuButton').click();
    const row = page.locator('#rowWakeLock');
    const toggle = page.locator('#menuWakeLockToggle');
    await expect(row).toBeVisible();
    await expect(row.locator('strong')).toHaveText('Bildschirm anlassen');
    await expect(page.locator('#menuWakeLockStatus')).toHaveText('Aktiv, solange der Raum genutzt wird');
    await expect(toggle).toBeChecked();
    const y = async (selector: string) => (await page.locator(selector).boundingBox())!.y;
    expect(await y('#rowWakeLock')).toBeGreaterThan(await y('#rowParticipation'));
    expect(await y('#rowWakeLock')).toBeLessThan(await y('#menuSecondaryHeading'));
    await row.scrollIntoViewIfNeeded();
    await page.screenshot({ path: testInfo.outputPath('wake-lock-row.png'), animations: 'disabled' });

    await row.locator('strong').click();
    await expect(toggle).not.toBeChecked();
    await expect(toggle).toHaveAttribute('aria-checked', 'false');
    await expect(page.locator('#menuWakeLockStatus')).toHaveText('Der Bildschirm darf ausgehen');
    await expect.poll(() => held(page)).toBe(0);

    await page.reload();
    await page.locator('#menuButton').click();
    await expect(toggle).not.toBeChecked();
    expect(await held(page)).toBe(0);
    await toggle.check();
    await expect.poll(() => held(page)).toBe(1);
    expect(await page.evaluate(() => localStorage.getItem('pp-keep-screen-on'))).toBeNull();
  });

  test('a refusal is shown and the next tap tries again', async ({ page }) => {
    await fakeWakeLock(page);
    await page.addInitScript(() => { (window as any).__wake.refuse = true; });
    await page.goto(roomUrlFor('Host', newRoomCode('WAKE')) + '&lang=en');
    await page.locator('#menuButton').click();
    await expect(page.locator('#menuWakeLockStatus')).toHaveText('Not possible right now, e.g. in Low Power Mode');
    await page.evaluate(() => { (window as any).__wake.refuse = false; });
    await page.locator('#menuPersonalHeading').click();
    await expect.poll(() => held(page)).toBe(1);
    await expect(page.locator('#menuWakeLockStatus')).toHaveText('Active while the room is in use');
  });

  test('a lock released by the browser is requested again on return', async ({ page }) => {
    await fakeWakeLock(page);
    await page.goto(roomUrlFor('Host', newRoomCode('WAKE')));
    // The first room state counts as use and requests the lock too. Release it only after that.
    await expect(page.locator('body')).toHaveClass(/is-host/);
    await expect.poll(() => held(page)).toBe(1);
    const afterRelease = await page.evaluate(async () => {
      const wake = (window as any).__wake;
      await wake.current.release();
      return wake.held;
    });
    expect(afterRelease).toBe(0);
    await page.evaluate(() => document.dispatchEvent(new Event('visibilitychange')));
    await expect.poll(() => held(page)).toBe(1);
  });

  test('an unused room lets the screen turn off after 20 minutes', async ({ page }) => {
    await fakeWakeLock(page);
    await page.clock.install();
    await page.goto(roomUrlFor('Host', newRoomCode('WAKE')));
    await expect(page.locator('body')).toHaveClass(/is-host/);
    await expect.poll(() => held(page)).toBe(1);
    await page.clock.fastForward('19:00');
    expect(await held(page)).toBe(1);
    await page.clock.fastForward('02:00');
    await expect.poll(() => held(page)).toBe(0);
    await page.locator('#menuButton').click();
    await expect.poll(() => held(page)).toBe(1);
  });

  test('without browser support the row stays hidden', async ({ page }) => {
    await page.addInitScript(() => { delete (Navigator.prototype as any).wakeLock; });
    await page.goto(roomUrlFor('Host', newRoomCode('WAKE')));
    await page.locator('#menuButton').click();
    await expect(page.locator('#rowParticipation')).toBeVisible();
    await expect(page.locator('#rowWakeLock')).toBeHidden();
  });
});

test('desktop browsers neither hold a lock nor show the row', async ({ page }) => {
  await fakeWakeLock(page);
  await page.goto(roomUrlFor('Host', newRoomCode('WAKE')));
  await page.locator('#menuButton').click();
  await expect(page.locator('#rowParticipation')).toBeVisible();
  await expect(page.locator('#rowWakeLock')).toBeHidden();
  expect(await held(page)).toBe(0);
});
