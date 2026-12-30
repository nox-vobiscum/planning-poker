# API Reference

Complete reference for all HTTP and WebSocket APIs in RBS' Planning Poker.

---

## Table of Contents

1. [HTTP REST API](#http-rest-api)
2. [Persistent rooms](#persistent-rooms)
3. [WebSocket Protocol](#websocket-protocol)
4. [Data Models](#data-models)
5. [Error Handling](#error-handling)

---

## HTTP REST API

### 1. Pages (Server-Rendered)

#### GET `/`
**Description:** Landing page  
**Controller:** `HomeController.index()`  
**Response:** HTML page with links to create/join rooms

---

#### GET `/room`
**Description:** Poker room interface  
**Controller:** `GameController.roomPage()`  
**Query Parameters:**
- `roomCode` (required): Room identifier
- `participantName` (required): User's display name

**Response:** HTML page with room interface

**Example:**
```
GET /room?roomCode=K7M2P&participantName=Alice
```

---

#### GET `/invite`
**Description:** Invitation: name (and PIN) form for one room, with the room name and ID  
**Controller:** `GameController`  
**Query Parameters:** `roomCode` (required)  
**Response:** HTML form

#### POST `/create`
**Description:** Creates a quick room with a new random room ID and redirects to `/room`  
**Form fields:** `participantName` (required), `roomName` (optional, up to 40 characters)

#### POST `/join`
**Description:** Redirects to `/room` for an existing or permanent room  
**Form fields:** `participantName`, `roomCode` (both required)

**Room IDs.** The parameter and JSON field `roomCode` is the room ID: 5 characters from `A-Z` and `2-9` without `I`, `O`,
`0` and `1` (`RoomCodes`). Input is normalised (upper case, spaces and hyphens removed). `/room`, `/invite` and `/join`
answer a missing or invalid ID with a redirect to `/?join=<input>`, which opens the join form. The room name is a separate,
free text; it need not be unique and the host can change it with the WebSocket command `roomName:<percent-encoded name>`
(empty removes it). Every `voteUpdate` carries `roomName` (`null` without a name). Creating a permanent room: see
[Persistent rooms](#get-apipersistent-roomsconfig).

---

### 2. API Endpoints

#### GET `/healthz`
**Description:** Health check endpoint  
**Controller:** `HealthController.health()`  
**Response:**
```json
{
  "status": "UP"
}
```
**Status Code:** `200 OK`

---

#### GET `/api/sequences`
**Description:** Get available card sequences  
**Controller:** `SequencesController.listSequences()`  
**Response:**
```json
{
  "fib": ["1", "2", "3", "5", "8", "13", "21"],
  "fib.enh": ["0", "1", "2", "3", "5", "8", "13", "21", "34", "55", "89", "♾️"],
  "tshirt": ["XS", "S", "M", "L", "XL", "XXL"],
  "pow2": ["1", "2", "4", "8", "16", "32", "64"]
}
```
**Status Code:** `200 OK`

---

#### GET `/api/rooms/{roomCode}`
**Description:** Looks up a room ID (join form)  
**Controller:** `RoomNameCheckController`

**Response:**
```json
{"code": "K7M2P", "exists": true, "permanent": false, "name": "Planning Team 1"}
```
`name` is `null` for rooms without a name and for permanent rooms, whose name is not disclosed without the PIN. The answer is not cached.
**Status Code:** `200 OK`

#### GET `/api/rooms/{roomCode}/name-taken?name=...`
**Description:** Whether a participant name is in use in the room (`true`/`false`, advisory only)

---

#### GET `/i18n/messages`
**Description:** Get localized messages  
**Controller:** `I18nController.messages()`  
**Query Parameters:**
- `lang` (optional): Language code (`en`, `de`); defaults to request locale

**Response:**
```json
{
  "welcome": "Welcome",
  "vote.placeholder": "Choose a card",
  "reveal.button": "Reveal",
  "reset.button": "Reset"
}
```
**Status Code:** `200 OK`

---

#### GET `/api/locale`
**Description:** Get current locale  
**Controller:** `LocaleController.getLocale()`  
**Response:**
```json
{
  "locale": "en"
}
```

---

#### POST `/api/locale`
**Description:** Change locale  
**Controller:** `LocaleController.setLocale()`  
**Request Body:**
```json
{
  "locale": "de"
}
```
**Response:** `204 No Content`

---

### 3. Diagnostic Endpoints (Disabled by Default)

#### GET `/api/storage/probe`
**Description:** Test storage connection  
**Enabled:** `features.securityProbe.enabled=true`  
**Controller:** `StorageController`

#### POST `/api/security/hash`
**Description:** Hash a password (for testing)  
**Enabled:** `features.securityProbe.enabled=true`  
**Controller:** `SecurityProbeController`

⚠️ **Security Warning:** Never enable these endpoints in production!

---

## Persistent rooms

A persistent ("permanent") room keeps its code, settings and round history between meetings and is protected by a
6-digit PIN. Everything here exists only while `features.persistentRooms.enabled=true`. With the flag off every
`/api/persistent-rooms/**` call answers `404 {"error":"FEATURE_DISABLED"}`, the room state has no `persistence` field and
WebSocket joins behave as before. Concept and decisions: see [ARCHITECTURE.md](ARCHITECTURE.md), "Persistent rooms".

**Detecting the feature (frontend):** `GET /api/persistent-rooms/config` is `200` when enabled, `404` when not. Alternatively
the first `voteUpdate` of any room contains `persistence` (enabled) or not (disabled).

### Conventions

- Base path `/api/persistent-rooms`, JSON in and out, `Content-Type: application/json` for bodies. Secrets (PIN,
  recovery code, identity token) are only ever sent in POST bodies, never in URLs or query strings.
- `{code}` is the room ID (see "Room IDs" above); any letter case is accepted, responses carry the canonical `code`.
- Errors: HTTP status plus `{"error": "<CODE>", ...extra}`. `error` is stable and machine-readable; localise it in the
  UI. Errors and every response that carries a recovery code, a join grant or the exported file are
  `Cache-Control: no-store`.
- A client IP is only used for the in-memory brute-force limiter.

### Error codes

| `error` | HTTP | Extra fields | Meaning |
|---------|------|--------------|---------|
| `FEATURE_DISABLED` | 404 | | Feature flag is off. |
| `BAD_REQUEST` | 400 | | Body is not valid JSON. |
| `CODE_INVALID` | 400 | | Not a room ID. |
| `PIN_INVALID` | 400 | | PIN is not exactly 6 digits. |
| `PIN_WEAK` | 400 | | Format fine but on the denylist (all equal digits, runs like 123456/654321/567890, repeating patterns like 121212/123123, a few common PINs). |
| `PIN_REQUIRED` | 401 | | `pin` missing/blank (REST), or see the WebSocket reason `pinRequired`. |
| `PIN_WRONG` | 401 | `attemptsLeft` (int) | Wrong PIN. Counts toward the lock. |
| `PIN_LOCKED` | 429 | `lockSeconds` (int) | Too many failures for this room or from this IP; also sent as `Retry-After`. Even the right PIN is refused until the lock is over. |
| `RATE_LIMITED` | 429 | `lockSeconds` (int) | Too many permanent rooms created from this IP (default 10 per hour); also sent as `Retry-After`. |
| `RECOVERY_INVALID` | 403 | `attemptsLeft` (int) | Wrong or malformed recovery code. |
| `RECOVERY_LOCKED` | 429 | `lockSeconds` | Same limiter for recovery code attempts (separate counters from the PIN). |
| `NOT_HOST` | 403 | | Credential invalid or its owner is not the current host. |
| `ROOM_NOT_FOUND` | 404 | | No such persistent room (or, for promote/export, no such live room). |
| `ROOM_EXPIRED` | 410 | | Detected as expired (180 days unused) while loading; the file has just been deleted. Afterwards the ID is unknown (`ROOM_NOT_FOUND`). |
| `CODE_TAKEN` | 409 | | A persistent room already uses this ID (promote only; new IDs are generated until a free one is found). |
| `ROOM_LIMIT` | 409 | | `app.persistence.max-rooms` reached. |
| `STORE_UNAVAILABLE` | 503 | | The storage backend cannot be reached. Nothing was changed; the client may retry. A live room keeps working without storage. |

Lock rules (per room): 5 wrong attempts lock for 60 s, every further wrong attempt doubles the lock up to 1 h; a success clears the
counters. A second, much more lenient limit applies per client IP (back-off starts after 30 failures; it is not reset by a success, it decays after an hour without failures), so one address cannot lock the whole service. Counters are in memory only (a restart clears them). The client IP is taken from `X-Forwarded-For` (entry `app.security.trusted-proxy-hops` from the right, default 1), see DEPLOYMENT.md. Failed attempts never count as
"use" of the room (retention is not extended).

### GET `/api/persistent-rooms/config`

```json
{"enabled":true,"pinLength":6,"retentionDays":180,"maxRooms":500,"sessionIdleMinutes":30,
 "historyMax":100,"sessionsMax":200,"nameRetentionDays":365,"grantTtlSeconds":300}
```

### GET `/api/persistent-rooms/{code}` (status of a code)

Read-only. Also starts loading a stored room in the background so the PIN prompt does not wait for it.

```json
{"code":"K7M2P","exists":true,"state":"ready","live":true,"lockSeconds":0}
```

| Field | Meaning |
|-------|---------|
| `code` | Canonical code if the room exists, else the code as sent. |
| `exists` | A persistent room with this code exists. |
| `state` | `none` (no such persistent room), `loading` (file is being read; poll again or just call `join`), `ready`, `expired` (just detected, see `ROOM_EXPIRED`). |
| `live` | The room is currently running in memory. |
| `lockSeconds` | Remaining PIN lock for this room/IP (0 = none). Show it before the user types. |

Errors: `STORE_UNAVAILABLE` (index of stored rooms not loaded yet).

### POST `/api/persistent-rooms` (create from the landing page)

Request `{"name":"Team Alpha","pin":"482915"}` (`name` optional). Generates the room ID, creates the stored room and an empty live room.
Response `201`:

```json
{"code":"K7M2P","recoveryCode":"RK7M-4QXD-93TA-WZ6P-HC2N","joinGrant":"<opaque>"}
```

- `recoveryCode` is shown exactly once; the server keeps only a peppered hash. Display it with a "copy" action and a
  confirmation step ("Later" is allowed: the server does not block anything until it is confirmed; the UI owns that).
- `joinGrant` lets this client enter immediately: put it into the WebSocket `newJoin` (below). Valid for `grantTtlSeconds`.
- Errors: `PIN_INVALID`, `PIN_WEAK`, `ROOM_LIMIT`, `RATE_LIMITED`, `STORE_UNAVAILABLE`.

### POST `/api/persistent-rooms/{code}/promote` (host makes the live room permanent)

Request:

```json
{"pin":"482915","credential":{"roomInstanceId":"<uuid>","participantId":"<uuid>","token":"<43 chars>"}}
```

`credential` is exactly what the client received in the WebSocket `identityGrant` (the same proof it uses for `resume`).
This is how the server authenticates the host: the credential must be valid for the live room **and** its participant
must currently be the host. `{code}` is the live room ID. Settings and the history collected so far are carried over; the
current participants' names start the first session. Everyone in the room receives a new `voteUpdate` with
`persistence.persistent = true` (and `attendanceRecorded = true`).

Response `200`: `{"code":"K7M2P","recoveryCode":"RK7M-..."}` (no grant needed: the participants are already inside;
they will need the PIN when they join again later).
Errors: `NOT_HOST`, `ROOM_NOT_FOUND` (room is not live), `CODE_INVALID`, `PIN_INVALID`, `PIN_WEAK`, `CODE_TAKEN`,
`ROOM_LIMIT`, `STORE_UNAVAILABLE`.

### POST `/api/persistent-rooms/{code}/join` (PIN check)

Request `{"pin":"482915"}`.

| Status | Body | Meaning |
|--------|------|---------|
| 200 | `{"state":"ready","code":"K7M2P","joinGrant":"<opaque>"}` | PIN correct; the room is live (woken from the store if needed). The visit counts as "use" and renews the 180 days. |
| 202 | `{"state":"loading","code":"K7M2P"}` | The file is still being read (slow FTP). Show "Waking the room ...", then call again (about every 500 ms to 1 s); the load continues in the background and no attempt was counted. |
| 4xx/5xx | see error table | `PIN_REQUIRED`, `PIN_WRONG` (+`attemptsLeft`), `PIN_LOCKED` (+`lockSeconds`), `ROOM_NOT_FOUND`, `ROOM_EXPIRED`, `STORE_UNAVAILABLE` |

**How a verified join is represented / where the PIN is checked.** The PIN is checked only here. A correct PIN yields a
*join grant*: a random server-side token bound to the canonical room ID, valid for `grantTtlSeconds` (default 300) and
reusable within that time (so a retry after `nameTaken` or a reconnect needs no second PIN entry). The WebSocket admission
gate requires it for every new join into a persistent code:

```json
{"version":2,"type":"newJoin","roomCode":"K7M2P","participantName":"Alice","joinGrant":"<opaque>"}
```

Without a valid grant: `{"type":"identityError","reason":"pinRequired"}`, close code 4403. If the room could not be loaded
meanwhile: reason `storeUnavailable`, 4403. Quick rooms need no grant; a `resume` (identity proof) needs none either,
but note that a room that was closed or evicted and woken again has new identities, so the client gets `invalid` on
`resume` and must show the PIN prompt again. The PIN may be part of the invitation link; the frontend puts it into the
URL **fragment** (`#pin=...`) so it never reaches the server, and posts it to this endpoint.

### POST `/api/persistent-rooms/{code}/pin` (change PIN) - recovery code required

Request `{"recoveryCode":"RK7M-4QXD-93TA-WZ6P-HC2N","newPin":"730194"}` (case, dashes and blanks of the code are ignored).
Response `200 {"ok":true}`. The old PIN stops working immediately; people already inside stay. Errors: `PIN_INVALID`,
`PIN_WEAK`, `RECOVERY_INVALID`, `RECOVERY_LOCKED`, `ROOM_NOT_FOUND`, `STORE_UNAVAILABLE`.

### POST `/api/persistent-rooms/{code}/recovery` (new recovery code; hand over management) - recovery code required

Request `{"recoveryCode":"<current>"}`. Response `200 {"recoveryCode":"<new>"}`; the old code is invalid from now on and the
new one is shown exactly once. Handing the management of a room to someone else is exactly this call followed by giving
them the new code. Errors as for `pin`.

### POST `/api/persistent-rooms/{code}/delete` - recovery code required

Request `{"recoveryCode":"<current>"}`. Deletes the stored room and closes the live room (everyone receives `roomClosed`);
the code is free again. Response `200 {"ok":true}`. Errors as for `pin`.

### POST `/api/persistent-rooms/{code}/export` (host)

Request `{"credential":{...}}` as for `promote`. Allowed for the host of the live room **without** the recovery code.
Response `200`, `Content-Disposition: attachment; filename="planning-poker-<code>.json"`, the room file; the `pinHash` and
`recoveryHash` keys are omitted entirely:

```json
{"schemaVersion":1,"code":"K7M2P","version":12,"createdAt":"2026-12-26T10:00:00Z","lastUsedAt":"...","expiresAt":"...",
 "settings":{"sequenceId":"fib.scrum","allowSpecials":true,"specials":["☕"],"autoReveal":false,"historyEnabled":true},
 "history":[{"seq":1,"label":"PROJ-7","url":null,"avg":3.5,"median":3.0,"min":2.0,"max":5.0,"dist":{"3":2,"5":1},
             "voted":3,"eligible":3,"consensus":false,"rounds":1,"at":"2026-12-26T10:12:00Z"}],
 "sessions":[{"start":"2026-12-26T10:00:00Z","durationSeconds":1800,"rounds":4,"participants":3,"names":["Ada","Bob","Cy"]}]}
```

Reflects the live state at this moment, including the open session. Errors: `NOT_HOST`, `ROOM_NOT_FOUND`.

### Room-state additions

While the feature is enabled every `voteUpdate` has a `persistence` object; otherwise the field is absent.

```typescript
interface PersistenceInfo {
  persistent: boolean;              // false in a quick room: nothing else below is present
  status?: "saved" | "saving" | "error";  // "error" = "Not saved": the room works, the host should export; retried automatically
  keptUntil?: string;               // ISO-8601: last use + 180 days ("Kept until ...", display only)
  lastUsedDaysAgo?: number;         // only after a pause of 30 days or more, for the "Welcome back" hint
  attendanceRecorded?: boolean;     // always true for persistent rooms: show "Attendance is recorded"
  session?: { active: boolean; startedAt?: string; rounds?: number; participants?: number }; // current meeting
  limits?: { historyMax: number; sessionsMax: number; nameRetentionDays: number; retentionDays: number };
}
```

The status changes are broadcast (`saving` right after a durable change, `saved` after the write, `error` after a failed
attempt). Votes and presence changes do not write and do not change the status.

### Behaviour the UI should know

- **Host rights** stay a runtime matter (hand-over, watchdog); persistent rooms add no new host role. The host's existing
  "close room" now means "close, but keep": the meeting ends, the final state is written and the live room is released.
  An idle persistent room with nobody present is released automatically after its meeting ended.
- **History** is also available in quick rooms; there it is lost when the room closes (show the hint in the drawer).
- **Retention:** 180 days after the last successful join; every join renews it. No warning on entering.
- **Attendance:** names of participants are stored per meeting (not linked to rounds or votes) for at most 12 months;
  only the host sees them, in the export.
- **Typing an existing persistent code on the landing page:** joining it as a quick room is not possible (no shadow rooms);
  the WebSocket gate demands the PIN. The join form should call `status` for the typed code and show the PIN step when
  `exists` is true, then continue with `join` and the returned canonical `code`.

---

## WebSocket Protocol

### Connection

**Endpoint:** `/gameSocket`

**Full URL:**
- Local: `ws://localhost:8080/gameSocket`
- Production: `wss://planning-poker.at/gameSocket`

**Handshake:**
```javascript
const ws = new WebSocket('ws://localhost:8080/gameSocket');
ws.send(JSON.stringify({
  version: 2,
  type: 'newJoin',
  roomCode: 'K7M2P',
  participantName: 'Alice'
}));
```

**Expected Response:**
```json
{"type":"identityGrant","roomInstanceId":"<uuid>","participantId":"<uuid>","token":"<secret>"}
```

The client must persist the grant and send `identityAck`. Admission completes with
`identityReady`, followed by the initial room state. For reconnect/rejoin, send a
version-2 `resume` object containing `roomCode` and the complete stored proof.

---

### Message Format

**From Client:** Plain text messages with colon-separated fields  
**From Server:** Plain text or JSON (indicated by message type)

---

### Client → Server Messages

#### NEW JOIN / RESUME

**New join:**
```json
{"version":2,"type":"newJoin","roomCode":"K7M2P","participantName":"Alice"}
```

**Resume:**
```json
{"version":2,"type":"resume","roomCode":"K7M2P","roomInstanceId":"<uuid>","participantId":"<uuid>","token":"<secret>"}
```

Names are display labels, not identity keys. The server issues participant identity
and authenticates every resume. Legacy `join:<room>:<cid>:<name>` admission is not
supported and no client-generated CID is accepted as authentication.

After `identityGrant`, the client sends plain text `identityAck`. A grant expires
if it is not acknowledged within 30 seconds. Room commands are accepted only after
`identityReady` and only from the current connection owner.

A permanent room additionally needs `"joinGrant":"<grant>"` in `newJoin` (see
[Persistent rooms](#persistent-rooms)); without a valid grant the server answers
`identityError` with reason `pinRequired` and closes with 4403. Quick rooms need no grant.
`resume` never needs one.

Before same-tab app navigation, the authenticated current owner may send
`releaseForNavigation`. The server releases only that connection's current
ownership generation, retains the participant identity and room state, and replies
with `navigationReleased`. This is distinct from `intentionalLeave`, which revokes
the proof and removes the participant.

---

#### RENAME
**Format:** `rename:<newName>`

**Description:** Change participant's display name

**Example:**
```
rename:Bob
```

**Server Broadcast:**
```json
{
  "type": "participantRenamed",
  "oldName": "Alice",
  "newName": "Bob"
}
```

---

#### VOTE
**Format:** `vote:<participantName>:<value>`

**Description:** Cast a vote

**Example:**
```
vote:Alice:5
```

**Server Broadcast:**
```json
{
  "type": "voteUpdate",
  "participants": [...]
}
```

**Valid Values:**
- Numeric: `"1"`, `"2"`, `"3"`, `"5"`, `"8"`, `"13"`, etc.
- T-shirt: `"XS"`, `"S"`, `"M"`, `"L"`, `"XL"`, `"XXL"`
- Specials: `"❓"`, `"☕"`, `"🔭"`, `"⏳"`, etc.
- Infinity: `"♾️"` or `"∞"`

---

#### REVEAL CARDS
**Format:** `revealCards`

**Description:** Reveal all votes (host-only)

**Example:**
```
revealCards
```

**Server Broadcast:**
```json
{
  "type": "voteUpdate",
  "revealed": true,
  "average": 5.5,
  "median": 5,
  "range": "3-8",
  "consensus": false,
  "outliers": []
}
```

---

#### RESET ROOM
**Format:** `resetRoom`

**Description:** Start the next round for the same topic (host-only): clears all votes, hides the cards and activates a pending sequence. Ignored unless a result is shown.

**Example:**
```
resetRoom
```

**Server Broadcast:**
```json
{
  "type": "voteUpdate",
  "revealed": false,
  "participants": [
    {"name": "Alice", "vote": null, ...}
  ]
}
```

---

#### RESET ROOM AND CLEAR TOPIC
**Format:** `resetRoomClearTopic`

**Description:** Like `resetRoom`, and removes topic label and link in the same step (host-only). A topic changed since the reveal is kept, because it belongs to the next round. Ignored unless a result is shown.

---

#### SET SEQUENCE
**Format:** `sequence:<sequenceId>` or `setSequence:<sequenceId>` or `seq:<sequenceId>`

**Description:** Change card sequence (host-only)

**Example:**
```
sequence:fib.enh
```

**Valid Sequence IDs:**
- `fib`: Standard Fibonacci
- `fib.enh`: Enhanced Fibonacci (includes 0 and ∞)
- `tshirt`: T-shirt sizes
- `pow2`: Powers of 2

**Server Broadcast:**
```json
{
  "type": "voteUpdate",
  "sequenceId": "fib.enh",
  "cards": ["0", "1", "2", "3", "5", "8", "13", "21", "34", "55", "89", "♾️"]
}
```

---

#### TOPIC SAVE
**Format:** `topicSave:<text>`

**Description:** Save topic/user story (host-only)

**Example:**
```
topicSave:https://jira.example.com/browse/USER-123
```

**Behavior:**
- Extracts JIRA issue key from full URLs
- Preserves full URL as link target
- Displays only the key (e.g., `USER-123`)

**Server Broadcast:**
```json
{
  "type": "voteUpdate",
  "topicLabel": "USER-123",
  "topicUrl": "https://jira.example.com/browse/USER-123"
}
```

---

#### TOPIC CLEAR
**Format:** `topicClear`

**Description:** Clear current topic (host-only)

**Server Broadcast:**
```json
{
  "type": "voteUpdate",
  "topicLabel": null,
  "topicUrl": null
}
```

---

#### HISTORY RECORDING
**Format:** `history:<boolean>`

**Description:** Turn round-history recording on or off (host-only). Existing entries are kept. The former `topicVisible:<boolean>` message was removed; the topic panel is always visible.

**Example:**
```
history:false
```

---

#### AUTO-REVEAL
**Format:** `autoReveal:<boolean>`

**Description:** Toggle auto-reveal (host-only)

**Example:**
```
autoReveal:true
```

**Behavior:**
- When enabled, votes are automatically revealed when all eligible participants have voted
- Spectators are excluded from the count

---

#### SPECIALS (Boolean)
**Format:** `specials:<boolean>`

**Description:** Toggle specials on/off (host-only, legacy)

**Example:**
```
specials:true
```

**Notes:**
- Legacy API; prefer `specials:set:<ids>`
- Question mark (`❓`) is always available regardless

---

#### SPECIALS (Set Selection)
**Format:** `specials:set:<id1,id2,...>`

**Description:** Set selected specials by IDs (host-only)

**Example:**
```
specials:set:coffee,telescope,waiting
```

**Valid IDs:**
- `coffee` → ☕
- `speech` → 💬
- `telescope` → 🔭
- `waiting` → ⏳
- `dependency` → 🔗
- `risk` → ⚠️
- `relevance` → 🎯

**Server Broadcast:**
```json
{
  "type": "voteUpdate",
  "specials": ["❓", "☕", "🔭", "⏳"],
  "allowSpecials": true
}
```

---

#### PARTICIPATION
**Format:** `participation:<boolean>`

**Description:** Toggle spectator mode (self)

**Example:**
```
participation:false
```

**Behavior:**
- `false` = spectator (not counted in votes)
- `true` = participant (votes count)

---

#### INTENTIONAL LEAVE
**Format:** `intentionalLeave`

**Description:** Permanently end the authenticated participant's room participation

**Example:**
```
intentionalLeave
```

**Behavior:**
- Revokes the current resume proof and removes the participant exactly once
- Responds with `{"type":"exited"}` before closing when delivery succeeds
- Retried safely by the client if the acknowledgement is lost

---

#### CLOSE ROOM
**Format:** `closeRoom`

**Description:** Close room and disconnect all participants (host-only)

**Example:**
```
closeRoom
```

**Behavior:**
- Room is removed from memory
- All connections are closed
- Persistence snapshot may be saved

---

#### IDENTITY HEARTBEAT

The server sends `{"type":"identityChallenge","nonce":"<nonce>"}`. The current
owner replies `identityPong:<nonce>`. A matching response renews the 45-second
ownership lease. The nonce and ownership generation prevent stale sockets from
renewing or issuing commands.

---

### Server → Client Messages

#### IDENTITY MESSAGES

- `identityGrant`: new proof containing `roomInstanceId`, `participantId` and the
  one-time-delivered secret token; acknowledge before use.
- `identityReady`: confirms authenticated admission and `yourName`.
- `identityChallenge`: nonce for lease renewal.
- `identityError`: admission/ownership failure with a reason such as `invalid`,
  `expired`, `nameTaken`, `activeElsewhere`, `ackRequired`, `reloadRequired`,
  `pinRequired` (persistent room, missing/expired/foreign join grant, close code 4403) or
  `storeUnavailable` (persistent room could not be loaded, close code 4403).
- `navigationReleased`: confirms that the current owner's connection generation
  was released for same-tab navigation without removing the participant.
- `exited`: confirms completed intentional exit.

---

#### VOTE UPDATE
**Type:** `voteUpdate`  
**Format:** JSON object

**Description:** Complete room state update

**Example:**
```json
{
  "type": "voteUpdate",
  "you": "Alice",
  "participants": [
    {
      "name": "Alice",
      "vote": "5",
      "isHost": true,
      "spectator": false,
      "participating": true,
      "disconnected": false,
      "away": false,
      "counted": true
    },
    {
      "name": "Bob",
      "vote": null,
      "isHost": false,
      "spectator": false,
      "participating": true,
      "disconnected": false,
      "away": false
    }
  ],
  "revealed": false,
  "cards": ["1", "2", "3", "5", "8", "13"],
  "specials": ["❓", "☕"],
  "sequenceId": "fib",
  "autoRevealEnabled": false,
  "allowSpecials": true,
  "topicLabel": null,
  "topicUrl": null,
  "result": { "voted": 1, "eligible": 2, "dist": { "5": 1 } },
  "historyEnabled": true,
  "history": [],
  "average": null,
  "median": null,
  "range": null,
  "consensus": false,
  "outliers": []
}
```

**When Revealed:**
```json
{
  "type": "voteUpdate",
  "revealed": true,
  "average": 5.5,
  "median": 5,
  "range": "3-8",
  "consensus": false,
  "outliers": ["Alice", "Bob"],
  "participants": [...],
  "result": { "voted": 2, "eligible": 2, "dist": { "3": 1, "8": 1 } }
}
```

The result is fixed at the reveal. While revealed, `participants[].counted` marks the members whose vote was
counted (active and participating at that moment) and their `vote` is the counted one, even if they have since
gone inactive. `result` (voted, eligible, distribution) also covers members who left or were removed after the
reveal. Votes sent after the reveal are ignored until the next round (`reset`).

---

#### HOST CHANGED
**Type:** `hostChanged`  
**Format:** JSON object

**Description:** Host rotation event

**Example:**
```json
{
  "type": "hostChanged",
  "newHost": "Bob"
}
```

---

#### PARTICIPANT JOINED
**Type:** `participantJoined`  
**Format:** JSON object

**Description:** New participant joined room

**Example:**
```json
{
  "type": "participantJoined",
  "name": "Charlie"
}
```

---

#### PARTICIPANT LEFT
**Type:** `participantLeft`  
**Format:** JSON object

**Description:** Participant left room

**Example:**
```json
{
  "type": "participantLeft",
  "name": "Charlie"
}
```

---

#### PARTICIPANT RENAMED
**Type:** `participantRenamed`  
**Format:** JSON object

**Description:** Participant changed name

**Example:**
```json
{
  "type": "participantRenamed",
  "oldName": "Alice",
  "newName": "Alicia"
}
```

---

#### TOAST
**Type:** `toast`  
**Format:** JSON object

**Description:** Notification message

**Example:**
```json
{
  "type": "toast",
  "message": "Alice has been made host"
}
```

---

#### PONG
**Format:** `pong`

**Description:** Transport heartbeat response. This resets the client watchdog but
does not renew identity ownership; only a matching `identityPong` does that.

**Example:**
```
pong
```

---

## Data Models

### Participant Object

```typescript
interface Participant {
  name: string;              // Display name (canonical)
  vote: string | null;       // Vote value or null
  isHost: boolean;           // Host flag
  spectator: boolean;        // Spectator mode
  participating: boolean;    // Participating in estimation
  disconnected: boolean;     // Connection state
  away: boolean;             // Away flag (reserved)
}
```

---

### Room State Object

```typescript
interface RoomState {
  type: "voteUpdate";
  you: string;                      // Your name
  participants: Participant[];      // All participants
  revealed: boolean;                // Votes revealed
  cards: string[];                  // Available cards (main sequence)
  specials: string[];               // Available special cards
  sequenceId: string;               // Current sequence ID
  autoRevealEnabled: boolean;       // Auto-reveal toggle
  allowSpecials: boolean;           // Specials enabled
  topicLabel: string | null;        // Topic display text
  topicChanged: boolean;            // Topic differs from the one at the reveal (false while voting)
  topicUrl: string | null;          // Topic link URL
  historyEnabled: boolean;          // Round history recording on/off
  history: HistoryEntry[];          // Revealed rounds, oldest first (max 100); no names, no individual votes
  average: number | null;           // Average (when revealed)
  median: number | null;            // Median (when revealed)
  range: string | null;             // Range (when revealed, e.g. "3-8")
  consensus: boolean;               // At least two eligible participants, all the same number
  outliers: string[];               // Participants with outlier votes
  persistence?: PersistenceInfo;    // Only present while features.persistentRooms.enabled; see "Persistent rooms"
}

interface HistoryEntry {
  seq: number;                      // Monotonic round number (kept when an entry is overwritten)
  label: string | null;             // Topic label at reveal time (null = no topic)
  url: string | null;               // Topic link at reveal time
  avg: number | null;               // Numeric statistics (2 decimals); null without numeric votes
  median: number | null;
  min: number | null;
  max: number | null;
  dist: Record<string, number>;     // Vote value (number or special card) -> count, numbers ascending
  voted: number;                    // Eligible participants who voted
  eligible: number;                 // Active, participating participants at reveal time
  consensus: boolean;
  rounds: number;                   // Estimation rounds for this topic (same label+url, consecutive)
  at: string;                       // ISO-8601 reveal time (used by the export only)
}
```

---

### Statistics Calculation

**Average:**
- Numeric votes only
- Specials excluded (except infinity = 999)
- Spectators excluded
- Rounded to 1 decimal place

**Median:**
- Middle value of sorted numeric votes
- If even count, average of two middle values

**Range:**
- Format: `"min-max"` (e.g., `"3-13"`)
- Numeric votes only

**Consensus:**
- At least two eligible participants, all voted the same number
- An abstention (no vote), a special card, `❓` or `∞` means no consensus
- Spectators and disconnected participants excluded

**Outliers:**
- Votes > 1.5× away from average
- Names of participants with outlier votes

---

## Error Handling

### HTTP Errors

#### 404 Not Found
**Scenario:** Invalid endpoint or room not found

**Response:**
```json
{
  "error": "Not Found",
  "message": "Room 'xyz' does not exist",
  "status": 404
}
```

---

#### 403 Forbidden
**Scenario:** Unauthorized action (e.g., non-host tries host-only command)

**Behavior:** WebSocket message is ignored silently

---

#### 500 Internal Server Error
**Scenario:** Unexpected server error

**Response:**
```json
{
  "error": "Internal Server Error",
  "message": "An unexpected error occurred",
  "status": 500
}
```

---

### WebSocket Errors

#### Connection Refused
**Scenario:** Invalid origin or server unavailable

**Client Behavior:**
- Exponential backoff reconnection (800ms → 12s)
- User notified via UI toast

---

#### Stale Connection
**Scenario:** No messages received for 20+ seconds

**Client Behavior:**
- Watchdog triggers reconnection
- Automatic resync on reconnect

---

#### Name Conflict
**Scenario:** Requested name is already taken

**Server Response:**
```json
{"type":"identityError","reason":"nameTaken"}
```

**Notes:**
- HTTP name checks and suggestions are advisory
- WebSocket admission performs the final atomic uniqueness check
- A name match never restores an existing identity

---

## Rate Limiting

Currently **not implemented**.

Potential future enhancements:
- Vote throttling (max 1/second per participant)
- Message rate limits (10/second per connection)

---

## CORS & Security

### WebSocket Origins

**Configured in:** `application.properties`

```properties
app.websocket.allowed-origins=http://localhost:*,http://127.0.0.1:*,https://planning-poker.at
```

**Enforcement:** Origin header checked on WebSocket upgrade request

---

### HTTPS/WSS

**Production:** HTTPS/WSS and TLS are served by Koyeb for `planning-poker.at`; Cloudflare is DNS-only
**Local Dev:** Plain HTTP/WS acceptable

---

## Versioning

**Current Version:** Implicit v1 (no versioning in URLs)

**Breaking Changes:** Not anticipated; backward compatibility maintained

---

## Client Libraries

### JavaScript (Browser)

**Included in:** `/js/room.js`

**Usage:**
```javascript
// Connect
const ws = new WebSocket('ws://localhost:8080/gameSocket');

// Request a new identity. Persist identityGrant securely, then send identityAck.
ws.send(JSON.stringify({ version: 2, type: 'newJoin', roomCode: 'K7M2P', participantName: 'Alice' }));

// Vote
ws.send('vote:Alice:5');

// Listen for updates
ws.onmessage = (event) => {
  const data = event.data;
  if (data.startsWith('voteUpdate:')) {
    const json = data.substring('voteUpdate:'.length);
    const state = JSON.parse(json);
    console.log(state);
  }
};
```

---

### Other Languages

**No official SDKs** provided. Protocol is simple enough to implement directly.

**Example (Python):**
```python
import websocket
import json

ws = websocket.create_connection("ws://localhost:8080/gameSocket")
ws.send(json.dumps({"version": 2, "type": "newJoin", "roomCode": "K7M2P", "participantName": "PythonBot"}))

while True:
    msg = ws.recv()
    # A real client must persist identityGrant, send identityAck, answer every
    # identityChallenge and protect the secret token from logs and URLs.
    if msg.startswith("voteUpdate:"):
        state = json.loads(msg[len("voteUpdate:"):])
        print(state)
```

---

## Postman Collection

Not currently available. Consider creating one for API testing.

---

## References

- [ARCHITECTURE.md](ARCHITECTURE.md) - System architecture
- [BRIEFING.md](BRIEFING.md) - Project overview
- [E2E-TESTING.md](E2E-TESTING.md) - Testing guide
