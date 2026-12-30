import { expect, test, type Page } from '@playwright/test';
import { newRoomCode, roomUrlFor } from './utils/env';
import { enableSpecials } from './utils/helpers';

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
  await enableSpecials(page);
  await page.locator('#spcSelectAll').click();
  await page.keyboard.press('Escape');
  await expect(page.locator('#cardGrid button[data-value="⚠️"]')).toBeVisible();
  const values = await page.locator('#cardGrid button').evaluateAll(els => els.map(el => (el as HTMLElement).dataset.value));
  const specials = values.filter(v => ['☕', '💬', '🔭', '🎯', '⏳', '🔗', '⚠️'].includes(v!));
  expect(specials).toEqual(['☕', '💬', '🔭', '🎯', '⏳', '🔗', '⚠️']);
});

test('the result is fixed at the reveal: a sleeping or leaving voter stays counted, late votes are ignored, next round skips them', async ({ browser }) => {
  const room = newRoomCode('CR020');
  const contexts = await Promise.all([browser.newContext(), browser.newContext(), browser.newContext()] as const);
  const [hostContext, annaContext, benContext] = contexts;
  try {
    const [host, anna, ben] = await Promise.all([hostContext.newPage(), annaContext.newPage(), benContext.newPage()]);
    await host.goto(roomUrlFor('Host', room) + '&lang=en');
    await expect(host.locator('body')).toHaveClass(/is-host/);
    await anna.addInitScript(() => {
      const send = WebSocket.prototype.send;
      WebSocket.prototype.send = function (data) { (window as any).__ws = this; return send.call(this, data); };
    });
    await anna.goto(roomUrlFor('Anna', room) + '&lang=en');
    await ben.goto(roomUrlFor('Ben', room) + '&lang=en');
    await expect(host.locator('#liveParticipantList .participant-row')).toHaveCount(3);

    await host.locator('#cardGrid button[data-value="3"]').click();
    await anna.locator('#cardGrid button[data-value="5"]').click();
    await ben.locator('#cardGrid button[data-value="8"]').click();
    await reveal(host);
    await expect(host.locator('#averageVote')).toHaveText(/^5[.,]33$/);
    await expect(host.locator('.dist-head')).toContainText('3 / 3');

    // Ben's device drops after the reveal and stays away longer than the 2 s grace period.
    await benContext.close();
    await expect(host.locator('#liveParticipantList .participant-row.disconnected')).toHaveCount(1, { timeout: 10_000 });
    await host.waitForTimeout(1500);
    await expect(host.locator('#averageVote')).toHaveText(/^5[.,]33$/);
    await expect(host.locator('.dist-head')).toContainText('3 / 3');
    await expect(host.locator('.dist-chips .vote-chip')).toHaveCount(3);
    const benRow = host.locator('#liveParticipantList .participant-row', { hasText: 'Ben' });
    await expect(benRow.locator('.vote-chip')).toHaveText('8');

    // A late vote after the reveal does not change the result.
    await anna.evaluate(() => (window as any).__ws.send('vote:Anna:13'));
    await host.waitForTimeout(700);
    await expect(host.locator('#averageVote')).toHaveText(/^5[.,]33$/);

    // Next round: Ben is inactive and neither counted nor waited for.
    await host.locator('#resetButton').click();
    await host.locator('#cardGrid button[data-value="3"]').click();
    await anna.locator('#cardGrid button[data-value="5"]').click();
    await expect(host.locator('#votedHint')).toHaveText(/^2 \/ 2/);
    await reveal(host);
    await expect(host.locator('#averageVote')).toHaveText('4');
    await expect(host.locator('.dist-head')).toContainText('2 / 2');
  } finally {
    await Promise.allSettled(contexts.map(c => c.close()));
  }
});
