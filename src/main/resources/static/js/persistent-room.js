// Permanent rooms on the room page: chip (lock + status pill), banners, menu groups, dialogs, PIN prompt after a wake-up.
// Driven by the `persistence` object of every voteUpdate (see docs/API.md, "Persistent rooms") and the PPRoom bridge of room.js.
(() => {
  'use strict';
  const P = window.PPPersist;
  const R = window.PPRoom;
  if (!P || !R) return;
  const $ = (s, r = document) => r.querySelector(s);
  const $$ = (s, r = document) => Array.from(r.querySelectorAll(s));
  const t = P.t;
  const CODE = () => R.code();
  const lang = () => (document.documentElement.lang || 'en').toLowerCase().startsWith('de') ? 'de' : 'en';

  let info = null;            // last persistence object
  let welcomeDone = false;    // the welcome banner is a one-time hint per page load

  /*** ---------- dialog shell ---------- ***/
  const overlay = $('#ppDialog');
  const box = overlay && $('.pp-dialog', overlay);
  let dialogState = null;     // { dismissible, onClose, restore, background }

  function focusables() {
    return $$('button, a[href], input, select, textarea, [tabindex]', box)
      .filter(el => !el.disabled && !el.hidden && el.tabIndex >= 0 && el.getClientRects().length);
  }
  function openDialog(node, opts = {}) {
    if (!overlay) return;
    if (dialogState) closeDialog(true);
    const menuBtn = $('#menuButton');
    if (menuBtn && menuBtn.getAttribute('aria-expanded') === 'true') menuBtn.click(); // the menu traps focus while open
    box.textContent = '';
    box.append(node);
    const title = $('.pp-title', node);
    if (title) { title.id = 'ppDialogTitle'; box.setAttribute('aria-labelledby', 'ppDialogTitle'); }
    const background = Array.from(document.body.children)
      .filter(el => el !== overlay && !['SCRIPT', 'STYLE', 'LINK', 'TEMPLATE'].includes(el.tagName))
      .map(el => ({ el, inert: el.inert }));
    background.forEach(({ el }) => { el.inert = true; });
    dialogState = {
      dismissible: opts.dismissible !== false, onClose: opts.onClose, background,
      restore: document.activeElement && document.activeElement !== document.body ? document.activeElement : $('#menuButton')
    };
    overlay.hidden = false;
    const first = opts.focus ? $(opts.focus, node) : null;
    (first || focusables()[0] || box).focus({ preventScroll: true });
  }
  function closeDialog(silent) {
    if (!dialogState) return;
    const state = dialogState;
    dialogState = null;
    state.background.forEach(({ el, inert }) => { el.inert = inert; });
    overlay.hidden = true;
    box.textContent = '';
    if (!silent) {
      const target = state.restore && state.restore.isConnected ? state.restore : $('#menuButton');
      if (target && target.focus) target.focus({ preventScroll: true });
    }
    if (state.onClose) state.onClose();
    render();
  }
  if (overlay) {
    document.addEventListener('keydown', event => {
      if (!dialogState) return;
      if (event.key === 'Escape' && dialogState.dismissible) { event.preventDefault(); event.stopPropagation(); closeDialog(); return; }
      if (event.key !== 'Tab') return;
      const items = focusables();
      if (!items.length) { event.preventDefault(); box.focus(); return; }
      const first = items[0], last = items[items.length - 1];
      if (event.shiftKey && (document.activeElement === first || !items.includes(document.activeElement))) { event.preventDefault(); last.focus(); }
      else if (!event.shiftKey && (document.activeElement === last || !items.includes(document.activeElement))) { event.preventDefault(); first.focus(); }
    }, true);
    $('.pp-dialog-backdrop', overlay).addEventListener('click', () => { if (dialogState && dialogState.dismissible) closeDialog(); });
  }
  const dialogRoot = () => (dialogState ? box.firstElementChild : null);

  /*** ---------- chip, banners, menu ---------- ***/
  function formatDate(iso) {
    try { return new Intl.DateTimeFormat(lang(), { dateStyle: 'medium' }).format(new Date(iso)); } catch { return iso || ''; }
  }
  const pending = () => P.pendingRecovery(CODE()).get();

  function render() {
    const persistent = !!(info && info.persistent);
    const host = R.isHost();
    const known = R.hostKnown();
    const locked = persistent && host && !!pending();
    document.body.classList.toggle('pp-is-permanent', persistent);
    document.body.classList.toggle('pp-recovery-pending', locked);

    // chip
    const lock = $('#ppLock'), pill = $('#ppStatus');
    if (lock) lock.hidden = !persistent;
    if (pill) {
      pill.hidden = !persistent;
      pill.dataset.state = (info && info.status) === 'error' ? 'error' : ((info && info.status) === 'saving' ? 'saving' : 'saved');
    }

    // phone header chip: same information as the lock and the pill
    const roomChip = $('#roomChip');
    const chipState = persistent && pill ? pill.dataset.state : 'quick';
    if (roomChip) roomChip.dataset.state = chipState;
    const chipDetails = $('#roomChipDetails');
    if (chipDetails) chipDetails.dataset.state = chipState;

    // banners
    const attendance = $('#ppAttendance');
    if (attendance) attendance.hidden = !(persistent && info.attendanceRecorded !== false);
    const failed = persistent && info.status === 'error';
    const errorBanner = $('#ppSaveError');
    if (errorBanner) {
      errorBanner.hidden = !failed;
      const exp = $('#ppSaveErrorExport');
      if (exp) exp.hidden = !host;
    }
    const welcome = $('#ppWelcome');
    if (welcome && persistent && !welcomeDone && info.lastUsedDaysAgo != null && info.lastUsedDaysAgo >= 30 && !welcomeDismissed()) {
      welcomeDone = true;
      welcome.hidden = false;
    }
    if (welcome && !welcome.hidden && info && info.lastUsedDaysAgo != null) {
      $('#ppWelcomeText').textContent = t('pr.banner.welcome.text', 'Last used {days} days ago. Settings and round history are restored.', { days: info.lastUsedDaysAgo });
    }

    // history drawer hint: quick rooms lose it on close, permanent rooms keep it
    const foot = $('#historyFoot'), hint = $('#historyQuickHint');
    if (info) {
      if (foot) foot.hidden = true;
      if (hint) hint.hidden = persistent;
    }

    // menu: Permanent room group
    const group = $('#ppMenuPerm');
    if (group) {
      const tokens = new Set();
      if (info && known) {
        if (!persistent) tokens.add(host ? 'quick-host' : 'quick-guest');
        else if (host) { tokens.add('perm-host'); if (locked) tokens.add('perm-host-pending'); }
        else tokens.add('perm-guest');
      }
      group.hidden = tokens.size === 0;
      $$('[data-pp-show]', group).forEach(el => { el.hidden = !tokens.has(el.dataset.ppShow); });
      ['ppMenuPin', 'ppMenuRecovery', 'ppMenuDelete'].forEach(id => {
        const row = document.getElementById(id);
        if (row) { row.disabled = locked; row.setAttribute('aria-disabled', String(locked)); }
      });
      const kept = $('#ppMenuKeptText');
      if (kept && persistent && info.keptUntil) {
        kept.textContent = t('menu.perm.kept', 'Kept until {date}', { date: formatDate(info.keptUntil) });
      }
    }
    // menu: Invite group (the PIN link is for the host of a permanent room)
    const withPin = $('#ppMenuCopyInvitePin');
    if (withPin) withPin.hidden = !(persistent && host);
  }
  function welcomeDismissed() {
    try { return sessionStorage.getItem('pp-welcome-dismissed:' + CODE().toLowerCase()) === '1'; } catch { return false; }
  }

  document.addEventListener('pp:room-state', event => {
    const next = event.detail && event.detail.persistence;
    if (!next) return;
    info = next;
    render();
  });
  document.addEventListener('pp:lang-changed', () => setTimeout(render, 0));

  $('#ppWelcomeClose')?.addEventListener('click', () => {
    $('#ppWelcome').hidden = true;
    try { sessionStorage.setItem('pp-welcome-dismissed:' + CODE().toLowerCase(), '1'); } catch {}
  });

  /*** ---------- export ---------- ***/
  async function exportRoom() {
    const credential = R.credential();
    if (!credential) { R.toast(P.errorText('NOT_HOST')); return; }
    try {
      const res = await fetch('/api/persistent-rooms/' + encodeURIComponent(CODE()) + '/export', {
        method: 'POST', cache: 'no-store',
        headers: { 'Content-Type': 'application/json', 'Accept': 'application/json' },
        body: JSON.stringify({ credential })
      });
      if (!res.ok) {
        const data = await res.json().catch(() => ({}));
        R.toast(P.errorText(data.error || 'GENERIC', data));
        return;
      }
      const url = URL.createObjectURL(await res.blob());
      const a = document.createElement('a');
      a.href = url; a.download = 'planning-poker-' + CODE() + '.json';
      document.body.appendChild(a); a.click(); a.remove();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch { R.toast(P.errorText('NETWORK')); }
  }
  $('#ppMenuExport')?.addEventListener('click', () => { exportRoom(); });
  $('#ppSaveErrorExport')?.addEventListener('click', () => { exportRoom(); });

  /*** ---------- invite links ---------- ***/
  $('#ppMenuCopyInvitePin')?.addEventListener('click', () => {
    const pin = P.knownPin(CODE());
    if (pin) { P.copyWithToast(P.inviteUrl(CODE(), pin)); return; }
    promptPin({
      variant: 'invite',
      onVerified: pin2 => { closeDialog(true); P.copyWithToast(P.inviteUrl(CODE(), pin2)); }
    });
  });

  /*** ---------- PIN prompt (also: waking up, storage down) ---------- ***/
  function stateInDialog(kind, onButton) {
    const node = P.stateNode(kind, onButton);
    openDialog(node, { dismissible: false, focus: '.pp-title' });
  }
  // opts: { variant: 'join' | 'invite', onVerified(pin, result) }
  function promptPin(opts) {
    const node = P.cloneTpl('ppTplPinPrompt');
    const input = $('.pp-pin-input', node), msg = $('.pp-msg', node), remember = $('[data-pp="remember"]', node);
    const submit = $('[data-pp="submit"]', node);
    const invite = opts.variant === 'invite';
    $('[data-pp="code"]', node).textContent = CODE();
    P.bindPin(input);
    if (invite) {
      $('[data-pp="title"]', node).textContent = t('menu.invite.copyPin', 'Copy invite link with PIN');
      submit.textContent = t('pr.invite.withPin', 'Copy invite with PIN');
      $('[data-pp="rememberRow"]', node).hidden = true;
      $('[data-pp="forgot"]', node).hidden = true;
      const cancel = $('[data-pp="cancel"]', node);
      cancel.hidden = false;
      cancel.addEventListener('click', () => closeDialog());
    } else {
      const cancel = $('[data-pp="cancel"]', node);
      cancel.hidden = false;
      cancel.addEventListener('click', () => location.assign('/'));
      const forgot = $('[data-pp="forgot"]', node), forgotText = $('[data-pp="forgotText"]', node);
      forgot.addEventListener('click', () => {
        forgotText.hidden = !forgotText.hidden;
        forgot.setAttribute('aria-expanded', String(!forgotText.hidden));
      });
    }
    if (opts.error) P.showFailure(msg, opts.error);
    node.addEventListener('submit', async event => {
      event.preventDefault();
      P.setMsg(msg, '', '');
      if (!P.PIN_RE.test(input.value)) { P.setMsg(msg, 'err', P.errorText(input.value ? 'PIN_INVALID' : 'PIN_REQUIRED')); input.focus(); return; }
      submit.disabled = true;
      const pin = input.value;
      const wasRemembered = remember.checked;
      const result = await verifyPin(pin, invite);
      if (result.ok) {
        P.sessionPin(result.code).set(pin);
        if (!invite) {
          if (wasRemembered) P.rememberedPin(result.code).set(pin);
          closeDialog(true);
        }
        opts.onVerified(pin, result);
        return;
      }
      if (result.handled) return;
      submit.disabled = false;
      if (result.error === 'PIN_WRONG') P.rememberedPin(CODE()).del();
      P.showFailure(msg, result);
      if (result.error !== 'PIN_LOCKED') { input.value = ''; input.focus(); }
    });
    openDialog(node, { dismissible: invite, focus: '.pp-pin-input' });
    if (opts.error) input.focus();
  }
  // Checks the PIN; for the join prompt the grant is stored, long waits show the "Waking up" state.
  async function verifyPin(pin, invite) {
    let woke = false;
    const result = await P.joinRoom(CODE(), pin, () => {
      if (!woke && !invite) { woke = true; stateInDialog('wake'); }
    });
    if (result.ok) { if (!invite) P.setGrant(result.code, result.grant); return result; }
    if (result.error === 'ROOM_EXPIRED' || result.error === 'STORE_UNAVAILABLE') {
      const kind = result.error === 'ROOM_EXPIRED' ? 'expired' : 'unavailable';
      stateInDialog(kind, () => {
        if (kind === 'expired') {
          try { sessionStorage.setItem('pp-persist-tab', 'create'); localStorage.setItem('pp-room', CODE()); } catch {}
          location.assign('/');
        } else { promptPin({ variant: invite ? 'invite' : 'join', onVerified: joinVerified }); }
      });
      return { ok: false, handled: true };
    }
    if (woke) promptPin({ variant: 'join', error: result, onVerified: joinVerified });
    return woke ? { ok: false, handled: true } : result;
  }
  function joinVerified() { R.reconnect(); }

  // Join blocked by the server: new join into a permanent room without a (valid) grant, or storage trouble.
  document.addEventListener('pp:join-blocked', async event => {
    const reason = event.detail && event.detail.reason;
    if (reason === 'storeUnavailable') {
      stateInDialog('unavailable', () => { closeDialog(true); R.reconnect(); });
      return;
    }
    const saved = P.knownPin(CODE());
    if (saved) {
      let woke = false;
      const result = await P.joinRoom(CODE(), saved, () => { if (!woke) { woke = true; stateInDialog('wake'); } });
      if (result.ok) { P.setGrant(result.code, result.grant); closeDialog(true); R.reconnect(); return; }
      if (result.error === 'PIN_WRONG') { P.rememberedPin(CODE()).del(); P.sessionPin(CODE()).del(); }
      if (result.error === 'ROOM_EXPIRED' || result.error === 'STORE_UNAVAILABLE') {
        const kind = result.error === 'ROOM_EXPIRED' ? 'expired' : 'unavailable';
        stateInDialog(kind, () => {
          if (kind === 'unavailable') { promptPin({ variant: 'join', onVerified: joinVerified }); return; }
          try { sessionStorage.setItem('pp-persist-tab', 'create'); localStorage.setItem('pp-room', CODE()); } catch {}
          location.assign('/');
        });
        return;
      }
      promptPin({ variant: 'join', error: result, onVerified: joinVerified });
      return;
    }
    promptPin({ variant: 'join', onVerified: joinVerified });
  });

  /*** ---------- make permanent / recovery code / change PIN / delete ---------- ***/
  function showRecovery(code, pin, recoveryCode, titleKey) {
    P.pendingRecovery(code).set(recoveryCode);
    const step = P.recoveryStep({
      code, pin, recoveryCode, mode: 'room', onEnter: () => closeDialog()
    });
    if (titleKey) $('.pp-title span', step).textContent = t(titleKey[0], titleKey[1]);
    openDialog(step, { dismissible: false, focus: '.pp-title' });
  }

  $('#ppMenuMake')?.addEventListener('click', () => {
    const node = P.cloneTpl('ppTplMake');
    const input = $('.pp-pin-input', node), msg = $('.pp-msg', node), submit = $('[data-pp="submit"]', node);
    P.bindPin(input);
    $('[data-pp="cancel"]', node).addEventListener('click', () => closeDialog());
    node.addEventListener('submit', async event => {
      event.preventDefault();
      P.setMsg(msg, '', '');
      const pin = input.value;
      if (!P.PIN_RE.test(pin)) { P.setMsg(msg, 'err', P.errorText(pin ? 'PIN_INVALID' : 'PIN_REQUIRED')); input.focus(); return; }
      const credential = R.credential();
      if (!credential) { P.setMsg(msg, 'err', P.errorText('NOT_HOST')); return; }
      submit.disabled = true;
      const r = await P.api('POST', '/' + encodeURIComponent(CODE()) + '/promote', { pin, credential });
      submit.disabled = false;
      if (!r.ok) { P.setMsg(msg, 'err', P.errorText(r.data.error, r.data)); input.focus(); return; }
      const code = r.data.code || CODE();
      P.sessionPin(code).set(pin);
      showRecovery(code, pin, r.data.recoveryCode, null);
    });
    openDialog(node, { focus: '.pp-pin-input' });
  });

  // kind: 'pin' | 'recovery' | 'delete'
  function secretDialog(kind) {
    const node = P.cloneTpl('ppTplSecret');
    const input = $('.pp-code-input', node), msg = $('.pp-msg', node), submit = $('[data-pp="submit"]', node);
    const pinRow = $('[data-pp="newPinRow"]', node), pinInput = $('.pp-pin-input', node);
    const spec = {
      pin: ['pr.dlg.pin.title', 'Change PIN', 'pr.dlg.pin.text', 'Enter the recovery code and a new PIN. People already in the room stay; the old PIN stops working at once.', 'pr.dlg.save', 'Save'],
      recovery: ['pr.dlg.recovery.title', 'New recovery code', 'pr.dlg.recovery.text', 'Enter the current recovery code. A new one is created and the old one stops working. Use this to hand the room over to someone else.', 'pr.dlg.recovery.button', 'Create new code'],
      delete: ['pr.dlg.delete.title', 'Delete this room permanently?', 'pr.dlg.delete.text', 'History, settings and PIN are removed and everyone is sent out. The room code becomes free. This cannot be undone.', 'pr.dlg.delete.button', 'Delete room']
    }[kind];
    $('[data-pp="title"]', node).textContent = t(spec[0], spec[1]);
    $('[data-pp="text"]', node).textContent = t(spec[2], spec[3]);
    submit.textContent = t(spec[4], spec[5]);
    if (kind === 'delete') submit.classList.add('pp-danger-btn');
    if (kind === 'pin') { pinRow.hidden = false; P.bindPin(pinInput); }
    $('[data-pp="cancel"]', node).addEventListener('click', () => closeDialog());
    node.addEventListener('submit', async event => {
      event.preventDefault();
      P.setMsg(msg, '', '');
      const recoveryCode = input.value.trim();
      if (!recoveryCode) { P.setMsg(msg, 'err', P.errorText('RECOVERY_REQUIRED')); input.focus(); return; }
      let path = '/recovery', body = { recoveryCode };
      if (kind === 'pin') {
        if (!P.PIN_RE.test(pinInput.value)) { P.setMsg(msg, 'err', P.errorText(pinInput.value ? 'PIN_INVALID' : 'PIN_REQUIRED')); pinInput.focus(); return; }
        path = '/pin'; body = { recoveryCode, newPin: pinInput.value };
      } else if (kind === 'delete') path = '/delete';
      submit.disabled = true;
      const r = await P.api('POST', '/' + encodeURIComponent(CODE()) + path, body);
      submit.disabled = false;
      if (!r.ok) {
        P.showFailure(msg, { error: r.data.error, data: r.data });
        if (r.data.error !== 'RECOVERY_LOCKED') input.focus();
        return;
      }
      if (kind === 'pin') {
        P.sessionPin(CODE()).set(pinInput.value);
        if (P.rememberedPin(CODE()).get()) P.rememberedPin(CODE()).set(pinInput.value);
        closeDialog(true);
        R.toast(t('pr.dlg.pin.done', 'The PIN was changed.'));
      } else if (kind === 'recovery') {
        showRecovery(CODE(), P.knownPin(CODE()), r.data.recoveryCode, ['pr.dlg.recovery.title', 'New recovery code']);
      } else {
        P.rememberedPin(CODE()).del(); P.sessionPin(CODE()).del(); P.pendingRecovery(CODE()).del();
        closeDialog(true); // the server now closes the room for everyone (roomClosed)
      }
    });
    openDialog(node, { focus: '.pp-code-input' });
  }
  $('#ppMenuPin')?.addEventListener('click', () => secretDialog('pin'));
  $('#ppMenuRecovery')?.addEventListener('click', () => secretDialog('recovery'));
  $('#ppMenuDelete')?.addEventListener('click', () => secretDialog('delete'));
  $('#ppMenuPending')?.addEventListener('click', () => {
    const code = pending();
    if (code) showRecovery(CODE(), P.knownPin(CODE()), code, ['pr.dlg.recovery.title', 'New recovery code']);
  });
})();
