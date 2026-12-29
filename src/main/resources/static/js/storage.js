// Shared, synchronous access to current application storage keys.
(() => {
  'use strict';
  const read = (area, key, valid = value => value !== null) => {
    try {
      const value = window[area].getItem(key);
      if (valid(value)) return value;
    } catch {}
    return null;
  };
  const theme = () => read('localStorage', 'planningpoker-theme',
    value => ['light', 'dark', 'system'].includes(value));
  const consumeFlash = () => {
    const value = read('sessionStorage', 'pp-flash',
      item => ['kicked', 'roomClosed'].includes(item));
    // Consume the one-shot message before the next visit.
    try {
      sessionStorage.removeItem('pp-flash');
    } catch {}
    return value;
  };

  // What this browser remembers of a room is removed 48 hours after its last use (promise of /privacy).
  const ROOM_TTL_MS = 48 * 60 * 60 * 1000;
  const activityKey = 'pp-room-activity';
  const readActivity = () => {
    try { return new Map(Object.entries(JSON.parse(localStorage.getItem(activityKey)) || {})); } catch { return new Map(); }
  };
  const writeActivity = activity => {
    try {
      if (activity.size) localStorage.setItem(activityKey, JSON.stringify(Object.fromEntries(activity)));
      else localStorage.removeItem(activityKey);
    } catch {}
  };
  function touchRoom(roomCode) {
    if (!roomCode) return;
    writeActivity(readActivity().set(roomCode, Date.now()));
  }
  function forgetOldRooms() {
    const now = Date.now();
    const activity = readActivity();
    const expired = roomCode => {
      const at = activity.get(roomCode);
      // Entries of earlier versions carry no time: their 48 hours start now.
      if (!(at <= now)) { activity.set(roomCode, now); return false; }
      return now - at >= ROOM_TTL_MS;
    };
    for (const areaName of ['localStorage', 'sessionStorage']) {
      try {
        const area = window[areaName];
        for (const key of Object.keys(area)) {
          const proof = /^pp-identity-(?:v2|exit-v1):(.*)$/.exec(key);
          if (proof && expired(decodeURIComponent(proof[1]))) area.removeItem(key);
          if (key.startsWith('pp-presence:')) area.removeItem(key); // written by earlier versions, never needed
        }
      } catch {}
    }
    try {
      const last = localStorage.getItem('pp-room');
      // A remembered PIN means that the user wants this browser to keep the permanent room.
      if (last && localStorage.getItem('pp-pin:' + last.trim().toLowerCase()) === null && expired(last.trim())) {
        localStorage.removeItem('pp-room');
      }
    } catch {}
    try {
      const back = JSON.parse(sessionStorage.getItem('pp-room-return'));
      if (back?.roomCode && expired(back.roomCode)) sessionStorage.removeItem('pp-room-return');
    } catch {}
    activity.forEach((at, roomCode) => { if (now - at >= ROOM_TTL_MS) activity.delete(roomCode); });
    writeActivity(activity);
  }
  // Earlier versions used Google Analytics; its cookies last up to two years (this can go in 2029).
  function removeAnalyticsCookies() {
    document.cookie.split(';').map(cookie => cookie.split('=')[0].trim()).filter(name => /^_ga(_|$)/.test(name)).forEach(name => {
      for (const domain of ['', '; domain=' + location.hostname]) document.cookie = name + '=; Max-Age=0; path=/' + domain;
    });
  }
  forgetOldRooms();
  removeAnalyticsCookies();
  window.PPStorage = Object.freeze({ read, theme, consumeFlash, touchRoom });
})();
