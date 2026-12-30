import { expect, test, type Page } from '@playwright/test';
import { newRoomCode, roomUrlFor } from './utils/env';
import { enableSpecials } from './utils/helpers';

async function joinPair(browser: any, width: number) {
  const hostContext = await browser.newContext({ viewport: { width, height: width <= 600 ? 667 : 900 } });
  const guestContext = await browser.newContext({ viewport: { width, height: width <= 600 ? 667 : 900 } });
  const host = await hostContext.newPage();
  const guest = await guestContext.newPage();
  const room = newRoomCode('RP005');
  await host.goto(roomUrlFor('Host', room));
  await expect(host.locator('#liveParticipantList .participant-row.is-host')).toHaveCount(1);
  await guest.goto(roomUrlFor('Guest', room));
  await expect(host.locator('#liveParticipantList .participant-row')).toHaveCount(2);
  return { host, guest, close: async () => { await hostContext.close(); await guestContext.close(); } };
}

async function voteAndReveal(host: Page, guest: Page, hostVote: string, guestVote: string) {
  await host.locator(`#cardGrid button[data-value="${hostVote}"]`).click();
  await guest.locator(`#cardGrid button[data-value="${guestVote}"]`).click();
  await host.locator('#revealButton').click();
  await expect(host.locator('#resultRow')).not.toHaveClass(/is-hidden/);
}

test('result states, compact host action and preserved guide/leave controls', async ({ browser }) => {
  const p = await joinPair(browser, 1280);
  try {
    const { host, guest } = p;
    await expect(host.locator('#resultRow')).toHaveClass(/is-hidden/);
    await expect(host.locator('#revealButton')).toBeVisible();
    await expect(guest.locator('#revealButton:visible, #resetButton:visible')).toHaveCount(0);
    await expect(host.locator('#roomManual')).not.toHaveAttribute('open');
    await expect(host.locator('#leaveRoomBtn')).toBeVisible();

    await voteAndReveal(host, guest, '3', '3');
    await expect(host.locator('#resultRow')).toHaveClass(/(^|\s)consensus(\s|$)/);
    await expect(host.locator('#resultLabel .label-consensus')).toBeVisible();
    await expect(host.locator('#medianWrap:visible, #rangeWrap:visible')).toHaveCount(0);
    await expect(host.locator('#resetButton')).toBeVisible();

    const layout = await host.evaluate(() => {
      const action = document.querySelector('#resetButton')!.getBoundingClientRect();
      const leave = document.querySelector('.room-exit-row')!.getBoundingClientRect();
      const guide = document.querySelector('.room-manual')!.getBoundingClientRect();
      const result = document.querySelector('#resultRow')!.getBoundingClientRect();
      return {
        actionWidth: action.width,
        ordered: action.bottom <= leave.top && leave.bottom <= guide.top,
        // The result block sits above the action; the cards are hidden while it is shown.
        resultAboveAction: result.bottom <= action.top,
        cardsHidden: getComputedStyle(document.querySelector('#cardGrid')!).display === 'none',
      };
    });
    expect(layout.actionWidth).toBeGreaterThanOrEqual(140);
    expect(layout.actionWidth).toBeLessThanOrEqual(260);
    expect(layout.ordered).toBe(true);
    expect(layout.resultAboveAction).toBe(true);
    expect(layout.cardsHidden).toBe(true);

    await host.locator('#resetButton').click();
    await expect(host.locator('#resultRow')).toHaveClass(/is-hidden/);
    await expect(host.locator('#revealButton')).toBeVisible();
    await voteAndReveal(host, guest, '3', '8');
    await expect(host.locator('#resultRow')).not.toHaveClass(/(^|\s)consensus(\s|$)/);
    await expect(host.locator('#medianWrap')).toBeVisible();
    await expect(host.locator('#rangeWrap')).toBeVisible();
    await expect(host.locator('#resultLabel .label-consensus')).toBeHidden();
  } finally { await p.close(); }
});

test('mobile host action sits in the bottom dock and keeps lower controls reachable', async ({ browser }) => {
  const p = await joinPair(browser, 375);
  try {
    const { host, guest } = p;
    await expect(guest.locator('#revealButton:visible, #resetButton:visible')).toHaveCount(0);
    const action = host.locator('#revealButton');
    await expect(action).toBeVisible();
    const dock = await host.evaluate(() => {
      const dock = document.querySelector('.vote-dock')!.getBoundingClientRect();
      const action = document.querySelector('#revealButton')!.getBoundingClientRect();
      const cards = document.querySelector('#cardGrid')!.getBoundingClientRect();
      const lastCard = document.querySelector('#cardGrid button:last-of-type')!;
      lastCard.scrollIntoView({ inline: 'center', block: 'nearest' });
      const last = lastCard.getBoundingClientRect();
      return {
        fixed: getComputedStyle(document.querySelector('.vote-dock')!).position === 'fixed',
        atBottom: Math.abs(dock.bottom - innerHeight) <= 1,
        actionInDock: action.top >= dock.top && action.bottom <= dock.bottom,
        cardsInDock: cards.top >= dock.top && cards.bottom <= dock.bottom,
        lastCardInView: last.left >= 0 && last.right <= innerWidth,
      };
    });
    expect(dock.fixed).toBe(true);
    expect(dock.atBottom).toBe(true);
    expect(dock.actionInDock).toBe(true);
    expect(dock.cardsInDock).toBe(true);
    expect(dock.lastCardInView).toBe(true);

    await host.evaluate(() => scrollTo(0, document.documentElement.scrollHeight));
    const bottom = await host.evaluate(() => {
      const dock = document.querySelector('.vote-dock')!.getBoundingClientRect();
      const guide = document.querySelector('.room-manual')!.getBoundingClientRect();
      const leave = document.querySelector('.room-exit-row')!.getBoundingClientRect();
      const footer = document.querySelector('.app-footer')!.getBoundingClientRect();
      return { dockTop: dock.top, leaveBottom: leave.bottom, guideTop: guide.top, guideBottom: guide.bottom,
        footerTop: footer.top, footerBottom: footer.bottom,
        overflow: document.documentElement.scrollWidth - innerWidth };
    });
    expect(bottom.leaveBottom).toBeLessThanOrEqual(bottom.guideTop);
    expect(bottom.guideBottom).toBeLessThanOrEqual(bottom.footerTop);
    expect(bottom.footerBottom).toBeLessThanOrEqual(bottom.dockTop + 1);
    expect(bottom.overflow).toBeLessThanOrEqual(1);
  } finally { await p.close(); }
});

