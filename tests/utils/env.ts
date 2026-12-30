// tests/utils/env.ts
export const baseUrl =
  (process.env.PP_BASE_URL || process.env.BASE_URL || 'http://localhost:8080').replace(/\/+$/, '');

export function roomUrlFor(name: string, roomCode: string) {
  const u = new URL(process.env.PP_ROOM_URL || baseUrl + '/room');
  u.searchParams.set('roomCode', roomCode);
  u.searchParams.set('participantName', name);
  return u.toString();
}

export function newRoomCode(prefix = 'E2E'): string {
  const rnd = Math.random().toString(36).slice(-4).toUpperCase();
  const t = Date.now().toString(36).toUpperCase();
  return `${prefix}-${t}-${rnd}`.replace(/[^A-Z0-9-]/g, '').slice(0, 24);
}

/**
 * Whether the server under test runs with permanent rooms enabled. The config endpoint answers 404 when the
 * feature flag is off. Specs derive layout expectations from this instead of from what happens to be visible.
 */
export async function persistentRoomsEnabled(): Promise<boolean> {
  const res = await fetch(baseUrl + '/api/persistent-rooms/config');
  if (res.status === 404) return false;
  if (!res.ok) throw new Error(`unexpected status ${res.status} from /api/persistent-rooms/config`);
  return (await res.json()).enabled === true;
}

/** At this width and below the room name sits in the header and the link is copied from the menu's Invite group. */
export const COPY_LINK_IN_MENU_MAX_WIDTH = 600;
