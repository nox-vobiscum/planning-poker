import { expect, test } from '@playwright/test';
import { COPY_LINK_IN_MENU_MAX_WIDTH, persistentRoomsEnabled } from './utils/env';

for (const { width, height } of [{ width: 320, height: 568 }, { width: 375, height: 667 }, { width: 667, height: 375 }]) {
  test(`mobile content and controls remain reachable at ${width}x${height}`, async ({ page }, testInfo) => {
    const persistent = await persistentRoomsEnabled();
    await page.setViewportSize({ width, height });
    for (const path of ['/', '/about', '/invite?roomCode=mobile-check', `/room?roomCode=mobile-${width}-${height}-${Date.now()}&participantName=Host`]) {
      await page.goto(path);
      const trigger = page.locator('#menuButton');
      await expect(trigger).toBeVisible();
      // The room page adds a history icon next to the menu button.
      await expect(page.locator('.app-header button:visible')).toHaveCount(path.startsWith('/room') ? 2 : 1);
      expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);

      if (path.startsWith('/room')) {
        await expect(page.locator('body')).toHaveClass(/is-host/);
        await expect(page.locator('#cardGrid button').first()).toBeVisible();
        await expect(page.locator('.room-manual')).toBeVisible();
      }

      await page.evaluate(() => scrollTo(0, document.documentElement.scrollHeight));
      await page.waitForFunction(() => Math.abs(scrollY + innerHeight - document.documentElement.scrollHeight) <= 2);
      const footer = page.locator('.app-footer');
      await expect(footer).toBeInViewport();
      const footerBox = await footer.boundingBox();
      expect(footerBox!.y + footerBox!.height).toBeLessThanOrEqual(height + 1);
      if (path.startsWith('/room')) {
        const lastContent = page.locator('.room-exit-row');
        await expect(lastContent).toBeVisible();
        const lastBox = await lastContent.boundingBox();
        expect(lastBox!.y + lastBox!.height).toBeLessThanOrEqual(footerBox!.y + 1);
        const action = page.locator('#revealButton:visible, #resetButton:visible');
        const actionBox = await action.boundingBox();
        if (width <= 768) {
          // Phones: the action row and the card row live in a bottom dock that stays above the footer space.
          const cardGridBox = await page.locator('#cardGrid').boundingBox();
          expect(actionBox!.y + actionBox!.height).toBeLessThanOrEqual(cardGridBox!.y + 1);
          const dock = page.locator('.vote-dock');
          expect(await dock.evaluate(el => getComputedStyle(el).position)).toBe('fixed');
          const dockBox = await dock.boundingBox();
          expect(footerBox!.y + footerBox!.height).toBeLessThanOrEqual(dockBox!.y + 1);
        }
        // Expected state is derived from the server's feature flag, never from what happens to be visible.
        const copy = page.locator('#copyRoomLink');
        if (persistent && width <= COPY_LINK_IN_MENU_MAX_WIDTH) {
          await expect(copy).toBeHidden(); // moved into the menu's Invite group (checked below)
        } else {
          await expect(copy).toBeVisible();
          await copy.scrollIntoViewIfNeeded();
          const copyBox = await copy.boundingBox();
          expect(copyBox!.width).toBeGreaterThanOrEqual(40);
          expect(copyBox!.height).toBeGreaterThanOrEqual(40);
          expect(await copy.evaluate(button => {
            const rect = button.getBoundingClientRect();
            const painted = document.elementFromPoint(rect.x + rect.width / 2, rect.y + rect.height / 2);
            return painted === button || button.contains(painted);
          })).toBe(true);
          await expect(copy).toHaveAccessibleName(/copy|kopier/i);
        }
      }

      await trigger.click();
      const panel = page.getByRole('dialog');
      await expect(panel).toBeVisible();
      expect(await panel.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true);
      const panelBox = await panel.boundingBox();
      expect(panelBox!.y).toBeGreaterThanOrEqual(0);
      expect(panelBox!.y + panelBox!.height).toBeLessThanOrEqual(height + 1);
      if (path.startsWith('/room')) {
        await page.locator('#closeRoomBtn').scrollIntoViewIfNeeded();
        await expect(page.locator('#closeRoomBtn')).toBeInViewport();
      }
      if (path.startsWith('/room') && persistent && width <= COPY_LINK_IN_MENU_MAX_WIDTH) {
        await expect(page.locator('#ppMenuCopyInvite')).toBeVisible();
      }
      await page.keyboard.press('Escape');
    }
    await page.screenshot({ path: testInfo.outputPath('room-mobile.png'), fullPage: true });
  });
}
