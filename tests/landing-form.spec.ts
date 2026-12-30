import { expect, test } from '@playwright/test';
import { createNamedRoom, newRoomCode, roomUrlFor } from './utils/env';

test('creating a room: the name is optional, the ID comes from the server, Enter submits', async ({ page }) => {
  await page.goto('/?lang=en');
  const name = page.getByRole('textbox', { name: 'Your name' });
  await expect(page.locator('#tabCreate')).toHaveAttribute('aria-pressed', 'true');
  await expect(page.locator('#roomInput')).toBeHidden();
  await page.locator('#landingSubmit').click();
  await expect(name).toBeFocused();
  await expect(page).toHaveURL(/\/(\?lang=en)?$/);

  await name.fill('Form Tester');
  await page.getByRole('textbox', { name: 'Room name' }).fill('  Büro 1 & 2 +  ');
  await page.keyboard.press('Enter');
  await expect(page).toHaveURL(/\/room\?roomCode=[A-HJ-NP-Z2-9]{5}&participantName=Form/);
  await expect(page.locator('#roomNameVal')).toHaveText('Büro 1 & 2 +');
  await expect(page.locator('#roomCodeVal')).toHaveText(new URL(page.url()).searchParams.get('roomCode')!);

  // Without a name the ID is the title and is not repeated.
  await page.goto('/?lang=en');
  await page.locator('#tabCreate').click();
  await page.locator('#landingSubmit').click();
  await expect(page).toHaveURL(/\/room\?/);
  await expect(page.locator('#roomNameVal')).toHaveText(new URL(page.url()).searchParams.get('roomCode')!);
  await expect(page.locator('#roomCodeVal')).toBeHidden();
});

test('joining a room: the ID is looked up, letter case and separators do not matter', async ({ page }) => {
  const code = await createNamedRoom('Sprint 42');
  await page.goto('/?lang=en');
  await page.locator('#tabJoin').click();
  await expect(page.locator('#roomNameInput')).toBeHidden();
  const id = page.getByRole('textbox', { name: 'Room ID' });
  const note = page.locator('#roomIdNote');
  await page.locator('#nameInput').fill('Form Tester');
  await page.locator('#landingSubmit').click();
  await expect(id).toBeFocused();

  await id.fill('TEAM1');
  await expect(note).toHaveText('A room ID has 5 letters and digits.');
  await expect(id).toHaveAttribute('aria-invalid', 'true');
  await id.fill(newRoomCode('unused'));
  await expect(note).toHaveText('There is no open room with this ID.');
  await page.locator('#landingSubmit').click();
  await expect(id).toBeFocused();
  await expect(page).toHaveURL(/\/(\?lang=en)?$/);

  await id.fill(` ${code.slice(0, 2).toLowerCase()}-${code.slice(2).toLowerCase()} `);
  await expect(note).toHaveText('Room: Sprint 42');
  await expect(id).not.toHaveAttribute('aria-invalid', 'true');
  await id.press('Enter');
  await expect(page).toHaveURL(new RegExp(`/room\\?roomCode=${code}&`));
  await expect(page.locator('#roomNameVal')).toHaveText('Sprint 42');
});

test('links without a usable room ID lead to the join form', async ({ page }) => {
  for (const path of ['/invite?roomCode=Team-Alpha', '/room?roomCode=Team-Alpha&participantName=Ada']) {
    await page.goto(path);
    await expect(page.locator('#tabJoin')).toHaveAttribute('aria-pressed', 'true');
    await expect(page.locator('#roomInput')).toHaveValue('');
    await expect(page.locator('#roomIdNote')).toHaveClass(/pp-code-status--err/);
    await expect(page.locator('#roomIdNote')).toContainText(/does not lead to a room|führt zu keinem Raum/);
    expect(new URL(page.url()).search).not.toContain('join=');
  }
});

test('a last room that is gone does not greet with an error', async ({ page }) => {
  const code = await createNamedRoom('Still open');
  await page.goto('/?lang=en');
  for (const [last, tab] of [[code, '#tabJoin'], [newRoomCode('gone'), '#tabCreate']] as const) {
    await page.evaluate(id => localStorage.setItem('pp-room', id), last);
    await page.goto('/?lang=en');
    await expect(page.locator(tab)).toHaveAttribute('aria-pressed', 'true');
    await expect(page.locator('.pp-code-status--err')).toHaveCount(0);
  }
  await page.locator('#tabJoin').click();
  await expect(page.locator('#roomInput')).toHaveValue('');
});

