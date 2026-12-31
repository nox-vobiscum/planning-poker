# Architecture Overview

This document provides a comprehensive overview of the RBS' Planning Poker system architecture, component structure, and key design decisions.

---

## System Overview

**RBS' Planning Poker** is a lightweight, real-time planning poker application built for agile teams. It provides:
- Real-time voting and collaboration via WebSockets
- Server-rendered HTML with vanilla JavaScript (no heavy frameworks)
- Optional persistent rooms (PIN-protected, stored as JSON files on FTPS)
- Minimal footprint and high performance

**Production URL:** https://planning-poker.at/

---

## Technology Stack

### Backend
- **Runtime:** Java 25 (OpenJDK)
- **Framework:** Spring Boot 4.1.1
- **WebSockets:** Spring WebSocket (STOMP-free, custom protocol)
- **Templating:** Thymeleaf
- **Build Tool:** Maven 3.x
- **Password Security:** BCrypt (via Spring Security Crypto)

### Frontend
- **Language:** Vanilla JavaScript (ES6+)
- **Styling:** CSS (centralized in `styles.css`)
- **Templating:** Server-rendered Thymeleaf templates
- **No frameworks:** React/Vue/Angular not used

#### UI ownership and composition

- `fragments/app-header.html` owns the shared semantic header, branding,
  desktop preference controls and the single menu trigger.
- `ui-preferences.js` (`window.PPUI`) is the sole owner of language and
  theme state. `header-controls.js` and `menu.js` consume
  that state as view adapters and do not create competing defaults or writers.
- `menu.js` exclusively owns transient menu state and lifecycle: open/close,
  backdrop, Escape, focus entry/trap/return, scroll locking and ARIA visibility.
  `menuOpen` is not a persisted UI preference.
- `storage.js` provides safe access to the established browser keys. It does not
  own room/game state or a second preference store.
- `room.js` retains room rendering, permissions and WebSocket integration. UI
  preferences never send room commands or assume game-state ownership.

The page order is shared head, app header, one menu overlay, page main content
and footer. The header remains in normal document flow; only the menu overlay is
fixed. Desktop is wider than 768px; mobile is 768px or below. Both breakpoints
use the same live controls and state, without cloned game controls or duplicate
IDs.

Script order remains storage/pre-paint preference setup, identity bootstrap, menu,
specials bridge, header adapter and the page-specific room connector. Presentation
changes must preserve room creation/join/invite, authenticated identity, participant lifecycle,
host/permissions, voting/reveal/reset, sequences/special cards, spectator/topic
behavior, WebSocket payloads and persistence contracts.

### Testing
- **Unit Tests:** JUnit 6, Mockito
- **E2E Tests:** Playwright (TypeScript)
- **CI:** GitHub Actions (`CI` and Playwright E2E workflows)

### Infrastructure
- **Domain registrar:** ALL-INKL
- **Authoritative DNS:** Cloudflare Free
  - DNS-only mode; Cloudflare proxy/CDN is disabled
  - Apex CNAME flattening allows `planning-poker.at` to point to Koyeb
- **Hosting:** Koyeb (PaaS)
- **TLS:** Managed by Koyeb for `planning-poker.at`
- **Persistence:** FTPS (ALL-INKL web space, Germany)
- **Container:** Docker (multi-stage build)

---

## Architecture Diagram

```
┌─────────────────────────────────────────────────────────────┐
│                         USERS                               │
│                      (Browsers)                             │
└────────────┬────────────────────────────┬───────────────────┘
             │                            │
             │ HTTP/HTTPS                 │ WebSocket (WSS)
             │                            │
             ▼                            ▼
┌────────────────────────────────────────────────────────────┐
│                 CLOUDFLARE AUTHORITATIVE DNS              │
│            (DNS only; not in the HTTP/WSS path)            │
└────────────┬────────────────────────────┬──────────────────┘
             │                            │
             ▼                            ▼
┌──────────────────────────────────────────────────────────────┐
│                      KOYEB (Cloud Host)                      │
│  ┌────────────────────────────────────────────────────────┐ │
│  │           SPRING BOOT APPLICATION                      │ │
│  │                                                        │ │
│  │  ┌──────────────┐      ┌──────────────┐             │ │
│  │  │  Controllers │◄─────┤  Thymeleaf   │             │ │
│  │  │  (REST/HTTP) │      │  Templates   │             │ │
│  │  └──────┬───────┘      └──────────────┘             │ │
│  │         │                                            │ │
│  │         ▼                                            │ │
│  │  ┌─────────────────────────────────────────┐        │ │
│  │  │          GameService                    │        │ │
│  │  │  (Core Business Logic)                  │        │ │
│  │  │  - Room Management                      │        │ │
│  │  │  - Voting State                         │        │ │
│  │  │  - Host Rotation                        │        │ │
│  │  │  - Participant Tracking                 │        │ │
│  │  └────────┬────────────────────────────────┘        │ │
│  │           │                                          │ │
│  │  ┌────────▼───────────┐    ┌──────────────┐        │ │
│  │  │IdentityWebSocketHandler│◄─┤ WebSocket    │        │ │
│  │  │ (Auth + WS Protocol)  │  │ Config       │        │ │
│  │  └────────┬────────────┘    └──────────────┘        │ │
│  │           │                                          │ │
│  │           ▼                                          │ │
│  │  ┌─────────────────────┐                            │ │
│  │  │ PersistentRoomService│                           │ │
│  │  │ (PIN, debounced saves)│                          │ │
│  │  └────────┬────────────┘                            │ │
│  │           │                                          │ │
│  │           ▼                                          │ │
│  │  ┌─────────────────────────────┐                    │ │
│  │  │  RoomStore                  │                    │ │
│  │  │  - FTPS files (mode=ftps)   │                    │ │
│  │  │  - in memory (mode=memory)  │                    │ │
│  │  └────────┬────────────────────┘                    │ │
│  └───────────┼────────────────────────────────────────┐│ │
│              │                                         ││ │
└──────────────┼─────────────────────────────────────────┘│ │
               │                                          │ │
               ▼                                          │ │
     ┌──────────────────────┐                            │ │
     │   FTPS File Storage  │                            │ │
     │  (ALL-INKL)          │                            │ │
     │  - Room Snapshots    │                            │ │
     └──────────────────────┘                            │ │
                                                          │ │
```

