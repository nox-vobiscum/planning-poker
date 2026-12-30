// "Share room": invitation link and QR code in one dialog, in every room and with the permanent-rooms flag on or off.
// The code is drawn in the browser (qr.js). For the host of a permanent room the PIN can be added on purpose; it then
// appears in the link, the code and what is copied or sent, never in labels, titles or logs.
(() => {
  'use strict';
  const R = window.PPRoom, D = window.PPDialog, tpl = document.getElementById('shareTpl');
  if (!R || !D || !tpl) return;
  const COPIED_MS = 2200;
  const t = (key, fallback) => window.PPUI.message(key, fallback);
  let view = null; // { node, trigger, withPin, timer, seen } while the dialog is open

  const access = () => (window.PPRoomPin ? window.PPRoomPin.access() : 'open'); // open | host | guest
  const part = name => view.node.querySelector('[data-share="' + name + '"]');
  const pin = () => (view.withPin && access() === 'host' ? window.PPRoomPin.known() : null);
  function link() {
    const secret = pin();
    return location.origin + '/invite?roomCode=' + encodeURIComponent(R.code()) + (secret ? '#pin=' + secret : '');
  }

  function localize(root) { // template content is outside the DOM when a language is applied
    root.querySelectorAll('[data-i18n]').forEach(el => { el.textContent = t(el.dataset.i18n, el.textContent); });
    root.querySelectorAll('[data-i18n-attr]').forEach(el => el.dataset.i18nAttr.split(';').forEach(pair => {
      const [attr, key] = pair.split(':');
      el.setAttribute(attr, t(key, el.getAttribute(attr)));
    }));
  }

  function open(trigger, withPin) {
    D.close(true);
    const node = tpl.content.firstElementChild.cloneNode(true);
    localize(node);
    view = { node, trigger, withPin: !!withPin, timer: 0 };
    part('close').addEventListener('click', D.dismiss);
    part('without').addEventListener('click', () => { view.withPin = false; update(); });
    part('with').addEventListener('click', chooseWithPin);
    part('copy').addEventListener('click', copy);
    part('send').hidden = !(navigator.share && window.matchMedia('(pointer:coarse)').matches);
    part('send').addEventListener('click', send);
    D.open(node, { focus: '[data-share="copy"]', restore: trigger });
    update(); // after opening: the code size depends on the final layout
  }

  function chooseWithPin() {
    if (window.PPRoomPin.known()) { view.withPin = true; update(); return; }
    // This browser does not know the PIN: ask once, then come back.
    const trigger = view.trigger;
    let cancelled = false; // the check may still be running then
    window.PPRoomPin.ask(() => { if (!cancelled) open(trigger, true); }, () => { cancelled = true; open(trigger, false); });
  }

  function update() {
    const role = access();
    view.seen = signature();
    if (role !== 'host') view.withPin = false;
    const secret = !!pin();
    const name = R.name();
    part('name').textContent = name ? name + ' · ' : '';
    part('code').textContent = R.code();
    part('pin').hidden = role !== 'host';
    part('without').setAttribute('aria-pressed', String(!secret));
    part('with').setAttribute('aria-pressed', String(secret));
    part('hint').textContent = role === 'open' ? t('share.hint.open', 'Whoever opens the link or scans the code can join right away.')
      : role === 'guest' ? t('share.hint.guest', 'Joining also needs the PIN. The host knows it.')
      : secret ? t('share.hint.withPin', 'Opens the room without asking for the PIN. Show and share it only inside your team.')
      : t('share.hint.withoutPin', 'Joining asks for the PIN. Pass it on separately.');
    part('link').textContent = link();
    showCopyState(null);
    drawCode();
  }

  function drawCode() {
    const canvas = part('qr');
    const cell = window.innerWidth < 350 || window.innerHeight < 500 ? 5 : 6;
    try {
      window.SimpleQR.drawTo(canvas, link(), { cell: cell * 4, quiet: 4, ecl: 'M' }); // 4x: sharp on dense screens
      canvas.style.width = canvas.width / 4 + 'px';
      part('figure').hidden = false;
    } catch { part('figure').hidden = true; } // the link alone still works
  }

  // ok: true (copied) | false (failed) | null (idle)
  function showCopyState(ok) {
    clearTimeout(view.timer);
    const button = part('copy');
    button.classList.toggle('is-ok', ok === true);
    button.querySelector('use').setAttribute('href', ok === true ? '#pp-icon-confirm' : '#pp-icon-copy');
    const result = ok === true ? t('copy.ok', 'Link copied') : ok === false ? t('copy.fail', 'Copy failed') : '';
    part('copyText').textContent = result || (access() !== 'host' ? t('share.copy', 'Copy link')
      : pin() ? t('share.copy.withPin', 'Copy link with PIN') : t('share.copy.withoutPin', 'Copy link without PIN'));
    part('status').textContent = result;
  }

  async function copy() {
    const current = view, text = link();
    const ok = await R.copyText(text);
    if (view !== current || link() !== text) return;
    part('copy').focus({ preventScroll: true }); // the fallback of copyText moves the focus
    showCopyState(ok);
    if (ok) current.timer = setTimeout(() => { if (view === current) showCopyState(null); }, COPIED_MS);
  }

  async function send() {
    const current = view;
    try { await navigator.share({ title: 'Planning Poker', url: link() }); }
    catch (error) {
      if (error.name !== 'AbortError' && view === current) part('status').textContent = t('share.send.failed', 'Sending is not possible. Copy the link instead.');
    }
  }

  // Role, name and kind of the room can change while the dialog is open.
  const signature = () => [access(), R.name(), t('share.title', '')].join('|');
  const refresh = () => { if (view && view.seen !== signature()) update(); };
  document.addEventListener('pp:room-state', () => setTimeout(refresh, 0));
  window.PPUI.subscribe(refresh);
  window.addEventListener('resize', () => { if (view) drawCode(); });
  document.addEventListener('pp:dialog-closed', () => { if (view) clearTimeout(view.timer); view = null; });

  const button = document.getElementById('copyRoomLink');
  button?.addEventListener('click', () => open(button));
  document.getElementById('ppMenuShare')?.addEventListener('click', () => open(document.getElementById('menuButton')));
})();
