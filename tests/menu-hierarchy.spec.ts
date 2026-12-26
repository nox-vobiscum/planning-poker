import { test, expect } from '@playwright/test';
import { newRoomCode, roomUrlFor } from './utils/env';

for (const width of [320, 768, 1280]) {
  test(`room settings follow the same section and keyboard order at ${width}px`, async ({ page }, testInfo) => {
    await page.setViewportSize({ width, height: 600 });
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await page.goto(roomUrlFor('Host', newRoomCode('MR010')) + '&lang=en');
    await expect(page.locator('body')).toHaveClass(/is-host/);
    await page.locator('#menuButton').click();
    await expect(page.locator('.menu-panel')).toBeFocused();
    await expect(page.locator('#menuSequenceHeading .pp-status-icon use')).toHaveAttribute('href', '#pp-icon-host');
    await expect(page.locator('#menuRoomHeading .pp-status-icon use')).toHaveAttribute('href', '#pp-icon-host');
    await expect(page.locator('#rowParticipation .pp-status-icon use')).toHaveAttribute('href', '#pp-icon-person');

    // Permanent rooms add the Permanent room group, and on phones the Invite group at the top.
    const permanent = (await page.request.get('/api/persistent-rooms/config')).status() === 200;
    const sectionIds = ['menuLanguageHeading', 'menuThemeHeading', 'menuSequenceHeading', 'menuRoomHeading', 'menuPersonalHeading', 'menuSecondaryHeading'];
    if (permanent) {
      sectionIds.splice(4, 0, 'ppMenuPermHeading');
      if (width <= 600) sectionIds.unshift('ppMenuInviteHeading');
    }
    const headings = page.locator('.menu-panel .menu-section > .section-title:visible');
    await expect(headings).toHaveCount(sectionIds.length);
    expect(await headings.evaluateAll(els => els.map(el => el.id))).toEqual(sectionIds);
    for (const id of sectionIds) {
      const section = page.locator('.menu-section', { has: page.locator('#' + id) });
      await expect(section).toHaveAttribute('role', 'group');
      await expect(section).toHaveAttribute('aria-labelledby', id);
      await expect(section).toHaveAccessibleName(/.+/);
    }
    await expect(page.locator('#menuLanguageHeading')).toHaveText('Language');
    // Panel is a framed popover below the 64px header; room switches show no On/Off text.
    const panelBox = (await page.locator('.menu-panel').boundingBox())!;
    expect(panelBox.y).toBeGreaterThanOrEqual(64);
    expect(panelBox.x + panelBox.width).toBeLessThanOrEqual(width);
    await expect(page.locator('.menu-section--room .switch-text > span')).toHaveCount(0);
    const autoRevealIcon = page.locator('#rowAutoReveal .mi-icon');
    await expect(autoRevealIcon).toHaveCSS('opacity', '0.5');
    await page.locator('#menuAutoRevealToggle').check();
    await expect(autoRevealIcon).toHaveCSS('opacity', '1');
    await page.locator('#menuAutoRevealToggle').uncheck();
    await page.locator('.menu-panel').focus();
    const preferenceGeometry = await page.locator('.menu-preferences > .menu-section').evaluateAll(sections =>
      sections.map(section => {
        const rect = section.getBoundingClientRect();
        return { left: rect.left, top: rect.top };
      }));
    expect(preferenceGeometry).toHaveLength(2);
    expect(Math.abs(preferenceGeometry[0]!.top - preferenceGeometry[1]!.top)).toBeLessThanOrEqual(1);
    expect(preferenceGeometry[1]!.left).toBeGreaterThan(preferenceGeometry[0]!.left);
    expect(await page.locator('.menu-preferences').evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true);
    await expect(page.locator('#menuLanguageHeading')).toHaveCSS('font-weight', '740');
    await expect(page.locator('#menuThemeHeading')).toHaveCSS('text-transform', 'uppercase');
    await expect(page.locator('#roomSettingsEntry')).toHaveCount(0);
    await expect(page.locator('#menuTitle, #menuCloseButton, .menu-header')).toHaveCount(0);
    await expect(page.locator('#menuInformationHeading')).toHaveCount(0);
    const info = page.locator('.menu-panel > .menu-information');
    await expect(info).toBeVisible();
    await expect(info).toHaveCSS('border-top-style', 'solid');
    await expect(info.locator('a').first()).toHaveCSS('text-decoration-line', 'none');
    expect(await page.locator('.menu-panel').evaluate(el => el.lastElementChild?.classList.contains('menu-information'))).toBe(true);

    const focusOrder: string[] = [];
    for (let i = 0; i < 35; i++) {
      await page.keyboard.press('Tab');
      const id = await page.evaluate(() => (document.activeElement as HTMLElement)?.id || '');
      if (id) focusOrder.push(id);
      if (id === 'closeRoomBtn') break;
    }
    const expected = [...(permanent && width <= 600 ? ['ppMenuCopyInvite'] : []), 'menuLangDE', 'themeLight', 'menuAutoRevealToggle', 'menuParticipationToggle', 'closeRoomBtn'];
    let previous = -1;
    for (const id of expected) {
      const index = focusOrder.indexOf(id);
      expect(index, `${id} is missing from keyboard navigation: ${focusOrder}`).toBeGreaterThan(previous);
      previous = index;
    }

    await page.locator('#menuSecondaryHeading').scrollIntoViewIfNeeded();
    await expect(page.locator('#closeRoomBtn')).toBeInViewport();
    expect(await page.locator('.menu-panel').evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true);
    await page.screenshot({ path: testInfo.outputPath('menu-sections.png'), animations: 'disabled' });
    await page.keyboard.press('Escape');
    await expect(page.locator('#menuButton')).toBeFocused();
  });
}

