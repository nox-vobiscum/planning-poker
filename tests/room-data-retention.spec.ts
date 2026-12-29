import { test, expect } from '@playwright/test';

const HOUR = 60 * 60 * 1000;
const proof = { roomInstanceId: 'instance', participantId: 'participant', token: 'x'.repeat(43) };
const keys = (area: 'localStorage' | 'sessionStorage') => `Object.keys(${area}).sort()`;

test('room data in the browser is removed 48 hours after the last use', async ({ page }) => {
  await page.goto('/imprint');
  await page.evaluate(({ proof, now, hour }) => {
    localStorage.setItem('pp-name', 'Kept');
    localStorage.setItem('pp-room', 'Old room');
    for (const room of ['Old room', 'recent']) {
      localStorage.setItem('pp-identity-v2:' + encodeURIComponent(room), JSON.stringify(proof));
      localStorage.setItem('pp-identity-exit-v1:' + encodeURIComponent(room), JSON.stringify(proof));
    }
    sessionStorage.setItem('pp-identity-v2:Old%20room', JSON.stringify(proof));
    sessionStorage.setItem('pp-room-return', JSON.stringify({ roomCode: 'Old room', participantName: 'Kept' }));
    localStorage.setItem('pp-presence:Colleague', '1');
    localStorage.setItem('pp-room-activity', JSON.stringify({ 'Old room': now - 48 * hour, recent: now - 47 * hour }));
  }, { proof, now: Date.now(), hour: HOUR });
  await page.reload();
  const local = await page.evaluate<string[]>(keys('localStorage'));
  expect(local.filter(key => /^pp-/.test(key))).toEqual(
    ['pp-identity-exit-v1:recent', 'pp-identity-v2:recent', 'pp-name', 'pp-room-activity']);
  expect(await page.evaluate(() => Object.keys(JSON.parse(localStorage.getItem('pp-room-activity')!)))).toEqual(['recent']);
  const session = await page.evaluate<string[]>(keys('sessionStorage'));
  expect(session.filter(key => /identity|room-return$/.test(key))).toEqual([]);
});

test('entries of earlier versions get their own 48 hours and a remembered PIN keeps the room code', async ({ page }) => {
  await page.goto('/imprint');
  await page.evaluate(proof => {
    localStorage.setItem('pp-room', 'legacy');
    localStorage.setItem('pp-identity-v2:legacy', JSON.stringify(proof));
  }, proof);
  await page.reload();
  expect(await page.evaluate(() => localStorage.getItem('pp-identity-v2:legacy'))).not.toBeNull();
  const started = await page.evaluate(() => JSON.parse(localStorage.getItem('pp-room-activity')!).legacy);
  expect(Math.abs(Date.now() - started)).toBeLessThan(60_000);

  await page.evaluate(past => {
    localStorage.setItem('pp-room', 'Team');
    localStorage.setItem('pp-pin:team', '1234');
    localStorage.setItem('pp-room-activity', JSON.stringify({ Team: past, legacy: past }));
  }, Date.now() - 49 * HOUR);
  await page.reload();
  expect(await page.evaluate(() => localStorage.getItem('pp-room'))).toBe('Team');
  expect(await page.evaluate(() => localStorage.getItem('pp-identity-v2:legacy'))).toBeNull();
});
