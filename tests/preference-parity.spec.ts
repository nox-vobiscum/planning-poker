import { test, expect } from '@playwright/test';

for (const theme of ['light', 'dark', 'system']) {
  test(`compact preferences share geometry and states: ${theme}`, async ({ page }) => {
    await page.emulateMedia({ colorScheme: 'light', reducedMotion: 'reduce' });
    await page.addInitScript(({ theme }) => {
      localStorage.setItem('planningpoker-theme', theme);
    }, { theme });
    await page.goto('/?lang=en');
    await page.evaluate(() => (window as any).PPUI.ready);
    for (const width of [320, 375, 768, 769, 1280]) {
      await page.setViewportSize({ width, height: 900 });
      const hamburger = await page.locator('#menuButton').boundingBox();
      expect(hamburger!.height).toBe(44);
      await expect(page.locator('.desktop-language, .desktop-theme').filter({visible:true})).toHaveCount(0);
      await page.locator('#menuButton').click();
      const selectors = ['#menuTheme', '#menuLang'];
      const reference = await page.locator('#hcLang').evaluate(el => {
        const css = getComputedStyle(el);
        return [css.backgroundColor, css.borderRadius, css.padding, css.gap, css.boxShadow];
      });
      for (const selector of selectors) {
        const control = page.locator(selector);
        await expect(control).toBeVisible();
        const box = (await control.boundingBox())!;
        expect(box.height).toBe(40);
        expect(box.x + box.width).toBeLessThanOrEqual(width);
        expect(await control.evaluate(el => {
          const css = getComputedStyle(el);
          return [css.backgroundColor, css.borderRadius, css.padding, css.gap, css.boxShadow];
        })).toEqual(reference);
        const active = control.locator('[aria-pressed="true"]');
        const inactive = control.locator('[aria-pressed="false"]').first();
        expect(await active.evaluate(el => getComputedStyle(el).color))
          .not.toBe(await inactive.evaluate(el => getComputedStyle(el).color));
        expect((await active.boundingBox())!.height).toBe(30);
      }
      await page.locator('#menuCloseButton').click();
    }
    if (theme === 'system') {
      await page.emulateMedia({ colorScheme: 'dark' });
      await expect(page.locator('#hcThemeSystem')).toHaveAttribute('aria-pressed', 'true');
    }
  });
}
