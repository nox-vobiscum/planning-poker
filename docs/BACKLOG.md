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
- Drop `topicVisible` from `Room` and the related tests (the legacy persistence classes and the unauthenticated REST controller are already gone; the new room file has no such field).
- Remove the note about the legacy field from `docs/ARCHITECTURE.md` afterwards.

**Acceptance**
- No reference to `topicVisible` remains in code, tests or docs (except the changelog entry).

---

## [P3] Fix drifting fallback texts and a missing message key ⏳
**Goal:** Static HTML fallback texts must match `messages.properties` (EN), and every `th:text` key must exist.

**Scope**
- `invite.generic` is used by `invite.html` but defined in neither `messages.properties` nor `messages_de.properties` (the room-less invite page would show a placeholder key).
- Consider a small check script (like `scripts/check-menu-toggle-events.js`) that compares fallbacks and keys.

---

## [P3] Round history: delta payload and optional persistence ⏳
**Goal:** The history (max 100 compact entries) is sent with every room-state broadcast. If payload size becomes a problem, send it only when it changes. Persisting it is deliberately out of scope (decision: export instead; see ARCHITECTURE.md decision 5b).

---

## [P3] Topic parsing keeps only the key or the link ⏳
**Goal:** `GameService.parseTopic` reduces input containing a JIRA key to the key (the rest of the text is dropped) and keeps a link only when the whole input is a URL. "PROJ-1 Login https://…" therefore keeps neither the text nor the link. This also limits what the round history can record. Pre-existing behaviour; revisit together with the JIRA base URL item.

---

## [P3] History drawer: focus trap ⏳
**Goal:** The history drawer closes with Escape and the close button and returns focus to its opener, but does not trap focus while open. Add a focus trap (shared with the menu behaviour if practical).

---

## [P3] Investigate the original stuck-host race (iPhone) ⏳
**Goal:** A sleeping iPhone host kept the crown while active guests existed; the cause was not reproduced (plain close and silent drop both hand over correctly). Two suspects remain: (a) a host that stays `active=true` without any live socket owner because the owner-based disconnect task returns early when a reconnect changed the generation, and (b) other reconnect/resume races around `scheduleDisconnect` and `RoomIdentityRegistry`. The host watchdog now recovers both cases after its grace (case (a) through the ownerless-identity check), but the root cause is unexplained. Reproduce with a real iPhone and server logs: `host watchdog: room=… host … -> …` (with "ownerless host" for case (a)) shows that the safety net acted.

---

## [P3] Phone landscape: compact voting dock ⏳
**Goal:** On a 375 px high landscape viewport the bottom voting dock (Reveal, voted hint, own vote, card row) uses about 40 % of the height. Provide a more compact variant (single row, smaller cards).

---

## [P2] Persistent rooms: follow-ups (backend) ⏳
The backend of persistent rooms is delivered (see CHANGELOG and ARCHITECTURE). Deliberately skipped:

- **Overwrite detection across overlapping deployments.** `version` is a counter only; FTP has no compare-and-swap,
  so two instances writing the same room are last-writer-wins. Option: read the version header in the same
  connection before the rename and refuse (or merge sessions/history) when it moved on.
- **Sweep cost.** The nightly retention sweep reads every room file (one FTP connection each, 500 at most). A small
  index file (`code`, `expiresAt`) would make it one read; needed only if the room count grows.
- **Per-IP limit for creating permanent rooms.** Squatting is limited by `app.persistence.max-rooms` only.
- **Quick-room codes with spaces or non-ASCII characters** cannot be made permanent (`CODE_INVALID`); a rename-on-promote flow would remove that limit.
- **Real FTPS is untested here** (no network in the development sandbox): run the manual checklist in DEPLOYMENT.md against the real space before enabling the flag.
- **Case-insensitive `resume`.** A client that opens a persistent room with a differently cased code must use the canonical code returned by the API; `resume` with another casing is treated as unknown.
- Alternative stores (PHP micro store, Postgres) fit behind `RoomStore` without changes to the service.

## [P2] Persistent rooms: follow-ups (frontend) ⏳
The UI is delivered (see CHANGELOG and ARCHITECTURE, "Frontend"). Deliberately skipped:

- **QR code with PIN.** `qr.js` is not wired into the room page; when it is, offer "with / without PIN" like the copy buttons.
- **Room-return chip** does not mark permanent rooms yet (it only stores code and name).
- **Landing "Open" for a remembered PIN** prefills it after the code is typed; an automatic one-click open from the "Return to room" chip is not built.
- **Menu help text** `manual.history.storage` / `hint.history.toggle` still say "not stored permanently" without mentioning permanent rooms.
- **Recovery code kept only in this tab** until it is confirmed (sessionStorage); a lost tab loses an unconfirmed code. A reminder email is impossible by design (no addresses).
- **Reloading an invite page** after the `#pin` fragment was consumed asks for the PIN again (the fragment is removed on purpose).
- **Firefox and WebKit** were not run for the new spec (Chromium only).
- **Menu position of the Invite group** is a first placement (top, phones only); the owner will decide the final position. The block is self-contained.
- **Export JSON** contains `pinHash` and `recoveryHash` keys with value `null` (backend); harmless, could be dropped from the DTO.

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

