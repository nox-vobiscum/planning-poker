import { test, expect } from '@playwright/test';
import { newRoomCode, roomUrlFor } from './utils/env';

const SPECIALS: Array<[string, string]> = [
  ['coffee', '☕'], ['speech', '💬'], ['telescope', '🔭'], ['relevance', '🎯'],
  ['waiting', '⏳'], ['dependency', '🔗'], ['risk', '⚠️'],
];

test('special cards are drawn as pictograms in the menu palette, card grid and vote chips', async ({ page }, testInfo) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.goto(roomUrlFor('Host', newRoomCode('SC010')) + '&lang=en');
  await expect(page.locator('body')).toHaveClass(/is-host/);

  // Menu palette: one symbol per special, no emoji text.
  await page.locator('#menuButton').click();
  const specialsToggle = page.locator('#menuSpecialsToggle');
  if (!await specialsToggle.isChecked()) await specialsToggle.click();
  await expect(page.locator('#rowSpecialsPick')).toBeVisible();
  for (const [id] of SPECIALS) {
    const button = page.locator(`#rowSpecialsPick .spc[data-id="${id}"]`);
    await expect(button.locator('use')).toHaveAttribute('href', `#pp-icon-special-${id}`);
    await expect(button).toHaveAttribute('aria-label', /.+/);
    expect((await button.textContent())!.trim()).toBe('');
  }
  await page.locator('#rowSpecialsPick .spc[data-id="telescope"]').scrollIntoViewIfNeeded();
  await page.locator('#rowSpecialsPick .spc[data-id="telescope"]').click();
  await page.locator('#rowSpecialsPick .spc[data-id="coffee"]').click();
  await page.screenshot({ path: testInfo.outputPath('special-menu.png'), animations: 'disabled' });
  await page.keyboard.press('Escape');

  // Card grid: pictogram with the emoji kept as data value and a descriptive accessible name.
  for (const value of ['❓', '☕', '🔭']) {
    const card = page.locator(`#cardGrid button[data-value="${value}"]`);
    await expect(card).toBeVisible();
    await expect(card.locator('svg.pp-special-icon')).toHaveCount(1);
    await expect(card).toHaveAccessibleName(/.{8,}/);
    expect((await card.textContent())!.trim()).toBe('');
    await expect.poll(async () => (await card.locator('svg').boundingBox())?.width ?? 0).toBeGreaterThanOrEqual(20);
  }
  await expect(page.locator('#cardGrid button[data-value="❓"] use')).toHaveAttribute('href', '#pp-icon-special-question');
  await expect(page.locator('#cardGrid button[data-value="🔭"] use')).toHaveAttribute('href', '#pp-icon-special-telescope');

  // Vote chip after reveal.
  await page.locator('#cardGrid button[data-value="🔭"]').click();
  await page.locator('#revealButton').click();
  const chip = page.locator('#liveParticipantList .vote-chip[data-value="🔭"]');
  await expect(chip).toBeVisible();
  await expect(chip).toHaveClass(/special/);
  await expect(chip).toHaveAttribute('role', 'img');
  await expect(chip).toHaveAccessibleName(/.+/);
  await expect(chip.locator('use')).toHaveAttribute('href', '#pp-icon-special-telescope');
  await page.screenshot({ path: testInfo.outputPath('special-chip.png'), animations: 'disabled' });
});

test('the topic panel uses the ticket symbol and the history row its own symbol', async ({ page }) => {
  await page.goto(roomUrlFor('Host', newRoomCode('SC011')) + '&lang=en');
  await expect(page.locator('body')).toHaveClass(/is-host/);
  await expect(page.locator('#topicRow .topic-panel-icon use')).toHaveAttribute('href', '#pp-icon-ticket');
  await expect(page.locator('#rowHistory .mi-icon use')).toHaveAttribute('href', '#pp-icon-history');
});