### DNS and Domain Architecture

`planning-poker.at` is registered with ALL-INKL, while authoritative DNS
is delegated to Cloudflare.

Cloudflare is used in DNS-only mode. Its HTTP proxy, CDN, caching and WAF
are not part of the application request path.

The zone apex `planning-poker.at` uses Cloudflare CNAME flattening to
resolve to the Koyeb custom-domain target. Koyeb serves the application
directly and manages the TLS certificate.

This separation provides:

- **ALL-INKL:** domain registration and web space for persistent rooms
- **Cloudflare:** authoritative DNS and apex CNAME flattening
- **Koyeb:** application hosting, HTTPS/WSS and TLS

---

## Component Structure

### 1. Backend Components

#### 1.1 Model Layer (`com.example.planningpoker.model`)
- **Room**: Core domain model representing a poker room
  - Participants (linked map for stable order)
  - Voting state (revealed, auto-reveal)
  - Sequence/deck configuration
  - Topic (label, URL; always visible)
  - Round history (in memory only, see decision 5b)
  - Specials configuration
  
- **Participant**: Individual user in a room
  - Name (canonical, unique per room)
  - Vote
  - Host status
  - Spectator mode
  - Disconnection state

- **CardSequences**: Static utility for managing voting sequences
  - Fibonacci (standard, enhanced)
  - T-shirt sizes
  - Powers of 2
  - Custom sequences

#### 1.2 Service Layer

##### GameService
**Location:** `com.example.planningpoker.service.GameService`

Central orchestrator for all game logic:
- Room lifecycle (create, close)
- Participant management (join, leave, rename, kick)
- Participant UUID mapping and proof-authorized command dispatch
- Voting operations (vote, reveal, reset)
- Host rotation (automatic on disconnect)
- Topic management
- Auto-reveal logic
- Spectator mode
- WebSocket session tracking
- Grace period handling for disconnects

**Concurrency:** Synchronizes on Room objects to ensure thread safety.

##### PersistentRoomService
**Location:** `com.example.planningpoker.persistence.PersistentRoomService`

Persistent rooms (see "Persistent rooms" below). Reached from the game only through the small
`PersistenceHook` interface, which exists as a bean only when `features.persistentRooms.enabled=true`.

##### RoomManager
**Location:** `com.example.planningpoker.service.RoomManager`

Manages room registry and lifecycle operations.

#### 1.3 Controller Layer

##### HTTP Controllers
- **HomeController**: Landing page (`/`)
- **GameController**: Room page rendering (`/room`)
- **HealthController**: Health check endpoint (`/healthz`)
- **SequencesController**: Available card sequences
- **LocaleController**: Internationalization
- **I18nController**: Dynamic message loading

##### WebSocket Handler
**IdentityWebSocketHandler**: Sole registered custom WebSocket protocol handler
- Versioned new-join and proof-based resume handshake
- Grant acknowledgement, connection ownership and challenge/response lease renewal
- Generation fencing for late messages and disconnect callbacks
- Vote messages
- Host-only commands (reveal, reset, sequence, topic, specials)
- Heartbeat (ping/pong)
- Graceful disconnect handling

#### 1.4 Persistence Layer

Persistent rooms are optional (`features.persistentRooms.enabled`, default off). The storage is a port,
`persistence.RoomStore` (load / save / delete / list), selected by `app.storage.mode`:

1. **ftps** (`FileRoomStore` on `FtpsFileStorage`): one JSON file per room on the FTPS space, written atomically.
2. **memory** (`InMemoryRoomStore`): volatile, for tests and the e2e profile.
3. **none**: no store; enabling the feature then fails at startup.

Without the feature flag no persistence bean exists and the game behaves exactly as before.

#### 1.5 Configuration

**Key Configuration Classes:**
- `FeaturesProperties`: Feature flags
- `AppStorageProperties`: FTPS configuration
- `WebSocketConfig`: WebSocket endpoint mapping
- `PersistenceConfig`: Conditional bean registration
- `LocaleConfig`: i18n setup

---

### 2. Frontend Components

#### 2.1 Pages (Thymeleaf Templates)

**Location:** `src/main/resources/templates/`

1. **index.html**: Landing page
2. **invite.html**: Join/Create room form
3. **room.html**: Main poker room interface

**Fragments:**
- `fragments/head.html`: Common `<head>` content
- `fragments/header-controls.html`: Top bar controls
- `fragments/menu.html`: Settings menu
- `fragments/kbase.html`: Knowledge base/help
- `fragments/scripts.html`: Script includes
- `fragments/footer.html`: Footer content

#### 2.2 JavaScript Modules

**Location:** `src/main/resources/static/js/`

1. **room.js** (main game logic)
   - WebSocket connection & reconnection
   - Transport watchdog plus identity challenge/response lease renewal
   - Watchdog (20s stale detection)
   - Vote rendering
   - Participant roster
   - Topic management
   - Stats calculation (average, median, range)
   - Auto-reveal handling
   - Specials palette
   
