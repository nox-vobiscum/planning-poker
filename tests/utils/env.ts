// tests/utils/env.ts
export const baseUrl =
  (process.env.PP_BASE_URL || process.env.BASE_URL || 'http://localhost:8080').replace(/\/+$/, '');

export function roomUrlFor(name: string, roomCode: string) {
  const u = new URL(process.env.PP_ROOM_URL || baseUrl + '/room');
  u.searchParams.set('roomCode', roomCode);
  u.searchParams.set('participantName', name);
  return u.toString();
}

const ROOM_ID_ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';

/** A random room ID in the format the server accepts. The label only tells the reader what the room is for. */
export function newRoomCode(_label?: string): string {
  return Array.from({ length: 5 }, () => ROOM_ID_ALPHABET[Math.floor(Math.random() * ROOM_ID_ALPHABET.length)]).join('');
}

/** Creates a quick room with a name, as the start page does, and returns its ID. */
export async function createNamedRoom(roomName: string): Promise<string> {
  const res = await fetch(baseUrl + '/create', {
    method: 'POST', redirect: 'manual', body: new URLSearchParams({ participantName: 'Creator', roomName }),
  });
  const location = res.headers.get('location');
  const code = location && new URL(location, baseUrl).searchParams.get('roomCode');
  if (!code) throw new Error(`/create answered ${res.status} without a room`);
  return code;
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
