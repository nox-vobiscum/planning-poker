import { test, expect, Browser, BrowserContext, Page, APIRequestContext } from '@playwright/test';
import { newRoomCode, roomUrlFor } from './utils/env';
import { ensureMenuOpen, ensureMenuClosed, waitHostRole } from './utils/helpers';

/**
 * Permanent rooms: landing, create/recovery step, PIN join, invite fragment, promote, menu, banners, About FAQ.
 * Runs against the e2e profile (feature flag on, in-memory store). With the flag off nothing of this renders; that is
 * covered by running the rest of the suite against a server started with features.persistentRooms.enabled=false.
 */

const PIN = '482915';
const RECOVERY_RE = /^[A-Z0-9]{4}(-[A-Z0-9]{4}){4}$/;

const code = (prefix = 'PRM') => newRoomCode(prefix);

async function createViaApi(request: APIRequestContext, roomCode: string, pin = PIN) {
  const res = await request.post('/api/persistent-rooms', { data: { code: roomCode, pin } });
  expect(res.status()).toBe(201);
  const body = await res.json();
  return { code: body.code as string, recoveryCode: body.recoveryCode as string, grant: body.joinGrant as string };
}

/** Joins the room page directly with a join grant (what the landing page leaves behind after the PIN check). */
async function enterWithGrant(page: Page, roomCode: string, name: string, grant: string) {
  await page.addInitScript(([k, v]) => sessionStorage.setItem(k, v), [
    'pp-join-grant:' + roomCode.toLowerCase(), JSON.stringify({ grant, at: Date.now() })]);
  await page.goto(roomUrlFor(name, roomCode) + '&lang=en', { waitUntil: 'domcontentloaded' });
}

async function newPage(browser: Browser, opts: Parameters<Browser['newContext']>[0] = {}) {
  const context = await browser.newContext(opts);
  return { context, page: await context.newPage() };
}

async function createOnLanding(page: Page, roomCode: string, name = 'Host') {
  await page.goto('/?lang=en');
  await page.locator('#ppTabPerm').click();
  await page.locator('#ppSubCreate').click();
  await page.locator('#ppName').fill(name);
  await page.locator('#ppCode').fill(roomCode);
  await expect(page.locator('#ppCodeStatus')).toContainText('is available');
  await page.locator('#ppPin').fill(PIN);
  await page.locator('#ppSubmit').click();
  await expect(page.locator('#permForm [data-pp="code"]')).toBeVisible();
}

async function finishRecovery(page: Page) {
  const recovery = ((await page.locator('[data-pp="code"]').textContent()) || '').trim();
  await page.locator('[data-pp="saved"]').check();
  await page.locator('[data-pp="enter"]').click();
  return recovery;
}