2. **menu.js**
   - Settings menu interactions
   - Sequence selection
   - Toggle switches (auto-reveal, topic, specials, hard mode)
   - Specials palette UI
   
3. **header-controls.js**
   - Top bar interactions
   - Menu open/close
   
4. **qr.js**
   - QR code generation for the share dialog, in the browser (byte mode, versions 1 to 10, up to 213 characters at level M)
   - `tests/qr-code.spec.ts` reads the codes back with an independent reader (`tests/utils/qr-reader.ts`)
   
5. **invite-name-check.js**
   - Name availability pre-check
   
6. **index-flash.js**
   - Flash message handling on home page
   
7. **specials-bridge.js**
   - Bridge between menu and room for specials

8. **dialog.js** (`PPDialog`)
   - Dialog shell of the room page (`#ppDialog`): focus trap, Escape, backdrop, inert background, focus return
   - Rendered in every room; used by `share-dialog.js` and `persistent-room.js`

9. **share-dialog.js**
   - "Share room": link, QR code, copy, `navigator.share` on touch devices. Works with the permanent-rooms flag off
   - Asks `PPRoomPin` (`persistent-room.js`, absent with the flag off) for the role and the PIN. The PIN is added only while "With PIN" is chosen, which is never remembered, and only to the link and the code

#### 2.3 Styling

**Location:** `src/main/resources/static/styles.css`

Single centralized stylesheet with:
- CSS custom properties (design tokens)
- Responsive layout
- Light, Dark and System themes
- One shared interface with theme-aware surfaces and typography
- Animation/transitions

**Design Tokens:** See [STYLE.md](STYLE.md) for details.

---

## Data Flow

### 3.1 Vote Flow

```
1. User clicks card button
   └─> room.js: send("vote:<name>:<value>")

2. Server: IdentityWebSocketHandler validates connection ownership and delegates
   └─> GameService.setVote(roomCode, participantUuid, value)
       └─> Updates Room model
       └─> PersistenceHook.onChange() (only persistent rooms; writes only on durable changes)
       └─> Broadcasts "voteUpdate" to all sessions

3. All clients receive "voteUpdate"
   └─> room.js: applyVoteUpdate()
       └─> Renders updated participant list
       └─> Calculates stats (if revealed)
       └─> Auto-reveal check (if enabled)
```

### 3.2 Host Rotation Flow

```
1. Host disconnects unexpectedly
   └─> IdentityWebSocketHandler releases the exact ownership generation
       └─> GameService schedules grace period (5s)

2. Grace period expires
   └─> GameService.handleGracedDisconnect()
       └─> Checks if still disconnected
       └─> Selects new host (next participant)
       └─> Broadcasts "hostChanged" event
       └─> Broadcasts "voteUpdate" with new host flag
```

### 3.3 Persistence Flow

```
1. Mutation occurs (vote, topic change, settings, reveal, join ...)
   └─> GameService calls snapshot(room, actor) -> PersistenceHook.onChange(room)

2. PersistentRoomService.update()
   └─> Captures settings + history under the room monitor, folds attendance into the session log
   └─> Compares with the last saved content: a vote or presence change alone changes nothing

3. Durable change (settings, history, session start/end, throttled lastUsedAt)
   └─> marks the room dirty, status "saving", schedules ONE write after the debounce (2 s)

4. Write (io thread, per-room lock)
   └─> RoomStore.save(StoredRoom) -> FileRoomStore -> FileStorage.writeAtomically
   └─> success: status "saved"; failure: status "error", retry with backoff (5 s ... 5 min)
```

See "Persistent rooms" for the whole lifecycle.

---

## WebSocket Protocol

### Connection

**Endpoint:** `ws(s)://host/gameSocket`

**Handshake:**
```text
Client -> Server: {"version":2,"type":"newJoin","roomCode":"...","participantName":"..."}
Server -> Client: identityGrant (room-instance UUID, participant UUID, secret token)
Client -> Server: identityAck
Server -> Client: identityReady, identityChallenge, initial voteUpdate

Client -> Server on rejoin: {"version":2,"type":"resume", roomCode + complete proof}
Server -> Client: identityReady, identityChallenge, initial voteUpdate
```

The token is delivered to the browser but only its SHA-256 hash is retained in the
room registry. Commands are authorized by the server-side ownership handle, never
by participant name or a client-supplied identifier. Proofs are bound to one room
instance, so a recreated room with the same code cannot accept an old proof.

### Messages (Client → Server)

| Message Pattern | Auth | Description |
|----------------|------|-------------|
| version-2 `newJoin` JSON | - | Request a new server-issued participant identity |
| version-2 `resume` JSON | Proof | Resume an existing participant identity |
| `identityAck` | Pending grant | Confirm durable receipt before participant activation |
| `identityPong:<nonce>` | Owner | Renew the current connection lease |
| `ping` | Owner | Transport watchdog ping; does not renew ownership |
| `releaseForNavigation` | Owner | Release the current ownership generation for same-tab navigation while retaining identity and room state |
| `rename:<newName>` | Self | Rename current participant |
| `vote:<name>:<value>` | Self | Cast a vote |
| `revealCards` | Host | Reveal all votes |
| `resetRoom` | Host | Start the next round, keep the topic (ignored unless a result is shown) |
| `resetRoomClearTopic` | Host | Start the next round and clear topic label and link (a topic changed since the reveal is kept; ignored unless a result is shown) |
| `sequence:<seqId>` | Host | Change card sequence |
| `topicSave:<text>` | Host | Save topic (auto-extracts JIRA links) |
| `topicClear` | Host | Clear topic |
| `history:<bool>` | Host | Turn round-history recording on/off |
| `autoReveal:<bool>` | Host | Toggle auto-reveal |
| `specials:<bool>` | Host | Toggle specials (legacy) |
| `specials:set:<ids>` | Host | Set specials by IDs (e.g., `coffee,telescope`) |
| `participation:<bool>` | Self | Toggle spectator mode |
| `intentionalLeave` | Self | Revoke proof and remove the participant explicitly |
| `closeRoom` | Host | Close room |

