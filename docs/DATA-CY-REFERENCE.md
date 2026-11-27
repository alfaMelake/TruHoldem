# TruHoldem Data-CY Attribute Reference

## Overview
All Angular components have been updated with comprehensive `data-cy` attributes for reliable Cypress E2E testing. This document provides a complete reference of all selectors.

---

## Home Page (`/`)
| Selector | Element | Description |
|----------|---------|-------------|
| `data-cy=home-page` | Container | Main home page container |
| `data-cy=logo` | Logo wrapper | Logo container |
| `data-cy=app-title` | h1 | Application title |
| `data-cy=tagline` | p | Tagline text |
| `data-cy=cta-section` | Section | Call-to-action section |
| `data-cy=welcome-message` | div | Welcome back message (logged in) |
| `data-cy=action-buttons` | div | Action buttons container (logged in) |
| `data-cy=new-game-btn` | button | Play Now button |
| `data-cy=leaderboard-btn` | button | Leaderboard button |
| `data-cy=history-btn` | button | Hand History button |
| `data-cy=auth-buttons` | div | Auth buttons (logged out) |
| `data-cy=login-btn` | button | Login button |
| `data-cy=register-btn` | button | Register button |
| `data-cy=guest-play-btn` | button | Play as guest button |
| `data-cy=features-section` | Section | Features section |
| `data-cy=feature-ai` | div | AI feature card |
| `data-cy=feature-stats` | div | Stats feature card |
| `data-cy=feature-compete` | div | Compete feature card |
| `data-cy=feature-replay` | div | Replay feature card |

---

## Games (`/lobby`)
A phone's choice of games. Anywhere wider, `/lobby` goes to `/tables`.

| Selector | Element | Description |
|----------|---------|-------------|
| `data-cy=game-types-page` | Container | The boxes, one a kind of game |
| `data-cy=game-tournaments` | a | To the tournaments |
| `data-cy=game-holdem` | a | To the cash tables |

---

## Cash Tables (`/tables`)
| Selector | Element | Description |
|----------|---------|-------------|
| `data-cy=lobby-page` | Container | The whole page |
| `data-cy=lobby-table` | ul | The tables listed |
| `data-cy=table-card` | li | One table |
| `data-cy=table-row-open` | button | A table's name; opens it to watch |
| `data-cy=table-average-pot` | span | Its average pot over the last hour |
| `data-cy=join-table-btn` | button | Its buy-in |
| `data-cy=return-table-btn` | button | Back to your seat there |
| `data-cy=table-search` | input | Search. On a phone, only while searching |
| `data-cy=table-sort` | div | The orders to choose from. Not on a phone |
| `data-cy=sort-{name,stakes,seats,buyIn,players}` | button | One of them |
| `data-cy=clear-filters-btn` | button | Clear the filters. Not on a phone |
| `data-cy=page-back-btn` | button | Phone: the arrow in the bar, here and on the tournaments |
| `data-cy=search-btn` | button | Phone: opens and closes the search |
| `data-cy=list-bar` | div | Phone: the strip over the tables |
| `data-cy=buyin-order-btn` | button | Phone: lowest buy-in first, or highest |
| `data-cy=table-count` | span | Phone: how many tables are listed |
| `data-cy=filters-btn` | button | Phone: to the filters |
| `data-cy=filters-in-use` | span | Phone: the dot that says some filter is on |
| `data-cy=filters-page` | div | Phone: the filters (`/tables?filters=open`) |
| `data-cy=filter-stakes-{any,micro,low,mid,high}` | input | Stakes |
| `data-cy=filter-seats-{any,2,4,6,8,9}` | input | Table size |
| `data-cy=filter-full`, `data-cy=filter-empty` | input | Whether full and empty tables are shown |
| `data-cy=filters-reset-btn` | button | Puts the filters back |
| `data-cy=filters-done-btn` | button | Back to the tables, saying how many there are |

---