test('the specials row explains itself with a pictogram tooltip instead of a native title', async ({ page }, testInfo) => {
  await page.goto(roomUrlFor('Host', newRoomCode('SC012')) + '&lang=en');
  await expect(page.locator('body')).toHaveClass(/is-host/);
  await page.locator('#menuButton').click();
  const row = page.locator('#rowSpecials');
  await expect(row).not.toHaveAttribute('title', /.+/);
  const tip = page.locator('#specialsTip');
  await expect(tip).toBeHidden();
  await row.locator(':scope > .switch-text').hover();
  await expect(tip).toBeVisible();
  await expect(tip).toContainText('Allow special cards');
  await expect(tip.locator('svg.pp-special-icon')).toHaveCount(3);
  await expect(tip.locator('use').first()).toHaveAttribute('href', '#pp-icon-special-question');
  await page.screenshot({ path: testInfo.outputPath('specials-tip.png'), animations: 'disabled' });
  await page.mouse.move(0, 0);
  await expect(tip).toBeHidden();
  await page.locator('#menuSpecialsToggle').focus();
  await expect(tip).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(tip).toBeHidden();
});

test('specials are tinted by group (icon only), ordered neutral, clarify, blocker, with a summary below the result', async ({ page }, testInfo) => {
  await page.emulateMedia({ reducedMotion: 'reduce', colorScheme: 'dark' });
  await page.goto(roomUrlFor('Host', newRoomCode('SC013')) + '&lang=en');
  await expect(page.locator('body')).toHaveClass(/is-host/);
  await page.locator('#menuButton').click();
  const specialsToggle = page.locator('#menuSpecialsToggle');
  if (!await specialsToggle.isChecked()) await specialsToggle.click();
  await expect(page.locator('#rowSpecialsPick')).toBeVisible();
  expect(await page.locator('#rowSpecialsPick .spc').evaluateAll(els => els.map(el => (el as HTMLElement).dataset.id)))
    .toEqual(SPECIALS.map(([id]) => id));
  await page.locator('#rowSpecialsPick #spcSelectAll').click();
  await page.keyboard.press('Escape');

  // The deck re-renders after the palette changes, so read the colour through a retrying poll.
  const toneOf = async (value: string) => {
    let colour = '';
    await expect.poll(async () => {
      colour = await page.locator(`#cardGrid button[data-value="${value}"] svg`).evaluate(el => el.isConnected ? getComputedStyle(el).color : '').catch(() => '');
      return colour;
    }).not.toBe('');
    return colour;
  };
  const clarify = await toneOf('🔭');
  const blocker = await toneOf('⚠️');
  const neutral = await toneOf('☕');
  expect(new Set([clarify, blocker, neutral]).size).toBe(3);
  expect(await toneOf('💬')).toBe(clarify);
  expect(await toneOf('🎯')).toBe(clarify);
  expect(await toneOf('❓')).toBe(clarify);
  expect(await toneOf('🔗')).toBe(blocker);
  expect(await toneOf('⏳')).toBe(blocker);

  await expect(page.locator('#specialSummary')).toBeHidden();
  await page.locator('#cardGrid button[data-value="⚠️"]').click();
  await page.locator('#revealButton').click();
  const chip = page.locator('#liveParticipantList .vote-chip[data-value="⚠️"]');
  await expect(chip).toBeVisible();
  await expect.poll(() => chip.locator('svg').evaluate(el => el.isConnected ? getComputedStyle(el).color : '').catch(() => '')).toBe(blocker);
  // The chip frame stays neutral so number colours are not affected.
  const specialChipBorder = await chip.evaluate(el => getComputedStyle(el).borderTopColor);
  expect(specialChipBorder).not.toBe(blocker);
  const summary = page.locator('#specialSummary');
  await expect(summary).toBeVisible();
  await expect(summary).toContainText('Blockers');
  await expect(summary.locator('.special-flag')).toHaveCount(1);
  await expect(summary.locator('.special-flag b')).toHaveText('1');
  await page.screenshot({ path: testInfo.outputPath('special-summary.png'), animations: 'disabled' });
  await page.locator('#resetButton').click();
  await expect(summary).toBeHidden();
});
