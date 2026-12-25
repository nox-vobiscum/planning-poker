# Backlog

This backlog collects future improvements and nice-to-haves. Priorities are indicative:
- **P1** high – near-term value / risk
- **P2** medium – useful, not urgent
- **P3** low – nice to have / polish

Status tags:
- ✅ Done
- 🚧 In progress
- ⏳ Planned
- 💤 Parked

---

## [P2] Remove the legacy `topicVisible` setting end to end ⏳
**Goal:** The topic panel is always visible, so the old `topicVisible` flag is dead weight. Remove it instead of carrying it as legacy.

**Scope**
- Drop `topicVisible` from `Room`, `RoomCodec`, `StoredRoom.Settings`, `RoomPersistenceService`/in-memory and stored persistence services, `RoomsController` (request and response) and the related tests.
- Keep reading old stored snapshots tolerant (unknown field ignored) so existing data does not break.
- Remove the note about the legacy field from `docs/ARCHITECTURE.md` afterwards.

**Acceptance**
- No reference to `topicVisible` remains in code, tests or docs (except the changelog entry).

---

## [P3] Fix drifting fallback texts and a missing message key ⏳
**Goal:** Static HTML fallback texts must match `messages.properties` (EN), and every `th:text` key must exist.

**Scope**
- `invite.generic` is used by `invite.html` but defined in neither `messages.properties` nor `messages_de.properties` (the room-less invite page would show a placeholder key).
- Align fallbacks with the messages in `imprint.html` (`imprint.owner.title`, `imprint.purpose.title`, `imprint.purpose.text`, `imprint.disclaimer.text`) and `about.html` (`about.what.p2`); decide per case which wording is authoritative.
- Consider a small check script (like `scripts/check-menu-toggle-events.js`) that compares fallbacks and keys.

---

## [P2] Menu: remove the redundant "Settings" title row ⏳
**Goal:** The top row of the application menu ("Settings" title with the close button) is obsolete and should go.

**Notes**
- Today `fragments/menu.html` renders `#menuTitle` and `#menuCloseButton`; the dialog is labelled by `aria-labelledby="menuTitle"` and `menu.js` and several specs use the close button.
- Before removing: keep an accessible name for the dialog (`aria-label`), keep a keyboard/touch close path (Escape, backdrop, header trigger), re-check focus handling and `scroll-padding-top`.

---

## [P3] Round history: delta payload and optional persistence ⏳
**Goal:** The history (max 100 compact entries) is sent with every room-state broadcast. If payload size becomes a problem, send it only when it changes. Persisting it is deliberately out of scope (decision: export instead; see ARCHITECTURE.md decision 5b).

---

## [P3] Round history: refresh the live entry on spectator toggle or leave ⏳
**Goal:** After a reveal, only a changed vote refreshes the last ("live") history entry. A participant switching to spectator or leaving after the reveal changes voted/eligible counts and the statistics but is not reflected until the next reveal.

---

## [P3] Topic parsing keeps only the key or the link ⏳
**Goal:** `GameService.parseTopic` reduces input containing a JIRA key to the key (the rest of the text is dropped) and keeps a link only when the whole input is a URL. "PROJ-1 Login https://…" therefore keeps neither the text nor the link. This also limits what the round history can record. Pre-existing behaviour; revisit together with the JIRA base URL item.

---

## [P3] History drawer: focus trap ⏳
**Goal:** The history drawer closes with Escape and the close button and returns focus to its opener, but does not trap focus while open. Add a focus trap (shared with the menu behaviour if practical).

---

## [P3] Phone landscape: compact voting dock ⏳
**Goal:** On a 375 px high landscape viewport the bottom voting dock (Reveal, voted hint, own vote, card row) uses about 40 % of the height. Provide a more compact variant (single row, smaller cards).

---

## [P2] Debounced room snapshotter & unified mutation hooks ⏳
**Goal:** Persist a debounced snapshot of the live room state on relevant mutations (topic, votes, join/leave/rename, settings), avoiding excessive writes.

**Scope**
- Introduce a small `RoomSnapshotter` that wraps `saveFromLive(...)` with `debounceMs` (configurable).
- Single call site per mutation: `snapshotter.onChange(room, actor)`.
- Wire calls in `GameService` after: `setVote`, `saveTopic`, `clearTopic`, `setTopicEnabled`, `setSequence`, `setAutoRevealEnabled`, `setAllowSpecials`, `join`, `renameParticipant`, `kickParticipant`.
- Config via `application.properties`:
  - `features.persistentRooms.enabled=true|false`
  - `features.persistentRooms.snapshot.enabled=true|false`
  - `features.persistentRooms.snapshot.debounceMs=1500`

**Acceptance**
- When multiple mutations occur in rapid succession, at most one persisted snapshot per debounce window.
- Turning snapshot feature off results in zero persistence calls.
- No user-visible latency/regressions.

---

## [P3] JIRA base URL setting (per room, host-editable) ⏳
**Goal:** Allow hosts to set a room-local JIRA base URL (e.g. `https://yourcompany.atlassian.net/browse/`), used to auto-link issue keys entered as plain text.

**Scope**
- Room setting `jiraBaseUrl: string | null` (persisted with room).
- Host-only UI affordance (small “link” icon or “⋯” menu → “Set JIRA base URL…”).
- Safe parsing/normalization (ensure trailing slash).
- When user enters a **full** JIRA link: keep current behavior (extract key, display key, link to full URL).
- When user enters **just a key**: if `jiraBaseUrl` exists → link to `<base><KEY>`; otherwise display plain key.

**Acceptance**
- No global instance config required; each room can differ.
- Works with arbitrary JIRA instances (cloud/on-prem).
- Respects permissions (only host can change base URL).

---

## [P3] Security probe endpoints (opt-in, dev-only) ⏳
**Goal:** Provide optional hashing/diagnostic endpoints behind a feature flag for local/testing only.

**Scope**
- Protected endpoints (e.g., `/diag/security/hash`) enabled only with a dedicated flag and non-prod profile.
- Rate-limited, no secrets in logs.
- Clear documentation/warnings.

**Acceptance**
- Never enabled in `prod` without explicit flag.
- Useful timing/hash diagnostics for developers.

---

## Parking lot / Ideas
- Multi-tracker link patterns (JIRA + others) using a pluggable regex map per room (low priority).
- Visual diff/“last change by …” badges for topic changes (host-only preview).