## Game Table (`/game`)
| Selector | Element | Description |
|----------|---------|-------------|
| `data-cy=poker-table` | Container | Main game table |
| `data-cy=loading-overlay` | app-loading-screen | The logo, over everything under the header until there is a table |
| `data-cy=error-notification` | div | Error notification |
| `data-cy=game-info-bar` | div | Game info bar |
| `data-cy=game-phase` | div | Phase indicator |
| `data-cy=phase-value` | span | Current phase text |
| `data-cy=pot-display` | div | The whole pot, over the board |
| `data-cy=pot-value` | span | Pot amount |
| `data-cy=pot-chips` | div | The chips already in the pot, under the board, while there are any |
| `data-cy=pot-chips-value` | span | What those chips come to: the pot less the bets still in front of the seats |
| `data-cy=pot-breakdown` | div | The pot divided into main and side pots, shown only when there is more than one |
| `data-cy=side-pot` | span | One of those pots: its label and amount; hover or long-press says who can win it (after the hand, who did) |
| `data-cy=hand-number` | div | Hand number |
| `data-cy=current-bet` | div | Current bet |
| `data-cy=player-seat` | div | Player seat |
| `data-cy=human-seat` | div | Human player seat |
| `data-cy=bot-seat-{n}` | div | Bot player seat |
| `data-cy=dealer-button` | div | Dealer button |
| `data-cy=player-cards` | div | Player cards container |
| `data-cy=player-card` | div | Individual player card |
| `data-cy=hero-card-slot` | span | One of your own cards; `is-shown` while the table can see it |
| `data-cy=hero-card-show` | button | The top half of one of your cards: shows it to the table, or hides it again |
| `data-cy=hero-card-eye` | app-icon | The eye over one of your cards that the table can see |
| `data-cy=player-info` | div | Player info |
| `data-cy=player-name` | div | Player name |
| `data-cy=turn-indicator` | span | Turn indicator |
| `data-cy=player-chips` | span | Player chips, as plain digits |
| `data-cy=player-all-in` | span | "All-In", in place of a stack with nothing left in it |
| `data-cy=player-bet` | div | Player bet: its chips standing on its amount |
| `data-cy=player-status` | div | Why a seat is out of the hand, e.g. "Fold", over its picture |
| `data-cy=hand-label` | div | What a face-up hand comes to so far, under its nameplate |
| `data-cy=community-cards` | div | Community cards section |
| `data-cy=community-cards-container` | div | Cards container |
| `data-cy=community-card` | div | Individual community card |
| `data-cy=card-placeholder` | div | Card placeholder |
| `data-cy=actions-section` | div | Actions section |
| `data-cy=action-buttons` | div | Action buttons |
| `data-cy=fold-btn` | button | Fold button |
| `data-cy=check-btn` | button | Check button |
| `data-cy=call-btn` | button | Call button |
| `data-cy=all-in-btn` | button | All-in button |
| `data-cy=straddle-buttons` | div | In place of the action buttons while the viewer decides whether to straddle |
| `data-cy=straddle-decline-btn` | button | Declines the straddle, which ends the straddles for this hand |
| `data-cy=straddle-btn` | button | Straddles, to the amount it shows; in the Bet button's place |
| `data-cy=raise-input-component` | component | Raise input component |
| `data-cy=waiting-message` | div | Waiting message |
| `data-cy=folded-message` | div | Folded message |
| `data-cy=waiting-for-bb-message` | span | A new or returning seat that waits for the big blind to reach it before it is dealt in |
| `data-cy=post-blind-now-btn` | button | Posts the big blind (and a missed small blind, dead) to be dealt in next hand |
| `data-cy=wait-for-bb-btn` | button | Takes back "post now" and waits for the big blind again |
| `data-cy=sitting-out-message` | span | The viewer is sitting out (hidden while waiting for the big blind) |
| `data-cy=hand-strength` | div | What the viewer is holding |
| `data-cy=hand-strength-value` | strong | Named hand, e.g. "Two Pair, Kings and Fives" |
| `data-cy=next-hand-countdown` | div | Seconds until the next hand |
| `data-cy=back-to-lobby-btn` | button | Leave the table and return to the lobby |
| `data-cy=home-btn` | button | Back to the lobby, with the tables left open |

### Idle table
A table with fewer than two players cannot deal, and says so rather than showing a felt
that looks like a stalled hand.

