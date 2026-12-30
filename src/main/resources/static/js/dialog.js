// Modal dialog shell of the room page (#ppDialog): focus trap, Escape, backdrop, inert background, focus return.
// Content comes from the callers: share-dialog.js (always) and persistent-room.js (permanent rooms only).
(() => {
  'use strict';
  const overlay = document.getElementById('ppDialog');
  if (!overlay) return;
  const box = overlay.querySelector('.pp-dialog');
  let state = null; // { dismissible, onDismiss, background, restore }

  function focusables() {
    return Array.from(box.querySelectorAll('button, a[href], input, select, textarea, [tabindex]'))
      .filter(el => !el.disabled && !el.hidden && el.tabIndex >= 0 && el.getClientRects().length);
  }

  /**
   * Opens a dialog; one that is already open is replaced and hands on the element that gets the focus back.
   * opts: dismissible (default true), focus (selector inside node), restore (element focused after closing),
   * onDismiss (called instead of returning the focus when the user cancels)
   */
  function open(node, opts = {}) {
    let restore = opts.restore || (state && state.restore);
    if (state) close(true);
    const menuBtn = document.getElementById('menuButton');
    if (menuBtn && menuBtn.getAttribute('aria-expanded') === 'true') menuBtn.click(); // the menu traps focus while open
    if (!restore) {
      const active = document.activeElement;
      restore = active && active !== document.body ? active : menuBtn;
    }
    box.textContent = '';
    box.append(node);
    const title = node.querySelector('.pp-title');
    if (title) { title.id = 'ppDialogTitle'; box.setAttribute('aria-labelledby', 'ppDialogTitle'); }
    const background = Array.from(document.body.children)
      .filter(el => el !== overlay && !['SCRIPT', 'STYLE', 'LINK', 'TEMPLATE'].includes(el.tagName))
      .map(el => ({ el, inert: el.inert }));
    background.forEach(({ el }) => { el.inert = true; });
    state = { dismissible: opts.dismissible !== false, onDismiss: opts.onDismiss, background, restore };
    overlay.hidden = false;
    const first = opts.focus ? node.querySelector(opts.focus) : null;
    (first || focusables()[0] || box).focus({ preventScroll: true });
  }

  /** silent: leave the focus alone (another dialog or page follows) */
  function close(silent) {
    if (!state) return;
    const { background, restore } = state;
    state = null;
    background.forEach(({ el, inert }) => { el.inert = inert; });
    overlay.hidden = true;
    box.textContent = '';
    if (!silent) {
      const visible = restore && restore.isConnected && restore.getClientRects().length;
      const target = visible ? restore : document.getElementById('menuButton');
      if (target) target.focus({ preventScroll: true });
    }
    document.dispatchEvent(new CustomEvent('pp:dialog-closed'));
  }

  /** The user cancels: Escape, backdrop or a cancel button. */
  function dismiss() {
    const callback = state && state.onDismiss;
    close(!!callback);
    if (callback) callback();
  }

  document.addEventListener('keydown', event => {
    if (!state) return;
    if (event.key === 'Escape' && state.dismissible) { event.preventDefault(); event.stopPropagation(); dismiss(); return; }
    if (event.key !== 'Tab') return;
    const items = focusables();
    if (!items.length) { event.preventDefault(); box.focus(); return; }
    const first = items[0], last = items[items.length - 1];
    const outside = !items.includes(document.activeElement);
    if (event.shiftKey && (document.activeElement === first || outside)) { event.preventDefault(); last.focus(); }
    else if (!event.shiftKey && (document.activeElement === last || outside)) { event.preventDefault(); first.focus(); }
  }, true);
  overlay.querySelector('.pp-dialog-backdrop').addEventListener('click', () => { if (state && state.dismissible) dismiss(); });

  window.PPDialog = Object.freeze({ open, close, dismiss });
})();
