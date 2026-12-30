// tests/topic-choice.spec.ts
import { test, expect, Browser, Page } from '@playwright/test';
import { newRoomCode, roomUrlFor } from './utils/env';

const LINK = 'https://jira.example.com/browse/PROJ-1';

async function setup(browser: Browser, viewport = { width: 1280, height: 800 }, lang = 'en') {
  const code = newRoomCode('TCH');
  const context = await browser.newContext({ viewport });
  const host = await context.newPage();
  const sent: string[] = [];
  host.on('websocket', ws => ws.on('framesent', e => sent.push(String(e.payload))));
  await host.goto(roomUrlFor('Host', code) + `&lang=${lang}`, { waitUntil: 'domcontentloaded' });
  await expect(host.locator('body')).toHaveClass(/is-host/);
  return { host, code, sent, close: () => context.close() };
}

async function setTopic(host: Page, value: string) {
  await host.locator('#topicEditBtn').click();
  await host.locator('#topicDisplay').fill(value);
  await host.locator('#topicSaveBtn').click();
  await expect(host.locator('input#topicDisplay')).toHaveCount(0);
}

async function voteAndReveal(host: Page, vote = '5') {
  await host.locator(`#cardGrid button[data-value="${vote}"]`).click();
  await expect(host.locator('#yourVote')).toBeVisible();
  await expect(host.locator('#resetButton')).toBeHidden();
  await expect(host.locator('#resetNewTopicButton')).toBeHidden();
  await host.locator('#revealButton').click();
  await expect(host.locator('#resultRow')).toBeVisible();
}

type Geometry = { x: number; y: number; right: number; bottom: number; w: number; h: number; fits: boolean; lines: number; look: string };

const same = (p: Page) => p.locator('#resetButton');
const fresh = (p: Page) => p.locator('#resetNewTopicButton');