| Selector | Element | Description |
|----------|---------|-------------|
| `data-cy=table-empty` | div | Empty-felt message shown before the first hand |
| `data-cy=waiting-for-players` | div | HUD chip: table is short of players |
| `data-cy=table-idle-bar` | div | Action bar replacement while no hand is live |
| `data-cy=waiting-for-players-message` | div | "Waiting for another player to join" |
| `data-cy=about-to-deal-message` | div | Enough players seated, deal imminent |

### Hand Result
A finished hand is announced on the seat that won it rather than in a popup over the
table, so the badge sits next to the cards and the stack it is talking about.

| Selector | Element | Description |
|----------|---------|-------------|
| `data-cy=win-badge` | div | Tag over the winner's cards (single-winner pots only) |
| `data-cy=win-amount` | span | Amount won |

---

## Sizing a bet
Beside the actions on a screen with room for it. On a phone there is none of it until
Raise is pressed: the keypad and the slider then open over the table, the quick amounts
take the place of Fold and Call, and Raise becomes the bet itself.

| Selector | Element | Description |
|----------|---------|-------------|
| `data-cy=raise-btn` | button | Makes the bet; on a phone, opens the sizing first, and is there only on the player's turn |
| `data-cy=bet-sizing` | div | Quick amounts and the slider (not on a phone) |
| `data-cy=raise-slider` | input | The slider in it |
| `data-cy=raise-input` | button | The amount, which opens the keypad (not on a phone) |
| `data-cy=bet-keypad` | div | Keypad |
| `data-cy=key-{key}` | button | A key of it |
| `data-cy=raise-panel` | div | Keypad and slider, over the table (phone) |
| `data-cy=bet-slider` | app-bet-slider | The least that may be bet at the bottom, the stack at the top (phone) |
| `data-cy=raise-presets` | div | Quick amounts in place of Fold and Call (phone) |
| `data-cy=raise-back` | button | Back to Fold and Call (phone) |

---

## Leaderboard (`/leaderboard`)
| Selector | Element | Description |
|----------|---------|-------------|
| `data-cy=leaderboard-page` | Container | Main container |
| `data-cy=leaderboard-header` | div | Header section |
| `data-cy=leaderboard-title` | h2 | Title |
| `data-cy=category-tabs` | div | Category tabs |
| `data-cy=tab-{category}` | button | Category tab |
| `data-cy=leaderboard-content` | div | Content area |
| `data-cy=leaderboard-table` | table | Data table |
| `data-cy=leaderboard-body` | tbody | Table body |
| `data-cy=leaderboard-row` | tr | Table row |
| `data-cy=leaderboard-row-{n}` | tr | Specific row |
| `data-cy=player-rank` | td | Player rank |
| `data-cy=rank-badge` | span | Rank badge |
| `data-cy=player-cell` | td | Player cell |
| `data-cy=player-name` | span | Player name |
| `data-cy=player-title` | span | Player title |
| `data-cy=stat-cell` | td | Stat cell |
| `data-cy=loading-state` | div | Loading state |
| `data-cy=empty-state` | div | Empty state |
| `data-cy=player-search-section` | div | Search section |
| `data-cy=player-search-input` | input | Search input |
| `data-cy=player-search-btn` | button | Search button |
| `data-cy=search-results` | div | Search results |
| `data-cy=search-result-item` | div | Result item |
| `data-cy=player-detail-modal` | div | Detail modal |

---