### Messages (Server → Client)

| Message Type | Payload | Description |
|-------------|---------|-------------|
| `identityGrant` | `{ roomInstanceId, participantId, token }` | Issues a new resume proof |
| `identityReady` | `{ yourName }` | Confirms authenticated admission |
| `identityChallenge` | `{ nonce }` | Challenges the current owner to renew its lease |
| `identityError` | `{ reason }` | Refuses invalid, expired, conflicting or incomplete admission |
| `navigationReleased` | - | Confirms authenticated ownership release for same-tab navigation |
| `exited` | - | Confirms explicit participant removal |
| `pong` | - | Transport watchdog response; does not renew ownership |
| `voteUpdate` | Full state object | Room state update |
| `hostChanged` | `{ newHost }` | Host rotation event |
| `participantJoined` | `{ name }` | New participant |
| `participantLeft` | `{ name }` | Participant left |
| `participantRenamed` | `{ oldName, newName }` | Rename event |
| `toast` | `{ message }` | Toast notification |

### voteUpdate Payload Structure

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
      "away": false
    }
  ],
  "revealed": false,
  "cards": ["1", "2", "3", "5", "8", "13"],
  "specials": ["❓", "☕"],
  "sequenceId": "fib",
  "autoRevealEnabled": false,
  "allowSpecials": true,
  "topicLabel": "USER-123",
  "topicUrl": "https://jira.example.com/browse/USER-123",
  "historyEnabled": true,
  "history": [],
  "average": null,
  "median": null,
  "range": null,
  "consensus": false,
  "outliers": []
}
```

---

## Persistent rooms

**Flag-independent changes.** The feature flag only switches the persistence itself. These changes shipped together
with it but are active in every configuration: the host watchdog (`GameService.ensureHostRoles`, also skips candidates
without a live connection), the removal of the `/api/rooms` CRUD endpoints, and the mobile card-dock layout. Everything
else described in this section (API, UI elements, room-state field, limiter, storage) is inactive with the flag off, and
the e2e suite is run in both modes (see E2E-TESTING.md).

Approved by the Product Owner on 2026-12-26. The REST
contract for clients is in [API.md](API.md), section "Persistent rooms". Everything below is inactive while
`features.persistentRooms.enabled=false` (default): the API answers `404 FEATURE_DISABLED` and the room state has no
`persistence` field.

### What a persistent room is

A normal ("quick") room is deleted when the host closes it, 48 hours after somebody was last connected, or on a restart. A persistent room keeps its code, settings
(deck, specials, auto-reveal, "remember history"), the round history (up to 100 entries, exactly what the live room
holds) and a list of meetings (sessions). It is protected by a 6-digit PIN. The host decides whether a room becomes
persistent: either "make this room permanent" inside a live room, or "create permanent room" on the landing page
(an empty live room that is joined with the PIN). History collected before the switch is carried over.

Never stored: individual votes, participants, tokens, the host role. Names appear only as attendance in the session list.

### Components (`com.example.planningpoker.persistence`)

| Class | Role |
|-------|------|
| `PersistentRoomService` | Orchestrates everything: index of stored codes, create/promote/join/PIN/recovery/delete/export, load ("wake"), debounced writes, status, retention sweep, eviction. Implements `PersistenceHook` and `PersistentRooms`. |
| `PersistenceHook` | The only seam the game uses (`onChange`, `onJoin`, `onRename`, `onClosed`, `roomState`, `gateNewJoin`). Absent when the feature is off. |
| `StoredRoom` | Versioned JSON schema (`schemaVersion`, `version`) with `Settings`, `HistoryItem`, `Session`. |
| `RoomStore` | Storage port: `load`, `save`, `delete`, `list`. |
| `FileRoomStore` | RoomStore over `storage.FileStorage`: `<code>.json`, atomic write, `.bak` fallback on read. |
| `storage.AtomicWrite` | The crash-safe replace sequence (tmp file, keep `.bak`, rename), independent of the FTP client. `FtpsFileStorage.writeAtomically` runs it over one connection. |
| `InMemoryRoomStore` | Volatile store (tests, e2e profile) with a failure switch. |
| `PinPolicy`, `RecoveryCodes` | PIN format and weak-PIN denylist; recovery code generation (20 characters = 100 bits, unambiguous base32). |
| `security.PasswordHasher` | BCrypt over `HMAC-SHA256(pepper, secret)`. |
| `AttemptLimiter` | In-memory limiter per room and per IP, exponential backoff, injectable clock. |
| `SessionTracker` | Attendance log: start, end after idle, cap of 200, name purge. Pure logic. |
| `web.PersistentRoomsController` | REST API; `DisabledPersistentRoomsController` answers 404 when the flag is off. |

### Room IDs and room names

- The server generates every room ID: 5 random characters from an alphabet of 32 without the look-alikes `I`, `O`, `0`, `1`
  (about 33.5 million). Generated IDs have no vowels, never three letters in a row, always letters and digits, and none of
  `88`, `SS`, `HH`, so that they do not read like words (about 7.2 million remain). In code, URLs and storage keys it is still called `roomCode`. Rooms cannot be created by guessing or
  typing a name; opening an unknown but valid ID over the WebSocket creates an unnamed quick room, so that everybody can come
  back into the same room after a restart.
- The room name is free text (up to 40 characters, invisible characters removed, `RoomNames.clean`), optional, not unique,
  and only a label. The host changes it in the menu. For permanent rooms it is stored in the room settings and never shown
  before the PIN was checked.

### Lifecycle

1. **Index.** At startup (asynchronously, retried every 30 s) the store is listed; every stored code is known. The file
   is called `<room ID>.json`; files with other names are ignored.
   `app.persistence.max-rooms` (default 500) limits the number.
2. **Create / promote.** The PIN is validated (format, weak list), hashed with the pepper, a recovery code is generated
   (always, shown once in the response, only its hash is stored). The first file is written synchronously; a store
   failure refuses the operation (`STORE_UNAVAILABLE`) instead of promising persistence it cannot deliver.
3. **Join (wake).** `POST .../join` verifies the PIN (loading the file first; the client sees `loading` if that
   takes longer than `app.persistence.load-timeout-ms`), then materializes the live room (settings and history from
   the file) and returns a short-lived *join grant*. The WebSocket `newJoin` must carry that grant: the admission
   gate (`IdentityWebSocketHandler.admit` -> `PersistenceHook.gateNewJoin`) rejects a persistent code without a valid
   grant with `identityError: pinRequired` (close code 4403). Quick codes pass unchanged; there are no shadow rooms
   (a quick room cannot be created under a persistent code, ignoring case). `resume` needs no grant: the identity proof
   is the admission.
4. **Live.** `GameService.snapshot` -> `onChange`. The service tracks content (settings, history, sessions) and
   writes only when it changes durably. The host's existing "close room" action ends the meeting and keeps the room
   (final write, then the live room is released). An idle live room (meeting ended after
   `session-idle-minutes`, nobody present, 10 minutes since waking) is evicted by the minute tick the same way.
5. **Retention.** A room is deleted `retention-days` (180) after its last use. Use = a successful PIN check (the
   file's `lastUsedAt`, written throttled to at most once per hour besides other writes, and at close). Failed
   attempts do not count. There is no warning on entering (a visit renews the period anyway). Enforced lazily when a
   room is loaded and by a nightly sweep (`app.persistence.sweep-time`, UTC), which also removes participant names
   from sessions older than 12 months. Live rooms are never swept.
6. **Delete / PIN change / new recovery code / hand-over** need the recovery code (rate limited like the PIN).
   Handing a room over = issuing a new recovery code and giving it to the new manager. The recovery code never grants
   entry. Export of the room file is allowed for the live host without it.

### Sessions (attendance)

A session starts with the first join into a room without an open session and ends after about 30 minutes without
activity or when the live room closes. The file stores per session: start, duration, number of rounds, number of
participants and their names, nothing else; names are never linked to rounds or votes. At most the last 200 sessions
are kept. The open session is written like the rest, so a crash loses at most the last debounce window. The room state
carries `persistence.attendanceRecorded = true` so every client can show the notice.

### Storage and failure behaviour

- File: `<baseDir>/<code>.json` (+ `.bak`, transient `.tmp`). Writing: store `.tmp`, move the old file to `.bak`, rename
  `.tmp` into place, all on one FTP connection. Before anything old is touched the `.tmp` is read back and compared;
  every FTP reply is evaluated (only 550 means "not found", anything else is an error, a failed listing is
  `STORE_UNAVAILABLE`, never an empty index); an unreadable main file is an error and not "damaged"; a damaged main file
  without a `.bak` is kept as `.bak` until the new file is in place. After a PIN change, a new recovery code or a name
  purge the old `.bak` is removed (`RoomStore.saveDroppingBackup`), so a restore cannot bring back old secrets or
  names. Order: write the new main file atomically (the last readable version, main file or `.bak`, is never touched
  before the new file is stored and read back, so a failure up to there returns an error, keeps the old state, and the
  room still loads). The commit point is the successful rename of the verified temporary file into place: from then on
  a restart loads the new state, so the method reports success whatever happens next (a recovery-code rotation must
  never answer "failed" while the new code already counts). Afterwards the main file is read back and, only if that
  confirms the new bytes, the `.bak` is removed; if the read-back fails or differs, or the removal fails, the `.bak`
  simply stays. Such a leftover is only read if the main file is lost and is replaced by the next write
  (accepted residual risk). A 550 reply is only taken as "not found" after a fresh directory listing confirms it
  (550 can also mean "permission denied"); a damaged main file is only discarded when the `.bak` parses, otherwise it
  becomes the `.bak`. Ordinary writes keep the rotation. Reading falls back to `.bak` when the main file is missing or
  unreadable; a damaged file without a usable backup is an error, never "room does not exist". Files from a newer
  `schemaVersion` are refused instead of being overwritten.
- Races: the WebSocket join gate classifies a code three times: `gateNewJoin`, then `recheckNewJoin` when the identity is
  issued and again at `identityAck` (activation), both under the room monitor. `promote` publishes the persistent entry
  under that same monitor, so every join sees one state. A promoted room keeps the people who were already in it.
  Management requests (PIN change, new recovery code, delete) re-check under `Entry.io` that the entry is still the
  registered one and that the recovery code they verified is still valid, so a waiting request cannot act on a
  rotated credential, resurrect a deleted room or delete a room re-created under the same code. A success clears only
  completed failures in the limiter, never attempts that are still being checked. Accepted residual risk: a
  quick-room participant who joined before the promotion stays in the room (by design).
- Status per room: `saved | saving | error` in the room state. On failure the live room keeps working in memory, the
  write is retried with backoff (5 s doubling to 5 min) and the host can export the file at any time.
- Concurrency: one lock per room for I/O (`Entry.io`), a second monitor for the in-memory fields, never held during
  I/O; lock order is room monitor, then entry. A deleted room cannot be resurrected by a pending write.
- The `version` counter increases with every write. It is not used for compare-and-swap (the FTP backend has none);
  overlapping deployments are therefore still last-writer-wins (see BACKLOG).

### Security notes

PIN and recovery code are never logged; the brute-force limiter reports remaining lock seconds (PIN: 5 failures ->
1 min, doubling to 1 h; independent counters for recovery attempts). IPs are only used as in-memory limiter keys.
A per-room lock can be triggered by anyone who knows the code (denial of service for that room's PIN entry); that is
accepted for a 6-digit PIN and shown to users as a wait time.

### Frontend

Everything below renders only while `features.persistentRooms.enabled=true`: the templates read the flag
(`${@environment.getProperty('features.persistentRooms.enabled', 'false') == 'true'}`, variable `persist`) and omit the
markup and scripts otherwise, so a disabled server sends exactly the old pages.

| Piece | Role |
|-------|------|
| `templates/fragments/persistent.html` | All new markup in one place: landing tabs and permanent card, invite PIN block, shared `<template>`s (state view, recovery step, PIN prompt, make-permanent, recovery-code prompt), dialog shell, room banners, menu groups `menuInvite` and `menuPermanent`. |
| `static/js/persistent-rooms.js` | `window.PPPersist`: REST client for `/api/persistent-rooms` (join polls `202 loading`), join-grant and PIN stores, error texts, lock countdown, recovery step. Also runs the landing flow (Quick \| Permanent, open, create) and the invite page flow. Loaded on index, invite and room. |
| `static/js/persistent-room.js` | Room page only: chip (lock, status pill), banners, menu rows, dialogs (make permanent, change PIN, new recovery code, delete, PIN prompt, waking up; shell in `dialog.js`). Driven by the `persistence` object of each `voteUpdate`. |
| `room.js` (small hooks) | Adds `joinGrant` to `newJoin`, turns `identityError` `pinRequired` / `storeUnavailable` into the DOM event `pp:join-blocked`, dispatches `pp:room-state` after each `voteUpdate`, and exposes the narrow `window.PPRoom` bridge (`code`, `isHost`, `credential`, `toast`, `reconnect`). |

Data handling:

- The PIN is only ever sent in POST bodies. An invite link with PIN carries it in the URL **fragment** (`#pin=123456`);
  the invite page reads it once and removes it with `history.replaceState`, so it reaches neither the server nor the history.