## [P3] Database store for persistent rooms (parked) 💤
**Decision (2026-12-26):** stay with FTPS behind `RoomStore`; revisit only if FTPS proves unreliable in operation.

**Notes**
- All-Inkl MySQL is limited to `localhost` by default; external access can be enabled per database in KAS (all hosts or selected IPs, port 3306). Koyeb has no known static egress IP (unverified), so IP restriction is probably not possible; TLS support on the MySQL port is not documented. Unverified in practice.
- A better alternative to an open database: a small PHP script on the All-Inkl server that serves the store over HTTPS with a shared secret (the "S2" option of the concept).
- A DB-backed `RoomStore` would remove the rename/`.bak`/listing handling but adds connection management, schema and credentials.

---

## [P3] Intermittent failure of `prod-deck.spec.ts` under full-suite load ⏳
**Observation:** once in a full chromium run the spec failed at `#menuSpecialsToggle.check()` ("Clicking the checkbox did not change its state"; the input was `checked` while `aria-checked` was still `false`). The spec passed 8/8 when run alone. Probably a state sync arriving after the click; not proven.

**Next step:** reproduce under load (full run, `--repeat-each`), then decide whether the toggle's `aria-checked` and `checked` can diverge in the UI.

---

## [P1] Pending card sequence while a result is shown ✅ (released in PR #52)
**Goal:** Choosing a card sequence while the revealed result is displayed must not hide the result or start a new round. The choice takes effect with the next round.

**Previous behavior:** `GameService.setSequence` reset the room after every selection, clearing the votes and hiding the result.

**Scope**
- Revealed state: a sequence choice by the host is stored on the room as a pending sequence. Result and cards stay unchanged.
- Starting a new round (every path, including the two actions in the topic-choice item below) activates the pending sequence and clears it.
- Voting state: unchanged, a sequence change applies immediately and clears the votes, because votes of another deck do not fit.
- Choosing the active sequence again cancels the pending one; outside the revealed state it is a no-op without reset.
- The pending sequence lives on the server room (survives reload, host change and the host watchdog) and is not part of the persisted room file.
- Server-side validation as for the existing sequence change (host only, sanitized id).

**UX (decided by the product owner: host only, no interactive preview needed)**
- Host menu: the queued sequence is the selected option, carries its own mark and a short note that it applies from the next round. The active deck stays unchanged in the card dock.
- Guests see the active sequence in their menu and no hint until the next round starts.
- Optional small marker at the new-round action while a sequence is pending (not built, see follow-ups).

**Acceptance**
- Result stays visible after a sequence choice in the revealed state; no reset, no broadcast of a new round.
- The next round uses the pending sequence; cancel, host change and reload behave as described.
- Java tests for the state transitions, Playwright tests for the menu in both states, desktop and mobile.

**Implementation notes**
- Decisions taken: the pending choice is shown only in the host's menu (selected option marked, hint "Applies from the next round. The current result stays visible."); participants and the card dock keep the current deck until the next round. Every new-round path goes through `Room.reset()`, which activates and clears the pending sequence.
- The payload carries `pendingSequenceId` (null when none); the client shows it to the host only. The persisted room format is unchanged.
- Reveal race: a revealed state is authoritative for the client. If the reveal message reaches the host late and the host picked a sequence from the voting view meanwhile, the client takes the active sequence and deck from the revealed state instead of keeping its optimistic choice (the server only queues it). Covered by a regression test with a held WebSocket.
- Follow-ups: persist the pending value in the room file (needs a schema decision, today it is lost on a server restart or room wake-up); optional marker at the new-round action while a sequence is pending; the all-visible variant is not built.

---

## [P2] Explicit topic choice when starting a new round ✅ (implemented locally 2026-12-30, not released)
**Goal:** Prevent several estimation rounds from being attributed to the same topic by accident, which distorts the history.

**Previous behavior:** The host's single reset action started a new round and kept the topic, so a forgotten topic silently collected further rounds.

**Scope**
- After the cards are revealed, the host gets two distinct actions:
  - **Start new round for the same topic:** clears all votes and hides the cards, keeps topic label and link. Use case: re-estimating after discussion.
  - **Clear topic and start new round:** clears all votes, hides the cards and removes topic label and link. Use case: moving on to the next item.