test('public pages retain only their applicable settings sections', async ({ page }) => {
  await page.setViewportSize({ width: 375, height: 600 });
  for (const path of ['/', '/about']) {
    await page.goto(path + '?lang=de');
    if (path === '/') {
      await expect(page.locator('.join-form label[for="nameInput"] .pp-status-icon use')).toHaveAttribute('href', '#pp-icon-person');
      await expect(page.locator('.join-form label[for="roomInput"] .pp-status-icon use')).toHaveAttribute('href', '#pp-icon-room');
    }
    await page.locator('#menuButton').click();
    await expect(page.locator('#menuLanguageHeading')).toHaveText('Sprache');
    await expect(page.locator('#menuPersonalHeading')).toHaveText('Persönliche Funktionen');
    await expect(page.locator('#menuSequenceHeading, #menuRoomHeading, #menuSecondaryHeading')).toHaveCount(0);
    await expect(page.locator('#menuParticipationToggle')).toBeVisible();
    await page.keyboard.press('Escape');
  }
});

test('host and guest keep the same menu hierarchy and room permissions', async ({ browser }) => {
  const hostContext = await browser.newContext();
  const guestContext = await browser.newContext();
  try {
    const room = newRoomCode('MR010');
    const host = await hostContext.newPage();
    const guest = await guestContext.newPage();
    await host.goto(roomUrlFor('Host', room));
    await expect(host.locator('body')).toHaveClass(/is-host/);
    await guest.goto(roomUrlFor('Guest', room));
    await expect(host.locator('#liveParticipantList .participant-row')).toHaveCount(2);
    for (const page of [host, guest]) {
      await page.locator('#menuButton').click();
      await expect(page.locator('#menuSequenceHeading')).toBeVisible();
      await expect(page.locator('#menuRoomHeading')).toBeVisible();
      await expect(page.locator('#menuPersonalHeading')).toBeVisible();
      await expect(page.locator('#menuSecondaryHeading')).toBeVisible();
      await expect(page.locator('#menuParticipationToggle')).toBeEnabled();
    }
    for (const id of ['menuAutoRevealToggle', 'menuHistoryToggle', 'menuSpecialsToggle', 'menuHardModeToggle']) {
      await expect(host.locator('#' + id)).toBeEnabled();
      await expect(guest.locator('#' + id)).toBeDisabled();
    }
    await guest.locator('#menuParticipationToggle').scrollIntoViewIfNeeded();
    await expect(guest.locator('#menuParticipationToggle')).toBeInViewport();
  } finally {
    await hostContext.close();
    await guestContext.close();
  }
});

test('popover aligns with the menu button and keeps focused rows below the sticky header', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  for (const width of [769, 1280]) {
    await page.setViewportSize({ width, height: 600 });
    await page.goto(roomUrlFor('Host', newRoomCode('MR011')) + '&lang=en');
    await expect(page.locator('body')).toHaveClass(/is-host/);
    const button = (await page.locator('#menuButton').boundingBox())!;
    await page.locator('#menuButton').click();
    const panel = (await page.locator('.menu-panel').boundingBox())!;
    expect(Math.abs(panel.x + panel.width - (button.x + button.width))).toBeLessThanOrEqual(1);
    await expect(page.locator('.menu-panel')).toHaveCSS('border-top-left-radius', '20px');
  }
  await page.setViewportSize({ width: 375, height: 500 });
  await page.goto(roomUrlFor('Host', newRoomCode('MR012')) + '&lang=en');
  await expect(page.locator('body')).toHaveClass(/is-host/);
  await page.locator('#menuButton').click();
  await page.locator('#closeRoomBtn').focus();
  const permanent = (await page.request.get('/api/persistent-rooms/config')).status() === 200;
  // The Permanent room group sits between the room functions and the personal functions.
  for (const id of ['menuParticipationToggle', ...(permanent ? ['ppMenuMake'] : []), 'menuHardModeToggle', 'menuSpecialsToggle', 'menuHistoryToggle', 'menuAutoRevealToggle']) {
    await page.keyboard.press('Shift+Tab');
    const focused = page.locator('#' + id);
    await expect(focused).toBeFocused();
    const box = (await focused.boundingBox())!;
    const panelTop = (await page.locator('.menu-panel').boundingBox())!;
    expect(box.y, `${id} hidden above the menu panel`).toBeGreaterThanOrEqual(panelTop.y - 1);
  }
});
