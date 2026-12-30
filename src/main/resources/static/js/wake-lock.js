// Keeps the screen of phones and tablets on while a room is in use. On by default; the menu row shows and switches it.
(() => {
  'use strict';
  const row = document.getElementById('rowWakeLock');
  const toggle = document.getElementById('menuWakeLockToggle');
  const status = document.getElementById('menuWakeLockStatus');
  // navigator.wakeLock needs HTTPS (or localhost) and iOS 16.4+. Without it the row stays hidden.
  if (!row || !toggle || !status || !('wakeLock' in navigator)) return;
  if (!window.matchMedia('(hover: none) and (pointer: coarse)').matches) return;

  const KEY = 'pp-keep-screen-on';
  const IDLE_MS = 20 * 60 * 1000; // a forgotten phone may go to sleep again
  let enabled = window.PPStorage.read('localStorage', KEY) !== 'off';
  let idle = false;
  let blocked = false;
  let requesting = false;
  let lock = null;
  let idleTimer = 0;
  let lastRound = null;

  function render() {
    toggle.checked = enabled;
    toggle.setAttribute('aria-checked', String(enabled));
    const [key, fallback] = !enabled ? ['wakeLock.off', 'The screen may turn off']
      : blocked ? ['wakeLock.blocked', 'Not possible right now, e.g. in Low Power Mode']
        : ['wakeLock.on', 'Active while the room is in use'];
    status.setAttribute('data-i18n', key); // a language change translates it again
    status.textContent = window.PPUI.message(key, fallback);
  }

  const wanted = () => enabled && !idle && document.visibilityState === 'visible';

  async function sync() {
    if (!wanted()) {
      const held = lock;
      lock = null;
      held?.release().catch(() => {});
      return;
    }
    if (lock || requesting) return;
    requesting = true;
    try {
      const acquired = await navigator.wakeLock.request('screen');
      blocked = false;
      if (wanted()) {
        lock = acquired;
        // The browser releases it when the page is hidden; visibilitychange or the next tap requests it again.
        acquired.addEventListener('release', () => { if (lock === acquired) lock = null; });
      } else {
        acquired.release().catch(() => {});
      }
    } catch {
      // Low Power Mode or a missing tap. A refusal while the page was being hidden says nothing about the device.
      blocked = document.visibilityState === 'visible';
    } finally {
      requesting = false;
    }
    render();
  }

  function activity() {
    idle = false;
    clearTimeout(idleTimer);
    idleTimer = setTimeout(() => { idle = true; sync(); }, IDLE_MS);
    sync();
  }

  document.addEventListener('pp:wake-lock-toggle', event => {
    enabled = !!event.detail?.on;
    blocked = false;
    try {
      if (enabled) localStorage.removeItem(KEY);
      else localStorage.setItem(KEY, 'off');
    } catch {}
    render();
    activity();
  });
  // Reconnects and presence changes also send the room state. Only votes, topic, reveal and members count as use.
  document.addEventListener('pp:room-state', ({ detail: m }) => {
    const round = JSON.stringify([m.votesRevealed, m.topicLabel, m.topicUrl,
      (m.participants || []).map(p => [p.name, p.vote])]);
    if (round === lastRound) return;
    lastRound = round;
    activity();
  });
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'visible') activity();
    else sync();
  });
  document.addEventListener('click', activity, true);
  document.addEventListener('keydown', activity, true);

  row.classList.remove('hidden');
  render();
  window.PPUI.ready.then(render);
  activity();
})();
