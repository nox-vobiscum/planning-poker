import { test, expect } from '@playwright/test';

function contrast(first: string, second: string): number {
  function luminance(color: string): number {
    const scale = color.startsWith('color(srgb ') ? 1 : 255;
    const channels = color.match(/[\d.]+/g)!.slice(0, 3).map(Number).map(value => {
      const normalized = value / scale;
      return normalized <= 0.04045 ? normalized / 12.92 : ((normalized + 0.055) / 1.055) ** 2.4;
    });
    return channels[0]! * 0.2126 + channels[1]! * 0.7152 + channels[2]! * 0.0722;
  }
  const [lighter, darker] = [luminance(first), luminance(second)].sort((a, b) => b - a);
  return (lighter! + 0.05) / (darker! + 0.05);
}

for (const theme of ['light', 'dark', 'system']) {
  test(`info page surfaces stay readable and bounded in ${theme}`, async ({ page }, testInfo) => {
    await page.emulateMedia({ colorScheme: 'light', reducedMotion: 'reduce' });
    await page.addInitScript(({ theme }) => {
      localStorage.setItem('planningpoker-theme', theme);
    }, { theme });
    for (const width of [375, 1280]) {
      await page.setViewportSize({ width, height: 700 });
      await page.goto('/privacy?lang=en');
      const surface = page.locator('.info-note').first();
      const colors = await surface.evaluate(el => {
        const card = getComputedStyle(el), text = getComputedStyle(el.querySelector('li')!);
        return { background: card.backgroundColor, text: text.color, border: card.borderTopStyle };
      });
      const bodyBackground = await page.locator('body').evaluate(el => getComputedStyle(el).backgroundColor);
      const muted = await page.locator('.info-article dd').first().evaluate(el => getComputedStyle(el).color);
      expect(colors.background).not.toBe(bodyBackground);
      expect(colors.border).toBe('solid');
      expect(contrast(colors.background, colors.text)).toBeGreaterThanOrEqual(4.5);
      expect(contrast(bodyBackground, muted)).toBeGreaterThanOrEqual(4.5);
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
      if (width === 375 && theme !== 'system') {
        await page.screenshot({ path: testInfo.outputPath(`${theme}-privacy.png`), fullPage: true, animations: 'disabled' });
      }
    }
    if (theme === 'system') {
      const before = await page.locator('.info-note').first().evaluate(el => getComputedStyle(el).backgroundColor);
      await page.emulateMedia({ colorScheme: 'dark' });
      const after = await page.locator('.info-note').first().evaluate(el => getComputedStyle(el).backgroundColor);
      expect(after).not.toBe(before);
      await expect(page.locator('html')).not.toHaveAttribute('data-theme', /.+/);
    }
  });
}
