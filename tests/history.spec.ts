import { test, expect, Browser, Page } from '@playwright/test';
import { newRoomCode, roomUrlFor } from './utils/env';

async function setup(browser: Browser, lang = 'en') {
  const code = newRoomCode('HIS');
  const hostContext = await browser.newContext({ acceptDownloads: true });
  const guestContext = await browser.newContext();
  const host = await hostContext.newPage();
  const guest = await guestContext.newPage();
  await host.goto(roomUrlFor('Host', code) + `&lang=${lang}`, { waitUntil: 'domcontentloaded' });
  await expect(host.locator('body')).toHaveClass(/is-host/);
  await guest.goto(roomUrlFor('Guest', code) + `&lang=${lang}`, { waitUntil: 'domcontentloaded' });
  await expect(host.locator('#liveParticipantList .participant-row')).toHaveCount(2);
  const close = async () => { await hostContext.close(); await guestContext.close(); };
  return { host, guest, close };
}

async function setTopic(host: Page, value: string) {
  await host.locator('#topicEditBtn').click();
  await host.locator('#topicDisplay').fill(value);
  await host.locator('#topicSaveBtn').click();
  await expect(host.locator('input#topicDisplay')).toHaveCount(0);
}

/** One full round: both vote, host reveals, then host starts the next round. */
async function playRound(host: Page, guest: Page, hostVote: string, guestVote: string, reset = true) {
  await host.locator(`#cardGrid button[data-value="${hostVote}"]`).click();
  await guest.locator(`#cardGrid button[data-value="${guestVote}"]`).click();
  await host.locator('#revealButton').click();
  await expect(host.locator('#resultRow')).toBeVisible();
  if (reset) {
    await host.locator('#resetButton').click();
    await expect(host.locator('#resultRow')).toBeHidden();
  }
}

const entries = (page: Page) => page.locator('#historyList .history-entry');

test.describe('Round history', () => {
  test('empty state, footer hint and no export without rounds', async ({ browser }) => {
    const { host, close } = await setup(browser);
    try {
      await host.locator('#historyTab').click();
      await expect(host.locator('#historyDrawer')).toBeVisible();
      await expect(host.locator('#historyEmpty')).toBeVisible();
      // Permanent rooms enabled: quick rooms say the history is lost on close; otherwise the classic footer.
      const permanent = (await host.request.get('/api/persistent-rooms/config')).status() === 200;
      if (permanent) await expect(host.locator('#historyQuickHint')).toContainText('deleted together with the room');
      else await expect(host.locator('.history-foot')).toContainText('no permanent storage');
      // The menu tooltip must not claim "no permanent storage" when permanent rooms exist.
      const tip = (await host.locator('#rowHistory').getAttribute('title')) || '';
      if (permanent) expect(tip).toContain('permanent room');
      else expect(tip).toContain('no permanent storage');
      await expect(host.locator('#historyExportBtn')).toBeHidden();
      await host.keyboard.press('Escape');
      await expect(host.locator('#historyDrawer')).toBeHidden();
    } finally { await close(); }
  });

  test('same topic overwrites and counts rounds, changed topic appends, guests cannot export', async ({ browser }) => {
    const { host, guest, close } = await setup(browser);
    try {
      await setTopic(host, 'https://example.com/browse/PROJ-1');
      await playRound(host, guest, '3', '8');
      await host.locator('#historyTab').click();
      await expect(entries(host)).toHaveCount(1);
      await expect(entries(host).first()).toContainText('#1');
      await expect(entries(host).first()).toContainText('2 / 2 voted');
      await expect(entries(host).first().locator('a.history-link')).toHaveAttribute('href', /PROJ-1$/);
      await host.keyboard.press('Escape');

      await playRound(host, guest, '5', '5'); // same topic again → overwrite
      await host.locator('#historyTab').click();
      await expect(entries(host)).toHaveCount(1);
      await expect(entries(host).first()).toContainText('2 rounds');
      await expect(entries(host).first()).toContainText('Consensus');
      await host.keyboard.press('Escape');

      await setTopic(host, 'PROJ-2 Logout'); // changed topic → new entry
      await playRound(host, guest, '2', '2', false);
      await host.locator('#historyTab').click();
      await expect(entries(host)).toHaveCount(2);
      await expect(entries(host).nth(1)).toContainText('#2');
      await expect(entries(host).nth(1)).toContainText('live');

      await guest.locator('#historyTab').click();
      await expect(entries(guest)).toHaveCount(2);
      await expect(guest.locator('#historyExportBtn')).toBeHidden();
      await expect(guest.locator('#historyExportHint')).toBeVisible();
    } finally { await close(); }
  });

  test('rounds without a topic are separate entries labelled accordingly', async ({ browser }) => {
    const { host, guest, close } = await setup(browser);
    try {
      await playRound(host, guest, '3', '5');
      await playRound(host, guest, '3', '5');
      await host.locator('#historyTab').click();
      await expect(entries(host)).toHaveCount(2);
      await expect(entries(host).first()).toContainText('No topic selected');
      await expect(entries(host).first()).not.toContainText('rounds');
    } finally { await close(); }
  });

  test('turning recording off stops new entries and shows a banner', async ({ browser }) => {
    const { host, guest, close } = await setup(browser);
    try {
      await playRound(host, guest, '3', '5');
      await host.evaluate(() => document.dispatchEvent(new CustomEvent('pp:history-toggle', { detail: { on: false } })));
      await playRound(host, guest, '8', '8');
      await host.locator('#historyTab').click();
      await expect(entries(host)).toHaveCount(1);
      await expect(host.locator('#historyBanner')).toContainText('History is off');
      await guest.locator('#historyTab').click();
      await expect(guest.locator('#historyBanner')).toContainText('History is off');
    } finally { await close(); }
  });

  test('host exports CSV without names; decimal separator follows the UI language', async ({ browser }) => {
    for (const [lang, avg] of [['en', '5.5'], ['de', '5,5']] as const) {
      const { host, guest, close } = await setup(browser, lang);
      try {
        await setTopic(host, '=SUM(A1) injection');
        await playRound(host, guest, '3', '8', false);
        await host.locator('#historyTab').click();
        await host.locator('#historyExportBtn').click();
        const [download] = await Promise.all([
          host.waitForEvent('download'),
          host.locator('#historyDownloadBtn').click(),
        ]);
        expect(download.suggestedFilename()).toMatch(/^pp-[A-Z2-9]{5}-\d{4}-\d{2}-\d{2}\.csv$/);
        const path = await download.path();
        const text = (await import('fs')).readFileSync(path!, 'utf8');
        expect(text.charCodeAt(0)).toBe(0xFEFF);
        expect(text).toContain(`;${avg};`);
        expect(text).toContain("'=SUM(A1) injection"); // formula guard
        expect(text).not.toMatch(/Host|Guest/);
        const [header = ''] = text.split('\r\n');
        expect(header.split(';')).toHaveLength(13);
      } finally { await close(); }
    }
  });
});
