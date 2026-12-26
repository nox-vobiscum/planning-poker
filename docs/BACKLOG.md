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
- Align fallbacks with the messages in `imprint.html` (`imprint.owner.title`, `imprint.purpose.title`, `imprint.purpose.text`, `imprint.disclaimer.text`) and `about.html` (`about.what.p2`); decide per case which wording is authoritative.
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

## Parking lot / Ideas
- Multi-tracker link patterns (JIRA + others) using a pluggable regex map per room (low priority).
- Visual diff/“last change by …” badges for topic changes (host-only preview).
