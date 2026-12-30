import { expect, test, type Page } from '@playwright/test';
import { newRoomCode, roomUrlFor } from './utils/env';

const PAGES = [
  { path: '/about', en: 'About Planning Poker', de: 'Über Planning Poker' },
  { path: '/faq', en: 'Frequently asked questions', de: 'Häufige Fragen' },
  { path: '/imprint', en: 'Imprint', de: 'Impressum' },
  { path: '/privacy', en: 'Privacy Policy', de: 'Datenschutz' },
] as const;
const ORDER = PAGES.map(page => page.path);

const hasPermanentRooms = async (page: Page) =>
  (await page.request.get('/api/persistent-rooms/config')).status() === 200;
const switchLanguage = (page: Page, language: 'de' | 'en') =>
  page.evaluate(code => (window as any).PPUI.setLanguage(code), language);
const hrefs = (page: Page, selector: string) =>
  page.locator(selector).evaluateAll(links => links.map(link => link.getAttribute('href')));

test('menu and info pages link all four pages in the same order', async ({ page }) => {
  for (const path of ['/', ...ORDER, '/invite', `/room?roomCode=${newRoomCode()}&participantName=Check`]) {
    await page.goto(path);
    expect(await hrefs(page, '.menu-information a')).toEqual(ORDER);
  }
  for (const { path } of PAGES) {
    await page.goto(path);
    expect(await hrefs(page, '.info-links a')).toEqual(ORDER);
    await expect(page.locator('.info-links a[aria-current="page"]')).toHaveAttribute('href', path);
  }
});

for (const { path, en, de } of PAGES) {
  test(`${path} switches between equivalent languages and fits every width`, async ({ page }) => {
    for (const width of [320, 1280]) {
      await page.setViewportSize({ width, height: 700 });
      const response = await page.goto(`${path}?lang=en`);
      expect(response?.status()).toBe(200);
      const article = page.locator('.info-article');
      const structure = () => article.evaluate(el => Array.from(el.querySelectorAll('*')).map(node => node.tagName).join());
      await expect(page.locator('h1')).toHaveText(en);
      await expect(article).toHaveAttribute('lang', 'en');
      const english = await structure();
      await switchLanguage(page, 'de');
      await expect(page.locator('h1')).toHaveText(de);
      await expect(page.locator('h1')).toHaveCount(1);
      await expect(article).toHaveAttribute('lang', 'de');
      expect((await structure()).replace(/,B/g, '')).toBe(english.replace(/,B/g, ''));
      await switchLanguage(page, 'en');
      await expect(page.locator('h1')).toHaveText(en);
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    }
  });
}

test('the way back stays visible while a long page scrolls', async ({ page }) => {
  for (const width of [375, 1280]) {
    await page.setViewportSize({ width, height: 700 });
    await page.goto('/privacy?lang=en');
    const link = page.locator('#roomReturnLink');
    await expect(link).toBeInViewport();
    await page.evaluate(() => scrollTo(0, document.querySelector('.info-article')!.scrollHeight - 300));
    await expect(link).toBeInViewport({ ratio: 1 });
    expect((await link.boundingBox())!.height).toBeGreaterThanOrEqual(44);
  }
});

test('the way back leads to the page visited before', async ({ page }) => {
  const link = page.locator('#roomReturnLink');
  await page.goto('/privacy?lang=en');
  await expect(link).toHaveAccessibleName('Go to the start page');
  await expect(link).toHaveAttribute('href', '/');

  await page.goto('/');
  await page.goto('/faq');
  await expect(link).toHaveAccessibleName('Back to the start page');
  await page.locator('.info-links a[href="/imprint"]').click();
  await expect(link).toHaveAccessibleName('Back to the start page');

  const invited = newRoomCode();
  await page.goto(`/invite?roomCode=${invited}`);
  await page.goto('/privacy');
  await expect(link).toHaveAccessibleName('Back to the invitation');
  await link.click();
  await expect(page).toHaveURL(new RegExp(`/invite\\?roomCode=${invited}$`));

  const room = newRoomCode('BACK');
  await page.goto(roomUrlFor('Returner', room));
  await expect.poll(() => page.evaluate(() => sessionStorage.getItem('pp-info-origin'))).toBe('room');
  await page.goto('/about');
  await page.goto('/faq');
  await expect(link).toHaveAccessibleName(`Return to room ${room}`);
});

test('FAQ answers open with the keyboard and name the deletion period', async ({ page }) => {
  await page.goto('/faq?lang=en');
  const first = page.locator('.info-article details').first();
  await expect(first).not.toHaveAttribute('open', '');
  await first.locator('summary').focus();
  await page.keyboard.press('Enter');
  await expect(first.locator('p').first()).toBeVisible();
  await expect(page.locator('.info-article')).toContainText('48 hours after someone was last in the room');
});

test('privacy page names every required item', async ({ page }) => {
  for (const [language, items] of Object.entries({
    en: ['Roland B. Seper', 'kontakt@rbsnet.at', 'Art. 6(1)(f) GDPR', '48 hours', 'Koyeb', '30 days', 'Gmail',
      'standard contractual clauses', 'JSESSIONID', 'Right to object', 'Austrian Data Protection Authority', 'voluntary'],
    de: ['Roland B. Seper', 'kontakt@rbsnet.at', 'Art. 6 Abs. 1 lit. f DSGVO', '48 Stunden', 'Koyeb', '30 Tagen', 'Gmail',
      'Standardvertragsklauseln', 'JSESSIONID', 'Widerspruchsrecht', 'Datenschutzbehörde', 'freiwillig'],
  })) {
    await page.goto('/privacy');
    await switchLanguage(page, language as 'de' | 'en');
    await expect(page.locator('.info-article')).toHaveAttribute('lang', language);
    for (const item of items) await expect(page.locator('.info-article')).toContainText(item);
    // Permanent rooms are only described where they exist.
    await expect(page.locator('.info-article').getByRole('heading', { name: /^(Permanent rooms|Dauerhafte Räume)$/ }))
      .toHaveCount(await hasPermanentRooms(page) ? 1 : 0);
  }
});
