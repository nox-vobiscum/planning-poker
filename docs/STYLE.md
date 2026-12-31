# UI Style Guide (Tokens & Layout)

This document defines the design tokens and layout rules used across the app.  
The goal is to keep contributions consistent and make global tweaks easy.

## Principles
- **Clarity over decoration**: content and decisions first.
- **Consistency via tokens**: never hard-code ad-hoc sizes if a token exists.
- **Accessible by default**: readable line-heights, contrast, and tap targets.

## Visual semantics

- System states use quiet, neutral and monochrome symbols. They must not look like deliberate votes or game actions.
- Selected estimates and special cards may use distinctive color or personality when this communicates meaning.
- Results remain factual and restrained. The consensus celebration symbol is an intentional exception.
- Icons convey information or an available action; avoid purely decorative icons and never reuse voting semantics for system status.

## Room layout

- **Desktop (above 768 px):** one centered container of at most 960 px with two columns. The left column holds the topic, then either the compact card hand (voting) or the compact result block (after reveal the cards are hidden), then the action row. The right column (320 px) holds the participant list with 38 px rows on its own panel surface.
- **Voting row:** all cards (numbers, “?”, “∞”, special cards) share one size, 44 px high, eight per row. The action row carries “Reveal cards” (host) or a waiting hint (guests), a small “x / y voted” hint and the own vote at the right. Voting progress is intentionally not a large element.
- **Result block:** average, median and range on the left (median and range 1.35 rem, the average about 12 % larger), a thin divider, then the distribution (value chip with count, a count-only “No vote” chip, the special-card summary and “x / y voted”, amber when someone did not vote). A consensus replaces median, range and distribution by a green-tinted block (“Consensus”, “All n chose x”).
- **Participant menu:** for the host the person silhouette is the button (tile with a small caret marker, `aria-haspopup`, `aria-expanded`); it opens the participant action menu. Long names are cut with an ellipsis and carry the full name as `title`.
- **Phone (768 px and below):** content stacks; participants use two columns (one column from ten participants, or as soon as a name would be cut off). Up to 600 px the header row holds logo, room name, history and menu; there is no separate bar with the own name and the room name. The room name shrinks from 16 to 12 px and uses two lines from 13 px down; a tap shows it in full with the own name and the room status. “Reveal cards” / the new-round buttons (two equal ones while a topic is set, stacked full width up to 600 px), the voted hint, the own vote and the horizontally scrollable card row sit in a bottom dock. The cards there are large (80 px high, one size for numbers and specials). The row is start-aligned (so the first card is reachable), the width is derived so that about half of the next card peeks in at the right edge, and a right/left edge fade, a chevron (hidden after the first scroll) and a thin scroll track make the sideways scroll visible; touch picks a card on tap only, so a swipe never casts a vote; the participant menu opens as a bottom sheet. The footer is not fixed on phones. On the room page up to 600 px the global 2 rem body gutter is dropped: header, panels and dock sit 16 px (at least the iOS safe area) from the screen edge, so the content uses about 92 % of a 393 px screen instead of 76 %.
- **Phone held sideways (at most 500 px high, 480 to 960 px wide):** the dock is one row of about 57 px, also above 768 px width: cards (46 × 44 px, swipe sideways) on the left, voting state and "Reveal" on the right. The own card stays at the edge while swiping, so "Your vote" is dropped. Texts with a short form use `.label-wide` / `.label-short`; the accessible name keeps the long one. The height decides, so tablets, desktop windows and upright phones with an open keyboard keep their layout.
- **Share dialog:** QR code on white in both themes with the standard border of 4 modules, below it the PIN choice (host of a permanent room), one sentence on what the link does, the link and the buttons. Code and text stand side by side on phones held sideways.
- **Settings menu:** a framed popover below the header without a title row or close button; Escape or a tap outside closes it and the panel itself takes the initial focus (`aria-label` names the dialog). Rows are about 36 px high and the switches 36 × 20 px.
- **History drawer:** on desktop a floating flap (12 px inset top and bottom, rounded left corners, flush right edge, restrained shadow) that reads as one unit with the edge tab; the header controls (Export, collapse) are both 36 px high and the collapse button shows the double chevron (a single chevron down on the phone bottom sheet).

## Editorial language

- German user-facing text uses natural inclusive wording such as `Teilnehmende`, `Zuschauende`, `Nutzende` or direct address.
- Established English product and role terms remain unchanged in German, including `Host`, `Scrum Master`, `Product Owner`, `Developer`, `Stakeholder`, `Planning Poker`, `Story Points` and `User Story`.
- English text expresses the same behavior naturally rather than mirroring German sentence structure.
- Labels and documentation describe verified behavior without promises about fixed timing, persistence or availability.

## Tokens

Declare tokens in CSS (see snippet below). Suggested defaults:

| Token | Default | Notes |
|------|---------|-------|
| `--font-size-sm` | `0.875rem` | Small UI text / badges |
| `--font-size-md` | `1rem`     | Base body text |
| `--font-size-lg` | `1.125rem` | Prominent labels / section headers |
| `--lh-tight`     | `1.25`     | Controls / headers |
| `--lh-normal`    | `1.5`      | Body text |
| `--space-1`      | `0.25rem`  | XS spacing |
| `--space-2`      | `0.5rem`   | S spacing |
| `--space-3`      | `0.75rem`  | M spacing |
| `--space-4`      | `1rem`     | L spacing |
| `--radius-sm`    | `4px`      | Small rounding |
| `--radius-md`    | `8px`      | Default rounding |

## Appearance and preferences

- **Theme:** Light, Dark or System. System follows `prefers-color-scheme` and
  is represented by the absence of a `data-theme` attribute.
- Geometry, typography and surfaces use one shared set of interface tokens.

`ui-preferences.js` (`window.PPUI`) owns language and theme.
`menu.js` owns the menu lifecycle only. Presentation preferences are local to
each user and are not synchronized room settings.

## CSS boilerplate

Add this to your main stylesheet (e.g., `styles.css`):

```css
:root {
  --font-size-sm: 0.875rem;
  --font-size-md: 1rem;
  --font-size-lg: 1.125rem;

  --lh-tight: 1.25;
  --lh-normal: 1.5;

  --space-1: 0.25rem;
  --space-2: 0.5rem;
  --space-3: 0.75rem;
  --space-4: 1rem;

  --radius-sm: 4px;
  --radius-md: 8px;
}

/* Example usage */
.topbar {
  font-size: var(--font-size-md);
  line-height: var(--lh-tight);
  padding: var(--space-2) var(--space-3);
}

.button {
  font-size: var(--font-size-sm);
  line-height: var(--lh-tight);
  padding: calc(var(--space-1) + 2px) var(--space-2);
  border-radius: var(--radius-md);
}

.topic-row .topic-text {
  font-size: var(--font-size-md);
  line-height: var(--lh-normal);
}

/* Keep minimum tap targets across themes */
.button, .icon-button {
  min-height: 36px;
  min-width: 36px;
}