- Both actions are host-only, as the current reset is. Participants see only the resulting state.
- The history records each round with the topic it was played under; a round started with a cleared topic is recorded without one until a new topic is entered.
- Before the reveal, no new-round action is offered (nothing to decide yet).

**UX (decided by the product owner on 2026-12-30; replaces the preview)**
- Show the two actions only in the revealed state, next to each other in the place of today's reset button, so the decision is made at the moment the result is visible.
- Make the choice a visible, equal-weight decision. Highlight neither as default, because a default is exactly how the mix-up happens today.
- Mobile (≤600 px): the two actions stack full width above the card dock, with enough spacing to avoid mistaps.
- No confirmation dialog: both actions are non-destructive in practice (votes are already in the history). Allow no accidental double activation (disable briefly after activation).
- Keyboard and screen readers: each action has a clear accessible name and description of its effect; focus moves to the vote area after activation.
- Without a topic (or with the topic feature off) only one "New round" action is shown.
- Once the host has saved a changed topic while the result is shown, only "New round" remains and the changed topic stays. The button changes on saving, which explains why.
- Labels: "New round, same topic" / "New round, new topic" (German: "Neue Runde, gleiches Thema" / "Neue Runde, neues Thema").

**Acceptance**
- A round can no longer be attributed to an old topic unless the host explicitly chose "same topic".
- History shows the topic that was actually active for each round.
- Works with the topic feature on and off, in all deck types, on desktop and mobile; E2E covers both actions.
- Preview and wording decisions approved by the product owner before implementation.

**Implementation notes**
- The room has no switch for the topic feature any more (the topic panel is always visible), so "no topic set" and "topic changed since the reveal" are the single-button cases.
- The new command `resetRoomClearTopic` clears votes and topic in one step. The server ignores both new-round commands unless a result is shown, so a late or repeated command cannot touch the round that has just started.
- The room remembers the topic at the reveal; the payload field `topicChanged` tells the client that the current one differs. The server also keeps a changed topic when an outdated client sends `resetRoomClearTopic`. Restoring the estimated topic brings the two actions back.

---

## [P3] Clearer labels for the new-round buttons ⏳
**Goal:** Make it obvious that the host can run another vote on the same topic. "New round, same topic" may not say that clearly enough.

**Origin:** Product owner idea, 2026-12-30, after the two buttons were built. Needs a design discussion ("grill") with the product owner before any change; no wording is decided.

**To discuss**
- Wording for the same topic. The product owner's example, explicitly not a decision: "Voting wiederholen" (repeat the vote).
- Whether the labels should name the action (repeat, next topic) instead of the round, and whether both buttons then still read as a pair of equal weight.
- The label of the single button (no topic, or topic changed after the reveal).
- German and English together, one line per button from 320 px up, and the same terms in the hints, in-app guide and user guides.
- Feedback from using the current labels in production.

---

## [P3] Mobile: room chip in the header row ⏳
**Goal:** Give the voting area more height on phones and keep the room identity visible, by moving the room info out of its own bar into the header.

**Today:** On phones the room name and its status symbols sit in a separate bar below the header. The copy-invite button already moved from the room chip into the "Invite" group of the menu, which freed space in the chip.

**Scope (≤600 px only)**
- The header row shows, from left to right: logo, room chip (`# ROOM-NAME` with the copy-link icon), history icon with its badge, menu button.
- The separate room bar below the header goes away on phones. Desktop and tablet stay unchanged.
- The chip keeps all current information: room name, permanent-room status symbols (when persistent rooms are enabled), and the own-role hint if it is shown there today.

**Open questions (decide with an interactive preview, see playbook P-017)**
- Behaviour with long room names (truncate with ellipsis, tap to show the full name?) and with the permanent-room status symbols at 320 px width.
- Where the role hint ("You are …") goes once the bar is gone.
- Whether the copy-link icon stays in the chip or only in the menu's "Invite" group (see the earlier decision on the copy button).
- Behaviour with the menu open and with the history drawer open.

**Origin:** Visualised in the first interactive layout concepts (mobile frame, room "SPRINT-42") but never recorded as a decision. The concepts are archived outside the repo, see the PO's concept archive (`planning-poker/2026-12-25_01_room-view-layout-concepts` and following).

**Acceptance**
- Preview approved by the product owner before implementation.
- Header stays on one row from 320 px up, in both themes and with long room names.
- E2E covers the phone header (room chip visible, copy/menu/history reachable) plus a screenshot check at 320 and 390 px.

---

## Parking lot / Ideas
- Multi-tracker link patterns (JIRA + others) using a pluggable regex map per room (low priority).
- Visual diff/“last change by …” badges for topic changes (host-only preview).