test.describe('Permanent rooms: landing and create flow', () => {
  test('feature is advertised and the quick form stays the default', async ({ page, request }) => {
    expect((await request.get('/api/persistent-rooms/config')).status()).toBe(200);
    await page.goto('/?lang=en');
    await expect(page.locator('#ppTabQuick')).toHaveAttribute('aria-pressed', 'true');
    await expect(page.locator('#joinForm')).toBeVisible();
    await expect(page.locator('#permForm')).toBeHidden();
    await page.locator('#ppTabPerm').click();
    await expect(page.locator('#joinForm')).toBeHidden();
    await expect(page.locator('#permForm')).toBeVisible();
    await expect(page.locator('#ppSubOpen')).toHaveAttribute('aria-pressed', 'true');
    await page.locator('#ppTabQuick').click();
    await expect(page.locator('#joinForm')).toBeVisible();
  });

  test('room tabs never overlap or cut off their labels on phones', async ({ page }) => {
    for (const lang of ['en', 'de']) {
      for (const width of [320, 360, 393, 430]) {
        await page.setViewportSize({ width, height: 852 });
        await page.goto(`/?lang=${lang}`);
        const boxes = await page.locator('#ppTabs .pp-tab').evaluateAll(tabs => tabs.map(tab => {
          const range = document.createRange();
          range.selectNodeContents(tab);
          const label = range.getBoundingClientRect(), box = tab.getBoundingClientRect();
          return { left: label.left - box.left, right: box.right - label.right };
        }));
        expect(boxes).toHaveLength(2);
        for (const box of boxes) {
          expect(box.left, `${lang} ${width}`).toBeGreaterThanOrEqual(4);
          expect(box.right, `${lang} ${width}`).toBeGreaterThanOrEqual(4);
        }
      }
    }
  });

  test('create: availability check, recovery code shown once, enter room as host', async ({ browser }) => {
    const { context, page } = await newPage(browser);
    const roomCode = code();
    try {
      await createOnLanding(page, roomCode);
      const shown = ((await page.locator('#permForm [data-pp="code"]').textContent()) || '').trim();
      expect(shown).toMatch(RECOVERY_RE);
      // Enter is locked until the code is confirmed; "Later" stays available.
      await expect(page.locator('[data-pp="enter"]')).toBeDisabled();
      await expect(page.locator('[data-pp="later"]')).toBeVisible();
      await expect(page.locator('[data-pp="copyWithPin"]')).toBeVisible();
      await expect(page.locator('[data-pp="copyWithoutPin"]')).toBeVisible();
      await expect(page.locator('#permForm [data-view="recovery"] a[href="/faq#permanent-rooms"]')).toBeVisible();
      await page.locator('[data-pp="saved"]').check();
      await page.locator('[data-pp="enter"]').click();
      await expect(page).toHaveURL(/\/room\?/);
      await waitHostRole(page);
      await expect(page.locator('#ppLock')).toBeVisible();
      await expect(page.locator('#roomCodeVal')).toHaveText(roomCode);
      await expect(page.locator('#ppStatus')).toBeVisible();
      await expect(page.locator('#ppStatus')).toHaveAttribute('data-state', 'saved');
      await expect(page.locator('#ppStatus em.pp-st-saved')).toBeVisible();
      await expect(page.locator('#ppAttendance')).toBeVisible();
      // Confirmed: nothing left to save, management actions are open.
      await ensureMenuOpen(page);
      await expect(page.locator('#ppMenuPending')).toBeHidden();
      await expect(page.locator('#ppMenuPin')).toBeEnabled();
      // The code is gone from the page: reopening the landing form cannot show it again.
      expect(await page.evaluate(() => sessionStorage.length && Object.keys(sessionStorage).some(k => k.startsWith('pp-recovery-pending')))).toBeFalsy();
    } finally { await context.close(); }
  });

  test('create errors: taken code and weak PIN', async ({ browser, request }) => {
    const { context, page } = await newPage(browser);
    const taken = code('TKN');
    await createViaApi(request, taken);
    try {
      await page.goto('/?lang=en');
      await page.locator('#ppTabPerm').click();
      await page.locator('#ppSubCreate').click();
      await page.locator('#ppName').fill('Host');
      await page.locator('#ppCode').fill(taken.toLowerCase());
      await expect(page.locator('#ppCodeStatus')).toContainText('already in use');
      await page.locator('#ppCode').fill(code('WEK'));
      await expect(page.locator('#ppCodeStatus')).toContainText('is available');
      await page.locator('#ppPin').fill('123456');
      await page.locator('#ppSubmit').click();
      await expect(page.locator('#ppPinMsg')).toContainText('Too easy to guess');
      await page.locator('#ppCode').fill('ab');
      await expect(page.locator('#ppCodeStatus')).toContainText('3 to 40 characters');
    } finally { await context.close(); }
  });

  test('"Later" enters the room and keeps management locked until the code is confirmed', async ({ browser }) => {
    const { context, page } = await newPage(browser);
    try {
      await createOnLanding(page, code('LTR'));
      await page.locator('[data-pp="later"]').click();
      await expect(page).toHaveURL(/\/room\?/);
      await waitHostRole(page);
      await ensureMenuOpen(page);
      await expect(page.locator('#ppMenuPending')).toBeVisible();
      await expect(page.locator('#ppMenuPin')).toBeDisabled();
      await expect(page.locator('#ppMenuDelete')).toBeDisabled();
      await page.locator('#ppMenuPending').click();
      await expect(page.locator('#ppDialog')).toBeVisible();
      await expect(page.locator('#ppDialog [data-pp="code"]')).toHaveText(RECOVERY_RE);
      await page.locator('#ppDialog [data-pp="saved"]').check();
      await page.locator('#ppDialog [data-pp="enter"]').click();
      await expect(page.locator('#ppDialog')).toBeHidden();
      await ensureMenuOpen(page);
      await expect(page.locator('#ppMenuPending')).toBeHidden();
      await expect(page.locator('#ppMenuPin')).toBeEnabled();
    } finally { await context.close(); }
  });
});

