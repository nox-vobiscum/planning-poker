# Changelog

This file summarizes completed product changes.

## Unreleased

- Remove the empty bar that guests saw at the bottom of phones held upright after the cards were revealed.

## 2026-12-31

- Share a room with one dialog: invitation link, QR code and, on phones, the system's own way to send it. In permanent rooms the link and code come without the PIN; the host can add it on purpose. The phone menu has one entry, "Share room …", instead of the copy entries. The QR code is drawn in the browser.
- Fix the QR code generator, which produced unreadable codes. It was not in use before.
- Fix the share button, which kept the name "Link copied" for screen readers after copying.
- Phones held sideways show cards, voting state and "Reveal" in one row at the bottom, now also on phones wider than 768 px, where the button used to lie below the visible area. After the reveal the distribution no longer slides under the participants.
- Make the check mark of participants who voted clearly visible in the dark theme, above all on devices set to light.
- Fix the icon of the Download button in the history export, which stood above its label.
- Set the room details on phones apart from the page behind them with a stronger border and shadow.
- Released in PR #69 (`18719a0`). The Product Owner confirmed the share dialog live on desktop. Scanning with a phone camera, the system share sheet and landscape on a real phone are not reported yet.

## 2026-12-30

- Fix a room page that stayed without a connection for good: right after a deployment the first join could wait longer than 10 seconds for the list of permanent rooms, was refused and never tried again. The waiting time no longer counts, the browser repeats the attempt, and a banner says when the room is not connected.
- Generated room IDs no longer read like words: no vowels, always letters and digits, never three letters in a row.
- Start page: "Quick" is now "Temporary", with one line on what that means; the "Join room" tab has its own introduction; a link without a room ID and a last room that no longer exists are explained or cleared instead of shown as a typing error.
- Rooms have an ID and a name. The server gives every room a random 5-character ID (letters and digits without I, O, 0 and 1; upper or lower case does not matter). The name is optional, may contain any character including spaces, umlauts and `+`, need not be unique, and the host can change it in the menu. Links to rooms with a self-chosen code from earlier versions lead to the join form, and permanent rooms created with such a code can no longer be opened.
- The start page asks first whether to create or to join a room. Joining looks up the ID and shows the room name or asks for the PIN; an unknown ID no longer opens a new room there.
- The button that copies the invitation link shows the common share symbol (three connected dots) instead of a chain link.
- New rooms start with "Fibonacci (Scrum enhanced)", the scale most Scrum teams know. Existing permanent rooms keep their deck.
- Remove XXXL from the T-shirt sizes (now XXS to XXL): the label did not fit the card on phones, and the deck now stays in one row on desktop.
- Keep the screen of phones and tablets on while a room is in use. On by default, pauses after 20 minutes without activity, and can be switched off in the menu below Participation.
- Show the room name in the header row on phones (up to 600 px) and remove the separate bar with the own name and the room name. Long names shrink from 16 to 12 px, then use two lines; a tap shows the full name, the own name and the room status. The own row in the participant list carries a "You" tag. Phones copy the invite link from the menu only.
- List participants in one column on small screens as soon as a name would be cut off, so that similar names stay distinguishable.
- Keep the close button of the round history on the screen at 320 px.
- Add `.koyebignore` so that merges with only documentation, tests or repository tooling do not redeploy and delete open quick rooms. Not yet confirmed in production.
- Let the host choose after the reveal between "New round, same topic" and "New round, new topic"; the second one removes the topic and its link. Without a topic, or once the topic was changed after the reveal, there is one button, now called "New round", and the topic stays. A double click starts one round only and does not reveal it.
- Released in PRs #64 (new-round buttons), #66 (phone header), #67 (`fa3a026`, room IDs, wake lock, default deck) and #68 (`57d1466`, connection fix, start page). The Product Owner confirmed a room with three devices live after #68.

## 2026-12-29