- After a successful `join` the client keeps the **join grant** (not the PIN) in `sessionStorage` (`pp-join-grant:<code>`,
  about 5 minutes). The landing/invite page leaves it, `room.js` sends it in `newJoin`. A room that was closed and woken
  again has new identities; the proof then fails with `invalid`, the invite page opens and joins again with a remembered PIN.
- "Remember on this device" stores the PIN in `localStorage` (`pp-pin:<code>`), opt-in per join and removable
  (a wrong remembered PIN is dropped). The PIN of a room created or promoted in this tab is kept in `sessionStorage`
  (`pp-pin-session:<code>`) so the host can share the link with PIN without typing it again.
- The recovery code is shown once. Until the host ticks "I saved it" it sits in `sessionStorage`
  (`pp-recovery-pending:<code>`): the menu then shows "Save your recovery code" and keeps Change PIN, New recovery code and
  Delete disabled. Export needs no recovery code and stays open. Closing the tab with a pending code loses it.
- No page uses analytics or contacts another provider (`tests/analytics.spec.ts`); the privacy page promises this.

Phones (up to 600 px): `#roomChip` in the header replaces the `.main-info` bar (with its share button) and the menu
shows the **Invite** group (`#ppMenuInvite`, independent of the feature flag, wired in `share-dialog.js`) at the top with one entry, "Share room …". It
opens the share dialog, where the host of a permanent room can choose "With PIN" (asks for the PIN once when this browser does not know it). Desktop keeps the button; the group is hidden
there. To move the group, move the one `th:replace` line for `menuInvite` in `fragments/menu.html`.