test.describe('Permanent rooms: PIN join, invite links, wake-up', () => {
  test('open with the PIN, remember it, then rejoin silently from the invite page', async ({ browser, request }) => {
    const roomCode = code('OPN');
    await createViaApi(request, roomCode);
    const { context, page } = await newPage(browser);
    try {
      await page.goto('/?lang=en');
      await page.locator('#ppTabPerm').click();
      await expect(page.locator('#ppPin')).toHaveAttribute('inputmode', 'numeric');
      await expect(page.locator('#ppPin')).toHaveAttribute('autocomplete', 'one-time-code');
      await expect(page.locator('#ppPin')).toHaveAccessibleName('PIN');
      await expect(page.locator('#ppPinMsg')).toHaveAttribute('role', 'status');
      await expect(page.locator('#ppPinMsg')).toHaveAttribute('aria-live', 'polite');
      await page.locator('#ppName').fill('Ada');
      await page.locator('#ppCode').fill(roomCode.toLowerCase());
      await page.locator('#ppPin').fill('12ab34');
      await expect(page.locator('#ppPin')).toHaveValue('1234');
      await page.locator('#ppPin').fill('135790');
      await page.locator('#ppSubmit').click();
      await expect(page.locator('#ppPinMsg')).toContainText('Wrong PIN. 4 attempts left.');
      await page.locator('#ppPin').fill(PIN);
      await page.locator('#ppRemember').check();
      await page.locator('#ppSubmit').click();
      await expect(page).toHaveURL(/\/room\?/);
      // Canonical code from the server is used for the room.
      await expect(page.locator('#roomCodeVal')).toHaveText(roomCode);
      await expect(page.locator('#ppLock')).toBeVisible();
      expect(await page.evaluate(k => localStorage.getItem(k), 'pp-pin:' + roomCode.toLowerCase())).toBe(PIN);

      // A remembered PIN lets the invite page join without showing the PIN field.
      const again = await context.newPage();
      await again.goto('/?lang=en');
      await again.evaluate(() => Object.keys(localStorage).filter(k => k.startsWith('pp-identity')).forEach(k => localStorage.removeItem(k)));
      await again.goto(`/invite?roomCode=${encodeURIComponent(roomCode)}&lang=en`);
      await expect(again.locator('#ppInvitePin')).toBeHidden();
      await again.locator('#participantName').fill('Bea');
      await again.locator('#joinForm button[type="submit"]').click();
      await expect(again).toHaveURL(/\/room\?/);
      await expect(again.locator('#ppLock')).toBeVisible();
    } finally { await context.close(); }
  });

  test('invite link with #pin joins without asking and clears the fragment', async ({ browser, request }) => {
    const roomCode = code('INV');
    await createViaApi(request, roomCode);
    const { context, page } = await newPage(browser);
    try {
      await page.goto(`/invite?roomCode=${encodeURIComponent(roomCode)}&lang=en#pin=${PIN}`);
      await expect(page).not.toHaveURL(/pin=/);
      expect(await page.evaluate(() => location.hash)).toBe('');
      await page.locator('#participantName').fill('Guest');
      await expect(page.locator('#ppInvitePin')).toBeHidden();
      await page.locator('#joinForm button[type="submit"]').click();
      await expect(page).toHaveURL(/\/room\?/);
      expect(page.url()).not.toContain(PIN);
      await expect(page.locator('#ppLock')).toBeVisible();
      await expect(page.locator('#ppDialog')).toBeHidden();
    } finally { await context.close(); }
  });

  test('invite link without PIN asks for it on the invite page', async ({ browser, request }) => {
    const roomCode = code('INP');
    await createViaApi(request, roomCode);
    const { context, page } = await newPage(browser);
    try {
      await page.goto(`/invite?roomCode=${encodeURIComponent(roomCode)}&lang=en`);
      await expect(page.locator('#ppInvitePin')).toBeVisible();
      await page.locator('#participantName').fill('Guest');
      await page.locator('#joinForm button[type="submit"]').click();
      await expect(page.locator('#ppInvitePinMsg')).toContainText('Enter the 6-digit PIN');
      await page.locator('#ppInvitePinInput').fill('135790');
      await page.locator('#joinForm button[type="submit"]').click();
      await expect(page.locator('#ppInvitePinMsg')).toContainText('Wrong PIN');
      await page.locator('#ppInvitePinInput').fill(PIN);
      await page.locator('#joinForm button[type="submit"]').click();
      await expect(page).toHaveURL(/\/room\?/);
    } finally { await context.close(); }
  });

  test('typing a permanent code into the quick form switches to the PIN step', async ({ browser, request }) => {
    const roomCode = code('QCK');
    await createViaApi(request, roomCode);
    const { context, page } = await newPage(browser);
    try {
      await page.goto('/?lang=en');
      await page.locator('#nameInput').fill('Ada');
      await page.locator('#roomInput').fill(roomCode);
      await page.locator('#joinForm .button').click();
      await expect(page.locator('#permForm')).toBeVisible();
      await expect(page.locator('#ppCode')).toHaveValue(roomCode);
      await expect(page.locator('#ppName')).toHaveValue('Ada');
      await expect(page.locator('#ppPin')).toBeFocused();
    } finally { await context.close(); }
  });

  test('"Waking up your room" while the room is loading, then the room opens', async ({ browser, request }) => {
    const roomCode = code('WAK');
    await createViaApi(request, roomCode);
    const { context, page } = await newPage(browser);
    try {
      let calls = 0;
      await page.route('**/api/persistent-rooms/*/join', route => {
        if (calls++ < 2) return route.fulfill({ status: 202, contentType: 'application/json', body: '{"state":"loading","code":"' + roomCode + '"}' });
        return route.continue();
      });
      await page.goto('/?lang=en');
      await page.locator('#ppTabPerm').click();
      await page.locator('#ppName').fill('Ada');
      await page.locator('#ppCode').fill(roomCode);
      await page.locator('#ppPin').fill(PIN);
      await page.locator('#ppSubmit').click();
      await expect(page.getByRole('heading', { name: 'Waking up your room…' })).toBeVisible();
      await expect(page).toHaveURL(/\/room\?/, { timeout: 15_000 });
      expect(calls).toBeGreaterThanOrEqual(3);
    } finally { await context.close(); }
  });

  test('storage down and expired rooms show their own messages', async ({ browser, request }) => {
    const roomCode = code('GON');
    await createViaApi(request, roomCode);
    const { context, page } = await newPage(browser);
    try {
      let mode: 'down' | 'expired' = 'down';
      await page.route('**/api/persistent-rooms/*/join', route =>
        mode === 'down'
          ? route.fulfill({ status: 503, contentType: 'application/json', body: '{"error":"STORE_UNAVAILABLE"}' })
          : route.fulfill({ status: 410, contentType: 'application/json', body: '{"error":"ROOM_EXPIRED"}' }));
      await page.goto('/?lang=en');
      await page.locator('#ppTabPerm').click();
      await page.locator('#ppName').fill('Ada');
      await page.locator('#ppCode').fill(roomCode);
      await page.locator('#ppPin').fill(PIN);
      await page.locator('#ppSubmit').click();
      await expect(page.getByRole('heading', { name: 'Room storage is not reachable' })).toBeVisible();
      mode = 'expired';
      await page.getByRole('button', { name: 'Try again' }).click();
      await expect(page.getByRole('heading', { name: 'This room has expired' })).toBeVisible();
      await page.getByRole('button', { name: 'Create room again' }).click();
      await expect(page.locator('#ppSubCreate')).toHaveAttribute('aria-pressed', 'true');
    } finally { await context.close(); }
  });

  test('the room page asks for the PIN without a grant and joins after the right one', async ({ browser, request }) => {
    const roomCode = code('PRO');
    await createViaApi(request, roomCode);
    const { context, page } = await newPage(browser);
    try {
      await page.goto(roomUrlFor('Ada', roomCode) + '&lang=en', { waitUntil: 'domcontentloaded' });
      const dialog = page.getByRole('dialog', { name: 'This room is protected' });
      await expect(dialog).toBeVisible();
      await expect(dialog.locator('input.pp-pin-input')).toBeFocused();
      await expect(dialog.locator('input.pp-pin-input')).toHaveAttribute('autocomplete', 'one-time-code');
      await dialog.locator('input.pp-pin-input').fill('135790');
      await dialog.getByRole('button', { name: 'Open room' }).click();
      await expect(dialog.locator('.pp-msg')).toContainText('Wrong PIN');
      await dialog.locator('input.pp-pin-input').fill(PIN);
      await dialog.getByRole('button', { name: 'Open room' }).click();
      await expect(page.locator('#ppDialog')).toBeHidden();
      await waitHostRole(page);
      await expect(page.locator('#ppLock')).toBeVisible();
    } finally { await context.close(); }
  });

  // Slowest test (about a minute): five wrong PINs lock the room, the countdown runs, then the right PIN works.
  // Kept last on purpose: the lock also counts per IP, and a successful join clears it again.
  test('PIN lock: countdown in a live region, right PIN refused until it is over', async ({ browser, request }) => {
    test.setTimeout(120_000);
    const roomCode = code('LCK');
    await createViaApi(request, roomCode);
    const { context, page } = await newPage(browser);
    try {
      await page.goto('/?lang=en');
      await page.locator('#ppTabPerm').click();
      await page.locator('#ppName').fill('Ada');
      await page.locator('#ppCode').fill(roomCode);
      for (let i = 0; i < 5; i++) {
        await page.locator('#ppPin').fill('135790');
        await page.locator('#ppSubmit').click();
        await expect(page.locator('#ppPinMsg')).not.toBeHidden();
        await expect(page.locator('#ppPinMsg')).toContainText(i < 4 ? 'Wrong PIN' : 'Too many attempts');
      }
      await expect(page.locator('#ppPinMsg')).toHaveClass(/pp-msg--lock/);
      await expect(page.locator('#ppPinMsg')).toHaveAttribute('aria-live', 'polite');
      await expect(page.locator('#ppPinMsg [aria-hidden="true"]')).toContainText(/0[01]:\d\d/);
      await page.locator('#ppPin').fill(PIN);
      await page.locator('#ppSubmit').click();
      await expect(page.locator('#ppPinMsg')).toContainText('Too many attempts');
      await expect(page).toHaveURL(/\/\?lang=en|\/$/);
      // Wait the lock out (60 s), then the right PIN opens the room.
      await expect(page.locator('#ppPinMsg')).toBeHidden({ timeout: 75_000 });
      await page.locator('#ppPin').fill(PIN);
      await page.locator('#ppSubmit').click();
      await expect(page).toHaveURL(/\/room\?/);
    } finally { await context.close(); }
  });
});