- Add a FAQ page and a privacy page. About, FAQ, Imprint and Privacy now share one plain layout, the same order in the menu and below each page, and shorter, plainer texts in German and English. The imprint is reduced to the disclosure that section 25 of the Austrian Media Act requires.
- Information pages have one way back that scrolls along. It names the page visited before (room, invitation or start page); a direct visit leads to the start page.
- Remove Google Analytics completely. No page contacts another provider, and analytics cookies left by earlier versions are deleted on the next visit.
- Delete quick rooms 48 hours after somebody was last connected (`app.rooms.quick-retention-hours`). Before, an abandoned room stayed in memory until the next restart.
- Remove room codes and resume proofs from the browser 48 hours after the last use, on the next visit. A room code stays while the PIN of that permanent room is remembered. The names of other participants are no longer written to browser storage.
- Keep names and room codes out of the server log.
- Put the room tabs and the join forms on one shared card on the landing page, with the three cards of the brand mark fanned out behind it. The fan is decorative and hidden below 900 px.
- Fix the room tabs overlapping on phones. Each tab is now as wide as its label needs, and the join card lines up with the card below it.
- Change the contact address on the imprint page to `kontakt@rbsnet.at`.
- Production commit `da0d8af` (PR #61), together with PRs #57, #59 and #60 of the same day. The Product Owner confirmed the release live. The live privacy page names Koyeb in Frankfurt and ALL-INKL and shows the section on permanent rooms.

## 2026-12-28

- Give the landing page the top shared with the other Toolbox apps: claim and punchline, an accent-coloured dot after the wordmark, a 26 px brand with a 32 px mark, and a short explanation line in the join card. The search heading in the explainer is now a second-level heading. Production commit `291fc5e` (PR #55).
- Replace the footer with the shared Toolbox footer (easyTimer, NoxPoll, Planning Poker, credit, imprint). Home and About remain in the header and menu.
- Open links to the other Toolbox apps and the external credit sites in new tabs. Internal footer links remain in the current tab.
- Enable permanent rooms in production following verification of PIN admission, FTPS cold recovery, and client IP selection behind Koyeb.
- Queue a host's deck choice while a result is shown. The next round applies the queued deck. Selecting the active deck cancels the queued choice or leaves the current vote unchanged. The queue lives in the running room and is lost on restart or rematerialization. [PR #52](https://github.com/nox-vobiscum/planning-poker/pull/52)

## 2026-12-27

- Highlight the average and tint the result row in the accent colour when votes differ. Consensus stays green.
- Show history storage guidance for the active room feature flag.
- Rename Planning Poker's FTPS environment variables to `PP_FTP_*`.
- Deployed as `b51ec89` ([PR #42](https://github.com/nox-vobiscum/planning-poker/pull/42)). Health, two-browser voting, result colours and the disabled persistent-room flag passed production checks.
- Give the blue average the same font weight as the consensus value. Released as `7edb4ce`; live checks confirmed stylesheet v121, both result states and the disabled persistent-room flag. [PR #44](https://github.com/nox-vobiscum/planning-poker/pull/44)

## 2026-12-26

- Add room history and permanent rooms behind a feature flag.
- Transfer hosting when the host disconnects and a connected successor is available.
- Give the card dock more prominence and use more screen width on phones.

## 2026-12-24 to 2026-12-25

- Center the application header at 1120 px and align the menu with the shared settings.
- Place About and Imprint at the end of the menu and style Room settings as a section title. Production checks for `a715d04` confirmed `/healthz`, the released stylesheet and Imprint as the last link in the desktop menu. [PR #35](https://github.com/nox-vobiscum/planning-poker/pull/35)

## 2026-12-22

- Release the shared 64 px header, responsive insets and 44 × 44 px menu button as `422a69f`. Production health, desktop and touch-emulated mobile menus, and authenticated two-participant WSS room admission passed. [PR #31](https://github.com/nox-vobiscum/planning-poker/pull/31)

## Unreleased

- Persistent rooms: replacing a room file after a secret rotation or name purge now keeps the last readable version (main file or backup) until the new file is verified in place, so a failed write can no longer leave the room unreadable.
- Security: the storage diagnostics endpoints (`/api/storage/...`, including a write probe) are now off unless `app.storage.diagnostics.enabled=true` (and FTPS mode).
- Persistent rooms (backend, behind `features.persistentRooms.enabled`, off by default): a host can make a room permanent
  or create one from the landing page. A permanent room keeps its code, settings, round history (up to 100 rounds) and a
  list of meetings (date, duration, rounds, number of participants and their names as attendance only, last 200
  meetings, names removed after 12 months). It is protected by a 6-digit PIN (weak PINs refused, brute-force limiter
  with exponential back-off) and a recovery code (always generated, shown once) that is required to change the PIN,
  issue a new code, hand over or delete the room. Rooms are deleted 180 days after their last use. Storage is a
  `RoomStore` port with FTPS (atomic write with backup) and in-memory implementations; a failing store never stops a
  meeting and is reported as `saved | saving | error`. New REST API under `/api/persistent-rooms`, new room-state field
  `persistence`, new WebSocket field `joinGrant`; see docs/API.md. PIN and recovery code are hashed with a pepper
  (`ROOM_PW_PEPPER`); enabling the feature without a pepper or a store stops the start-up.
- Permanent rooms (user interface, behind the same flag): the start page has a "Quick room | Permanent room" switch
  (the quick form is unchanged and stays the default) with Open (code and 6-digit PIN, optional "remember on this
  device") and Create new (live code check, PIN, then the recovery code once, with copy and download, a "saved" check,
  invite buttons with and without PIN, and "Later"). Invite links can carry the PIN in the part after `#`, so it never
  reaches a server log; the invite page joins without asking. After a pause a "Waking up your room..." state is shown,
  expired, deleted or unreachable rooms have their own messages. In the room the code chip shows a lock and a small
  "Saved / Saving... / Not saved" pill, a banner offers an export when saving fails, "Welcome back" appears after a
  long pause, and a quiet note says that attendance (names, never votes) is recorded. The host can make a running
  room permanent from the menu without interrupting the round, change the PIN, issue a new recovery code, export the
  room file or delete the room; guests see a short info row. On phones the copy-link button moves from the room chip
  into a new "Invite" group at the top of the menu. The history drawer of a quick room says that the history is lost
  when the room closes. The About page has a new "Permanent rooms" section with questions and answers (EN, DE) and the
  history feature text no longer says that nothing is kept.
- Invite page: the room code in the greeting is now HTML-escaped; the generic greeting text exists in both languages.
- Removed the unused legacy persistence skeleton (`RoomCodec`, `StoredRoom` with participants and votes,
  `RoomSnapshotter`, `RoomPersistenceService` variants, `FtpsRoomStore`).
- Security: removed the unauthenticated `/api/rooms/{code}` REST endpoints (read, write, delete, password) that were not used by the UI. Room persistence will return behind a PIN.
- Added a host watchdog as a safety net behind the regular hand-over: a host that stays inactive, or has no live connection while still shown as active, for 15 seconds hands the role to an active participant (a host with a live connection is never replaced; a room without any active participant is left alone).
- Phones (up to 600 px, room page only): the content now uses about 92 % of the screen width
  (16 px side margin, iOS safe area respected) instead of 76 % by dropping the extra 2 rem page gutter.
- Added a round history: every reveal records topic, link and result (no names, no individual
  votes) in an in-memory list of up to 100 rounds, readable by everyone in the room through an edge tab
  (desktop) or header icon (phone). The same topic and link revealed again overwrites its entry and counts
  estimation rounds. The host can export CSV (semicolon, UTF-8, decimal separator by UI language) or JSON
  and can turn recording off with the new "Remember history" setting. Nothing is stored permanently.
- Redesigned the room layout: two columns on desktop (topic, compact cards or result on the left, compact
  participants on the right), a compact result block with the vote distribution, a "x / y voted" hint next to
  "Reveal cards" and a highlighted consensus block. The cards are hidden while the result is shown. Hosts open
  the participant actions through the person silhouette instead of the "…" button. On phones the cards, the
  host buttons and the voted hint sit in a bottom dock, participants use two columns and the participant menu
  is a bottom sheet.
- Review fixes: more space between the cards and the "Reveal cards" row, the participant list sits on its own
  panel surface, the average in the result block is slightly larger than median and range, and all voting
  cards (numbers, "½", "∞", "?", special cards) now share one size (44 px high, eight per row; phones: one size in the dock).
- Phones: the voting cards in the bottom dock are much larger (80 px high), the next card always peeks in, edge fades, a chevron and a thin scroll track show that the row scrolls sideways, the first cards are no longer cut off (the row used to be centred and therefore unreachable on the left), and a swipe over the cards no longer casts a vote (touch picks on tap).
- History drawer: floating flap on desktop, double-chevron collapse button (chevron down on phones) and Export and collapse controls of the same height.
- The result of a round is final at the "Reveal": votes counted at that moment stay in average, median, range, distribution, consensus and the history entry even if the participant sleeps, leaves or is removed afterwards; late votes after the reveal are ignored.
- About page: the "Return to room" link is repeated above the closing call-to-action.
- Settings menu: removed the "Settings" title row with its close button and the "Room settings" label (the
  dialog keeps an accessible name; Escape and a tap outside the panel close it), made the rows lower and
  the switches smaller.
- Updated the in-room guide, the About feature list and the DE/EN user guides for the history, the new layout, the
  consensus rule and the tinted special cards.
- The topic panel is now always visible; the topic on/off setting was replaced by "Remember history".

## 2026-12-22 to 2026-12-25 (deployed)

- Harmonized the application header (centered at 1120 px) and the application menu with the other
  Facilitator Toolbox apps: shared section titles, About and Imprint links at the end of the menu, and a
  compact settings popover with a pictogram per room function (a switched-off function is greyed out).
- Drew the special cards as line pictograms (the emoji remains the wire format). Only the icon is tinted:
  blue for "needs clarification" cards, warm red for blockers, neutral for the break card. A summary line
  below the revealed result counts blockers, clarification requests and breaks.
- Consensus now requires at least two active, participating members who all chose the same number. An
  abstention, a special card, ❓ or ∞ means no consensus; a single vote is no consensus either.
- The special cards below the deck follow the menu order: break, three clarification cards, three blocker
  cards (❓ stays first in the deck).

## 2026-10-19

- Released the server-issued participant identity and authenticated rejoin flow in
  production at commit `486f087`. The release includes navigation handoff,
  durable exit recovery, ownership fencing and the menu-focus accessibility fix.
- Final validation passed 68 Java tests and 299 Playwright cases without failures;
  the corrected project matrix then ran all 24 WebKit menu-focus cases and both
  Chromium controls successfully.
- Recorded rollback tag `pre-participant-identity-rejoin-20261019` at the previous
  production commit `e6b3871`. Koyeb reported the new deployment healthy; the real
  installed-iPhone PWA rejoin check remains a manual post-deployment gate.

## 2026-10-18

- Replaced browser-generated CID admission with server-issued, room-bound
  participant identity proofs; refresh, reconnect and rejoin now preserve the
  authenticated participant state while stale or parallel sockets are fenced.
- Added durable explicit-exit recovery and documented the controlled single-replica
  rollout, legacy client-data cleanup and final iPhone-PWA verification gate.

## 2026-10-16

- Centered the mobile voting grid on shared fixed track axes while keeping
  incomplete final rows left-aligned within the centered grid. Chromium and
  WebKit geometry checks cover 320/375/393/430px, multiple decks, an optional
  special card, overflow and an unchanged desktop control.
- Refreshed the bilingual in-room guide, About copy and detailed DE/EN user
  guides against current decks, participant states, permissions, result rules,
  navigation and keyboard behavior. Removed obsolete timing, shortcut and room-
  lifetime claims and consolidated the corresponding style/index guidance.
- Improved the expanded room guide with compact result definitions, a full-
  width result section, calmer spacing and subtle horizontal separators.
- Reduced About and Imprint typography to a compact public-content scale without
  affecting the header, room interface or gameplay controls.
- Deployed the documentation and public-page polish through production commit
  `271f9f7`; the focused release smoke passed 18 Chromium cases plus the
  TypeScript build check.
- Polished room metadata, participant rows, lower actions and pending status.
- Centered the participant-action trigger's three dots independently of font
  metrics and sized its menu to its content, retaining the mobile width cap.
  Focused Chromium/WebKit checks cover DE/EN at 375/393/1280px, menu hit targets,
  keyboard navigation and focus return; trigger dimensions remain unchanged.
- Grouped the participant heading and list inside a transparent, subtly framed
  section, using a weaker border than the estimation topic. Row dimensions and
  vote-chip horizontal positions are preserved; menus remain unclipped.
  Focused Chromium/WebKit validation covers 1/2/5 participants, Light/Dark,
  375/393/1280px, spectator/inactive states and first/last actionable menus.
- Centered the room-share button independently of the metadata value line,
  retaining an 8px text clearance. Mobile room rows shrink from about 75px to
  57px for short values; desktop name and room values now align vertically.
  Chromium/WebKit checks cover short and long values at 320–1280px.
- Kept the host crown directly beside the participant name on mobile by
  preventing the name from growing into unused row space. Chromium and WebKit
  checks at 320/399/587/765/768/769/805/1280px confirmed a consistent 6.4px gap.
- Compacted the mobile room flow: before reveal, the hidden result row no
  longer reserves its 1.6rem minimum height, 1.3rem vertical padding and
  paragraph margins; after reveal, result and card-grid spacing now use
  explicit .75rem/.5rem mobile margins. Desktop spacing is unchanged.
- Fixed the iOS/mobile room layout by stacking room metadata with wrapping
  values, reclaiming participant-name space, stabilizing vote-chip width across
  emoji fonts, and returning the round action to document flow below the card
  grid so it cannot cover cards.
- Replaced person, host, spectator and inactive emoji/status glyphs with a
  shared set of minimalist monochrome icons across room information,
  participants, settings and host actions.
- Extended the shared monochrome icon set to room identifiers, topic edit and
  delete actions, and the participant removal action.
- Aligned the invite-link and topic-action button corners, plus the participant
  counter shape, with the restrained rounded geometry used by header controls.
- Replaced the remaining topic-editor save and cancel emojis with monochrome
  confirm and dismiss icons.
- Arranged the language and theme controls side by side at their compact,
  intrinsic control widths in the responsive mobile settings menu, while
  keeping both preferences exclusively in the header on desktop.
- Added restrained person, spectator and remove icons to the existing host
  participant-action menu without changing its actions or permissions.
- Fixed refresh, reconnect and same-tab rejoin resetting an existing
  participant's spectator status. The room now preserves participation state
  for the existing CID while new participant identities still estimate by
  default.
- Consolidated the interface into the former Clean appearance for all users,
  preserving its layout, typography and colors across Light, Dark and System.
  Removed the style selector, alternate styling, preference API and storage
  access. Historical release records below describe the features at that time.
- Validation: 107 affected browser tests passed, followed by a focused disabled-
  card hover regression test. Maven packaging and CI guards passed. Compared
  computed styles and geometry against checkpoint `pre-single-interface` across
  80 page/theme/viewport cases and 72 interaction cases with no differences
  (excluding the intentionally removed menu section).
- Completed the presentation-only room-interface repolish: compact responsive
  room metadata, clearer topic hierarchy, restrained participant rows and
  centered vote/status geometry across narrow and desktop layouts.
- Replaced duplicated participant action controls with one accessible overflow
  menu for eligible hosts. Mouse, touch and keyboard share one command path;
  host transfer, kick and spectator payload contracts remain unchanged.
- Focused ticket validation covers responsive geometry, Light/Dark/System,
  host/guest/spectator permissions, participant lifecycle, topic behavior,
  result states, voting, guide/exit visibility and mobile sticky clearance.
  Full release regression, merge, deployment and production smoke remain the
  separate release gate.

## 2026-10-15 — Post-redesign UX release

Production commit: `e84cecd`.

- Added a dedicated responsive estimation-topic panel with a clear bilingual
  heading, prominent wrapping title, blue clipboard icon and optional external
  ticket link while retaining host-only edit and delete controls.
- Fixed the empty-topic editor so Save and Cancel reliably close it by removing
  overlapping topic action handlers.
- Replaced the room's four informational FAQ cards with one accessible,
  bilingual guide that is collapsed by default and documents the existing room
  workflow and settings.
- Added a clearly visible individual Leave room action below the room guide.
  Hosts retain Close room for everyone in the menu, while guests see Leave room.
  Leaving follows the existing navigation, disconnect and host-transfer path.
- Added a compact semantic participant heading with a live count of the rows
  currently displayed. Host, spectator and disconnected rows remain counted;
  removed rows do not.
- Matched the participant heading typography to the discreet estimation-topic
  heading in both Dev and Clean interface styles.
- Completed and deployed post-redesign change requests CR-001 through CR-004.

### Validation

- GitHub CI and the complete GitHub Playwright workflow passed for `e84cecd`.
- Koyeb deployed the commit successfully to `https://planning-poker.at`.
- The production smoke covered participant lifecycle/count updates at 375 and
  1280 px plus two-user voting, reveal and reset in Dev and Clean styles
  (5 focused tests passed).

## 2026-10-14 — Major Redesign production release

Release baseline: `major-redesign-prod-v1` (`d42b022`), followed by invitation
hotfix `2518de2`.

### Added

- Introduced the shared responsive app header, centralized UI preferences and a
  responsive settings menu for language, theme and Dev/Clean interface style.
- Integrated the approved Planning Poker brand assets, favicons, PWA icons and
  manifest metadata.
- Added per-tab return-to-room navigation, a bilingual imprint page and
  privacy-conscious analytics limited to public content pages.

### Changed

- Refined the landing/join experience, room controls, settings hierarchy,
  responsive content visibility, shape language and public-page typography.
- Made the header full width while retaining centered game and content areas.
- Improved keyboard, screen-reader and reduced-motion behavior, including card
  selection state and result announcements.

### Fixed

- Prevented vote-selection resynchronization loops and false participant sleep
  transitions during overlapping WebSocket reconnects.
- Aligned the result display, voting grid and animated participant vote chips on
  their intended horizontal axes.
- Corrected the invitation heading so its apostrophe renders normally instead
  of exposing a Unicode escape sequence.

### Validation

- Completed the major-redesign regression with 195 distinct Playwright tests,
  Maven verification and project CI guards.
- The production release and invitation hotfix passed GitHub CI; the release
  smoke covered two participants, voting, reveal, reset, header, menu and room
  return navigation on `https://planning-poker.at`.

## 2026-10-11 — Production domain and repository migration

- Switched the canonical production domain, social metadata, structured data,
  sitemap, robots configuration and production checks to
  `https://planning-poker.at`.
- Retained the old origin during the controlled transition, then removed legacy
  Estimation Poker environment, storage, event and frontend compatibility after
  the cutover.
- Updated active repository references to `nox-vobiscum/planning-poker` and
  documented the production DNS/TLS architecture.
- Corrected public-page footer spacing so landing and About content remain fully
  visible.

## 2026-10-10 — Planning Poker product rebrand

Production checkpoint: `planning-poker-rebrand-prod-v1`.

- Renamed the product from Estimation Poker to Planning Poker across active UI,
  Java packages, application identifiers, browser storage and frontend events.
- Preserved room, voting, persistence and WebSocket behavior throughout the
  staged migration.
- Serialized WebSocket text writes per connection to prevent concurrent-send
  transport failures and strengthened role/readiness coverage in browser tests.
- Completed the rebrand verification with Maven, CI guards and 98 Playwright
  tests without failures or skips.
