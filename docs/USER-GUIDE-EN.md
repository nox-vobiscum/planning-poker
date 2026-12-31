# Planning Poker – User Guide

This guide describes the current behavior of [planning-poker.at](https://planning-poker.at/). Story Points express relative size; they are not a universal conversion to hours or days.

## Quick start

1. Choose "Create room" on the start page and enter your name. A room name is optional; the room gets a 5-character room ID automatically (for example `K7M2P`). To join an existing room, choose "Join room" and enter its ID; upper or lower case does not matter.
2. Open “Share room” with the share button next to the room name (on a phone in the menu). There you copy the invitation link, show the QR code or, on a phone, send the link directly. Permanent rooms start with “Without PIN”; only the host can choose “With PIN”. You can change the room name in the menu at any time; the ID stays the same.
3. Configure the estimation topic, deck, special cards and automatic reveal as needed.
4. Everyone currently participating selects a card privately. A selection can be changed until reveal.
5. The host reveals the cards and starts a new round after the discussion.

There is no public room directory. Keep the link or room ID if you want to return.

## Interface and settings

The room view contains room information, the current topic, the participant list, results and the voting grid. Host actions appear only with the required permission.

- **Desktop:** language and appearance controls are in the header.
- **Phone:** language and appearance controls are in the menu.
- **Appearance:** Light, Dark or System.
- **Voting:** the card hand is compact; a small “x / y voted” hint next to “Reveal cards” shows the progress without names. After the reveal the cards give way to the result: average, median and range, the distribution of the votes (with the number of participants who did not vote) and, for a consensus, a highlighted “Consensus” block. On phones the cards and the host buttons sit in a bar at the bottom of the screen; swipe the card row sideways to see all cards (the next card always peeks in and a thin bar shows your position).
- **New round:** while a topic is set, the host chooses between “New round, same topic” and “New round, new topic”. The second one removes the topic and its link. Without a topic there is one “New round” button. The same applies once the host has changed the topic after the reveal; the changed topic then stays.
- **Estimation topic:** always shown; the host can edit or remove a title and optional ticket link.
- **History:** the History tab (desktop) or header icon (phone) lists every revealed round, see [Round history](#round-history). The host can turn recording off under “Remember history”.
- **Automatic reveal:** cards are revealed once every active participant eligible to vote has selected a regular estimate. Spectators and inactive participants are excluded; special cards do not trigger automatic reveal.

## Card decks

| Deck | Values |
|---|---|
| Fibonacci (Scrum basic) | `1, 2, 3, 5, 8, 13, 20, 40` |
| Fibonacci (Scrum enhanced), default in new rooms | `0, ½, 1, 2, 3, 5, 8, 13, 20, 40, 100, ∞` |
| Fibonacci (mathematical) | `0, 1, 2, 3, 5, 8, 13, 21, 34, 55, 89` |
| Powers of 2 | `2, 4, 8, 16, 32, 64, 128` |
| T-shirt sizes | `XXS, XS, S, M, L, XL, XXL` |

In a numeric deck, `5` represents more relative effort or complexity than `3`. The team decides which comparison tasks give those values practical meaning.

The question-mark card signals an unclear estimate. The host can additionally enable coffee (break), speech bubble (separate discussion), telescope (spike/exploration), waiting (prerequisite), link (dependency), warning (risk) and target (relevance/alignment). Special cards are not numeric and are excluded from average, median and range. Their icons are tinted: blue for cards that ask for clarification (question mark, speech bubble, telescope, target), warm red for blockers (waiting, link, warning) and neutral for coffee. After the reveal, a line below the result counts blockers, clarification requests and breaks. In the deck the special cards follow the menu order: question mark first, then coffee, the clarification cards and the blocker cards.

## Participant status

The result of a round is fixed when the host reveals the cards: every vote that was counted at that moment stays in the result, even if the device goes to sleep or the browser is closed afterwards. Votes sent after the reveal are ignored. In the next round only participants who are active then count.

- A neutral hourglass means an active participant has not selected a card yet.
- After a private vote, a marker shows only that a vote exists; its value stays hidden until reveal.
- After reveal, the selected card is shown.
- A neutral dash identifies a spectator without a vote.
- Inactive or disconnected participants are visually muted and do not actively take part in voting.

## Results

Only numeric votes from active participants currently taking part are considered:

- **Average:** arithmetic mean.
- **Median:** middle value of the sorted votes; shown from two numeric votes.
- **Range:** lowest through highest value; shown from two numeric votes.
- **Consensus:** at least two participants voted and all chose the same number. An abstention (no card chosen when the cards are revealed), a special card, the question mark or infinity means no consensus.

A round containing only special cards has no numeric statistics and no consensus. A single numeric vote is never a consensus, and neither is one number combined with an abstention or a special card.

After reveal, a subtle outline may highlight an estimate furthest from the average. Only numeric votes count. Outliers are evaluated from three numeric votes. A uniquely furthest estimate is highlighted; equally furthest estimates are highlighted only from five numeric votes. Equal estimates have no marker. The marker is a discussion aid, not a judgment.

## Roles and permissions

The host can reveal cards, start a new round, manage room options and the estimation topic, and close the room for everyone. Through the person icon (with the small arrow) of another eligible participant, the host opens a menu to transfer the host role, toggle spectator status or remove that participant. The server authorizes these actions; guests and spectators cannot use host actions, and invalid self-actions are not offered.

Active participants can vote. Spectators follow without voting and can enable “Participate” in their own menu. The host can also change their status. The status is retained when reconnecting with the same existing participant identity.

If the host actually leaves or does not return, the room lifecycle can transfer the role. A former host does not automatically reclaim it after returning later.

## Round history

Every reveal adds an entry to the history: topic, optional link, average, median, range, distribution, how many of the eligible participants voted and whether it was a consensus. It never contains names or individual votes. Everyone in the room can read it; only the host can export it.

- Revealing the same topic and link again (for example after a clarifying discussion) overwrites that entry and counts the estimation rounds. A changed topic text or link starts a new entry. Rounds without a topic are always separate entries.
- The entry is written once at the reveal and does not change afterwards; the entry of the current round is marked “live” until the next round starts.
- The history keeps the last 100 rounds. Hosts can turn recording off (“Remember history”); existing entries stay.
- **Export (host):** CSV (semicolon-separated, UTF-8, decimal separator follows the interface language) or JSON. The export also contains the reveal time.

**Is the history stored permanently?** No. It exists only in the server’s memory and is gone when the host closes the room, 48 hours after someone was last in it, or when the server restarts. Export it before leaving.

## Connection, return and room data

The app synchronizes through WebSocket and automatically attempts to reconnect after short interruptions. Refresh, Back navigation or reopening in the same browser can restore the same participation, including its vote and spectator status. The browser stores a room-specific resume proof for this purpose; the display name alone is insufficient.

If durable browser storage is blocked, the app shows a notice and recovery may be limited to the current tab or page lifetime. After “Leave room”, removal by the host or room closure, the old proof is invalid. A server deployment can also interrupt active rooms and require a deliberate new join.

Room lifetime and recoverability depend on server configuration. The server can persist room snapshots, but this does not guarantee a retention period. Planning Poker is not an authoritative ticket or results archive.

On public pages, a “Return to room” link can appear in the same browser tab while a valid return target is stored (on the About page also above the closing call-to-action). “Leave room” exits only your session. The host action “Close room for everyone” ends the session for everyone.

## Keep screen on (phones and tablets)

In a room, the screen of phones and tablets stays on so that the device does not lock during estimation. After 20 minutes without activity in the room it may turn off again. Switch this off in the menu under “Personal functions” with “Keep screen on”; the browser remembers the choice. The switch only appears if the browser supports the feature (iPhone with iOS 16.4 or later). In Low Power Mode the device may refuse it, and the menu says so.

## Keyboard operation

There are no global number, reveal or reset shortcuts.

- Buttons and cards: focus with `Tab`; activate with `Enter` or `Space`.
- Menus: `Escape` closes them; the participant action menu also supports arrow keys, `Home` and `End`.
- Topic editor: `Enter` saves and `Escape` cancels.

## Troubleshooting

- **Cannot select a card:** check spectator status and connection; after reveal, wait for the next round.
- **Changes are missing:** verify the room ID, allow reconnection to complete or reload. Proxies/firewalls may block WebSocket.
- **Name already in use:** display names alone are not identities. Use the existing invitation and browser session or choose a unique name.
- **Participation cannot be resumed:** deliberately join again through the invitation. An old proof or one issued for another room cannot be transferred.

## Example round

A team opens a room, enters a user story as the estimation topic and selects Fibonacci (Scrum basic). Every active participant votes privately while a spectator follows without voting. After reveal, the team discusses different values and starts another round. Results are recorded in the relevant issue tracker when needed.

## Glossary

| Term | Meaning |
|---|---|
| Story Points | team-specific relative size, not a fixed unit of time |
| Host | participant with room control and administration permissions |
| Spectator | participant who follows the room without voting |
| Consensus | agreement among considered numeric votes under the rules above |
| Special card | deliberately selected non-numeric signal that discussion is needed |

## Help and links

- [Application](https://planning-poker.at/)
- [Source and issues](https://github.com/nox-vobiscum/planning-poker)
- [Documentation index](INDEX.md)

Last updated: October 2026