test.describe('Permanent rooms: room page, menu and host actions', () => {
  async function livePermanentRoom(browser: Browser, request: APIRequestContext) {
    const roomCode = code('RMP');
    const created = await createViaApi(request, roomCode);
    const host = await newPage(browser, { acceptDownloads: true });
    await enterWithGrant(host.page, roomCode, 'Host', created.grant);
    await waitHostRole(host.page);
    const guest = await newPage(browser);
    await enterWithGrant(guest.page, roomCode, 'Guest', created.grant);
    await expect(host.page.locator('#liveParticipantList .participant-row')).toHaveCount(2);
    return { roomCode, created, host, guest, close: async () => { await host.context.close(); await guest.context.close(); } };
  }

  test('guests see only an info row, hosts see the management group', async ({ browser, request }) => {
    const r = await livePermanentRoom(browser, request);
    try {
      await ensureMenuOpen(r.guest.page);
      await expect(r.guest.page.locator('#ppMenuPerm')).toBeVisible();
      await expect(r.guest.page.getByText('Saved for the next meeting')).toBeVisible();
      for (const id of ['ppMenuPin', 'ppMenuRecovery', 'ppMenuExport', 'ppMenuDelete', 'ppMenuMake']) {
        await expect(r.guest.page.locator('#' + id)).toBeHidden();
      }
      await ensureMenuOpen(r.host.page);
      await expect(r.host.page.locator('#ppMenuKept')).toContainText(/Kept until/);
      for (const id of ['ppMenuPin', 'ppMenuRecovery', 'ppMenuExport', 'ppMenuDelete']) {
        await expect(r.host.page.locator('#' + id)).toBeVisible();
      }
      await expect(r.host.page.locator('#ppMenuMake')).toBeHidden();
      await expect(r.host.page.locator('#ppMenuPending')).toBeHidden();
    } finally { await r.close(); }
  });

  test('host: export room file, change PIN with the recovery code, delete the room', async ({ browser, request }) => {
    const r = await livePermanentRoom(browser, request);
    const host = r.host.page;
    try {
      // export
      await ensureMenuOpen(host);
      const [download] = await Promise.all([host.waitForEvent('download'), host.locator('#ppMenuExport').click()]);
      expect(download.suggestedFilename()).toBe(`planning-poker-${r.roomCode}.json`);
      const fs = await import('fs');
      const file = JSON.parse(fs.readFileSync((await download.path())!, 'utf8'));
      expect(file.code).toBe(r.roomCode);
      expect(file.sessions.length).toBeGreaterThan(0);
      expect(file.pinHash ?? null).toBeNull();
      expect(file.recoveryHash ?? null).toBeNull();

      // change PIN: wrong code first, then the right one
      await ensureMenuOpen(host);
      await host.locator('#ppMenuPin').click();
      const dialog = host.getByRole('dialog', { name: 'Change PIN' });
      await expect(dialog).toBeVisible();
      await expect(dialog.locator('.pp-code-input')).toBeFocused();
      await dialog.locator('.pp-code-input').fill('AAAA-BBBB-CCCC-DDDD-EEEE');
      await dialog.locator('#ppSecretPin').fill('730194');
      await dialog.getByRole('button', { name: 'Save' }).click();
      await expect(dialog.locator('.pp-msg')).toContainText('does not match');
      await dialog.locator('.pp-code-input').fill(r.created.recoveryCode.toLowerCase());
      await dialog.getByRole('button', { name: 'Save' }).click();
      await expect(host.locator('#ppDialog')).toBeHidden();
      const oldPin = await request.post(`/api/persistent-rooms/${r.roomCode}/join`, { data: { pin: PIN } });
      expect(oldPin.status()).toBe(401);
      const newPin = await request.post(`/api/persistent-rooms/${r.roomCode}/join`, { data: { pin: '730194' } });
      expect(newPin.status()).toBe(200);

      // delete needs an explicit confirmation dialog and sends everyone out
      await ensureMenuOpen(host);
      await host.locator('#ppMenuDelete').click();
      const del = host.getByRole('dialog', { name: 'Delete this room permanently?' });
      await expect(del).toBeVisible();
      await del.locator('.pp-code-input').fill(r.created.recoveryCode);
      await del.getByRole('button', { name: 'Delete room' }).click();
      await expect(host).toHaveURL(/\/$|\/\?/, { timeout: 10_000 });
      await expect(r.guest.page).toHaveURL(/\/$|\/\?/, { timeout: 10_000 });
      const gone = await request.get(`/api/persistent-rooms/${r.roomCode}`);
      expect((await gone.json()).exists).toBe(false);
    } finally { await r.close(); }
  });

  test('new recovery code replaces the old one and is shown exactly once', async ({ browser, request }) => {
    const r = await livePermanentRoom(browser, request);
    const host = r.host.page;
    try {
      await ensureMenuOpen(host);
      await host.locator('#ppMenuRecovery').click();
      const dialog = host.getByRole('dialog', { name: 'New recovery code' });
      await dialog.locator('.pp-code-input').fill(r.created.recoveryCode);
      await dialog.getByRole('button', { name: 'Create new code' }).click();
      const fresh = ((await host.locator('#ppDialog [data-pp="code"]').textContent()) || '').trim();
      expect(fresh).toMatch(RECOVERY_RE);
      expect(fresh).not.toBe(r.created.recoveryCode);
      await host.locator('#ppDialog [data-pp="saved"]').check();
      await host.locator('#ppDialog [data-pp="enter"]').click();
      await expect(host.locator('#ppDialog')).toBeHidden();
      const old = await request.post(`/api/persistent-rooms/${r.roomCode}/pin`, { data: { recoveryCode: r.created.recoveryCode, newPin: '730194' } });
      expect(old.status()).toBe(403);
    } finally { await r.close(); }
  });

  test('status pill, save-error banner and welcome-back banner follow the persistence state', async ({ browser, request }) => {
    const r = await livePermanentRoom(browser, request);
    const host = r.host.page;
    const push = (persistence: object) => host.evaluate(p => document.dispatchEvent(new CustomEvent('pp:room-state', { detail: { persistence: p } })), persistence);
    try {
      await expect(host.locator('#ppStatus')).toHaveAttribute('data-state', 'saved');
      await expect(host.locator('#ppSaveError')).toBeHidden();
      await expect(host.locator('#ppWelcome')).toBeHidden();
      await push({ persistent: true, status: 'saving', attendanceRecorded: true });
      await expect(host.locator('#ppStatus em.pp-st-saving')).toBeVisible();
      await push({ persistent: true, status: 'error', attendanceRecorded: true });
      await expect(host.locator('#ppStatus em.pp-st-error')).toHaveText('Not saved');
      await expect(host.locator('#ppSaveError')).toBeVisible();
      await expect(host.locator('#ppSaveErrorExport')).toBeVisible();
      await push({ persistent: true, status: 'saved', attendanceRecorded: true, lastUsedDaysAgo: 47 });
      await expect(host.locator('#ppSaveError')).toBeHidden();
      await expect(host.locator('#ppWelcome')).toContainText('Welcome back!');
      await expect(host.locator('#ppWelcome')).toContainText('47 days ago');
      await host.locator('#ppWelcomeClose').click();
      await expect(host.locator('#ppWelcome')).toBeHidden();
      await push({ persistent: true, status: 'saved', attendanceRecorded: true, lastUsedDaysAgo: 47 });
      await expect(host.locator('#ppWelcome')).toBeHidden();
    } finally { await r.close(); }
  });

  test('history drawer: permanent rooms have no loss hint, quick rooms do', async ({ browser, request }) => {
    const r = await livePermanentRoom(browser, request);
    try {
      await r.host.page.locator('#historyTab').click();
      await expect(r.host.page.locator('#historyDrawer')).toBeVisible();
      await expect(r.host.page.locator('#historyQuickHint')).toBeHidden();
      await expect(r.host.page.locator('#historyFoot')).toBeHidden();
    } finally { await r.close(); }
    const quick = await newPage(browser);
    try {
      await quick.page.goto(roomUrlFor('Solo', code('QHI')) + '&lang=en', { waitUntil: 'domcontentloaded' });
      await waitHostRole(quick.page);
      await expect(quick.page.locator('#ppLock')).toBeHidden();
      await quick.page.locator('#historyTab').click();
      await expect(quick.page.locator('#historyQuickHint')).toBeVisible();
      await expect(quick.page.locator('#historyQuickHint')).toContainText('deleted together with the room');
    } finally { await quick.context.close(); }
  });
});