## Hand History (`/history`)
| Selector | Element | Description |
|----------|---------|-------------|
| `data-cy=history-page` | Container | Main container |
| `data-cy=history-header` | div | Header section |
| `data-cy=history-title` | h1 | Title |
| `data-cy=loading-state` | div | Loading state |
| `data-cy=error-state` | div | Error state |
| `data-cy=empty-state` | div | Empty state |
| `data-cy=stats-summary` | div | Stats summary |
| `data-cy=total-hands-value` | span | How many recent hands are listed |
| `data-cy=total-winnings-value` | span | What those hands came to, won less put in |
| `data-cy=win-rate-value` | span | Win rate |
| `data-cy=history-list` | div | History list |
| `data-cy=hand-card` | a | Hand card |
| `data-cy=hand-card-{n}` | a | Specific card |
| `data-cy=hand-info` | div | Hand info |
| `data-cy=hand-number` | span | Hand number |
| `data-cy=hand-result` | span | Won, lost, or folded for nothing |
| `data-cy=hand-net` | span | What the hand came to for the player |
| `data-cy=hand-details` | div | Details |
| `data-cy=hand-type` | span | Hand type |
| `data-cy=hand-pot` | span | Pot size |
| `data-cy=hand-date` | span | Date |
| `data-cy=replay-hint` | span | Replay hint |
| `data-cy=back-to-home-btn` | a | Back button |
| `data-cy=scope-cash` | button | Show cash-game hands (the default) |
| `data-cy=scope-tournament` | button | Show tournament hands, kept apart from cash |
| `data-cy=my-tournaments-link` | a | To the player's tournament results |

---

## Tournament table (`/tournaments/:id/play`)
The tournament's own table page, separate from the cash table. The felt, seats and betting
controls keep the cash table's hooks (`fold-btn`, `raise-btn`, `seat-{n}`, ...).

| Selector | Element | Description |
|----------|---------|-------------|
| `data-cy=tournament-table` | div | The page |
| `data-cy=players-left` | dd | Entries left of entries made |
| `data-cy=my-stack` | dd | Your stack, in chips and big blinds |
| `data-cy=my-rank` | dd | Your rank by chips |
| `data-cy=to-the-money` | dd | Entries to go out before the rest are paid |
| `data-cy=in-the-money` | dd | Shown once everyone left is paid |
| `data-cy=tournament-notice` | div | A move, bust or result, for a few seconds |
| `data-cy=hand-for-hand` | div | Hand-for-hand on the bubble |
| `data-cy=final-table-pending` | div | The final table forms when every table finishes its hand |
| `data-cy=rebuy-offer` / `rebuy-btn` | div / button | Out of chips: rebuy within the window |
| `data-cy=addon-btn` | button | The add-on, at the break |
| `data-cy=reenter-btn` | button | A new entry while late registration is open |
| `data-cy=place-pending` | p | Out before the field is final: place settled later |
| `data-cy=panel-payouts` | section | Payouts; `payouts-provisional` until the field is final |
| `data-cy=panel-time-bank` | dd | Your time bank |
| `data-cy=tournament-table-name` | span | "Table N" on the table's own bar |
| `data-cy=tournament-table-stakes` | span | Blinds and the big blind ante |
| `data-cy=dead-button` | div | The button on an empty seat (dead) |
| `data-cy=dead-button-chip` | span | "Dead button" on the table's bar |
| `data-cy=time-bank-badge` | span | A seat spending its time bank |
| `data-cy=my-time-bank` | div | Your time bank in the dock |

---

## Tournament lobby and form (`/tournaments/:id`)
| Selector | Element | Description |
|----------|---------|-------------|
| `data-cy=edit-btn` | button | Edit settings (organiser before the start, administrator) |
| `data-cy=join-waitlist-btn` / `leave-waitlist-btn` | button | The waiting list |
| `data-cy=waitlist-position` | span | Your place on it |
| `data-cy=registration-opens` | span | When registration opens |
| `data-cy=manage-btn` | a | To the admin page (administrators) |
| `data-cy=cancel-reason` | textarea | Why it is cancelled |
| `data-cy=payouts-provisional` / `payouts-final` | p | Whether the payouts can still change |
| `data-cy=tournament-form` | form | Every setting, for creating and editing |
| `data-cy=preset-{TYPE}` | button | Sit & Go, Freezeout, Rebuy, Re-entry |
| `data-cy=seats-select` | select | 2 to 9 seats a table |
| `data-cy=custom-blinds` / `level-editor` / `add-level` | input / div / button | A blind structure of your own, big blind antes |
| `data-cy=custom-payouts` / `payout-editor` / `payout-total` | input / div / span | Payout percentages of your own |
| `data-cy=time-bank-input` / `waitlist-toggle` | input | Time bank; waiting list |
| `data-cy=form-problems` | ul | What is wrong with the settings |

