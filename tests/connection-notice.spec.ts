import { expect, test } from '@playwright/test';
import { newRoomCode, roomUrlFor } from './utils/env';

const identityError = (reason: string) => JSON.stringify({ type: 'identityError', reason });

test('an attempt that the server gave up is repeated until the room is joined', async ({ page }) => {
  let attempts = 0;
  await page.routeWebSocket(/\/gameSocket$/, ws => {
    if (++attempts > 1) { ws.connectToServer(); return; }
    ws.onMessage(() => { ws.send(identityError('expired')); void ws.close({ code: 4401, reason: 'expired' }); });
  });
  await page.goto(roomUrlFor('Host', newRoomCode()) + '&lang=en');
  await expect(page.locator('body')).toHaveClass(/is-host/);
  expect(attempts).toBe(2);
  await expect(page.locator('#connectionNotice')).toBeHidden();
});

test('the room says that it is not connected yet and shows no empty menu section', async ({ page }) => {
  let connect = () => {};
  await page.routeWebSocket(/\/gameSocket$/, ws => {
    const server = ws.connectToServer();
    const waiting: (string | Buffer)[] = [];
    let open = false;
    ws.onMessage(message => { if (open) server.send(message); else waiting.push(message); });
    connect = () => { open = true; waiting.forEach(message => server.send(message)); };
  });
  await page.goto(roomUrlFor('Host', newRoomCode()) + '&lang=en');
  const notice = page.locator('#connectionNotice');
  await expect(notice).toContainText('Connecting to the room');
  await expect(notice.locator('#connectionReload')).toBeHidden();
  await page.locator('#menuButton').click();
  await expect(page.locator('#menuSecondaryHeading')).toBeHidden();
  connect();
  await expect(page.locator('#menuSecondaryHeading')).toBeVisible();
  await expect(page.locator('#closeRoomBtn')).toBeVisible();
  await expect(notice).toBeHidden();
});

test('a refused participation stays visible and offers to reload', async ({ page }) => {
  await page.routeWebSocket(/\/gameSocket$/, ws => {
    ws.onMessage(() => { ws.send(identityError('activeElsewhere')); void ws.close({ code: 4409, reason: 'activeElsewhere' }); });
  });
  await page.goto(roomUrlFor('Host', newRoomCode()) + '&lang=en');
  await expect(page.locator('#connectionNotice')).toContainText('already in this room in another window');
  await expect(page.locator('#connectionReload')).toBeVisible();
});