test.describe('Permanent rooms: promote a live quick room', () => {
  for (const [label, start] of [['spaces', 'Major redux - '], ['umlaut and &', 'Büro 1 & 2 '], ['plus and brackets', 'T1 (+T2) '], ['slashes, % and quotes', '~1/a\\b 5%#?;"<b>{x} ']] as const)
  test(`a room name with ${label} can be made permanent, and the invite link with PIN opens it`, async ({ browser }) => {
    const roomCode = (start + code('S').replace(/-/g, '')).slice(0, 40);
    const host = await newPage(browser);
    const guest = await newPage(browser);
    try {
      await host.page.goto(roomUrlFor('Host', roomCode) + '&lang=en', { waitUntil: 'domcontentloaded' });
      await waitHostRole(host.page);
      await ensureMenuOpen(host.page);
      await host.page.locator('#ppMenuMake').click();
      await host.page.locator('#ppMakePin').fill(PIN);
      await host.page.getByRole('dialog').getByRole('button', { name: 'Make permanent' }).click();
      await expect(host.page.locator('#ppDialog [data-pp="code"]')).toHaveText(RECOVERY_RE);
      await expect(host.page.locator('#ppLock')).toBeVisible();

      const segment = encodeURIComponent(roomCode.replace(/~/g, '~0').replace(/\//g, '~1').replace(/\\/g, '~2'));
      const status = await (await host.page.request.get(`/api/persistent-rooms/${segment}`)).json();
      expect(status).toMatchObject({ code: roomCode, exists: true });

      await guest.page.goto(`/invite?roomCode=${encodeURIComponent(roomCode)}&lang=en#pin=${PIN}`);
      await guest.page.locator('input[name="participantName"]').fill('Guest');
      await guest.page.locator('form button[type="submit"]').click();
      await expect(guest.page.locator('#roomCodeVal')).toHaveText(roomCode);
      await expect(host.page.locator('#liveParticipantList .participant-row')).toHaveCount(2);
    } finally { await host.context.close(); await guest.context.close(); }
  });

  test('host makes a running room permanent without interrupting the round', async ({ browser }) => {
    const roomCode = code('PRO');
    const host = await newPage(browser);
    const guest = await newPage(browser);
    try {
      await host.page.goto(roomUrlFor('Host', roomCode) + '&lang=en', { waitUntil: 'domcontentloaded' });
      await waitHostRole(host.page);
      await guest.page.goto(roomUrlFor('Guest', roomCode) + '&lang=en', { waitUntil: 'domcontentloaded' });
      await expect(host.page.locator('#liveParticipantList .participant-row')).toHaveCount(2);
      await host.page.locator('#cardGrid button[data-value="5"]').click();
      await expect(host.page.locator('#yourVoteValue')).toHaveText('5');

      // quick room: lock hidden, guest only sees a note, host sees the entry
      await expect(host.page.locator('#ppLock')).toBeHidden();
      await ensureMenuOpen(guest.page);
      await expect(guest.page.locator('#ppMenuPerm')).toContainText('Quick room');
      await expect(guest.page.locator('#ppMenuMake')).toBeHidden();
      await ensureMenuClosed(guest.page);
      await ensureMenuOpen(host.page);
      await host.page.locator('#ppMenuMake').click();
      const dialog = host.page.getByRole('dialog', { name: 'Make this room permanent' });
      await expect(dialog).toBeVisible();
      await dialog.locator('#ppMakePin').fill('123456');
      await dialog.getByRole('button', { name: 'Make permanent' }).click();
      await expect(dialog.locator('.pp-msg')).toContainText('Too easy to guess');
      await dialog.locator('#ppMakePin').fill(PIN);
      await dialog.getByRole('button', { name: 'Make permanent' }).click();
      await expect(host.page.locator('#ppDialog [data-pp="code"]')).toHaveText(RECOVERY_RE);
      await expect(host.page.locator('#ppDialog [data-pp="enter"]')).toBeDisabled();
      // everybody in the room switches to the permanent presentation, the round goes on
      await expect(host.page.locator('#ppLock')).toBeVisible();
      await expect(guest.page.locator('#ppLock')).toBeVisible();
      await expect(guest.page.locator('#ppAttendance')).toBeVisible();
      await host.page.locator('#ppDialog [data-pp="saved"]').check();
      await host.page.locator('#ppDialog [data-pp="enter"]').click();
      await expect(host.page.locator('#ppDialog')).toBeHidden();
      await expect(host.page.locator('#yourVoteValue')).toHaveText('5');
      await expect(host.page.locator('#liveParticipantList .participant-row')).toHaveCount(2);
      // the PIN now protects the code for new joiners
      const status = await (await host.page.request.get(`/api/persistent-rooms/${roomCode}`)).json();
      expect(status.exists).toBe(true);
    } finally { await host.context.close(); await guest.context.close(); }
  });
});

test.describe('Permanent rooms: phones and desktop invite entry points', () => {
  test('phone: copy-link button leaves the chip, Invite group sits on top of the menu', async ({ browser, request }) => {
    const roomCode = code('PHN');
    const created = await createViaApi(request, roomCode);
    const { context, page } = await newPage(browser, { viewport: { width: 390, height: 844 }, permissions: ['clipboard-read', 'clipboard-write'] });
    try {
      await enterWithGrant(page, roomCode, 'Host', created.grant);
      await waitHostRole(page);
      await expect(page.locator('#copyRoomLink')).toBeHidden();
      const chip = page.locator('#roomChip');
      await expect(chip).toHaveAttribute('data-state', 'saved');
      await expect(chip.locator('.room-chip-perm')).toBeVisible();
      await expect(chip.locator('.room-chip-quick')).toBeHidden();
      await expect(chip.locator('#roomChipName')).toHaveText(roomCode);
      await expect(chip.locator('.room-chip-saved')).toBeVisible();
      const widths = await chip.evaluate(el => ({ box: el.getBoundingClientRect().width, scroll: el.scrollWidth,
        page: document.documentElement.scrollWidth, view: window.innerWidth }));
      expect(widths.scroll).toBeLessThanOrEqual(Math.ceil(widths.box));
      expect(widths.page).toBeLessThanOrEqual(widths.view);

      await ensureMenuOpen(page);
      const first = await page.locator('.menu-panel > *').first().getAttribute('id');
      expect(first).toBe('ppMenuInvite');
      await expect(page.locator('#ppMenuInvite')).toBeVisible();
      await page.locator('#ppMenuCopyInvite').click();
      const plain = await page.evaluate(() => navigator.clipboard.readText());
      expect(plain).toMatch(new RegExp(`/invite\\?roomCode=${roomCode}$`));
      await expect(page.locator('#ppMenuCopyInvitePin')).toBeVisible();
      await page.locator('#ppMenuCopyInvitePin').click();
      // This browser never typed the PIN (it came in with a grant), so the link with PIN asks for it first.
      const prompt = page.getByRole('dialog', { name: 'Copy invite link with PIN' });
      await expect(prompt).toBeVisible();
      await prompt.locator('input.pp-pin-input').fill(PIN);
      await prompt.getByRole('button', { name: 'Copy invite with PIN' }).click();
      await expect(page.locator('#ppDialog')).toBeHidden();
      const withPin = await page.evaluate(() => navigator.clipboard.readText());
      expect(withPin).toMatch(new RegExp(`/invite\\?roomCode=${roomCode}#pin=${PIN}$`));
    } finally { await context.close(); }
  });

  test('phone: a guest in a quick room also gets the Invite group (link only, no PIN row)', async ({ browser }) => {
    const { context, page } = await newPage(browser, { viewport: { width: 390, height: 844 } });
    try {
      await page.goto(roomUrlFor('Solo', code('PHQ')) + '&lang=en', { waitUntil: 'domcontentloaded' });
      await waitHostRole(page);
      await expect(page.locator('#copyRoomLink')).toBeHidden();
      await ensureMenuOpen(page);
      await expect(page.locator('#ppMenuCopyInvite')).toBeVisible();
      await expect(page.locator('#ppMenuCopyInvitePin')).toBeHidden();
    } finally { await context.close(); }
  });

  test('desktop: copy-link button stays in the chip, Invite group is not shown', async ({ browser }) => {
    const { context, page } = await newPage(browser, { viewport: { width: 1280, height: 800 } });
    try {
      await page.goto(roomUrlFor('Solo', code('DSK')) + '&lang=en', { waitUntil: 'domcontentloaded' });
      await waitHostRole(page);
      await expect(page.locator('#copyRoomLink')).toBeVisible();
      await ensureMenuOpen(page);
      await expect(page.locator('#ppMenuInvite')).toBeHidden();
    } finally { await context.close(); }
  });
});

test.describe('Permanent rooms: information pages and languages', () => {
  for (const language of ['en', 'de'] as const) {
    test(`FAQ has the Permanent rooms section with collapsible questions (${language})`, async ({ page }) => {
      const en = language === 'en';
      await page.goto(`/faq?lang=${language}#permanent-rooms`);
      const heading = page.locator('#permanent-rooms');
      await expect(heading).toHaveText(en ? 'Permanent rooms' : 'Dauerhafte Räume');
      await expect(heading).toBeInViewport();
      await expect(page.locator('#permanent-rooms ~ details')).toHaveCount(9);
      const recovery = page.locator('details').filter({ hasText: en ? 'What is the recovery code?' : 'Was ist der Wiederherstellungscode?' });
      await expect(recovery.locator('p')).toHaveCount(4);
      await expect(recovery.locator('p').first()).toBeHidden();
      await recovery.locator('summary').click();
      await expect(recovery.locator('p').first()).toBeVisible();
      await expect(recovery).toContainText(en ? 'spare key' : 'Ersatzschlüssel');
      await page.goto(`/about?lang=${language}`);
      await expect(page.locator('.info-article')).toContainText(en ? 'Permanent rooms that keep' : 'Dauerhafte Räume, die');
      await page.goto(`/privacy?lang=${language}`);
      await expect(page.locator('.info-article')).toContainText(en ? 'Names are removed after 12 months' : 'Namen werden nach 12 Monaten entfernt');
    });
  }

  test('landing and recovery step switch language at runtime', async ({ page }) => {
    await page.goto('/?lang=de');
    await expect(page.locator('#ppTabPerm')).toContainText('Dauerhafter Raum');
    await page.locator('#ppTabPerm').click();
    await expect(page.locator('#ppSubCreate')).toHaveText('Neu anlegen');
    await expect(page.locator('#permForm')).toContainText('PIN vergessen?');
    await page.evaluate(() => (window as any).setLanguage('en'));
    await expect(page.locator('#ppSubCreate')).toHaveText('Create new');
  });
});