---

### Information pages and data retention

- `/about`, `/faq`, `/imprint` and `/privacy` share `templates/info.html`. The texts are plain HTML in `templates/info/<page>.html`, one fragment per language; `tests/info-pages.spec.ts` checks that both have the same structure. `info-page.js` swaps the languages without a page load.
- **The privacy page describes the code.** A change to stored data, cookies, browser storage, retention, logging, hosting or external requests needs a matching change there, in both languages.
- `room-return.js` keeps the page visited before the information pages in `sessionStorage` (`pp-info-origin`) and labels the way back.
- `GameService.sweepQuickRooms` closes quick rooms without a connection for `app.rooms.quick-retention-hours` (48). An open connection counts as activity. Persistent rooms keep their own life cycle.
- `storage.js` removes room IDs, resume proofs and the way back to a room 48 hours after the last use when a page loads. `pp-room-activity` holds the last use per room; `room.js` renews it with every heartbeat.
- Log statements must not contain names, room IDs, room names, votes or topics: the hosting provider keeps the log longer than 48 hours.
- The privacy page names Koyeb (Frankfurt) as the host and ALL-INKL (Germany) as the store of persistent rooms, including its backups of about four weeks. Moving either one changes that text.

---

### Product decisions (persistent rooms, 2026-12-26)

