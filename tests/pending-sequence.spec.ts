import { expect, test, type Browser, type Page } from '@playwright/test';
import { newRoomCode, roomUrlFor } from './utils/env';

// A card sequence chosen while a result is shown is queued for the next round: the result stays,
// the host sees the choice marked with a hint, and the next round uses the new deck.

const viewports = [
  { name: 'desktop', width: 1280, height: 800 },
  { name: 'mobile', width: 390, height: 844 },
];

async function openRoom(browser: Browser, vp: { width: number; height: number }) {
  const room = newRoomCode('PENDSEQ');
  const hostCtx = await browser.newContext({ viewport: vp });
  const guestCtx = await browser.newContext({ viewport: vp });
  const host = await hostCtx.newPage();
  const guest = await guestCtx.newPage();
  await host.goto(roomUrlFor('Host', room) + '&lang=en');
  await expect(host.locator('body')).toHaveClass(/is-host/);
  await guest.goto(roomUrlFor('Guest', room) + '&lang=en');
  await expect(host.locator('#liveParticipantList .participant-row')).toHaveCount(2);
  return { host, guest, room, close: async () => { await hostCtx.close(); await guestCtx.close(); } };
}

async function openMenu(page: Page) {
  if ((await page.locator('#appMenuOverlay').getAttribute('aria-hidden')) !== 'false') {
    await page.locator('#menuButton').click();
  }
  await expect(page.locator('#appMenuOverlay')).toHaveAttribute('aria-hidden', 'false');
}

async function closeMenu(page: Page) {
  await page.keyboard.press('Escape');
  await expect(page.locator('#appMenuOverlay')).toHaveAttribute('aria-hidden', 'true');
}

const seqRow = (page: Page, id: string) => page.locator(`#menuSeqChoice label.radio-row:has(input[value="${id}"])`);
const seqInput = (page: Page, id: string) => page.locator(`#menuSeqChoice input[value="${id}"]`);

async function chooseSequence(page: Page, id: string) {
  await openMenu(page);
  await seqRow(page, id).click();
  await closeMenu(page);
}

async function reveal(host: Page) {
  await host.locator('#cardGrid button[data-value="5"]').click();
  await host.locator('#revealButton').click();
  await expect(host.locator('#resultRow')).not.toHaveClass(/is-hidden/);
}

for (const vp of viewports) {
  test.describe(`pending card sequence (${vp.name})`, () => {
    test('a sequence chosen after the reveal keeps the result and applies from the next round', async ({ browser }) => {
      const { host, guest, close } = await openRoom(browser, vp);
      try {
        await reveal(host);
        await expect(host.locator('#averageVote')).toHaveText('5');

        await chooseSequence(host, 'pow2');

        // Result stays visible for host and guest; the current deck is unchanged.
        await expect(host.locator('#resultRow')).not.toHaveClass(/is-hidden/);
        await expect(guest.locator('#resultRow')).not.toHaveClass(/is-hidden/);
        await expect(host.locator('#averageVote')).toHaveText('5');
        await expect(host.locator('#cardGrid button[data-value="13"]')).toHaveCount(1);
        await expect(host.locator('#cardGrid button[data-value="64"]')).toHaveCount(0);

        // Host menu: queued option selected and marked, hint visible. Guest sees no hint.
        await openMenu(host);
        await expect(seqInput(host, 'pow2')).toBeChecked();
        await expect(seqRow(host, 'pow2')).toHaveClass(/is-pending/);
        await expect(host.locator('#menuSeqPendingHint')).toBeVisible();
        await closeMenu(host);
        await openMenu(guest);
        await expect(seqInput(guest, 'fib.scrum')).toBeChecked();
        await expect(guest.locator('#menuSeqPendingHint')).toBeHidden();
        await closeMenu(guest);

        // Next round activates the queued sequence for everyone and clears the hint.
        await host.locator('#resetButton').click();
        await expect(host.locator('#cardGrid button[data-value="64"]')).toHaveCount(1);
        await expect(guest.locator('#cardGrid button[data-value="64"]')).toHaveCount(1);
        await expect(host.locator('#cardGrid button[data-value="13"]')).toHaveCount(0);
        await openMenu(host);
        await expect(seqInput(host, 'pow2')).toBeChecked();
        await expect(host.locator('#menuSeqPendingHint')).toBeHidden();
      } finally {
        await close();
      }
    });

    test('choosing the active sequence again cancels the queued one; a reload shows a queued one again', async ({ browser }) => {
      const { host, close } = await openRoom(browser, vp);
      try {
        await reveal(host);

        await chooseSequence(host, 'pow2');
        await openMenu(host);
        await expect(host.locator('#menuSeqPendingHint')).toBeVisible();
        await closeMenu(host);

        // Reload (server state): the queued choice is still there, the result is still shown.
        await host.reload();
        await expect(host.locator('body')).toHaveClass(/is-host/);
        await expect(host.locator('#resultRow')).not.toHaveClass(/is-hidden/);
        await openMenu(host);
        await expect(seqInput(host, 'pow2')).toBeChecked();
        await expect(host.locator('#menuSeqPendingHint')).toBeVisible();

        // Pick the active sequence: queued choice is cancelled, no round starts.
        await seqRow(host, 'fib.scrum').click();
        await expect(host.locator('#menuSeqPendingHint')).toBeHidden();
        await expect(seqInput(host, 'fib.scrum')).toBeChecked();
        await closeMenu(host);
        await expect(host.locator('#resultRow')).not.toHaveClass(/is-hidden/);

        await host.locator('#resetButton').click();
        await expect(host.locator('#cardGrid button[data-value="13"]')).toHaveCount(1);
      } finally {
        await close();
      }
    });

    test('before the reveal a sequence change still applies immediately', async ({ browser }) => {
      const { host, guest, close } = await openRoom(browser, vp);
      try {
        await chooseSequence(host, 'pow2');
        await expect(host.locator('#cardGrid button[data-value="64"]')).toHaveCount(1);
        await expect(guest.locator('#cardGrid button[data-value="64"]')).toHaveCount(1);
        await openMenu(host);
        await expect(host.locator('#menuSeqPendingHint')).toBeHidden();
      } finally {
        await close();
      }
    });
  });
}

