// The topic panel is always visible; empty state differs for host and guest.
import { test, expect } from '@playwright/test';
import { newRoomCode, roomUrlFor } from './utils/env';

test('topic panel is always visible with role-specific empty text', async ({ browser }) => {
  const room = newRoomCode('TVIS');
  const hostContext = await browser.newContext();
  const guestContext = await browser.newContext();
  const host = await hostContext.newPage();
  const guest = await guestContext.newPage();
  try {
    await host.goto(roomUrlFor('Host', room) + '&lang=en', { waitUntil: 'domcontentloaded' });
    await expect(host.locator('body')).toHaveClass(/is-host/);
    await guest.goto(roomUrlFor('Guest', room) + '&lang=en', { waitUntil: 'domcontentloaded' });
    await expect(host.locator('#liveParticipantList .participant-row')).toHaveCount(2);

    for (const page of [host, guest]) {
      await expect(page.locator('#topicRow')).toBeVisible();
      await expect(page.locator('#topicRow')).not.toHaveAttribute('hidden', /.*/);
    }
    await expect(host.locator('#topicDisplay')).toHaveText(/Add a topic \(optional\)/);
    await expect(guest.locator('#topicDisplay')).toHaveText('No topic selected');
  } finally {
    await hostContext.close();
    await guestContext.close();
  }
});
