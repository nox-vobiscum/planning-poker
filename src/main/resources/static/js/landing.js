// Start page: one card with "Create room" (quick or permanent) and "Join room". Works with and without permanent
// rooms; window.PPPersist (persistent-rooms.js) exists only while the feature is on.
(() => {
  'use strict';
  const $ = (s, r = document) => r.querySelector(s);
  const $$ = (s, r = document) => Array.from(r.querySelectorAll(s));
  const form = $('#joinForm');
  if (!form) return;
  const nameI = $('#nameInput'), idI = $('#roomInput'), roomNameI = $('#roomNameInput'), idNote = $('#roomIdNote');
  const pinI = $('#ppPin'), pinMsg = $('#ppPinMsg'), remember = $('#ppRemember');
  const submit = $('#landingSubmit');
  const views = Object.fromEntries($$('[data-view]', form).map(el => [el.dataset.view, el]));
  const { normalize, isValid } = window.PPRoomId;
  const P = () => window.PPPersist;
  const t = (key, fallback, params) => { try { return window.PPUI.message(key, fallback, params); } catch { return fallback; } };
  const stored = key => window.PPStorage.read('localStorage', key) || '';
  const keep = (key, value) => { try { localStorage.setItem(key, value); } catch {} };

  let mode = 'create';        // create | join
  let permanent = false;      // create: a permanent room; join: the given ID belongs to one
  let busy = false;
  let generation = 0;         // drops answers for an ID that was changed meanwhile
  let checkTimer = 0;
  let brokenLink = false;     // opened from a link without a usable ID, until something is typed
  let restored = false;       // the ID is the last one used here, not typed

  /*** ---------- what is visible ---------- ***/
  function render() {
    const joining = mode === 'join';
    $('#tabCreate').setAttribute('aria-pressed', String(!joining));
    $('#tabJoin').setAttribute('aria-pressed', String(joining));
    $$('[data-for]', form).forEach(el => {
      const [forMode, forKind] = el.dataset.for.split(' ');
      el.hidden = (forMode !== 'any' && forMode !== mode) || (forKind === 'permanent' && !permanent) || (forKind === 'quick' && permanent);
    });
    if (pinI) {
      $('#typeQuick').setAttribute('aria-pressed', String(!permanent));
      $('#typePermanent').setAttribute('aria-pressed', String(permanent));
      pinI.classList.toggle('pp-pin-mask', joining);
      pinI.setAttribute('autocomplete', joining ? 'one-time-code' : 'off');
    }
  }
  function setMode(next, nextPermanent) {
    mode = next;
    permanent = !!nextPermanent && !!pinI;
    generation++;
    clearTimeout(checkTimer);
    if (pinI) { pinI.value = ''; P()?.setMsg(pinMsg, '', ''); }
    note('', '');
    showView('form');
    render();
    if (mode === 'join') scheduleCheck(0);
  }
  function showView(name) {
    Object.entries(views).forEach(([key, el]) => { el.hidden = key !== name; });
    $('#landingTabs').hidden = name !== 'form';
    // On phones the page is scrolled down to the button; the new content starts above it.
    const card = $('.landing-card');
    if (card.getBoundingClientRect().top < 0) card.scrollIntoView({ block: 'start' });
  }
  function note(kind, text) {
    idNote.className = 'pp-hint pp-code-status' + (kind ? ' pp-code-status--' + kind : '');
    idNote.textContent = text || t('roomId.help', '5 letters and digits, for example K7M2P');
    if (kind === 'err') idI.setAttribute('aria-invalid', 'true');
    else idI.removeAttribute('aria-invalid');
  }
  /** Native validation bubble at the field; it goes away with the next input. */
  function complain(input, text) {
    input.setCustomValidity(text);
    input.reportValidity();
    input.addEventListener('input', () => input.setCustomValidity(''), { once: true });
  }
  function idError(text) { note('err', text); idI.focus(); }
  const unknownId = () => t('roomId.err.unknown', 'There is no open room with this ID.');
  const invalidId = () => t('roomId.err.invalid', 'A room ID has 5 letters and digits.');

  /*** ---------- looking up an ID ---------- ***/
  /** { state: 'open' | 'permanent' | 'expired' | 'unknown' | 'error', name?, data? } */
  async function lookup(code) {
    if (P()) {
      const r = await P().status(code);
      if (r.ok && r.data.exists) return { state: 'permanent', data: r.data };
      if (r.ok && r.data.state === 'expired') return { state: 'expired' };
      if (!r.ok) return { state: 'error', data: r.data };
    }
    try {
      const res = await fetch('/api/rooms/' + code, { headers: { Accept: 'application/json' }, cache: 'no-store' });
      if (!res.ok) return { state: 'error', data: {} };
      const room = await res.json();
      return room.exists ? { state: 'open', name: room.name } : { state: 'unknown' };
    } catch { return { state: 'error', data: { error: 'NETWORK' } }; }
  }
  function scheduleCheck(delay) {
    clearTimeout(checkTimer);
    checkTimer = setTimeout(checkId, delay == null ? 350 : delay);
  }
  async function checkId() {
    if (mode !== 'join' || busy) return;
    const code = normalize(idI.value);
    const gen = ++generation;
    if (!isValid(code)) {
      if (permanent) { permanent = false; render(); }
      if (brokenLink && !code) note('err', t('roomId.err.link', 'This link does not lead to a room. Ask for a new link or the room ID.'));
      else note(code.length >= 5 ? 'err' : '', code.length >= 5 ? invalidId() : '');
      return;
    }
    const found = await lookup(code);
    if (gen !== generation || mode !== 'join' || busy) return;
    // The room used last is gone: offer a new one instead of an error nobody asked for.
    if (restored && (found.state === 'unknown' || found.state === 'expired')) {
      restored = false;
      idI.value = '';
      try { localStorage.removeItem('pp-room'); } catch {}
      setMode('create');
      return;
    }
    showFound(code, found);
  }
  function showFound(code, found) {
    permanent = found.state === 'permanent';
    render();
    if (found.state === 'unknown') note('err', unknownId());
    else if (found.state === 'open') {
      note('ok', found.name ? t('roomId.found', 'Room: {name}', { name: found.name }) : t('roomId.foundUnnamed', 'Room found'));
    } else if (permanent) {
      note('ok', t('roomId.foundPermanent', 'Permanent room. You need the PIN.'));
      const saved = P().rememberedPin(code).get();
      if (saved && !pinI.value) { pinI.value = saved; remember.checked = true; }
      if (found.data.lockSeconds > 0) P().showLock(pinMsg, found.data.lockSeconds, 'PIN_LOCKED');
    } else note('', '');
  }

  /*** ---------- entering ---------- ***/
  function post(action, code) {
    keep('pp-name', nameI.value.trim());
    if (code) { idI.value = code; keep('pp-room', code); }
    form.setAttribute('action', action);
    form.submit();
  }

  async function join() {
    const typed = idI.value, code = normalize(typed), name = nameI.value.trim();
    if (!code) { complain(idI, t('landing.err.id', 'Enter the room ID.')); return; }
    if (!isValid(code)) { idError(invalidId()); return; }
    const proof = () => window.PPIdentity.read(code);
    if (proof()) { post('/join', code); return; } // only a resume candidate; the WebSocket authenticates it
    const gen = ++generation;
    const current = () => gen === generation && idI.value === typed && nameI.value.trim() === name;
    const found = await lookup(code);
    if (!current()) return;
    if (proof()) { post('/join', code); return; }
    if (found.state === 'unknown') { idError(unknownId()); return; }
    if (found.state === 'expired') { showState('expired'); return; }
    if (found.state === 'error') {
      if (P() && found.data.error === 'STORE_UNAVAILABLE') showState('unavailable');
      else idError(t('pr.err.NETWORK', 'No connection to the server. Check your network and try again.'));
      return;
    }
    if (found.state === 'permanent') {
      const wasKnown = permanent;
      showFound(code, found);
      if (!wasKnown && !pinI.value) { pinI.focus(); return; } // the PIN field has only just appeared
      if (!checkPin()) return;
      await openPermanent(code, pinI.value);
      return;
    }
    // Advisory only: the final check is part of the WebSocket admission.
    try {
      const res = await fetch('/api/rooms/' + code + '/name-taken?name=' + encodeURIComponent(name),
        { headers: { Accept: 'application/json' }, cache: 'no-store' });
      const taken = res.ok && (await res.json()) === true;
      if (!current()) return;
      if (taken && !proof()) {
        complain(nameI, t('landing.err.nameTaken', 'This name is already used in this room. Please choose another one.'));
        return;
      }
    } catch { if (!current()) return; }
    post('/join', code);
  }

  function checkPin() {
    if (P().PIN_RE.test(pinI.value)) return true;
    P().setMsg(pinMsg, 'err', P().errorText(pinI.value ? 'PIN_INVALID' : 'PIN_REQUIRED'));
    pinI.focus();
    return false;
  }

  async function openPermanent(code, pin) {
    let woke = false;
    const result = await P().joinRoom(code, pin, () => { if (!woke) { woke = true; showState('wake'); } });
    if (result.ok) {
      P().setGrant(code, result.grant);
      P().sessionPin(code).set(pin);
      if (remember.checked) P().rememberedPin(code).set(pin);
      else P().rememberedPin(code).del();
      post('/join', code);
      return;
    }
    if (woke) showView('form');
    if (result.error === 'ROOM_EXPIRED') { showState('expired'); return; }
    if (result.error === 'STORE_UNAVAILABLE') { showState('unavailable'); return; }
    if (result.error === 'ROOM_NOT_FOUND') { idError(unknownId()); return; }
    if (result.error === 'PIN_WRONG') P().rememberedPin(code).del();
    P().showFailure(pinMsg, result);
    if (result.error !== 'PIN_LOCKED') { pinI.value = ''; pinI.focus(); }
  }

  async function createPermanent() {
    if (!checkPin()) return;
    const pin = pinI.value;
    const r = await P().create(roomNameI.value, pin);
    if (!r.ok) { P().setMsg(pinMsg, 'err', P().errorText(r.data.error, r.data)); pinI.focus(); return; }
    const code = r.data.code;
    P().setGrant(code, r.data.joinGrant);
    P().sessionPin(code).set(pin);
    P().pendingRecovery(code).set(r.data.recoveryCode);
    views.recovery.replaceChildren(P().recoveryStep({
      code, pin, recoveryCode: r.data.recoveryCode, mode: 'landing', onEnter: () => post('/join', code)
    }));
    showView('recovery');
    $('.pp-title', views.recovery).focus({ preventScroll: true });
  }

  function showState(kind) {
    views.state.replaceChildren(P().stateNode(kind, () => {
      if (kind === 'expired') { setMode('create', true); roomNameI.focus(); }
      else { showView('form'); form.requestSubmit(); }
    }));
    showView('state');
    $('.pp-title', views.state)?.focus({ preventScroll: true });
  }

  /*** ---------- wiring ---------- ***/
  form.addEventListener('submit', async event => {
    event.preventDefault();
    if (busy) return;
    if (!nameI.value.trim()) { complain(nameI, t('landing.err.name', 'Enter your name.')); return; }
    busy = true;
    submit.disabled = true;
    P()?.setMsg(pinMsg, '', '');
    try {
      if (mode === 'join') await join();
      else if (permanent) await createPermanent();
      else post('/create');
    } finally {
      busy = false;
      submit.disabled = false;
    }
  });
  $('#tabCreate').addEventListener('click', () => { if (mode !== 'create') setMode('create'); });
  $('#tabJoin').addEventListener('click', () => { if (mode !== 'join') setMode('join'); });
  $('#typeQuick')?.addEventListener('click', () => setMode('create', false));
  $('#typePermanent')?.addEventListener('click', () => setMode('create', true));
  idI.addEventListener('input', () => {
    brokenLink = restored = false;
    if (pinI) pinI.value = '';
    scheduleCheck();
  });

  /*** ---------- start ---------- ***/
  const url = new URL(location.href);
  const wanted = url.searchParams.get('join'); // from an invitation or room link without a usable ID
  if (wanted !== null) {
    url.searchParams.delete('join');
    history.replaceState(history.state, '', url);
  }
  let again = null; // "Create a new room" after a permanent room has expired
  try { again = sessionStorage.getItem('pp-persist-tab'); sessionStorage.removeItem('pp-persist-tab'); } catch {}
  const last = isValid(normalize(stored('pp-room'))) ? normalize(stored('pp-room')) : '';
  if (!nameI.value) nameI.value = stored('pp-name');
  if (!idI.value) {
    brokenLink = !!wanted && !isValid(normalize(wanted));
    idI.value = (brokenLink ? '' : wanted) || (wanted === null ? last : '');
    restored = wanted === null && !!last;
  }
  if (again === 'create') permanent = !!pinI;
  else if (wanted !== null || last) mode = 'join';
  render();
  if (!nameI.value) nameI.focus();
  else if (mode === 'create') roomNameI.focus();
  else (idI.value ? submit : idI).focus();

  // persistent-rooms.js and the language bundle are ready now.
  document.addEventListener('DOMContentLoaded', () => {
    if (pinI) P().bindPin(pinI);
  });
  window.PPUI.ready.then(() => (mode === 'join' ? checkId() : note('', '')));
  document.addEventListener('pp:lang-changed', () => setTimeout(() => (mode === 'join' ? checkId() : note('', '')), 0));
})();
