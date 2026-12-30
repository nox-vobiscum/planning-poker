// tests/prod-autoreveal.spec.js
// Prod: Auto-Reveal toggled → 3 numeric votes → room reveals automatically.
// Läuft nur, wenn PP_BASE_URL & PP_ROOM_URL gesetzt sind. Lokal sonst auto-skip.

import { test, expect } from '@playwright/test';
import { roomUrlFor, ensureMenuOpen, ensureMenuClosed } from './_setup/prod-helpers.js';
import { newRoomCode } from './utils/env';

const PP_BASE_URL = process.env.PP_BASE_URL || '';
const PP_ROOM_URL = process.env.PP_ROOM_URL || '';

test.skip(!PP_BASE_URL || !PP_ROOM_URL, 'PP_BASE_URL / PP_ROOM_URL not set → skipping prod autoreveal test');

test('Prod: Auto-Reveal toggled → 3 votes → reveal auto', async ({ page, browser }) => {
  // Frischer Raumcode für Isolation
  const room = newRoomCode();

  // Seiten: Host + 2 Gäste
  const host = page;
  await host.goto(roomUrlFor('Host', room), { waitUntil: 'domcontentloaded' });
  await expect(host.locator('body')).toHaveClass(/is-host/);

  const a = await browser.newPage();
  await a.goto(roomUrlFor('A', room), { waitUntil: 'domcontentloaded' });

  const b = await browser.newPage();
  await b.goto(roomUrlFor('B', room), { waitUntil: 'domcontentloaded' });

  // Grund-UI sichtbar
  await expect(host.locator('#cardGrid')).toBeVisible();
  await expect(a.locator('#cardGrid')).toBeVisible();
  await expect(b.locator('#cardGrid')).toBeVisible();
  await expect(host.locator('#liveParticipantList .participant-row')).toHaveCount(3);

  // --- Host: Auto-Reveal einschalten (Toggle ist für alle sichtbar, nur Host änderbar)
  await ensureMenuOpen(host);
  const arToggle = host.locator('#menuAutoRevealToggle');
  await expect(arToggle, 'auto-reveal toggle should exist').toHaveCount(1);
  if (!(await arToggle.isChecked())) {
    await arToggle.check();
  }
  await ensureMenuClosed(host);

  // --- Stimmen abgeben (nur numerische Karten, damit Auto-Reveal greift)
  async function vote(page, label) {
    const btn = page.getByRole('button', { name: String(label), exact: true });
    await expect(btn, `vote button "${label}" should exist`).toBeVisible();
    await btn.click();
  }
  await vote(host, 1);
  await vote(a, 3);
  await vote(b, 5);

  // --- Erwartung: Raum ist automatisch auf "revealed"
  // Robustes UI-Merkmal: .post-vote wird sichtbar (und .pre-vote verschwindet)
  await expect(host.locator('#resetButton')).toBeVisible({ timeout: 10_000 });
  await expect(host.locator('#revealButton')).toBeHidden({ timeout: 10_000 });

  // Sanity auf einem Gast
  for (const client of [host, a, b]) {
    await expect(client.locator('#averageVote')).toHaveText('3');
    await expect(client.locator('#liveParticipantList .vote-chip')).toHaveCount(3);
    for (const [name, vote] of [['Host', '1'], ['A', '3'], ['B', '5']] as const) {
      const row = client.locator('#liveParticipantList .participant-row').filter({
        has: client.locator('.name').filter({ hasText: new RegExp(`^${name}$`) }),
      });
      await expect(row.locator('.vote-chip')).toHaveText(vote);
    }
  }

  // Cleanup
  await a.close();
  await b.close();
});
