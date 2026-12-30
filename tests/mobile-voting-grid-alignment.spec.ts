import { expect, test, type Page } from '@playwright/test';
import {
  ensureMenuClosed,
  ensureMenuOpen,
  newRoomCode,
  roomUrlFor,
  setSequenceViaEvent,
  waitAppReady,
} from './utils/helpers';

// The mobile card row is one start-aligned, sideways scrolling track: centring an overflowing flex row
// would make the first cards unreachable.
async function expectScrollingRow(page: Page) {
  const geometry = await page.locator('#cardGrid').evaluate(grid => {
    const gridRect = grid.getBoundingClientRect();
    const buttons = Array.from(grid.querySelectorAll('button')).map(button => button.getBoundingClientRect());
    return {
      singleRow: new Set(buttons.map(rect => Math.round(rect.top))).size === 1,
      firstReachable: buttons[0].left - gridRect.left <= 4 && grid.scrollLeft === 0,
      overflow: document.documentElement.scrollWidth - innerWidth,
      cardSizes: [...new Set(buttons.map(rect => `${Math.round(rect.width * 10) / 10}x${Math.round(rect.height)}`))],
    };
  });

  expect(geometry.singleRow).toBe(true);
  expect(geometry.firstReachable).toBe(true);
  expect(geometry.overflow).toBeLessThanOrEqual(1);
  expect(geometry.cardSizes).toHaveLength(1);
  expect(Number(geometry.cardSizes[0].split('x')[1])).toBeGreaterThanOrEqual(76);
}

for (const width of [320, 375, 393, 430]) {
  test(`mobile voting row is a start-aligned scrolling track at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 852 });
    await page.goto(roomUrlFor('Grid Host', newRoomCode('GRID')));
    await waitAppReady(page);

    await expectScrollingRow(page);

    await setSequenceViaEvent(page, 'fib.enh');
    await expect(page.locator('#cardGrid button[data-value="100"]')).toBeVisible();
    await expectScrollingRow(page);

    await setSequenceViaEvent(page, 'tshirt');
    await expect(page.locator('#cardGrid button[data-value="XXL"]')).toBeVisible();
    await expectScrollingRow(page);

    if (width === 393) {
      await ensureMenuOpen(page);
      const toggle = page.locator('#menuSpecialsToggle');
      if (!(await toggle.isChecked())) await toggle.click({ force: true });
      const coffee = page.locator('#rowSpecialsPick .spc[data-id="coffee"]');
      await expect(coffee).toBeVisible();
      if (await coffee.getAttribute('aria-pressed') !== 'true') await coffee.click({ force: true });
      await ensureMenuClosed(page);
      await expect(page.locator('#cardGrid button[data-value="☕"]')).toBeVisible();
      await expectScrollingRow(page);
    }
  });
}

test('desktop voting grid keeps its existing intrinsic layout', async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 900 });
  await page.goto(roomUrlFor('Desktop Host', newRoomCode('GRID-DESKTOP')));
  await waitAppReady(page);
  await expect(page.locator('#cardGrid')).toHaveCSS('width', /\d+px/);
  expect(await page.locator('#cardGrid').evaluate(grid => grid.getBoundingClientRect().width)).toBeLessThan(800);
});

for (const width of [320, 375, 393, 430]) {
  test(`mobile card row signals sideways scrolling at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 852 });
    await page.goto(roomUrlFor('Scroll Host', newRoomCode('SCROLL')));
    await waitAppReady(page);
    await setSequenceViaEvent(page, 'fib.enh');
    const scroller = page.locator('#cardScroller');
    const grid = page.locator('#cardGrid');
    await expect(scroller).toHaveClass(/is-overflowing/);
    await expect(scroller).toHaveClass(/can-scroll-right/);
    await expect(scroller).not.toHaveClass(/can-scroll-left/);
    await expect(grid).toHaveAttribute('aria-label', /swipe sideways/i);

    // The next card peeks in: the last card intersecting the row is cut off at the right edge.
    const cutOff = await grid.evaluate(el => {
      const rect = el.getBoundingClientRect();
      const visible = Array.from(el.querySelectorAll('button')).filter(b => b.getBoundingClientRect().left < rect.right - 1);
      const last = visible[visible.length - 1].getBoundingClientRect();
      return { overlap: last.right - rect.right, width: last.width };
    });
    expect(cutOff.overlap).toBeGreaterThan(cutOff.width * 0.25);
    expect(cutOff.overlap).toBeLessThan(cutOff.width * 0.75);

    const hint = page.locator('.card-scroll-hint');
    const track = page.locator('.card-scroll-track');
    await expect(hint).toHaveCSS('opacity', /0\.9/);
    await expect(track).toBeVisible();

    await grid.evaluate(el => { el.scrollLeft = 200; });
    await expect(scroller).toHaveClass(/can-scroll-left/);
    await expect(scroller).toHaveClass(/has-scrolled/);
    await expect(hint).toHaveCSS('opacity', '0');

    await grid.evaluate(el => { el.scrollLeft = el.scrollWidth; });
    await expect(scroller).not.toHaveClass(/can-scroll-right/);
  });
}

test('desktop card grid has no sideways-scroll affordance', async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 900 });
  await page.goto(roomUrlFor('Desktop Scroll', newRoomCode('SCROLL-D')));
  await waitAppReady(page);
  await expect(page.locator('.card-scroll-hint')).toBeHidden();
  await expect(page.locator('.card-scroll-track')).toBeHidden();
});

test('T-shirt sizes end at XXL and fill one row on desktop', async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 852 });
  await page.goto(roomUrlFor('Grid Host', newRoomCode('GRID')));
  await waitAppReady(page);
  await setSequenceViaEvent(page, 'tshirt');
  await expect(page.locator('#cardGrid button[data-value="XXL"]')).toBeVisible();
  const values = await page.locator('#cardGrid button').evaluateAll(els => els.map(el => (el as HTMLElement).dataset.value));
  expect(values.slice(0, -1)).toEqual(['XXS', 'XS', 'S', 'M', 'L', 'XL', 'XXL']); // the question mark is last
  const tops = await page.locator('#cardGrid button').evaluateAll(els => els.map(el => Math.round(el.getBoundingClientRect().top)));
  expect(new Set(tops).size).toBe(1);
});
