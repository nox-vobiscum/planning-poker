// tests/toggles.spec.ts
import { test, expect } from '@playwright/test';
import type { ConsoleMessage } from '@playwright/test';
import { roomUrlFor, newRoomCode } from './_setup/prod-helpers';
import { baseUrl } from './utils/env';

// Local helpers (kept simple & robust)
async function ensureMenuOpen(page: import('@playwright/test').Page) {
  const overlay = page.locator('#appMenuOverlay');
  if (!(await overlay.isVisible().catch(() => false))) {
    await page.locator('#menuButton').click();
    await expect(overlay).toBeVisible();
  }
}
async function ensureMenuClosed(page: import('@playwright/test').Page) {
  const overlay = page.locator('#appMenuOverlay');
  if (await overlay.isVisible().catch(() => false)) {
    await page.locator('#menuCloseButton').click();
    await expect(overlay).toBeHidden();
  }
}

test.describe('Menu → Room toggle event contracts', () => {
  test('page loads without console errors', async ({ page }) => {
    const code = newRoomCode('TOG');
    const url = roomUrlFor('E2E', code);

    const messages: ConsoleMessage[] = [];
    page.on('console', (m) => messages.push(m));

    await page.goto(url, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(150);

    const severe = messages
      .filter((m) => m.type() === 'error')
      .map((m) => m.text());

    expect(severe.join('\n')).toBe('');
  });

  test('auto-reveal / topic / participation dispatch correct CustomEvents', async ({ page }) => {
    const roomCode = newRoomCode('TOG');

    // Install listeners before navigation
    await page.addInitScript(() => {
      window.__ppE2EEvents = [];
      document.addEventListener('pp:auto-reveal-toggle', (e) =>
        window.__ppE2EEvents!.push({
          name: 'pp:auto-reveal-toggle',
          d: (e as CustomEvent).detail,
        })
      );
      document.addEventListener('pp:history-toggle', (e) =>
        window.__ppE2EEvents!.push({
          name: 'pp:history-toggle',
          d: (e as CustomEvent).detail,
        })
      );
      document.addEventListener('pp:participation-toggle', (e) =>
        window.__ppE2EEvents!.push({
          name: 'pp:participation-toggle',
          d: (e as CustomEvent).detail,
        })
      );
    });

    await page.goto(roomUrlFor('E2E', roomCode), { waitUntil: 'domcontentloaded' });
    await ensureMenuOpen(page);

    async function toggle(selector: string) {
      const el = page.locator(selector);
      await expect(el, `Missing element ${selector}`).toHaveCount(1);
      const before = await el.isChecked().catch(() => undefined);
      await el.click({ force: true });
      await page.waitForTimeout(60);
      const after = await el.isChecked().catch(() => undefined);
      return { before, after };
    }

    // Auto-reveal (only if present in this build)
    if (await page.locator('#menuAutoRevealToggle').count()) {
      await toggle('#menuAutoRevealToggle');
      await page.waitForFunction(
        () =>
          (window.__ppE2EEvents ?? []).some(
            (e) => e.name === 'pp:auto-reveal-toggle' && 'on' in (e.d || {})
          )
      );
    }

    // History recording
    await toggle('#menuHistoryToggle');
    await page.waitForFunction(
      () =>
        (window.__ppE2EEvents ?? []).some(
          (e) => e.name === 'pp:history-toggle' && 'on' in (e.d || {})
        )
    );

    // Participation state
    await toggle('#menuParticipationToggle');
    await page.waitForFunction(
      () =>
        (window.__ppE2EEvents ?? []).some(
          (e) =>
            e.name === 'pp:participation-toggle' && 'estimating' in (e.d || {})
        )
    );

    await ensureMenuClosed(page);
    const events = await page.evaluate(() => window.__ppE2EEvents ?? []);
    for (const name of ['pp:auto-reveal-toggle', 'pp:history-toggle', 'pp:participation-toggle']) {
      expect(events.filter(event => event.name === name), `${name} must fire exactly once`).toHaveLength(1);
    }
  });
});

test('all switch rows dispatch once per click after reopening the menu', async ({ page }) => {
  const switches = [
    ['menuAutoRevealToggle', 'auto-reveal-toggle'],
    ['menuHistoryToggle', 'history-toggle'],
    ['menuParticipationToggle', 'participation-toggle'],
    ['menuSpecialsToggle', 'specials-toggle'],
    ['menuHardModeToggle', 'hard-mode-toggle'],
  ];
  await page.addInitScript(switches => {
    (window as any).__switchEvents = [];
    for (const [, event] of switches) {
      document.addEventListener('pp:' + event, () => (window as any).__switchEvents.push('pp:' + event));
    }
  }, switches);
  await page.goto(roomUrlFor('Host', newRoomCode('ONCE')));
  await expect(page.locator('#liveParticipantList .host-label')).toHaveCount(1);
  for (const count of [1, 2]) {
    await ensureMenuOpen(page);
    for (const [id, event] of switches) {
      // Specials also emits its initial state; count the delta caused by this click.
      const before = await page.evaluate(event => (window as any).__switchEvents.filter(
        (name: string) => name === 'pp:' + event).length, event);
      await page.locator('#' + id).click();
      expect(await page.evaluate(event => (window as any).__switchEvents.filter(
        (name: string) => name === 'pp:' + event).length, event), event).toBe(before + 1);
    }
    await ensureMenuClosed(page);
  }
});