Recorded so that reviews and later changes have a yardstick. Rationale in brackets.

- **Who decides:** the host of a live room makes it persistent; everybody else joins with the PIN. [No accounts exist; the host role is the existing trust anchor.]
- **Retention:** at least 180 days after the last use; a successful join is a use, wrong PIN attempts are not. There is deliberately no "about to expire" notice on entering: a visit renews the period anyway, and without any contact address nobody who stopped visiting could be reached. The menu only states the rule and the date.
- **PIN:** six digits, may be part of the invite link (URL fragment only). It keeps out guessers and the curious; it is not meant to protect secrets and the FAQ says so ("a lock on the door, not a safe"). The join grant (5 minutes, bound to the room code, not to a client) is accepted on purpose to keep retries simple.
- **Recovery code:** always generated, shown once, only a peppered hash is stored. It manages the room (new PIN, new code, delete) and never grants entry. Export is a host action in the live room and needs no code.
- **What is stored:** settings, round history (max 100, no names, no votes) and a session list (start, duration, rounds, participant count, participant names). Names appear only as attendance, are visible only in the host export, are removed after 12 months, and at most 200 sessions are kept. Individual votes are never stored. All clients see a note that attendance is recorded.
- **Storage stays replaceable:** `RoomStore` plus a versioned JSON schema; FTPS is the first implementation.
- **History in quick rooms** stays available during the meeting and is deleted together with the room (hint in the history drawer).
- **Seamless UX:** one switch in the room menu, a short dialog that does not interrupt the round, a quiet status pill. On phones the copy-invite button moves from the chip into an "Invite" menu group at the top (placement to be reviewed by the owner later).
- **Rollout:** the feature is enabled in production through the environment; the repository default stays off (see DEPLOYMENT.md).
- **Still open:** a limit on permanent rooms per owner (only the global cap exists); whether to confirm recovery-code actions with a device token (P2).

## Key Design Decisions

### 1. No Database (Default)
- Rooms are ephemeral by design
- Reduces operational complexity
- FTPS persistence available as opt-in feature
- Simplifies deployments

### 2. Vanilla JavaScript (No Framework)
- Minimal client-side footprint (~50KB total)
- Fast load times
- Easy to understand and modify
- No build step for frontend code

### 3. Server-Rendered Templates
- SEO-friendly (if needed)
- Progressive enhancement
- Fast initial page load
- Simple deployment

### 4. Custom WebSocket Protocol
- No STOMP overhead
- Tailored to application needs
- Simple text-based messages
- Easy to debug

### 5. Host Rotation with Grace Periods
- Seamless host transitions
- Prevents accidental host loss on network blips
- Different grace periods for intentional vs. unexpected disconnects

### 5a. Result fixed at the reveal

Decided with the Product Owner (2026-12): the result computed at the moment of "Reveal" is final for that round.

- `Room.setCardsRevealed(true)` stores `frozenResult` (participant uid → name + vote, `null` = no vote) for every **active,
  participating** member at that moment. The key is the stable in-room `Participant.uid`, never the name: a rename
  after the reveal keeps the entry (the name follows), and a new member re-using a name of a removed member
  does not inherit its vote; `reset()` clears it. All statistics (average, median, range,
  distribution, consensus, ∞, special-card summary, voted x / y, history entry) are computed from it.
- A member who sleeps (WebSocket drop, inactive after the grace period), closes the browser, leaves or is
  removed after the reveal stays in the result of that round (but disappears from the participant list). In the next round only members who are active
  then count.