---

## My tournaments (`/tournaments/history/me`)
| Selector | Element | Description |
|----------|---------|-------------|
| `data-cy=tournament-history` | div | The page |
| `data-cy=history-totals` | dl | Played, cashes, wins, best and average finish, prizes, net |
| `data-cy=history-row` | a | One entry and its result |
| `data-cy=history-finish` | span | Its place, or why it has none |

---

## Administration (`/admin`)
Administrators only: the route is guarded, and the server checks the role on every call.

| Selector | Element | Description |
|----------|---------|-------------|
| `data-cy=admin-layout` | div | Navigation rail and section |
| `data-cy=admin-nav-tournaments` / `admin-nav-audit` | a | Sections |
| `data-cy=admin-overview` | div | Tournaments by status |
| `data-cy=count-{STATUS}` | div | How many in that status |
| `data-cy=admin-section-{group}` | section | in-progress, scheduled, completed, cancelled |
| `data-cy=admin-tournament-row` | a | One tournament |
| `data-cy=admin-new-tournament` | a | Create one |
| `data-cy=admin-detail` | div | One tournament in full |
| `data-cy=admin-start` / `admin-pause` / `admin-resume` / `admin-cancel` / `admin-run-director` | button | Lifecycle |
| `data-cy=admin-tab-{tab}` | button | overview, entries, waitlist, tables, results, events, audit |
| `data-cy=admin-integrity` / `admin-integrity-warning` | section / div | Chips and places checked |
| `data-cy=admin-close-late-reg` / `admin-extend-late-reg` / `admin-end-rebuys` | button | Periods |
| `data-cy=admin-entry-{name}` | div | An entry, with `admin-remove-entry` and `admin-disqualify` |
| `data-cy=admin-add-username` / `admin-add-player` | input / button | Register a player |
| `data-cy=admin-transfer-from` / `admin-transfer-to` / `admin-transfer` | select / button | Correct a chip error |
| `data-cy=admin-table-{n}` / `admin-void-hand` | section / button | A live table; void its hand |
| `data-cy=admin-promote` / `admin-remove-waiting` | button | The waiting list |
| `data-cy=admin-confirm` | div | Confirm, with `admin-confirm-reason`, `admin-confirm-value`, `admin-confirm-btn` |
| `data-cy=admin-notice` / `admin-action-error` | div | What happened, or why it was refused |
| `data-cy=admin-audit-page` / `admin-audit-row` / `admin-audit-filter` | div / div / input | The audit log |

---

## Hand Replay (`/replay/:id`)
| Selector | Element | Description |
|----------|---------|-------------|
| `data-cy=hand-replay-page` | Container | Main container |
| `data-cy=replay-header` | div | Header |
| `data-cy=replay-title` | h3 | Title |
| `data-cy=replay-content` | div | Content |
| `data-cy=players-section` | div | Players section |
| `data-cy=replay-player-card` | div | Player card |
| `data-cy=replay-player-{n}` | div | Specific player |
| `data-cy=hole-cards-visible` | div | The viewer's own cards, or cards the table was shown |
| `data-cy=hole-cards-hidden` | div | Cards face down |
| `data-cy=player-status-out` | div | A seat that sat the hand out |
| `data-cy=board-section` | div | Board section |
| `data-cy=replay-phase` | div | Phase |
| `data-cy=replay-community-cards` | div | Community cards |
| `data-cy=replay-pot-display` | div | Pot display |
| `data-cy=current-action-display` | div | Current action |
| `data-cy=winner-display` | div | Winner display |
| `data-cy=action-timeline` | div | Timeline |
| `data-cy=timeline-scroll` | div | Timeline scroll |
| `data-cy=timeline-item` | div | Timeline item |
| `data-cy=replay-controls` | div | Controls |
| `data-cy=progress-bar` | div | Progress bar |
| `data-cy=control-buttons` | div | Control buttons |
| `data-cy=reset-btn` | button | Reset |
| `data-cy=prev-btn` | button | Previous |
| `data-cy=play-pause-btn` | button | Play/Pause |
| `data-cy=next-btn` | button | Next |
| `data-cy=end-btn` | button | End |
| `data-cy=speed-select` | select | Speed select |
| `data-cy=show-cards-checkbox` | input | Show cards |