test('result block shows distribution, voted counts, no-vote count and the consensus note', async ({ browser }) => {
  const p = await joinPair(browser, 1280);
  const thirdContext = await browser.newContext({ viewport: { width: 1280, height: 900 } });
  try {
    const { host, guest } = p;
    const third = await thirdContext.newPage();
    await third.goto(roomUrlFor('Third', new URL(host.url()).searchParams.get('roomCode')!));
    await expect(host.locator('#liveParticipantList .participant-row')).toHaveCount(3);

    await host.locator('#cardGrid button[data-value="3"]').click();
    await guest.locator('#cardGrid button[data-value="8"]').click();
    // Voting phase: small hint next to the action, waiting message for guests, own vote at the right.
    await expect(host.locator('#votedHint')).toHaveText('2 / 3 voted');
    await expect(host.locator('#yourVote')).toBeVisible();
    await expect(host.locator('#yourVoteValue')).toHaveText('3');
    await expect(guest.locator('#waitingHint')).toBeVisible();
    await expect(host.locator('#waitingHint')).toBeHidden();

    await host.locator('#revealButton').click();
    await expect(host.locator('#resultRow')).not.toHaveClass(/is-hidden/);
    await expect(host.locator('#distVoted')).toHaveText('2 / 3 voted');
    await expect(host.locator('#distVoted')).toHaveClass(/is-partial/);
    await expect(host.locator('#distChips .dist-chip')).toHaveText([/3\s*×1/, /8\s*×1/, /No vote\s*×1/]);
    await expect(host.locator('#distChips .dist-novote')).toHaveCount(1);
    await expect(host.locator('#consensusNote')).toBeHidden();
    await expect(host.locator('#cardGrid')).toBeHidden();
    // Values on the left, distribution on the right of the same block.
    const sides = await host.evaluate(() => {
      const values = document.querySelector('.result-values')!.getBoundingClientRect();
      const dist = document.querySelector('#resultDist')!.getBoundingClientRect();
      return values.right <= dist.left + 1;
    });
    expect(sides).toBe(true);

    await host.locator('#resetButton').click();
    await expect(host.locator('#resultRow')).toHaveClass(/is-hidden/);
    for (const page of [host, guest, third]) await page.locator('#cardGrid button[data-value="5"]').click();
    await host.locator('#revealButton').click();
    await expect(host.locator('#resultRow')).toHaveClass(/(^|\s)consensus(\s|$)/);
    await expect(host.locator('#consensusNote')).toHaveText('All 3 chose 5');
    await expect(host.locator('#distChips')).toBeHidden();
  } finally { await thirdContext.close(); await p.close(); }
});

test('all voting cards share one size, the average outweighs median and range, the participants sit on a panel', async ({ browser }) => {
  const p = await joinPair(browser, 1280);
  try {
    await p.host.locator('#menuButton').click();
    await p.host.locator('#menuSeqChoice input[value="fib.enh"]').check({ force: true });
    await enableSpecials(p.host);
    await p.host.keyboard.press('Escape');
    await expect(p.host.locator('#cardGrid button[data-value="100"]')).toBeVisible();
    // Poll: the deck re-renders while the settings dialog closes, so wait for a laid-out hand.
    await expect.poll(() => p.host.locator('#cardGrid button').evaluateAll(btns =>
      [...new Set(btns.map(b => { const r = b.getBoundingClientRect(); return `${Math.round(r.width)}x${Math.round(r.height)}`; }))].join('|')
    )).toMatch(/^\d+x44$/);

    const grid = (await p.host.locator('#cardGrid').boundingBox())!;
    const actions = (await p.host.locator('.vote-actions').boundingBox())!;
    expect(actions.y - (grid.y + grid.height)).toBeGreaterThanOrEqual(12);
    const panel = p.host.locator('.room-side .participant-section');
    await expect(panel).not.toHaveCSS('background-color', 'rgba(0, 0, 0, 0)');
    await expect(panel).toHaveCSS('border-top-style', 'solid');

    await p.host.locator('#cardGrid button[data-value="3"]').click();
    await p.guest.locator('#cardGrid button[data-value="8"]').click();
    await p.host.locator('#revealButton').click();
    await expect(p.host.locator('#resultRow')).not.toHaveClass(/is-hidden/);
    const px = (id: string) => p.host.locator('#' + id).evaluate(el => parseFloat(getComputedStyle(el).fontSize));
    const avg = await px('averageVote');
    const med = await px('medianVote');
    expect(avg / med).toBeGreaterThan(1.08);
    expect(avg / med).toBeLessThan(1.18);
  } finally {
    await p.close();
  }
});