- Members who were inactive, spectating or absent at the reveal are not part of the result.
- Votes (and spectator-independent late joiners' votes) sent after the reveal are ignored server-side until
  the next round starts; `GameService.setVote` only refreshes the sender's presence.
- The state payload is built under the room monitor and reads the frozen snapshot once, so `votesRevealed`,
  per-participant `counted`/`vote` and `result` are always consistent. `currentHistorySeq` names the history
  entry written by this reveal (0 otherwise); the client marks only that entry as "live" until reset.
- The state payload carries `participants[].counted`, the frozen `vote` and a `result` summary (see API.md).

### 5b. Round history (in memory, export instead of persistence)

Decided with the Product Owner (concept round "History", 2026-12):

- `Room` keeps a list of `HistoryEntry` results (max 100, oldest dropped). It is part of the
  broadcast state so late joiners see it. In a quick room it is not stored, so closing the room, a
  restart or a deployment clears it; in a persistent room the same list is written to the room file
  (see "Persistent rooms").
- An entry is written when cards are revealed (manual reveal, auto-reveal, enabling auto-reveal) and
  holds topic, link, average, median, range, distribution, voted/eligible, consensus and the number of
  estimation rounds. No names and no individual votes are ever stored.
- If the previous entry has an identical, non-empty topic label and link, it is overwritten and its round
  counter incremented. Any change of topic text or link, or an empty topic, creates a new entry. No further
  duplicate detection (no business-critical decision depends on it).
- The entry is written once at the reveal and is not recalculated afterwards; the entry of the current round is marked "live" until the next round starts.
- "Remember history" (host, default on) replaces the former topic visibility switch; when off nothing is
  recorded and existing entries stay. The legacy `topicVisible` stored setting is ignored.
- Export is client-side and host-only: CSV (semicolon, UTF-8 BOM, decimal separator by UI language,
  formula-injection guard) or JSON, including the reveal timestamp.

### 5a. Server-issued participant identity

- One `RoomIdentityRegistry` belongs to each live Room and shares its monitor.
- A participant UUID, room-instance UUID and 256-bit token form the resume proof.
- Only the token hash is stored server-side; ownership is limited to one live
  connection generation with a 45-second challenge-renewed lease.
- Refresh, Back and reconnect preserve participant state through the proof. Names
  remain labels and cannot authenticate or reclaim transferred host rights.
- Proofs and ownership are live instance state. Room files persist settings, history and attendance,
  never credentials; restart/deployment requires deliberate re-entry (a persistent room is woken with its PIN).

#### Host watchdog

- The regular path hands the host role over when a connection closes or its lease expires
  (`scheduleDisconnect`, 5 s grace for unexpected, 2 s for intentional leaves).
- `GameService.ensureHostRoles()` is the safety net behind it: a fixed-delay task on the presence scheduler
  (every `app.presence.host-watchdog.interval-ms`, default 10 s; a value of 0 or less disables it) checks each live
  room. The grace (`app.presence.host-watchdog.grace-ms`, default 15 s, never below the regular 5 s grace) applies
  in two situations:
  1. The host is inactive: it has been inactive for at least the grace, measured from `Participant.inactiveSince`
     (kept across a rename), or the room has no host.
  2. The host is still flagged active but its server-issued identity has had no live connection owner for at least
     the grace (`RoomIdentityRegistry.ownerlessParticipantIds`, measured from the release or fencing of its last owner). The regular
     path never flipped it (for example a resume race), so the watchdog marks it inactive like the regular path
     and hands over in the same run. A host with a live owner is never touched.
  Participants without a registry entry (legacy or test cids) follow case 1 only.
- The role goes to an **active** participant (participating before spectators); the decision is the pure method
  `Room.hostHandoverCandidate(now, graceMs)`. A room without an active candidate is left alone.
- It never demotes a host that is active and connected. It skips a host whose regular transfer is still tracked in
  `pendingHostTransfers` (legacy name-based path only); the owner-based path is not tracked there but needs 5 s
  against the watchdog's 15 s, and the hand-over re-checks the host role under the room lock, so both paths are
  idempotent. A run never throws out of the scheduled task (failures are logged per room, everything else at error
  level). The e2e profile shortens interval and grace (2 s / 6 s).

### 6. Debounced Writes (persistent rooms)
- Only durable changes write (never per vote); a burst becomes one write after `app.persistence.debounce-ms`
- Non-blocking: the live room never waits for storage
- Opt-in feature (`features.persistentRooms.enabled`)

### 7. Spectator Mode
- Allow observers without skewing votes
- Toggle per participant
- Preserved across reconnects

### 8. Specials System
- Host can enable/disable extra cards (coffee, question, etc.)
- Question mark always available
- Configurable palette
- Specials excluded from average calculation

---

## Security Considerations

### Persistent-room PIN and recovery code
- PIN (6 digits) and recovery code are stored only as `BCrypt(base64(HMAC-SHA256(pepper, secret)))`; the pepper
  comes from the environment (`ROOM_PW_PEPPER`), so a leaked room file alone cannot be brute-forced offline
- Brute-force limiter in memory per room and per IP; details under "Persistent rooms"
- The feature refuses to start without a pepper and a store

### WebSocket Origin Validation
- Allowed origins configured in `application.properties`
- Prevents unauthorized WebSocket connections
- Production: `https://planning-poker.at`
- Local dev: `http://localhost:*`

### No account system
- The app has no user accounts or long-lived login identities.
- Room participation is authenticated only by the server-issued resume proof.
- Knowing a room ID permits requesting a new unique participation; it does not
  permit taking over an existing participant or host role.

---

## Performance Characteristics

### Scalability
- In-memory state: O(1) room access
- Synchronized on Room objects: acceptable for team sizes (< 50 people/room)
- Broadcast to N participants: O(N) per mutation
- Single-threaded scheduler for grace periods
- Identity registries, WebSocket ownership and leases are process-local. Multiple
  application replicas require sticky routing plus shared room/identity coordination,
  neither of which is implemented. Production must use one active replica.

### Resource Usage
- ~50-100MB heap per 100 active rooms (estimate)
- Minimal CPU (event-driven)
- No database connections
- Optional FTPS connections (pooled)

### Network
- Heartbeat every 15s per connection
- State updates only on mutations
- WebSocket keeps connections alive

---

## Configuration

See [BRIEFING.md](BRIEFING.md) for detailed configuration options.

**Key Properties:**
```properties
# Feature flags
features.persistentRooms.enabled=false      # true needs app.storage.mode=ftps|memory and a pepper
app.persistence.retention-days=180
app.persistence.max-rooms=500
app.persistence.debounce-ms=2000
app.security.password.pepper=${ROOM_PW_PEPPER:}

# WebSocket
app.websocket.allowed-origins=http://localhost:*,http://127.0.0.1:*,https://planning-poker.at

# FTPS Storage
app.storage.mode=ftps
app.storage.ftps.host=ftp.noxvobiscum.at
app.storage.ftps.port=21
```

---

## Future Enhancements

See [BACKLOG.md](BACKLOG.md) for planned features.

**Highlights:**
- Room-level JIRA base URL configuration
- Enhanced statistics (standard deviation, etc.)
- Room templates
- Voting history
- Database persistence (PostgreSQL)

---

## References

- [BRIEFING.md](BRIEFING.md) - Project baseline and workflow
- [E2E-TESTING.md](E2E-TESTING.md) - Testing strategy
- [STYLE.md](STYLE.md) - UI design tokens
- [BACKLOG.md](BACKLOG.md) - Future work