test('invitations accept lower-case IDs and show the room name', async ({ page }) => {
  const code = await createNamedRoom('Team "A" <b>');
  await page.goto(`/invite?roomCode=${code.toLowerCase()}&lang=en`);
  await expect(page.locator('#inviteHeading')).toContainText('Team "A" <b>');
  await expect(page.locator('#inviteHeading .room-id')).toHaveText(code);
  await page.locator('#participantName').fill('Guest');
  await page.locator('#joinForm button[type="submit"]').click();
  await expect(page).toHaveURL(new RegExp(`/room\\?roomCode=${code}&`));
});

test('the host renames the room for everybody, guests cannot', async ({ browser }) => {
  const code = await createNamedRoom('Old name');
  const hostContext = await browser.newContext();
  const guestContext = await browser.newContext();
  try {
    const host = await hostContext.newPage();
    const guest = await guestContext.newPage();
    await host.goto(roomUrlFor('Host', code) + '&lang=en');
    await expect(host.locator('body')).toHaveClass(/is-host/);
    await guest.goto(roomUrlFor('Guest', code) + '&lang=en');
    await expect(guest.locator('#roomNameVal')).toHaveText('Old name');
    await guest.locator('#menuButton').click();
    await expect(guest.locator('#roomNameForm')).toBeHidden();
    await host.locator('#menuButton').click();
    await expect(host.locator('#menuRoomName')).toHaveValue('Old name');
    await host.locator('#menuRoomName').fill('Planning Team 1+2');
    await host.locator('#menuRoomNameSave').click();
    await expect(guest.locator('#roomNameVal')).toHaveText('Planning Team 1+2');
    await host.locator('#menuRoomName').fill('');
    await host.locator('#menuRoomName').press('Enter');
    await expect(guest.locator('#roomNameVal')).toHaveText(code);
    await expect(guest.locator('#roomCodeVal')).toBeHidden();
  } finally { await hostContext.close(); await guestContext.close(); }
});

test('tabs never overlap or cut off their labels on phones', async ({ page }) => {
  for (const lang of ['en', 'de']) {
    for (const width of [320, 393]) {
      await page.setViewportSize({ width, height: 852 });
      await page.goto(`/?lang=${lang}`);
      const boxes = await page.locator('#joinForm .pp-subtab, #landingTabs .pp-tab').evaluateAll(tabs => tabs.map(tab => {
        const range = document.createRange();
        range.selectNodeContents(tab);
        const label = range.getBoundingClientRect(), box = tab.getBoundingClientRect();
        return { text: tab.textContent!.trim(), left: label.left - box.left, right: box.right - label.right };
      }));
      expect(boxes.length).toBeGreaterThanOrEqual(2);
      for (const box of boxes) {
        expect(box.left, `${lang} ${width} ${box.text}`).toBeGreaterThanOrEqual(4);
        expect(box.right, `${lang} ${width}`).toBeGreaterThanOrEqual(4);
      }
    }
  }
});

test('landing and invite forms fit a narrow mobile viewport', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 700 });
  for (const path of ['/', `/invite?roomCode=${newRoomCode()}`]) {
    await page.goto(path);
    const form = page.locator('#joinForm');
    await expect(form).toBeVisible();
    const bounds = await form.boundingBox();
    expect(bounds).not.toBeNull();
    expect(bounds!.x).toBeGreaterThanOrEqual(0);
    expect(bounds!.x + bounds!.width).toBeLessThanOrEqual(320);
    await expect(form.locator('button[type="submit"]')).toBeVisible();
  }
});

test('home form has breathing room below the header', async ({ page }) => {
  for (const width of [375, 1280]) {
    await page.setViewportSize({ width, height: 900 });
    await page.goto('/');
    const header = (await page.locator('.app-header').boundingBox())!;
    const form = (await page.locator('#joinForm').boundingBox())!;
    expect(form.y - (header.y + header.height)).toBeGreaterThanOrEqual(width < 600 ? 32 : 48);
  }
});

test('landing form icons stay aligned with their labels', async ({ page }) => {
  for (const width of [320, 915]) {
    await page.setViewportSize({ width, height: 900 });
    await page.goto('/');

    for (const label of ['nameInput', 'roomNameInput', 'roomInput']) {
      if (label === 'roomInput') await page.locator('#tabJoin').click();
      const positions = await page.locator(`label[for="${label}"]`).evaluate(element => {
        const icon = element.querySelector('svg')!.getBoundingClientRect();
        const text = element.querySelector('span:last-child')!.getBoundingClientRect();
        return {
          iconCenter: icon.y + icon.height / 2,
          textCenter: text.y + text.height / 2,
        };
      });
      expect(Math.abs(positions.iconCenter - positions.textCenter)).toBeLessThanOrEqual(1);
    }
  }
});
