import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { DecimalPipe } from '@angular/common';

import {
  HandSettlement,
  SettlementPot,
  potName,
  runItAnswerLabel,
  runItOutcomeLabel,
} from '../../model/hand-settlement';

/** A card as a record keeps it ("Th"), drawn: its rank, its suit, and whether the suit is red. */
interface CardFace {
  rank: string;
  suit: string;
  red: boolean;
}

const SUITS: Record<string, string> = { s: '♠', h: '♥', d: '♦', c: '♣' };

/** "Ah Kd" -> cards to draw; an empty or missing string draws none. */
export function cardFaces(text: string | null | undefined): CardFace[] {
  return (text ?? '').split(' ').filter(Boolean).map(card => ({
    rank: card.slice(0, -1) === 'T' ? '10' : card.slice(0, -1),
    suit: SUITS[card.slice(-1)] ?? card.slice(-1),
    red: card.endsWith('h') || card.endsWith('d'),
  }));
}

/**
 * How a hand was settled, from its permanent record: each run's board, every pot with what
 * each run's share of it came to and who won it, the chips given back, and every seat --
 * its cards where the reader may see them, what it put in and took out, and its answer to
 * running the board twice. Shown in a player's hand history and to administrators.
 */
@Component({
  selector: 'app-settlement-view',
  standalone: true,
  imports: [DecimalPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let s = settlement();
    <div class="settlement" data-cy="settlement-view">
      <dl class="facts">
        <div><dt>Outcome</dt><dd>{{ outcomeLabel() }}</dd></div>
        <div><dt>Boards</dt><dd data-cy="settlement-run-count">{{ s.runCount === 2 ? 'Run twice' : 'Run once' }}</dd></div>
        @if (s.runItOutcome) {
          <div><dt>Run it twice?</dt><dd data-cy="settlement-run-it-outcome">{{ outcomeOfQuestion() }}</dd></div>
        }
        <div><dt>In the pot</dt><dd class="num">{{ s.totalInPot | number }}</dd></div>
        @if (s.totalRefunded > 0) {
          <div><dt>Given back</dt><dd class="num">{{ s.totalRefunded | number }}</dd></div>
        }
        @if (s.totalRake > 0) {
          <div><dt>Rake</dt><dd class="num">{{ s.totalRake | number }}</dd></div>
        }
        <div><dt>Paid out</dt><dd class="num">{{ s.totalPaid | number }}</dd></div>
      </dl>

      @if (boards().length) {
        <div class="boards" data-cy="settlement-boards">
          @for (run of boards(); track run.run) {
            <div class="board-row" [attr.data-cy]="'settlement-board-' + run.run">
              <span class="label">{{ boards().length > 1 ? 'Run ' + run.run : 'Board' }}</span>
              <span class="cards">
                @for (card of faces(run.board); track $index) {
                  <span class="card" [class.red]="card.red">{{ card.rank }}{{ card.suit }}</span>
                }
              </span>
            </div>
          }
        </div>
      }

      <div class="pots">
        @for (pot of s.pots; track pot.index) {
          <section class="pot" data-cy="settlement-pot">
            <header class="pot-head">
              <span class="pot-name">{{ potLabel(pot.index) }}</span>
              <span class="num">{{ pot.amount | number }}</span>
              @if (pot.rake > 0) { <span class="muted small">rake {{ pot.rake | number }}</span> }
              <span class="muted small eligible">Could win it: {{ pot.eligible.join(', ') }}</span>
            </header>
            @for (share of pot.runShares; track share.run) {
              <div class="run-share" data-cy="settlement-run-share">
                @if (pot.runShares.length > 1) {
                  <span class="run-label">Run {{ share.run }} · <span class="num">{{ share.amount | number }}</span></span>
                }
                <span class="winners">
                  @for (p of payoutsOn(pot, share.run); track p.playerId) {
                    <span class="winner" data-cy="settlement-payout">
                      <strong>{{ p.playerName }}</strong> <span class="num">{{ p.amount | number }}</span>
                      @if (p.hand) { <span class="muted">· {{ p.hand }}</span> }
                    </span>
                  } @empty {
                    <span class="muted">Nobody paid</span>
                  }
                </span>
              </div>
            }
          </section>
        }
      </div>

      @if (s.refunds.length) {
        <div class="refunds" data-cy="settlement-refunds">
          @for (r of s.refunds; track $index) {
            <span><strong>{{ r.playerName }}</strong> got <span class="num">{{ r.amount | number }}</span> back ·
              <span class="muted">{{ r.reason === 'UNCALLED' ? 'nobody called it' : 'nobody left could win it' }}</span></span>
          }
        </div>
      }

      <div class="scroll">
        <table class="seats" data-cy="settlement-seats">
          <thead>
            <tr>
              <th>Seat</th><th>Cards</th><th class="num">Put in</th>
              @if (s.totalRefunded > 0) { <th class="num">Back</th> }
              <th class="num">Won</th>
              <th class="num">Net</th>
              @if (s.runItOutcome) { <th>Run it twice?</th> }
            </tr>
          </thead>
          <tbody>
            @for (seat of s.seats; track seat.playerId) {
              <tr [class.mine]="seat.mine" data-cy="settlement-seat">
                <td>{{ seat.playerName }}
                  @if (seat.folded) { <span class="muted small">folded</span> }
                  @if (seat.allIn) { <span class="muted small">all in</span> }
                </td>
                <!-- The flex row sits inside the cell: a cell laid out as flex stops being a table cell. -->
                <td><span class="cards">
                  @for (card of faces(seat.holeCards); track $index) {
                    <span class="card" [class.red]="card.red">{{ card.rank }}{{ card.suit }}</span>
                  } @empty {
                    <span class="muted">—</span>
                  }
                </span></td>
                <td class="num">{{ seat.putIn + seat.deadMoney | number }}</td>
                @if (s.totalRefunded > 0) { <td class="num">{{ seat.refunded | number }}</td> }
                <td class="num">{{ seat.won | number }}</td>
                <td class="num" [class.up]="seat.net > 0" [class.down]="seat.net < 0">{{ signed(seat.net) }}</td>
                @if (s.runItOutcome) {
                  <td data-cy="settlement-seat-answer">{{ answer(seat.runItChoice) }}</td>
                }
              </tr>
            }
          </tbody>
        </table>
      </div>
    </div>
  `,
  styles: [`
    :host { display: block; }
    .settlement { display: flex; flex-direction: column; gap: var(--space-4); }
    .facts { display: flex; flex-wrap: wrap; gap: var(--space-3) var(--space-5); margin: 0; }
    .facts div { display: flex; flex-direction: column; gap: 2px; }
    dt { color: var(--text-muted); font-size: var(--text-2xs); text-transform: uppercase; letter-spacing: 0.05em; }
    dd { margin: 0; color: var(--text-primary); font-size: var(--text-sm); }
    .num { font-family: var(--font-numeric); font-variant-numeric: tabular-nums; }
    .muted { color: var(--text-muted); }
    .small { font-size: var(--text-xs); }
    .boards { display: flex; flex-direction: column; gap: var(--space-2); }
    .board-row { display: flex; align-items: center; gap: var(--space-3); }
    .label, .run-label { min-width: 4.5rem; color: var(--text-secondary); font-size: var(--text-xs); }
    .cards { display: inline-flex; flex-wrap: nowrap; gap: 4px; }
    .card { display: inline-block; min-width: 2.1rem; padding: 2px 4px; border-radius: var(--radius-sm);
      background: #f6f7f9; color: #1a1d24; font-family: var(--font-numeric); font-size: var(--text-sm);
      font-weight: var(--weight-semibold); text-align: center; }
    .card.red { color: #c62f35; }
    .pots { display: flex; flex-direction: column; gap: var(--space-3); }
    .pot { display: flex; flex-direction: column; gap: var(--space-2); padding: var(--space-3);
      border: 1px solid var(--border-subtle); border-radius: var(--radius-md); background: var(--fill-subtle); }
    .pot-head { display: flex; flex-wrap: wrap; align-items: baseline; gap: var(--space-2) var(--space-3); }
    .pot-name { color: var(--text-primary); font-weight: var(--weight-semibold); font-size: var(--text-sm); }
    .eligible { flex-basis: 100%; }
    .run-share { display: flex; flex-wrap: wrap; align-items: baseline; gap: var(--space-2) var(--space-3);
      font-size: var(--text-sm); color: var(--text-primary); }
    .winners { display: flex; flex-wrap: wrap; gap: var(--space-1) var(--space-4); min-width: 0; }
    /* Name, amount and hand spaced by the layout: the template's bare spaces between them are dropped. */
    .winner { display: inline-flex; flex-wrap: wrap; align-items: baseline; column-gap: 0.4em; }
    .refunds { display: flex; flex-direction: column; gap: var(--space-1); font-size: var(--text-sm); color: var(--text-primary); }
    .scroll { overflow-x: auto; }
    .seats { width: 100%; border-collapse: collapse; font-size: var(--text-sm); color: var(--text-primary); }
    .seats th { color: var(--text-muted); font-size: var(--text-2xs); font-weight: var(--weight-semibold); text-transform: uppercase;
      letter-spacing: 0.05em; text-align: left; padding: var(--space-1) var(--space-2); white-space: nowrap; }
    .seats td { padding: var(--space-2); border-top: 1px solid var(--border-subtle); vertical-align: middle; white-space: nowrap; }
    .seats .num { text-align: right; }
    .seats tr.mine td { background: var(--accent-dim); }
    .up { color: var(--success); }
    .down { color: var(--text-secondary); }
  `],
})
export class SettlementViewComponent {
  readonly settlement = input.required<HandSettlement>();

  readonly outcomeLabel = computed(() => {
    switch (this.settlement().outcome) {
      case 'SHOWDOWN': return 'Showdown';
      case 'UNCONTESTED': return 'Won without a showdown';
      default: return 'Nobody left in the hand';
    }
  });

  readonly outcomeOfQuestion = computed(() => runItOutcomeLabel(this.settlement().runItOutcome));

  /** The boards dealt: none for a hand that ended before the flop. */
  readonly boards = computed(() => this.settlement().runs.filter(run => run.board?.trim()));

  faces = cardFaces;
  potLabel = potName;
  answer = runItAnswerLabel;

  /** The winners of a pot on one run. */
  payoutsOn(pot: SettlementPot, run: number) {
    return pot.payouts.filter(p => p.run === run);
  }

  signed(amount: number): string {
    return `${amount > 0 ? '+' : ''}${amount.toLocaleString('en-US')}`;
  }
}
