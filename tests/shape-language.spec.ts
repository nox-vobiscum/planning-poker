import { expect, test } from '@playwright/test';

for (const theme of ['light', 'dark', 'system']) {
  for (const width of [375, 1280]) {
    test(`shape families ${theme} at ${width}px`, async ({ baseURL, page, browserName }, testInfo) => {
          await page.setViewportSize({ width, height: 800 });
          await page.emulateMedia({ colorScheme: 'light' });
          await page.addInitScript(({ theme }) => {
            localStorage.setItem('planningpoker-theme', theme);
          }, { theme });
          await page.goto(`${baseURL}/?lang=en`);
          const measure = async (selector: string) => page.locator(selector).evaluate(el => {
            const css = getComputedStyle(el);
            const rect = el.getBoundingClientRect();
            return {
              radius: css.borderRadius,
              width: rect.width,
              height: rect.height,
              border: `${css.borderTopWidth} ${css.borderTopStyle} ${css.borderTopColor}`,
              background: css.backgroundColor,
              shadow: css.boxShadow,
            };
          });

          expect((await measure('#nameInput')).radius).toBe('14px');
          expect((await measure('#joinForm .button')).radius).toBe('14px');
          expect((await measure('.landing-card')).radius).toBe('20px');

          const trigger = page.locator('#menuButton');
          await trigger.focus();
          await expect(trigger).toHaveCSS('outline-style', 'solid');
          await page.keyboard.press('Enter');
          await expect(page.locator('.menu-panel')).toBeFocused();
          const menuButton = await measure('#menuButton');
          expect(menuButton.radius).toBe('14px');
          expect([menuButton.width, menuButton.height]).toEqual([44, 44]);
          const menuTheme = await measure('#menuTheme');
          const language = await measure('#menuLang');
          expect(language.radius).toBe('10px');
          expect(menuTheme.radius).toBe(language.radius);
          expect(menuTheme.border).toBe(language.border);
          expect(menuTheme.height).toBeCloseTo(40, 1);
          expect(language.height).toBeCloseTo(menuTheme.height, 1);
          expect((await measure('.menu-panel')).radius).toBe('20px');
          expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
          if (theme === 'dark') {
            await page.screenshot({ path: testInfo.outputPath(`${browserName}-${width}.png`), animations: 'disabled' });
          }
    });
  }
}