// Race: the reveal reaches the guest but is still on its way to the host when the host picks a sequence
// from the (still open) voting view. The server queues the choice and keeps the active sequence. When
// the held messages arrive, the host must take the active sequence and deck from the authoritative state.
test.describe('pending card sequence (delayed reveal)', () => {
  test('a sequence picked before the delayed reveal arrives is queued and the deck is kept', async ({ browser }) => {
    const vp = viewports[0];
    const room = newRoomCode('PENDRACE');
    const hostCtx = await browser.newContext({ viewport: vp });
    const guestCtx = await browser.newContext({ viewport: vp });
    const host = await hostCtx.newPage();
    const guest = await guestCtx.newPage();

    // Hold server-to-host messages on demand (kept in order), everything else passes through.
    let hold = false;
    const held: Array<string | Buffer> = [];
    let toHost: ((m: string | Buffer) => void) | null = null;
    await host.routeWebSocket(/\/gameSocket/, (ws) => {
      const server = ws.connectToServer();
      toHost = (m) => ws.send(m);
      ws.onMessage((m) => server.send(m));
      server.onMessage((m) => { if (hold) held.push(m); else ws.send(m); });
    });

    try {
      await host.goto(roomUrlFor('Host', room) + '&lang=en');
      await expect(host.locator('body')).toHaveClass(/is-host/);
      await guest.goto(roomUrlFor('Guest', room) + '&lang=en');
      await expect(host.locator('#liveParticipantList .participant-row')).toHaveCount(2);

      // Active sequence with the infinity card, confirmed on both sides.
      await chooseSequence(host, 'fib.enh');
      const infinity = (page: Page) => page.locator('#cardGrid button').filter({ hasText: /^(♾️|∞)$/ });
      await expect(infinity(host)).toHaveCount(1);
      await expect(infinity(guest)).toHaveCount(1);
      await host.locator('#cardGrid button[data-value="5"]').click();

      // From here on the host receives nothing from the server. The guest still sees everything.
      hold = true;
      await host.locator('#revealButton').click();
      await expect(guest.locator('#resultRow')).not.toHaveClass(/is-hidden/);
      await expect(host.locator('#resultRow')).toHaveClass(/is-hidden/);

      // The host still looks at the voting view and picks pow2.
      await chooseSequence(host, 'pow2');
      await expect.poll(() => held.length).toBeGreaterThanOrEqual(2); // reveal state and the queued choice

      // The delayed messages arrive in their original order.
      hold = false;
      for (const m of held.splice(0)) toHost!(m);

      // Result and infinity card are kept for host and guest; the server-side deck did not change.
      await expect(host.locator('#resultRow')).not.toHaveClass(/is-hidden/);
      await expect(guest.locator('#resultRow')).not.toHaveClass(/is-hidden/);
      await expect(infinity(host)).toHaveCount(1);
      await expect(infinity(guest)).toHaveCount(1);
      await expect(host.locator('#cardGrid button[data-value="64"]')).toHaveCount(0);

      // pow2 is queued: marked in the host menu only, the guest menu shows the active sequence.
      await openMenu(host);
      await expect(seqInput(host, 'pow2')).toBeChecked();
      await expect(seqRow(host, 'pow2')).toHaveClass(/is-pending/);
      await expect(host.locator('#menuSeqPendingHint')).toBeVisible();
      await closeMenu(host);
      await openMenu(guest);
      await expect(seqInput(guest, 'fib.enh')).toBeChecked();
      await expect(guest.locator('#menuSeqPendingHint')).toBeHidden();
      await closeMenu(guest);

      // Only the next round switches to pow2, for everyone.
      await host.locator('#resetButton').click();
      await expect(host.locator('#cardGrid button[data-value="64"]')).toHaveCount(1);
      await expect(guest.locator('#cardGrid button[data-value="64"]')).toHaveCount(1);
      await expect(infinity(host)).toHaveCount(0);
      await expect(infinity(guest)).toHaveCount(0);
    } finally {
      await hostCtx.close();
      await guestCtx.close();
    }
  });
});
