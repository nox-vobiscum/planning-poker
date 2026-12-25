import { expect, test, type Page } from '@playwright/test';
import { newRoomCode, roomUrlFor } from './utils/env';

async function pair(browser: any) {
  const hostContext = await browser.newContext();
  const guestContext = await browser.newContext();
  const host = await hostContext.newPage();
  const guest = await guestContext.newPage();
  const room = newRoomCode('CR010');
  await host.goto(roomUrlFor('Host', room) + '&lang=en');
  await expect(host.locator('body')).toHaveClass(/is-host/);
  await guest.goto(roomUrlFor('Guest', room) + '&lang=en');
  await expect(host.locator('#liveParticipantList .participant-row')).toHaveCount(2);
  return { host, guest, close: async () => { await hostContext.close(); await guestContext.close(); } };
}

async function reveal(host: Page) {
  await host.locator('#revealButton').click();
  await expect(host.locator('#resultRow')).not.toHaveClass(/is-hidden/);
}

const isConsensus = (host: Page) => host.locator('#resultRow').evaluate(el => el.classList.contains('consensus'));

test('consensus needs two matching numeric votes; abstentions, specials and a lone vote are no consensus', async ({ browser }) => {
  const { host, guest, close } = await pair(browser);
  try {
    // One numeric vote and one abstention: no consensus.
    await host.locator('#cardGrid button[data-value="5"]').click();
    await reveal(host);
    await expect(host.locator('#averageVote')).toHaveText('5');
    expect(await isConsensus(host)).toBe(false);
    await host.locator('#resetButton').click();

    // One number plus the question mark: no consensus.
    await host.locator('#cardGrid button[data-value="5"]').click();
    await guest.locator('#cardGrid button[data-value="❓"]').click();
    await reveal(host);
    expect(await isConsensus(host)).toBe(false);
    await host.locator('#resetButton').click();

    // Matching numbers: consensus.
    await host.locator('#cardGrid button[data-value="5"]').click();
    await guest.locator('#cardGrid button[data-value="5"]').click();
    await reveal(host);
    await expect(host.locator('#resultLabel .label-consensus')).toBeVisible();
    expect(await isConsensus(host)).toBe(true);
    await host.locator('#resetButton').click();

    // Different numbers: no consensus.
    await host.locator('#cardGrid button[data-value="5"]').click();
    await guest.locator('#cardGrid button[data-value="8"]').click();
    await reveal(host);
    expect(await isConsensus(host)).toBe(false);
  } finally { await close(); }
});

test('special cards follow the menu order in the card grid', async ({ page }) => {
  await page.goto(roomUrlFor('Host', newRoomCode('CR011')) + '&lang=en');
  await expect(page.locator('body')).toHaveClass(/is-host/);
  await page.locator('#menuButton').click();
  await page.locator('#menuSpecialsToggle').check();
  await page.locator('#spcSelectAll').click();
  await page.keyboard.press('Escape');
  await expect(page.locator('#cardGrid button[data-value="⚠️"]')).toBeVisible();
  const values = await page.locator('#cardGrid button').evaluateAll(els => els.map(el => (el as HTMLElement).dataset.value));
  const specials = values.filter(v => ['☕', '💬', '🔭', '🎯', '⏳', '🔗', '⚠️'].includes(v!));
  expect(specials).toEqual(['☕', '💬', '🔭', '🎯', '⏳', '🔗', '⚠️']);
});
