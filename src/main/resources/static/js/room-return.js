// Per-tab navigation back to a room after the server confirms a successful join.
(() => {
  'use strict';
  const key = 'pp-room-return';
  const tabKey = 'pp-room-return-tab';
  // Page visited before the information pages: 'home', 'room' or the address of the invitation.
  const originKey = 'pp-info-origin';

  function rememberOrigin(origin) {
    try { sessionStorage.setItem(originKey, origin); } catch {}
  }

  function rememberThisPage() {
    if (location.pathname === '/' || location.pathname === '/home') rememberOrigin('home');
    else if (location.pathname === '/invite') rememberOrigin(location.pathname + location.search);
  }

  function origin() {
    try { return sessionStorage.getItem(originKey) || ''; } catch { return ''; }
  }

  function tabId() {
    try {
      let id = sessionStorage.getItem(tabKey);
      if (!id) {
        id = crypto.randomUUID();
        sessionStorage.setItem(tabKey, id);
      }
      return id;
    } catch { return null; }
  }

  function read() {
    try {
      const value = JSON.parse(sessionStorage.getItem(key) || 'null');
      if (!value || !value.roomCode || !value.participantName || !value.url || value.tabId !== tabId() || window.name !== 'pp-room-return:' + value.tabId) return null;
      if (!/^[A-HJ-NP-Z2-9]{5}$/.test(value.roomCode)) return null; // from before room IDs
      const url = new URL(value.url, location.origin);
      if (url.origin !== location.origin || url.pathname !== '/room' || url.searchParams.has('preflight')) return null;
      if (url.searchParams.get('roomCode') !== value.roomCode || url.searchParams.get('participantName') !== value.participantName) return null;
      return value;
    } catch { return null; }
  }

  function clear(roomCode, participantName) {
    try {
      const current = read();
      if (!current || (roomCode && current.roomCode !== roomCode) || (participantName && current.participantName !== participantName)) return;
      sessionStorage.removeItem(key);
    } catch {}
    render();
  }

  function remember(roomCode, participantName, roomName) {
    if (!roomCode || !participantName) return;
    const id = tabId();
    if (!id) return;
    window.name = 'pp-room-return:' + id;
    const url = '/room?roomCode=' + encodeURIComponent(roomCode) + '&participantName=' + encodeURIComponent(participantName);
    try { sessionStorage.setItem(key, JSON.stringify({ roomCode, participantName, roomName: roomName || null, url, tabId: id })); } catch {}
    rememberOrigin('room');
  }

  function render() {
    const context = read();
    const onNameTaken = location.pathname === '/invite' && context &&
      new URLSearchParams(location.search).has('nameTaken') &&
      new URLSearchParams(location.search).get('roomCode') === context.roomCode &&
      new URLSearchParams(location.search).get('participantName') === context.participantName;
    document.querySelectorAll('.room-return').forEach(row => {
      if (!context || onNameTaken) { row.hidden = true; return; }
      row.querySelector('a').href = context.url;
      row.querySelector('.room-return-name').textContent = context.roomName || context.roomCode;
      row.hidden = false;
    });
  }

  // Information pages always offer a way back; a direct visit leads to the start page.
  function renderInfo() {
    const row = document.querySelector('.info-return');
    if (!row) return;
    const context = read();
    const from = origin();
    let kind = 'start', href = '/';
    if (from === 'room' && context) { kind = 'room'; href = context.url; }
    else if (/^\/invite(\?|$)/.test(from)) { kind = 'invite'; href = from; }
    else if (from === 'home') kind = 'home';
    row.querySelector('a').href = href;
    row.querySelector('.room-return-name').textContent = kind === 'room' ? (context.roomName || context.roomCode) : '';
    row.querySelectorAll('[data-return]').forEach(part => { part.hidden = part.dataset.return !== kind; });
  }

  function start() { render(); renderInfo(); }

  window.PPRoomReturn = Object.freeze({ remember, clear });
  // pageshow also covers pages that the browser restores with its Back button.
  window.addEventListener('pageshow', rememberThisPage);
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start);
  else start();
})();
