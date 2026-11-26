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

## [P3] UI-DNA-001 — Shared Visual & Verbal Identity 💤
**Goal:** Consolidate the existing design languages of Planning Poker, EasyTimer and NoxPoll into a recognizable shared identity, rather than redesigning them from scratch. The Facilitator Toolbox remains an internal concept; each application retains its independent brand, domain, functionality, architecture and deployment.

**Scope**
- Harmonize headers, logo placement and proportions, navigation, menus, footers, landing-page composition, typography, spacing, content widths, icons, buttons, forms, dialogs, focus states and Light/Dark/System conventions.
- Establish compatible neutral palettes and semantic colors while retaining product logos and accents: EasyTimer keeps its navy/blue identity and NoxPoll its green/pastel-green identity; Planning Poker's future accent palette remains undecided. EasyTimer is the preferred aesthetic reference.
- Develop an approachable, professional voice that is charming, slightly nerdy and occasionally humorous across headlines, claims, onboarding, empty states, FAQs, About pages and other informational content. Consequential actions, errors, privacy and security communication must remain clear and unambiguous.
- Preserve DE/EN semantic parity, responsive behavior, accessibility and product-specific interactions. Consistency does not require identical layouts or workflows; preserve approved Planning Poker room, voting, permission and UI decisions (see [STYLE.md](STYLE.md) and [BRIEFING.md](BRIEFING.md)).
- Prefer a lightweight, versioned design reference with mockups and shared design-token conventions, maintained independently by each product. Do not introduce shared runtime dependencies, a centralized live stylesheet, a common frontend framework or a coupled release pipeline.
- No public umbrella branding or mandatory cross-promotion, product rename or required logo redesign, new functionality, architecture changes, unrelated refactoring or changes to approved product decisions.

**Dependencies & scheduling**
- Parked at P3: no immediate Planning Poker redesign; defer broad visual modernization until the shared direction has been validated through NoxPoll. Necessary maintenance and bug fixes remain unaffected.
- Complete and accept NoxPoll MVP-001, including mandatory release blockers, before starting the shared design initiative. Shared concept work may then begin while EasyTimer completes its existing approved work. NoxPoll is the preferred first implementation pilot, with high post-MVP priority ahead of major functional expansion.
- EasyTimer harmonization follows completion, acceptance and production release of EDITOR-001, including the Facilitator Panel; it uses the validated shared direction and preserves approved Editor UX. NANO-001 remains ahead of SW-001 in EasyTimer's priorities.
- Following concept review, implementation requires separate Product Owner approval; this backlog entry does not authorize implementation.

**Acceptance**
- A versioned reference and mockups cover the shared visual and verbal conventions, compatible palettes and tokens, product identities, and responsive, accessible DE/EN communication.
- The shared direction is validated through NoxPoll, and the Product Owner reviews the concept and separately approves implementation.
- Any eventual Planning Poker harmonization preserves its approved UX, functionality, architecture and independent deployment.

---

## Parking lot / Ideas
- Multi-tracker link patterns (JIRA + others) using a pluggable regex map per room (low priority).
- Visual diff/“last change by …” badges for topic changes (host-only preview).