---

## Settings (`/settings`)
| Selector | Element | Description |
|----------|---------|-------------|
| `data-cy=settings-page` | Container | Main container |
| `data-cy=settings-title` | h2 | Title |
| `data-cy=sound-settings-section` | section | Sound settings |
| `data-cy=sound-enabled-toggle` | input | Sound toggle |
| `data-cy=volume-slider` | input | Volume slider |
| `data-cy=display-settings-section` | section | Display settings |
| `data-cy=card-animation-toggle` | input | Card animation |
| `data-cy=chip-animation-toggle` | input | Chip animation |
| `data-cy=table-color-options` | div | Table colors |
| `data-cy=card-back-options` | div | Card backs |
| `data-cy=gameplay-settings-section` | section | Gameplay |
| `data-cy=auto-muck-toggle` | input | Auto-muck |
| `data-cy=pot-odds-toggle` | input | Pot odds |
| `data-cy=confirm-actions-toggle` | input | Confirm actions |
| `data-cy=timing-settings-section` | section | Timing |
| `data-cy=time-limit-select` | select | Time limit |
| `data-cy=auto-fold-toggle` | input | Auto-fold |
| `data-cy=reset-defaults-btn` | button | Reset defaults |
| `data-cy=test-sound-btn` | button | Test sound |

---

## Authentication (`/auth/login`, `/auth/register`)

### Login
| Selector | Element | Description |
|----------|---------|-------------|
| `data-cy=login-page` | Container | Main container |
| `data-cy=login-card` | div | Login card |
| `data-cy=login-form` | form | Login form |
| `data-cy=phone-input` | input | Phone number |
| `data-cy=password-input` | input | Password input |
| `data-cy=toggle-password-btn` | button | Toggle password |
| `data-cy=remember-me-checkbox` | input | Remember me |
| `data-cy=login-submit-btn` | button | Submit |
| `data-cy=switch-to-register-btn` | button | Switch to register |

### Register
| Selector | Element | Description |
|----------|---------|-------------|
| `data-cy=register-page` | Container | Main container |
| `data-cy=register-card` | div | Register card |
| `data-cy=register-form` | form | Register form |
| `data-cy=username-input` | input | Username |
| `data-cy=phone-input` | input | Phone number |
| `data-cy=password-input` | input | Password |
| `data-cy=terms-note` | p | Terms and privacy note |
| `data-cy=register-submit-btn` | button | Submit |
| `data-cy=switch-to-login-btn` | a | Switch to login |

---

## 404 Page
| Selector | Element | Description |
|----------|---------|-------------|
| `data-cy=not-found-page` | Container | Main container |
| `data-cy=error-code` | h1 | 404 code |
| `data-cy=error-title` | h2 | Error title |
| `data-cy=error-message` | p | Error message |
| `data-cy=go-home-btn` | a | Go home button |
| `data-cy=start-game-btn` | a | Start game button |

---

## Usage Examples

```typescript
// Click start game button
cy.get('[data-cy=start-game-btn]').click();

// Check pot value
cy.get('[data-cy=pot-value]').should('contain', '$100');

// Verify phase
cy.get('[data-cy=phase-value]').should('contain', 'Flop');

// Perform fold action
cy.get('[data-cy=fold-btn]').click();

// Bet 200
cy.get('[data-cy=raise-input]').click();
cy.get('[data-cy=key-2]').click();
cy.get('[data-cy=key-0]').click().click();
cy.get('[data-cy=raise-btn]').click();

// Check community cards
cy.get('[data-cy=community-card]').should('have.length', 3);
```

---

## Best Practices

1. **Always prefer data-cy selectors** over class or ID selectors
2. **Use specific selectors** like `data-cy=fold-btn` instead of generic ones
3. **Use indexed selectors** for dynamic elements: `data-cy=player-card-{n}`
4. **Combine with assertions** for robust tests
5. **Wait for elements** before interacting: `cy.get('[data-cy=action-buttons]', { timeout: 10000 })`