test.describe('Topic choice when starting a new round', () => {
  test('same topic keeps label and link, new topic removes both, history keeps the played topic', async ({ browser }) => {
    const { host, close } = await setup(browser);
    try {
      await setTopic(host, LINK);
      await voteAndReveal(host);
      await expect(host.getByRole('button', { name: 'New round, same topic', exact: true })).toBeVisible();
      await expect(host.getByRole('button', { name: 'New round, new topic', exact: true })).toBeVisible();
      await expect(same(host)).toHaveAccessibleDescription('Clears all votes and keeps the topic.');
      await expect(fresh(host)).toHaveAccessibleDescription('Clears all votes and removes the topic and its link.');

      await same(host).click();
      await expect(host.locator('#resultRow')).toBeHidden();
      await expect(host.locator('#topicDisplay')).toHaveText('PROJ-1');
      await expect(host.locator('#topicTicketLink')).toHaveAttribute('href', LINK);
      await expect(host.locator('#cardGrid')).toBeFocused();

      await voteAndReveal(host, '8');
      await fresh(host).click();
      await expect(host.locator('#resultRow')).toBeHidden();
      await expect(host.locator('#topicDisplay')).toHaveClass(/is-empty/);
      await expect(host.locator('#topicTicketLink')).toBeHidden();
      await expect(host.locator('#cardGrid')).toBeFocused();

      await voteAndReveal(host, '3');
      const entries = host.locator('#historyList .history-entry');
      await expect(entries).toHaveCount(2);
      await expect(host.locator('#historyList .history-entry', { hasText: 'PROJ-1' })).toHaveCount(1);
    } finally { await close(); }
  });

  test('without a topic there is one button, and it follows topic changes and the language', async ({ browser }) => {
    const { host, close } = await setup(browser, undefined, 'de');
    try {
      await voteAndReveal(host);
      await expect(same(host)).toHaveText('Neue Runde');
      await expect(fresh(host)).toBeHidden();

      // Entered after the reveal: it is the topic of the next round, so there is still nothing to decide.
      await setTopic(host, 'Login');
      await expect(host.locator('#topicDisplay')).toHaveText('Login');
      await expect(fresh(host)).toBeHidden();
      await expect(same(host)).toHaveText('Neue Runde');
      await same(host).click();
      await expect(host.locator('#resultRow')).toBeHidden();
      await expect(host.locator('#topicDisplay')).toHaveText('Login');

      await voteAndReveal(host);
      await expect(same(host)).toHaveText('Neue Runde, gleiches Thema');
      await expect(fresh(host)).toHaveText('Neue Runde, neues Thema');
      await host.locator('#topicClearBtn').click();
      await expect(same(host)).toHaveText('Neue Runde');
      await expect(fresh(host)).toBeHidden();
    } finally { await close(); }
  });

  test('a topic changed after the reveal leaves one button and stays for the next round', async ({ browser }) => {
    const { host, close } = await setup(browser);
    try {
      await setTopic(host, 'PROJ-42');
      await voteAndReveal(host);
      await expect(fresh(host)).toBeVisible();
      await setTopic(host, 'PROJ-43');
      await expect(fresh(host)).toBeHidden();
      await expect(same(host)).toHaveText('New round');

      await host.reload({ waitUntil: 'domcontentloaded' });
      await expect(host.locator('#resultRow')).toBeVisible();
      await expect(same(host)).toHaveText('New round');
      await expect(fresh(host)).toBeHidden();

      await setTopic(host, 'PROJ-42');
      await expect(fresh(host)).toBeVisible();
      await setTopic(host, 'PROJ-43');
      await expect(fresh(host)).toBeHidden();
      await same(host).click();
      await expect(host.locator('#resultRow')).toBeHidden();
      await expect(host.locator('#topicDisplay')).toHaveText('PROJ-43');
      await expect(host.locator('#historyList .history-entry', { hasText: 'PROJ-42' })).toHaveCount(1);
    } finally { await close(); }
  });

  test('guests never see the actions, but get the cleared topic', async ({ browser }) => {
    const { host, code, close } = await setup(browser);
    const guestContext = await browser.newContext();
    try {
      const guest = await guestContext.newPage();
      await guest.goto(roomUrlFor('Guest', code) + '&lang=en', { waitUntil: 'domcontentloaded' });
      await setTopic(host, 'Login');
      await expect(guest.locator('#topicDisplay')).toHaveText('Login');
      await voteAndReveal(host);
      await expect(guest.locator('#resultRow')).toBeVisible();
      await expect(same(guest)).toBeHidden();
      await expect(fresh(guest)).toBeHidden();
      await fresh(host).click();
      await expect(guest.locator('#resultRow')).toBeHidden();
      await expect(guest.locator('#topicDisplay')).toHaveClass(/is-empty/);
    } finally { await guestContext.close(); await close(); }
  });

  test('a double click starts exactly one round and does not reveal it', async ({ browser }) => {
    const { host, sent, close } = await setup(browser);
    try {
      await setTopic(host, 'Login');
      await voteAndReveal(host);
      sent.length = 0;
      await same(host).dblclick();
      await expect(host.locator('#revealButton')).toBeVisible();
      await host.waitForTimeout(500);
      expect(sent.filter(m => m.startsWith('resetRoom'))).toEqual(['resetRoom']);
      expect(sent).not.toContain('revealCards');
      await expect(host.locator('#topicDisplay')).toHaveText('Login');

      // The lock is released: the next round works as usual.
      await voteAndReveal(host, '8');
      await expect(same(host)).toBeEnabled();
      await expect(fresh(host)).toBeEnabled();
    } finally { await close(); }
  });

  test('an open edit of the old topic is dropped with the new-topic action', async ({ browser }) => {
    const { host, close } = await setup(browser);
    try {
      await setTopic(host, 'Login');
      await voteAndReveal(host);
      await host.locator('#topicEditBtn').click();
      await host.locator('#topicDisplay').fill('Login draft');
      await fresh(host).click();
      await expect(host.locator('input#topicDisplay')).toHaveCount(0);
      await expect(host.locator('#topicDisplay')).toHaveClass(/is-empty/);
    } finally { await close(); }
  });

  for (const vp of [
    { width: 1280, height: 800 }, { width: 700, height: 900 }, { width: 390, height: 844 }, { width: 320, height: 640 },
  ]) {
    for (const lang of ['en', 'de']) {
      test(`equal buttons fit at ${vp.width}px (${lang})`, async ({ browser }) => {
        const { host, close } = await setup(browser, vp, lang);
        try {
          await setTopic(host, 'Login');
          await voteAndReveal(host);
          await host.mouse.move(0, 0); // no hover colour on either button
          await host.waitForTimeout(300);
          const [a, b] = await host.evaluate(() => ['#resetButton', '#resetNewTopicButton'].map(sel => {
            const el = document.querySelector<HTMLElement>(sel)!;
            const r = el.getBoundingClientRect(); const cs = getComputedStyle(el);
            const text = document.createRange(); text.selectNodeContents(el);
            return { lines: new Set(Array.from(text.getClientRects()).map(l => Math.round(l.top))).size, x: r.left, y: r.top, right: r.right, bottom: r.bottom, w: r.width, h: r.height,
              fits: el.scrollWidth <= el.clientWidth && el.scrollHeight <= el.clientHeight,
              look: [cs.backgroundColor, cs.color, cs.fontWeight, cs.fontSize, cs.borderTopWidth].join('|') };
          })) as [Geometry, Geometry];
          expect(Math.abs(a.w - b.w)).toBeLessThanOrEqual(1);
          expect(Math.abs(a.h - b.h)).toBeLessThanOrEqual(1);
          expect(a.look).toBe(b.look);
          for (const box of [a, b]) {
            expect(box.fits).toBe(true);
            expect(box.x).toBeGreaterThanOrEqual(0);
            expect(box.right).toBeLessThanOrEqual(vp.width);
          }
          if (vp.width <= 600) {
            expect(b.y - a.bottom).toBeGreaterThanOrEqual(8);
            expect(a.w).toBeGreaterThan(vp.width - 40);
            expect(b.bottom).toBeLessThanOrEqual(vp.height);
          } else {
            expect(Math.abs(a.y - b.y)).toBeLessThanOrEqual(1);
          }
          for (const box of [a, b]) expect(box.lines).toBe(1);
          if (vp.width > 600) {
            expect(b.x).toBeGreaterThan(a.right);
          }
        } finally { await close(); }
      });
    }
  }
});
