# API Reference

Complete reference for all HTTP and WebSocket APIs in RBS' Planning Poker.

---

## Table of Contents

1. [HTTP REST API](#http-rest-api)
2. [WebSocket Protocol](#websocket-protocol)
3. [Data Models](#data-models)
4. [Error Handling](#error-handling)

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
GET /room?roomCode=demo&participantName=Alice
```

---

#### GET `/invite`
**Description:** Join/Create room form  
**Controller:** Likely `RoomsController` or similar  
**Response:** HTML form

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

#### GET `/api/rooms/{roomCode}/check`
**Description:** Check if room exists  
**Controller:** `RoomCheckController.checkRoom()`  
**Path Parameters:**
- `roomCode`: Room identifier

**Response:**
```json
{
  "exists": true
}
```
**Status Code:** `200 OK`

---

#### GET `/api/rooms/{roomCode}/names/{name}/available`
**Description:** Check if name is available in room  
**Controller:** `RoomNameCheckController.checkName()`  
**Path Parameters:**
- `roomCode`: Room identifier
- `name`: Desired participant name

**Response:**
```json
{
  "available": true
}
```
**Status Code:** `200 OK`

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
  roomCode: 'demo',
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
{"version":2,"type":"newJoin","roomCode":"demo","participantName":"Alice"}
```

**Resume:**
```json
{"version":2,"type":"resume","roomCode":"demo","roomInstanceId":"<uuid>","participantId":"<uuid>","token":"<secret>"}
```

Names are display labels, not identity keys. The server issues participant identity
and authenticates every resume. Legacy `join:<room>:<cid>:<name>` admission is not
supported and no client-generated CID is accepted as authentication.

After `identityGrant`, the client sends plain text `identityAck`. A grant expires
if it is not acknowledged within 30 seconds. Room commands are accepted only after
`identityReady` and only from the current connection owner.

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

**Description:** Reset voting round (host-only)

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
  `expired`, `nameTaken`, `activeElsewhere`, `ackRequired` or `reloadRequired`.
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
  topicUrl: string | null;          // Topic link URL
  historyEnabled: boolean;          // Round history recording on/off
  history: HistoryEntry[];          // Revealed rounds, oldest first (max 100); no names, no individual votes
  average: number | null;           // Average (when revealed)
  median: number | null;            // Median (when revealed)
  range: string | null;             // Range (when revealed, e.g. "3-8")
  consensus: boolean;               // At least two eligible participants, all the same number
  outliers: string[];               // Participants with outlier votes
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
ws.send(JSON.stringify({ version: 2, type: 'newJoin', roomCode: 'demo', participantName: 'Alice' }));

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
ws.send(json.dumps({"version": 2, "type": "newJoin", "roomCode": "demo", "participantName": "PythonBot"}))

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
