import { test, expect, type Page } from '@playwright/test';
import { roomUrlFor, newRoomCode } from './utils/env';

// Without consensus the result row gets the accent colour (only the average); with consensus it stays green.
test('result row: accent without consensus, green with consensus, only the average is coloured', async ({ browser }) => {
  const code = newRoomCode('RESACC');
  const hostCtx = await browser.newContext();
  const guestCtx = await browser.newContext();
  const host = await hostCtx.newPage();
  const guest = await guestCtx.newPage();
  try {
    await host.goto(roomUrlFor('Host', code), { waitUntil: 'domcontentloaded' });
    await guest.goto(roomUrlFor('Guest', code), { waitUntil: 'domcontentloaded' });
    await expect(host.locator('#cardGrid')).toBeVisible();
    await expect(guest.locator('#cardGrid')).toBeVisible();

    const colorOf = (p: Page, sel: string) => p.locator(sel).evaluate((el: Element) => getComputedStyle(el).color);
    const borderOf = (p: Page) => p.locator('#resultRow').evaluate((el: Element) => getComputedStyle(el).borderTopColor);

    // Different votes: no consensus.
    await host.locator('#cardGrid button[data-value="3"]').click();
    await guest.locator('#cardGrid button[data-value="8"]').click();
    await host.locator('#revealButton').click();
    await expect(host.locator('#resultRow')).toBeVisible();
    await expect(host.locator('#resultRow')).not.toHaveClass(/(^|\s)consensus(\s|$)/);
    const accentBorder = await borderOf(host);
    const avg = await colorOf(host, '#averageVote');
    const median = await colorOf(host, '#medianVote');
    const range = await colorOf(host, '#rangeVote');
    expect(median).toBe(range);        // median and range keep the normal text colour
    expect(avg).not.toBe(median);      // the average is highlighted
    // The average is as heavy as the consensus value (800), median and range keep the regular weight.
    const weightOf = (sel: string) => host.locator(sel).evaluate((el: Element) => getComputedStyle(el).fontWeight);
    expect(await weightOf('#averageVote')).toBe('800');
    expect(await weightOf('#medianVote')).toBe('700');

    // Same votes: consensus, a different (green) frame.
    await host.locator('#resetButton').click();
    await host.locator('#cardGrid button[data-value="5"]').click();
    await guest.locator('#cardGrid button[data-value="5"]').click();
    await host.locator('#revealButton').click();
    await expect(host.locator('#resultRow')).toHaveClass(/(^|\s)consensus(\s|$)/);
    expect(await borderOf(host)).not.toBe(accentBorder);
    expect(await weightOf('#averageVote')).toBe('800');   // same weight as without consensus
  } finally {
    await hostCtx.close();
    await guestCtx.close();
  }
});
