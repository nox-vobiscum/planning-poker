// Permanent rooms: shared client for the /api/persistent-rooms contract plus the landing and invite flows.
// Loaded only while features.persistentRooms.enabled (the templates render nothing otherwise).
// Secrets: the PIN travels only in POST bodies and in the URL fragment of an invite link; a join grant (not the PIN)
// is handed to the room page through sessionStorage.
(() => {
  'use strict';
  const $ = (s, r = document) => r.querySelector(s);
  const $$ = (s, r = document) => Array.from(r.querySelectorAll(s));
  const enc = encodeURIComponent;
  const low = code => String(code || '').normalize('NFC').toLowerCase();
  /** Same rule as RoomCodes.java: 3 to 40 characters, no invisible ones, no space at either end. */
  const INVISIBLE = /[\p{Cc}\p{Cf}\p{Cs}\p{Co}\p{Zl}\p{Zp}]|(?! )\p{Zs}/u;
  const isCode = code => code.length >= 3 && code.length <= 40 && code === code.trim() && !INVISIBLE.test(code);
  /** Room code as one API path segment; an encoded slash or backslash would be refused on the way (RoomCodes.fromPath). */
  const pathCode = code => encodeURIComponent(code.replace(/~/g, '~0').replace(/\//g, '~1').replace(/\\/g, '~2'));
  const PIN_RE = /^\d{6}$/;
  const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

  /*** ---------- i18n helpers ---------- ***/
  function t(key, fallback, params) {
    try { return window.PPUI.message(key, fallback, params); } catch { return fallback; }
  }
  // Cloned template content is outside the live DOM when the language bundle is applied, so apply it here.
  function localize(root) {
    $$('[data-i18n]', root).forEach(el => {
      const text = t(el.getAttribute('data-i18n'), null);
      if (text != null) el.textContent = text;
    });
    $$('[data-i18n-attr]', root).forEach(el => {
      (el.getAttribute('data-i18n-attr') || '').split(';').forEach(pair => {
        const [attr, key] = pair.split(':').map(part => part.trim());
        const text = attr && key ? t(key, null) : null;
        if (text != null) el.setAttribute(attr, text);
      });
    });
    return root;
  }
  function cloneTpl(id) {
    const tpl = document.getElementById(id);
    const node = tpl.content.firstElementChild.cloneNode(true);
    return localize(node);
  }

  /*** ---------- REST client ---------- ***/
  async function api(method, path, body) {
    try {
      const res = await fetch('/api/persistent-rooms' + path, {
        method,
        cache: 'no-store',
        headers: { 'Accept': 'application/json', ...(body ? { 'Content-Type': 'application/json' } : {}) },
        body: body ? JSON.stringify(body) : undefined
      });
      const data = await res.json().catch(() => null);
      return { status: res.status, ok: res.ok, data: data || {}, res };
    } catch {
      return { status: 0, ok: false, data: { error: 'NETWORK' } };
    }
  }
  const config = () => api('GET', '/config').then(r => (r.ok ? r.data : null));
  const status = code => api('GET', '/' + pathCode(code));
  const create = (code, pin) => api('POST', '', { code, pin });

  // Verifies the PIN and returns a join grant. 202 (room is being loaded) is polled until it is ready.
  async function joinRoom(code, pin, onWake) {
    const deadline = Date.now() + 60000;
    for (;;) {
      const r = await api('POST', '/' + pathCode(code) + '/join', { pin });
      if (r.status === 200 && r.data.state === 'ready') return { ok: true, code: r.data.code || code, grant: r.data.joinGrant };
      if (r.status === 202) {
        if (onWake) onWake();
        if (Date.now() > deadline) return { ok: false, error: 'STORE_UNAVAILABLE', data: {} };
        await sleep(800);
        continue;
      }
      return { ok: false, error: r.data.error || 'GENERIC', data: r.data, status: r.status };
    }
  }

  /*** ---------- small client stores ---------- ***/
  const store = (area, key) => ({
    get() { try { return window[area].getItem(key); } catch { return null; } },
    set(value) { try { window[area].setItem(key, value); } catch {} },
    del() { try { window[area].removeItem(key); } catch {} }
  });
  const grantStore = code => store('sessionStorage', 'pp-join-grant:' + low(code));
  const rememberedPin = code => store('localStorage', 'pp-pin:' + low(code));
  const sessionPin = code => store('sessionStorage', 'pp-pin-session:' + low(code));
  const pendingRecovery = code => store('sessionStorage', 'pp-recovery-pending:' + low(code));
  function setGrant(code, grant) { if (grant) grantStore(code).set(JSON.stringify({ grant, at: Date.now() })); }
  // Grants live 5 minutes on the server; keep a safety margin and let the server decide otherwise.
  function readGrant(code) {
    try {
      const v = JSON.parse(grantStore(code).get() || 'null');
      if (v && v.grant && Date.now() - v.at < 240000) return v.grant;
    } catch {}
    return null;
  }
  const knownPin = code => sessionPin(code).get() || rememberedPin(code).get() || null;

  /*** ---------- messages ---------- ***/
  const ERR = {
    CODE_TAKEN: 'This room code is already in use. Choose another.',
    CODE_INVALID: 'Room codes need 3 to 40 characters and must not contain invisible characters.',
    PIN_WEAK: 'Too easy to guess (e.g. 123456). Pick another PIN.',
    PIN_INVALID: 'The PIN needs exactly 6 digits.',
    PIN_REQUIRED: 'Enter the 6-digit PIN.',
    PIN_WRONG: 'Wrong PIN. {n} attempts left.',
    PIN_LOCKED: 'Too many attempts. Try again in {time}.',
    RECOVERY_REQUIRED: 'Enter the recovery code.',
    RECOVERY_INVALID: 'That recovery code does not match. {n} attempts left.',
    RECOVERY_LOCKED: 'Too many attempts. Try again in {time}.',
    ROOM_NOT_FOUND: 'There is no permanent room with this code.',
    ROOM_LIMIT: 'No more permanent rooms can be created right now.',
    RATE_LIMITED: 'Too many rooms were created from your network. Please try again later.',
    NOT_HOST: 'Only the host can do this.',
    STORE_UNAVAILABLE: 'The room storage is not reachable. Nothing was changed. Try again in a minute.',
    NETWORK: 'No connection to the server. Check your network and try again.',
    GENERIC: 'Something went wrong. Please try again.'
  };
  function formatDuration(sec) {
    sec = Math.max(0, Math.round(sec));
    const pad = n => String(n).padStart(2, '0');
    const h = Math.floor(sec / 3600), m = Math.floor((sec % 3600) / 60), s = sec % 60;
    return h ? `${h}:${pad(m)}:${pad(s)}` : `${pad(m)}:${pad(s)}`;
  }
  function errorText(error, data, seconds) {
    const key = ERR[error] ? error : 'GENERIC';
    return t('pr.err.' + key, ERR[key], {
      n: data && data.attemptsLeft != null ? data.attemptsLeft : '',
      time: formatDuration(seconds != null ? seconds : (data && data.lockSeconds) || 0)
    });
  }
  function clearTimer(el) { if (el && el._ppTimer) { clearInterval(el._ppTimer); el._ppTimer = null; } }
  // kind: err | ok | lock | '' (hidden)
  function setMsg(el, kind, text) {
    if (!el) return;
    clearTimer(el);
    el.className = 'pp-msg' + (kind ? ' pp-msg--' + kind : '');
    el.textContent = text || '';
    el.hidden = !text;
  }
  // Lock countdown: the live region announces the message once, the ticking copy is hidden from assistive tech.
  function showLock(el, seconds, error, onDone) {
    clearTimer(el);
    const key = error === 'RECOVERY_LOCKED' ? 'RECOVERY_LOCKED' : 'PIN_LOCKED';
    el.className = 'pp-msg pp-msg--lock';
    el.hidden = false;
    el.textContent = '';
    const announce = document.createElement('span');
    announce.className = 'pp-sr';
    announce.textContent = errorText(key, {}, seconds);
    const visible = document.createElement('span');
    visible.setAttribute('aria-hidden', 'true');
    el.append(announce, visible);
    let left = Math.max(1, Math.round(seconds));
    const tick = () => {
      visible.textContent = errorText(key, {}, left);
      if (left <= 0) { setMsg(el, '', ''); if (onDone) onDone(); return; }
      left -= 1;
    };
    el._ppTimer = setInterval(tick, 1000);
    tick();
  }
  // Renders an API failure into a message element; returns true when the room is locked.
  function showFailure(el, res) {
    const error = res.error || (res.data && res.data.error) || 'GENERIC';
    const data = res.data || {};
    if ((error === 'PIN_LOCKED' || error === 'RECOVERY_LOCKED') && data.lockSeconds) {
      showLock(el, data.lockSeconds, error, res.onUnlock);
      return true;
    }
    setMsg(el, 'err', errorText(error, data));
    return false;
  }

  /*** ---------- inputs ---------- ***/
  function bindPin(input) {
    input.addEventListener('input', () => {
      const clean = input.value.replace(/\D/g, '').slice(0, 6);
      if (clean !== input.value) input.value = clean;
    });
  }

  async function copyText(text) {
    try { await navigator.clipboard.writeText(text); return true; } catch {}
    try {
      const ta = document.createElement('textarea');
      ta.value = text;
      ta.style.position = 'fixed';
      ta.style.top = '-9999px';
      document.body.appendChild(ta);
      ta.focus(); ta.select();
      const ok = document.execCommand('copy');
      ta.remove();
      return !!ok;
    } catch { return false; }
  }
  function toast(text, ms) {
    const el = document.createElement('div');
    el.className = 'toast';
    el.setAttribute('role', 'status');
    el.textContent = text;
    document.body.appendChild(el);
    setTimeout(() => el.remove(), (ms || 2600) + 600);
  }
  async function copyWithToast(text) {
    toast((await copyText(text)) ? t('pr.copied', 'Copied') : t('pr.copyFailed', 'Copy failed'));
  }
  // The PIN lives only in the fragment, so it never reaches a server log.
  function inviteUrl(code, pin) {
    return location.origin + '/invite?roomCode=' + enc(code) + (pin ? '#pin=' + pin : '');
  }
  function download(filename, text) {
    const url = URL.createObjectURL(new Blob([text], { type: 'text/plain;charset=utf-8' }));
    const a = document.createElement('a');
    a.href = url; a.download = filename;
    document.body.appendChild(a); a.click(); a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  /*** ---------- state views (waking, expired, deleted, storage down) ---------- ***/
  const STATES = {
    wake: { icon: 'spin', title: ['pr.wake.title', 'Waking up your room…'], body: ['pr.wake.body', 'First visit after a break can take a few seconds. Settings and round history are being restored.'] },
    expired: { icon: 'calendar', title: ['pr.gone.expired.title', 'This room has expired'], body: ['pr.gone.expired.body', 'Permanent rooms are deleted 180 days after their last use. You can create the room again with the same code.'], button: ['pr.gone.expired.button', 'Create room again'] },
    deleted: { icon: 'delete', title: ['pr.gone.deleted.title', 'This room was deleted'], body: ['pr.gone.deleted.body', 'The host deleted the room including its history.'], button: ['pr.gone.deleted.button', 'Back to start'] },
    unavailable: { icon: 'cloud-off', title: ['pr.gone.unavailable.title', 'Room storage is not reachable'], body: ['pr.gone.unavailable.body', 'We cannot load this permanent room right now. Nothing was lost. Try again in a minute.'], button: ['pr.gone.unavailable.button', 'Try again'] }
  };
  function stateNode(kind, onButton) {
    const spec = STATES[kind];
    const node = cloneTpl('ppTplState');
    node.dataset.kind = kind;
    node.querySelector('use').setAttribute('href', '#pp-icon-' + spec.icon);
    if (kind === 'wake') node.querySelector('.pp-state-icon').classList.add('pp-spin');
    node.querySelector('[data-pp="title"]').textContent = t(spec.title[0], spec.title[1]);
    const body = node.querySelector('[data-pp="body"]');
    body.textContent = t(spec.body[0], spec.body[1]);
    if (kind === 'wake') {
      node.setAttribute('role', 'status');
      node.querySelector('.pp-skeleton').hidden = false;
    }
    if (spec.button) {
      const btn = node.querySelector('[data-pp="button"]');
      btn.hidden = false;
      btn.textContent = t(spec.button[0], spec.button[1]);
      btn.addEventListener('click', () => onButton && onButton(kind));
    }
    return node;
  }

  /*** ---------- recovery step (landing card and room dialog) ---------- ***/
  // opts: { code, pin, recoveryCode, mode: 'landing' | 'room', onEnter(confirmed) }
  function recoveryStep(opts) {
    const node = cloneTpl('ppTplRecovery');
    const landing = opts.mode !== 'room';
    $$('[data-pp-landing]', node).forEach(el => { el.hidden = !landing; });
    $$('[data-pp-room]', node).forEach(el => { el.hidden = landing; });
    node.querySelector('[data-pp="code"]').textContent = opts.recoveryCode;
    const saved = node.querySelector('[data-pp="saved"]');
    const enter = node.querySelector('[data-pp="enter"]');
    saved.addEventListener('change', () => { enter.disabled = !saved.checked; });
    node.querySelector('[data-pp="copy"]').addEventListener('click', () => copyWithToast(opts.recoveryCode));
    node.querySelector('[data-pp="download"]').addEventListener('click', () => {
      const header = t('pr.recovery.file', 'Planning Poker recovery code for room {code}', { code: opts.code });
      download('planning-poker-recovery-' + opts.code + '.txt', header + '\n' + opts.recoveryCode + '\n');
    });
    node.querySelector('[data-pp="copyWithPin"]').addEventListener('click', () => copyWithToast(inviteUrl(opts.code, opts.pin)));
    node.querySelector('[data-pp="copyWithoutPin"]').addEventListener('click', () => copyWithToast(inviteUrl(opts.code)));
    enter.addEventListener('click', () => { pendingRecovery(opts.code).del(); opts.onEnter(true); });
    node.querySelector('[data-pp="later"]').addEventListener('click', () => {
      pendingRecovery(opts.code).set(opts.recoveryCode);
      opts.onEnter(false);
    });
    return node;
  }

  window.PPPersist = Object.freeze({
    t, localize, cloneTpl, api, config, status, create, joinRoom,
    setGrant, readGrant, rememberedPin, sessionPin, pendingRecovery, knownPin,
    errorText, formatDuration, setMsg, showLock, showFailure, bindPin,
    copyText, copyWithToast, toast, inviteUrl, download, stateNode, recoveryStep, pathCode, PIN_RE
  });

  /*** ---------- landing page ---------- ***/
  function initLanding() {
    const tabs = $('#ppTabs');
    if (!tabs) return;
    const quick = $('#joinForm');
    const tabQuick = $('#ppTabQuick'), tabPerm = $('#ppTabPerm');
    const qName = $('#nameInput'), qRoom = $('#roomInput');
    // The permanent card lives in a <template> and is built on first use.
    let perm, subOpen, subCreate, pName, pCode, pPin, codeStatus, pinMsg, remember, submit, views;
    let mode = 'quick';
    let generation = 0;
    let checkTimer = null;
    function mountPerm() {
      if (perm) return;
      const tpl = document.getElementById('ppTplLanding');
      perm = tpl.content.firstElementChild.cloneNode(true);
      localize(perm);
      quick.after(perm);
      subOpen = $('#ppSubOpen'); subCreate = $('#ppSubCreate');
      pName = $('#ppName'); pCode = $('#ppCode'); pPin = $('#ppPin');
      codeStatus = $('#ppCodeStatus'); pinMsg = $('#ppPinMsg'); remember = $('#ppRemember');
      submit = $('#ppSubmit');
      views = { form: $('[data-view="form"]', perm), recovery: $('[data-view="recovery"]', perm), state: $('[data-view="state"]', perm) };
      bindPin(pPin);
      pCode.addEventListener('input', () => scheduleCheck());
      perm.addEventListener('submit', onPermSubmit);
      subOpen.addEventListener('click', () => setMode('open'));
      subCreate.addEventListener('click', () => setMode('create'));
    }

    function showView(name) {
      Object.entries(views).forEach(([key, el]) => { el.hidden = key !== name; });
      $('.pp-subtabs', perm).hidden = name !== 'form';
    }
    function setMode(next) {
      if (next !== 'quick') mountPerm();
      if (mode === 'quick' && next !== 'quick') { pName.value = qName.value; pCode.value = qRoom.value; }
      if (mode !== 'quick' && next === 'quick') { qName.value = pName.value; qRoom.value = pCode.value; }
      mode = next;
      const isQuick = next === 'quick';
      quick.hidden = !isQuick;
      if (perm) perm.hidden = isQuick;
      tabQuick.setAttribute('aria-pressed', String(isQuick));
      tabPerm.setAttribute('aria-pressed', String(!isQuick));
      if (isQuick) return;
      subOpen.setAttribute('aria-pressed', String(next === 'open'));
      subCreate.setAttribute('aria-pressed', String(next === 'create'));
      showView('form');
      const creating = next === 'create';
      $$('[data-pp-open]', perm).forEach(el => { el.hidden = creating; });
      $$('[data-pp-create]', perm).forEach(el => { el.hidden = !creating; });
      pPin.classList.toggle('pp-pin-mask', !creating);
      pPin.setAttribute('autocomplete', creating ? 'off' : 'one-time-code');
      pPin.value = '';
      setMsg(pinMsg, '', '');
      setMsg(codeStatus, '', '');
      codeStatus.className = 'pp-hint pp-code-status';
      scheduleCheck(0);
    }

    /* code availability (create) and PIN hints (open) */
    function scheduleCheck(delay) { clearTimeout(checkTimer); checkTimer = setTimeout(checkCode, delay == null ? 350 : delay); }
    function codeNote(kind, text) {
      codeStatus.className = 'pp-hint pp-code-status' + (kind ? ' pp-code-status--' + kind : '');
      codeStatus.textContent = text || '';
    }
    async function checkCode() {
      const code = pCode.value.trim();
      const gen = ++generation;
      codeNote('', '');
      if (!code) return;
      if (!isCode(code)) { if (mode === 'create' || code.length >= 3) codeNote('err', errorText('CODE_INVALID')); return; }
      if (mode === 'create') codeNote('', t('pr.code.checking', 'Checking the room code…'));
      const r = await status(code);
      if (gen !== generation) return;
      if (!r.ok) { codeNote(r.data.error === 'STORE_UNAVAILABLE' ? 'err' : '', r.data.error ? errorText(r.data.error, r.data) : ''); return; }
      if (mode === 'create') {
        if (r.data.available) codeNote('ok', t('pr.code.available', '{code} is available', { code }));
        else codeNote('err', errorText('CODE_TAKEN'));
      } else if (mode === 'open') {
        if (!r.data.exists) { codeNote('err', errorText('ROOM_NOT_FOUND')); return; }
        const saved = rememberedPin(r.data.code || code).get();
        if (saved && !pPin.value) { pPin.value = saved; remember.checked = true; codeNote('ok', t('pr.pin.remembered', 'PIN remembered on this device.')); }
        if (r.data.lockSeconds > 0) showLock(pinMsg, r.data.lockSeconds, 'PIN_LOCKED');
      }
    }

    /* state views */
    function showState(kind) {
      views.state.textContent = '';
      views.state.append(stateNode(kind, onStateButton));
      showView('state');
      const title = $('.pp-title', views.state);
      if (title) title.focus({ preventScroll: true });
    }
    function onStateButton(kind) {
      if (kind === 'expired') { setMode('create'); }
      else { showView('form'); submit.click(); }
    }

    /* entering the room: the grant travels in sessionStorage, the form posts name and canonical code */
    function enterRoom(canonical) {
      pCode.value = canonical;
      try { localStorage.setItem('pp-name', pName.value.trim()); localStorage.setItem('pp-room', canonical); } catch {}
      perm.submit();
    }

    async function onPermSubmit(event) {
      event.preventDefault();
      const name = pName.value.trim(), code = pCode.value.trim(), pin = pPin.value;
      setMsg(pinMsg, '', '');
      if (!name) { pName.focus(); return; }
      if (!isCode(code)) { codeNote('err', errorText('CODE_INVALID')); pCode.focus(); return; }
      if (!PIN_RE.test(pin)) { setMsg(pinMsg, 'err', errorText(pin ? 'PIN_INVALID' : 'PIN_REQUIRED')); pPin.focus(); return; }
      submit.disabled = true;
      try {
        if (mode === 'create') await doCreate(name, code, pin);
        else await doOpen(code, pin);
      } finally { submit.disabled = false; }
    }

    async function doCreate(name, code, pin) {
      const r = await create(code, pin);
      if (!r.ok) {
        const error = r.data.error;
        if (error === 'CODE_TAKEN' || error === 'CODE_INVALID') { codeNote('err', errorText(error)); pCode.focus(); }
        else { setMsg(pinMsg, 'err', errorText(error, r.data)); pPin.focus(); }
        return;
      }
      const canonical = r.data.code || code;
      setGrant(canonical, r.data.joinGrant);
      sessionPin(canonical).set(pin);
      pendingRecovery(canonical).set(r.data.recoveryCode);
      const step = recoveryStep({
        code: canonical, pin, recoveryCode: r.data.recoveryCode, mode: 'landing',
        onEnter: () => enterRoom(canonical)
      });
      views.recovery.textContent = '';
      views.recovery.append(step);
      showView('recovery');
      $('.pp-title', views.recovery).focus({ preventScroll: true });
    }

    async function doOpen(code, pin) {
      let woke = false;
      const result = await joinRoom(code, pin, () => { if (!woke) { woke = true; showState('wake'); } });
      if (result.ok) {
        setGrant(result.code, result.grant);
        sessionPin(result.code).set(pin);
        if (remember.checked) rememberedPin(result.code).set(pin);
        else rememberedPin(result.code).del();
        enterRoom(result.code);
        return;
      }
      if (woke) showView('form');
      if (result.error === 'ROOM_EXPIRED') { showState('expired'); return; }
      if (result.error === 'STORE_UNAVAILABLE') { showState('unavailable'); return; }
      if (result.error === 'PIN_WRONG') rememberedPin(code).del();
      if (result.error === 'ROOM_NOT_FOUND') { codeNote('err', errorText('ROOM_NOT_FOUND')); pCode.focus(); return; }
      showFailure(pinMsg, result);
      if (result.error !== 'PIN_LOCKED') { pPin.value = ''; pPin.focus(); }
    }

    /* wiring */
    tabQuick.addEventListener('click', () => setMode('quick'));
    tabPerm.addEventListener('click', () => setMode(mode === 'create' ? 'create' : 'open'));

    // Typing the code of an existing permanent room into the quick form: it cannot become a quick room, ask for the PIN.
    document.addEventListener('submit', async event => {
      if (event.target !== quick || quick.dataset.ppChecked === '1') return;
      const name = qName.value.trim(), code = qRoom.value.trim();
      if (!name || !code || !isCode(code) || window.PPIdentity.read(code)) return; // a stored proof resumes without a PIN
      event.preventDefault();
      event.stopImmediatePropagation();
      const r = await status(code);
      if (r.ok && r.data.exists) {
        setMode('open');
        pName.value = name; pCode.value = r.data.code || code;
        const saved = rememberedPin(pCode.value).get();
        if (saved) { pPin.value = saved; remember.checked = true; }
        scheduleCheck(0);
        (saved ? submit : pPin).focus();
        return;
      }
      quick.dataset.ppChecked = '1';
      quick.requestSubmit();
    }, true);
    quick.addEventListener('input', () => { delete quick.dataset.ppChecked; });

    // "Create room again" from an expired invite
    let wanted = null;
    try { wanted = sessionStorage.getItem('pp-persist-tab'); sessionStorage.removeItem('pp-persist-tab'); } catch {}
    if (wanted === 'create') {
      setMode('create');
      try { pName.value = localStorage.getItem('pp-name') || ''; pCode.value = localStorage.getItem('pp-room') || ''; } catch {}
      scheduleCheck(0);
    }
  }

  /*** ---------- invite page ---------- ***/
  function initInvite() {
    const block = $('#ppInvitePin');
    if (!block) return;
    const form = document.getElementById('joinForm');
    const codeField = form && form.querySelector('input[name="roomCode"]');
    if (!form || !codeField) return;
    const code = codeField.value.trim();
    const input = $('#ppInvitePinInput'), msg = $('#ppInvitePinMsg'), remember = $('#ppInviteRemember');
    const stateHost = $('#ppInviteState');
    bindPin(input);

    // Read the PIN from the fragment once and remove it from the address bar right away.
    let fragmentPin = null;
    try {
      const params = new URLSearchParams(location.hash.replace(/^#/, ''));
      const value = params.get('pin');
      if (value !== null) {
        if (PIN_RE.test(value)) fragmentPin = value;
        history.replaceState(null, '', location.pathname + location.search);
      }
    } catch {}
    if (!code || !isCode(code)) return;

    let permanent = false;
    status(code).then(r => {
      if (!r.ok || !r.data.exists) return;
      permanent = true;
      const canonical = r.data.code || code;
      if (readGrant(canonical) || fragmentPin || rememberedPin(canonical).get()) block.hidden = true;
      else block.hidden = false;
      if (r.data.lockSeconds > 0) { block.hidden = false; showLock(msg, r.data.lockSeconds, 'PIN_LOCKED'); }
    });

    function revealPin(result) {
      block.hidden = false;
      input.value = '';
      if (result) showFailure(msg, result);
      if (!result || result.error !== 'PIN_LOCKED') input.focus();
    }

    document.addEventListener('submit', async event => {
      if (event.target !== form || !permanent || form.dataset.ppGranted === '1') return;
      const name = (form.querySelector('input[name="participantName"]').value || '').trim();
      if (!name || window.PPIdentity.read(code)) return; // a stored proof resumes without a PIN
      event.preventDefault();
      event.stopImmediatePropagation();
      setMsg(msg, '', '');
      if (readGrant(code)) { form.dataset.ppGranted = '1'; form.requestSubmit(); return; }
      const pin = (PIN_RE.test(input.value) ? input.value : null) || fragmentPin || rememberedPin(code).get();
      if (!pin) { revealPin({ error: 'PIN_REQUIRED', data: {} }); return; }
      const button = form.querySelector('button[type="submit"]');
      button.disabled = true;
      let woke = false;
      const result = await joinRoom(code, pin, () => {
        if (woke) return;
        woke = true;
        stateHost.textContent = '';
        stateHost.append(stateNode('wake'));
        form.hidden = true; stateHost.hidden = false;
      });
      button.disabled = false;
      if (result.ok) {
        setGrant(result.code, result.grant);
        sessionPin(result.code).set(pin);
        if (remember.checked) rememberedPin(result.code).set(pin);
        form.dataset.ppGranted = '1';
        form.requestSubmit();
        return;
      }
      form.hidden = false; stateHost.hidden = true;
      if (result.error === 'ROOM_EXPIRED' || result.error === 'STORE_UNAVAILABLE') {
        const kind = result.error === 'ROOM_EXPIRED' ? 'expired' : 'unavailable';
        stateHost.textContent = '';
        stateHost.append(stateNode(kind, () => {
          if (kind === 'unavailable') { stateHost.hidden = true; form.hidden = false; form.requestSubmit(); return; }
          try { sessionStorage.setItem('pp-persist-tab', 'create'); localStorage.setItem('pp-room', code); } catch {}
          location.assign('/');
        }));
        form.hidden = true; stateHost.hidden = false;
        return;
      }
      if (result.error === 'PIN_WRONG') { fragmentPin = null; rememberedPin(code).del(); }
      revealPin(result);
    }, true);
    form.addEventListener('input', () => { delete form.dataset.ppGranted; });
  }

  function boot() { initLanding(); initInvite(); }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', boot, { once: true });
  else boot();
})();
