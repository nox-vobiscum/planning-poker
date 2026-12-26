import { expect, test, type Page } from '@playwright/test';
import { newRoomCode, roomUrlFor } from './utils/env';

async function roomGaps(page: Page) {
  return page.evaluate(() => {
    const topic = document.querySelector('#topicRow')!.getBoundingClientRect();
    const participants = document.querySelector('.participant-section')!.getBoundingClientRect();
    const result = document.querySelector('#resultRow')!.getBoundingClientRect();
    const dock = document.querySelector('.vote-dock')!.getBoundingClientRect();
    return {
      // Small screens stack topic, result and participants; the vote dock is fixed to the bottom.
      topicToResult: result.height ? result.top - topic.bottom : null,
      resultToParticipants: result.height ? participants.top - result.bottom : null,
      topicToParticipants: participants.top - topic.bottom,
      dockAtBottom: Math.abs(dock.bottom - innerHeight) <= 1,
      participantsClearDock: document.documentElement.scrollHeight - (participants.bottom + scrollY) >= dock.height - 1,
      resultDisplay: getComputedStyle(document.querySelector('#resultRow')!).display,
      overflow: document.documentElement.scrollWidth - innerWidth,
    };
  });
}

for (const width of [320, 375, 393]) {
  test(`pre-reveal room does not reserve result space at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 852 });
    await page.goto(roomUrlFor('Mobile Host', newRoomCode('COMPACT')));
    await expect(page.locator('body')).toHaveClass(/is-host/);

    const gaps = await roomGaps(page);
    expect(gaps.resultDisplay).toBe('none');
    expect(gaps.topicToParticipants).toBeLessThanOrEqual(24);
    expect(gaps.dockAtBottom).toBe(true);
    expect(gaps.participantsClearDock).toBe(true);
    expect(gaps.overflow).toBeLessThanOrEqual(1);

    const lastCardReachable = await page.evaluate(() => {
      const card = document.querySelector<HTMLElement>('#cardGrid button:last-of-type')!;
      card.scrollIntoView({ block: 'center' });
      const rect = card.getBoundingClientRect();
      return rect.top >= 0 && rect.bottom <= innerHeight;
    });
    expect(lastCardReachable).toBe(true);
  });
}

test('consensus, statistics, topic and alternate deck keep compact mobile flow', async ({ browser }) => {
  test.setTimeout(45_000);
  const hostContext = await browser.newContext({ viewport: { width: 393, height: 852 } });
  const guestContext = await browser.newContext({ viewport: { width: 393, height: 852 } });
  const host = await hostContext.newPage();
  const guest = await guestContext.newPage();
  const room = newRoomCode('COMPACT');
  try {
    await host.goto(roomUrlFor('Host', room));
    await guest.goto(roomUrlFor('Guest', room));
    await expect(host.locator('#liveParticipantList .participant-row')).toHaveCount(2);

    await expect(host.locator('#topicRow')).toBeVisible();

    for (const votes of [['3', '3'], ['3', '8']] as const) {
      await host.locator(`#cardGrid button[data-value="${votes[0]}"]`).click();
      await guest.locator(`#cardGrid button[data-value="${votes[1]}"]`).click();
      await host.locator('#revealButton').click();
      await expect(host.locator('#resultRow')).toBeVisible();

      const gaps = await roomGaps(host);
      expect(gaps.topicToResult).toBeLessThanOrEqual(24);
      expect(gaps.resultToParticipants).toBeLessThanOrEqual(24);
      expect(gaps.overflow).toBeLessThanOrEqual(1);
      await host.locator('#resetButton').click();
    }

    await host.evaluate(() => document.dispatchEvent(new CustomEvent('pp:sequence-change', { detail: { id: 'tshirt' } })));
    await expect(host.locator('#cardGrid button').first()).toBeVisible();
    const lastCardReachable = await host.evaluate(() => {
      const card = document.querySelector<HTMLElement>('#cardGrid button:last-of-type')!;
      card.scrollIntoView({ block: 'center' });
      const rect = card.getBoundingClientRect();
      return rect.top >= 0 && rect.bottom <= innerHeight;
    });
    expect(lastCardReachable).toBe(true);
    // In the bottom dock the action row sits above the card row.
    const actionAboveCards = await host.evaluate(() => {
      const cards = document.querySelector('#cardGrid')!.getBoundingClientRect();
      const action = document.querySelector('#revealButton')!.getBoundingClientRect();
      return action.bottom <= cards.top + 1;
    });
    expect(actionAboveCards).toBe(true);
  } finally {
    await hostContext.close();
    await guestContext.close();
  }
});

for (const width of [320, 360, 393, 430]) {
  test(`room content uses the phone width at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 852 });
    await page.goto(roomUrlFor('Wide Host', newRoomCode('WIDE')));
    await expect(page.locator('body')).toHaveClass(/is-host/);

    const edges = await page.evaluate(() => {
      const box = (selector: string) => {
        const rect = document.querySelector(selector)!.getBoundingClientRect();
        return { left: rect.left, right: innerWidth - rect.right };
      };
      return {
        topic: box('#topicRow'),
        info: box('.main-info'),
        brand: box('.app-brand'),
        overflow: document.documentElement.scrollWidth - innerWidth,
      };
    });
    // The global 2rem body gutter is gone on phones: panels sit 16px from the screen edge, the header logo on the same edge.
    for (const side of ['left', 'right'] as const) {
      expect(edges.topic[side]).toBeCloseTo(16, 0);
      expect(edges.info[side]).toBeCloseTo(16, 0);
    }
    expect(edges.brand.left).toBeCloseTo(16, 0);
    expect((width - edges.topic.left - edges.topic.right) / width).toBeGreaterThanOrEqual(width === 320 ? 0.89 : 0.9);
    expect(edges.overflow).toBeLessThanOrEqual(0);
  });
}
