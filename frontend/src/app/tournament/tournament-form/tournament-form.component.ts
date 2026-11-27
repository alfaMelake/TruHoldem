import { ChangeDetectionStrategy, Component, computed, effect, input, output, signal, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { CreateTournamentRequest, MAX_SIT_AND_GO_SEATS, TournamentDetail } from '../../model/tournament';
import {
  FORMAT_PRESETS,
  FormatPreset,
  LevelRow,
  TournamentFormModel,
  defaultModel,
  fromDetail,
  nextLevel,
  problemsWith,
  starterLevels,
  toRequest,
} from './tournament-form.model';

/**
 * Every setting a tournament has, in one form: the format, the field, the blinds (a preset
 * or a structure of its own, with big blind antes), the start and registration, breaks,
 * rebuys and add-on, re-entries, the payouts, the waiting list and the time bank.
 *
 * Used to create a tournament and to change one before it starts, by its organiser and by
 * an administrator. It only gathers and checks the settings; whoever hosts it sends them,
 * and the server checks them again.
 */
@Component({
  selector: 'app-tournament-form',
  standalone: true,
  imports: [FormsModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form class="tournament-form" (ngSubmit)="submit()" data-cy="tournament-form">
      @if (!editing()) {
        <div class="presets" role="group" aria-label="Format">
          @for (preset of presets; track preset.label) {
            <button type="button" class="preset" [class.is-active]="model().type === preset.apply.type"
              (click)="applyPreset(preset)" [attr.data-cy]="'preset-' + preset.apply.type">
              <strong>{{ preset.label }}</strong>
              <span>{{ preset.hint }}</span>
            </button>
          }
        </div>
      } @else {
        <p class="field-hint">Format: <strong>{{ formatLabel() }}</strong>. It cannot change once the tournament exists.</p>
      }

      <label class="field-group">
        <span class="field-label">Name</span>
        <input class="form-control" name="name" required minlength="3" maxlength="100"
          [ngModel]="model().name" (ngModelChange)="set('name', $event)" data-cy="name-input" />
      </label>
      <label class="field-group">
        <span class="field-label">Description (optional)</span>
        <textarea class="form-control" name="description" rows="2" maxlength="500"
          [ngModel]="model().description" (ngModelChange)="set('description', $event)" data-cy="description-input"></textarea>
      </label>

      <div class="field-row">
        <label class="field-group">
          <span class="field-label">Buy-in (play chips)</span>
          <input class="form-control" type="number" name="buyIn" min="0"
            [ngModel]="model().buyIn" (ngModelChange)="set('buyIn', +$event)" data-cy="buyin-input" />
        </label>
        <label class="field-group">
          <span class="field-label">Starting stack</span>
          <input class="form-control" type="number" name="startingChips" min="100" max="100000"
            [ngModel]="model().startingChips" (ngModelChange)="set('startingChips', +$event)" data-cy="stack-input" />
        </label>
      </div>

      <div class="field-row">
        @if (!sitAndGo()) {
          <label class="field-group">
            <span class="field-label">Min players</span>
            <input class="form-control" type="number" name="minPlayers" min="2"
              [ngModel]="model().minPlayers" (ngModelChange)="set('minPlayers', +$event)" />
          </label>
        }
        <label class="field-group">
          <span class="field-label">{{ sitAndGo() ? 'Players (one table, 2 to ' + sitAndGoSeats + ')' : 'Max players' }}</span>
          <input class="form-control" type="number" name="maxPlayers" min="2" [max]="sitAndGo() ? sitAndGoSeats : 1000"
            [ngModel]="model().maxPlayers" (ngModelChange)="set('maxPlayers', +$event)" data-cy="max-players-input" />
        </label>
        @if (!sitAndGo()) {
          <label class="field-group">
            <span class="field-label">Seats per table</span>
            <select class="form-control" name="seatsPerTable" data-cy="seats-select"
              [ngModel]="model().seatsPerTable" (ngModelChange)="set('seatsPerTable', +$event)">
              @for (seats of seatOptions; track seats) {
                <option [ngValue]="seats">{{ seatLabel(seats) }}</option>
              }
            </select>
          </label>
        }
      </div>

      <fieldset class="group">
        <legend>Blinds</legend>
        <div class="radio-row">
          <label><input type="radio" name="blindMode" value="preset"
            [ngModel]="model().blindMode" (ngModelChange)="set('blindMode', $event)" /> A standard structure</label>
          <label><input type="radio" name="blindMode" value="custom" data-cy="custom-blinds"
            [ngModel]="model().blindMode" (ngModelChange)="set('blindMode', $event)" /> Levels of my own</label>
        </div>
        <div class="field-row">
          @if (model().blindMode === 'preset') {
            <label class="field-group">
              <span class="field-label">Structure</span>
              <select class="form-control" name="structure"
                [ngModel]="model().blindStructureType" (ngModelChange)="set('blindStructureType', $event)">
                <option value="TURBO">Turbo (5 min levels)</option>
                <option value="STANDARD">Standard (15 min levels)</option>
                <option value="DEEP">Deep stack (20 min levels)</option>
              </select>
            </label>
          }
          <label class="field-group">
            <span class="field-label">Level length (min)</span>
            <input class="form-control" type="number" name="levelDuration" min="1" max="120"
              [placeholder]="model().blindMode === 'preset' ? 'Structure default' : '15'"
              [ngModel]="model().levelDurationMinutes"
              (ngModelChange)="set('levelDurationMinutes', $event === null || $event === '' ? null : +$event)" />
          </label>
        </div>

        @if (model().blindMode === 'custom') {
          <div class="levels" data-cy="level-editor">
            <div class="level-head" aria-hidden="true"><span>Level</span><span>Small</span><span>Big</span><span>BB ante</span><span></span></div>
            @for (level of model().levels; track $index; let i = $index) {
              <div class="level-row" [attr.data-cy]="'level-' + (i + 1)">
                <span class="level-no numeric">{{ i + 1 }}</span>
                <input class="form-control" type="number" min="1" [name]="'sb' + i" [attr.aria-label]="'Level ' + (i + 1) + ' small blind'"
                  [ngModel]="level.smallBlind" (ngModelChange)="setLevel(i, { smallBlind: +$event })" />
                <input class="form-control" type="number" min="1" [name]="'bb' + i" [attr.aria-label]="'Level ' + (i + 1) + ' big blind'"
                  [ngModel]="level.bigBlind" (ngModelChange)="setLevel(i, { bigBlind: +$event })" />
                <label class="ante-check" [title]="'A big blind ante of ' + level.bigBlind">
                  <input type="checkbox" [name]="'ante' + i" [ngModel]="level.bbAnte" (ngModelChange)="setLevel(i, { bbAnte: $event })" />
                  <span class="numeric">{{ level.bbAnte ? level.bigBlind : '—' }}</span>
                </label>
                <button type="button" class="btn-icon" (click)="removeLevel(i)" [disabled]="model().levels.length <= 1"
                  [attr.aria-label]="'Remove level ' + (i + 1)">×</button>
              </div>
            }
            <div class="row-actions">
              <button type="button" class="btn btn-secondary btn-sm" (click)="addLevel()" data-cy="add-level">Add a level</button>
              <button type="button" class="btn btn-ghost btn-sm" (click)="resetLevels()">Start again</button>
            </div>
            <span class="field-hint">The ante is a big blind ante: the big blind pays it, once, for the whole table, and it
              equals the big blind. Past the last level the blinds keep rising by the same steps.</span>
          </div>
        }
      </fieldset>

      @if (!sitAndGo()) {
        <fieldset class="group">
          <legend>Start and registration</legend>
          <div class="radio-row">
            <label><input type="radio" name="startMode" value="manual"
              [ngModel]="model().startMode" (ngModelChange)="set('startMode', $event)" /> When it is started</label>
            <label><input type="radio" name="startMode" value="scheduled" data-cy="start-scheduled"
              [ngModel]="model().startMode" (ngModelChange)="set('startMode', $event)" /> At a set time</label>
          </div>
          @if (model().startMode === 'scheduled') {
            <label class="field-group">
              <span class="field-label">Start time</span>
              <input class="form-control" type="datetime-local" name="scheduledStart" required
                [ngModel]="model().scheduledStart" (ngModelChange)="set('scheduledStart', $event)" data-cy="start-time" />
              <span class="field-hint">It starts by itself then if the minimum has registered; otherwise it is cancelled.</span>
            </label>
          }
          <div class="field-row">
            <label class="field-group">
              <span class="field-label">Registration opens (optional)</span>
              <input class="form-control" type="datetime-local" name="registrationOpens"
                [ngModel]="model().registrationOpens" (ngModelChange)="set('registrationOpens', $event)" data-cy="registration-opens" />
            </label>
            <label class="field-group">
              <span class="field-label">Late registration (levels)</span>
              <input class="form-control" type="number" name="lateReg" min="0" max="20"
                [ngModel]="model().lateRegistrationLevels" (ngModelChange)="set('lateRegistrationLevels', +$event)" data-cy="late-reg-input" />
            </label>
          </div>
          <span class="field-hint">Late registration closes at the end of that level, or sooner when the final table forms
            or the tournament is heads-up. 0 for none.</span>
        </fieldset>
      } @else {
        <p class="field-hint">A Sit &amp; Go starts on its own as soon as it is full.</p>
      }

      <div class="field-row">
        <label class="field-group">
          <span class="field-label">Break every (levels, 0 for none)</span>
          <input class="form-control" type="number" name="breakEvery" min="0"
            [ngModel]="model().breakEveryLevels" (ngModelChange)="set('breakEveryLevels', +$event)" />
        </label>
        <label class="field-group">
          <span class="field-label">Break length (min)</span>
          <input class="form-control" type="number" name="breakLength" min="1" max="60"
            [ngModel]="model().breakDurationMinutes" (ngModelChange)="set('breakDurationMinutes', +$event)" />
        </label>
      </div>

      @if (model().type === 'REBUY') {
        <fieldset class="group">
          <legend>Rebuys and add-on</legend>
          <div class="field-row">
            <label class="field-group">
              <span class="field-label">Rebuy price</span>
              <input class="form-control" type="number" name="rebuyAmount" min="1"
                [ngModel]="model().rebuyAmount" (ngModelChange)="set('rebuyAmount', +$event)" />
            </label>
            <label class="field-group">
              <span class="field-label">Rebuys until level</span>
              <input class="form-control" type="number" name="rebuyDeadline" min="1" max="30"
                [ngModel]="model().rebuyDeadlineLevel" (ngModelChange)="set('rebuyDeadlineLevel', +$event)" />
            </label>
            <label class="field-group">
              <span class="field-label">Max rebuys</span>
              <input class="form-control" type="number" name="maxRebuys" min="1" max="20"
                [ngModel]="model().maxRebuys" (ngModelChange)="set('maxRebuys', +$event)" />
            </label>
          </div>
          <div class="field-row">
            <label class="field-group">
              <span class="field-label">Add-on price (0 for none)</span>
              <input class="form-control" type="number" name="addOnAmount" min="0"
                [ngModel]="model().addOnAmount" (ngModelChange)="set('addOnAmount', +$event)" />
            </label>
            <label class="field-group">
              <span class="field-label">Add-on chips</span>
              <input class="form-control" type="number" name="addOnChips" min="1"
                [ngModel]="model().addOnChips" (ngModelChange)="set('addOnChips', +$event)" />
            </label>
          </div>
          <span class="field-hint">A rebuy buys a starting stack while you are at or below one; it joins your stack after
            the hand. The add-on is sold once, at the break when the rebuy period ends.</span>
        </fieldset>
      }

      @if (model().type === 'REENTRY') {
        <label class="field-group">
          <span class="field-label">Re-entries per player</span>
          <input class="form-control" type="number" name="maxReentries" min="1" max="10"
            [ngModel]="model().maxReentries" (ngModelChange)="set('maxReentries', +$event)" data-cy="reentries-input" />
          <span class="field-hint">A player who busts can buy a new entry, with a new stack and a new seat, while late
            registration is open. Each entry finishes in its own place.</span>
        </label>
      }

      <fieldset class="group">
        <legend>Payouts</legend>
        <div class="radio-row">
          <label><input type="radio" name="payoutMode" value="default"
            [ngModel]="model().payoutMode" (ngModelChange)="set('payoutMode', $event)" /> By the size of the field</label>
          <label><input type="radio" name="payoutMode" value="custom" data-cy="custom-payouts"
            [ngModel]="model().payoutMode" (ngModelChange)="set('payoutMode', $event)" /> My own percentages</label>
        </div>
        @if (model().payoutMode === 'custom') {
          <div class="payouts" data-cy="payout-editor">
            @for (share of model().payouts; track $index; let i = $index) {
              <label class="payout-row">
                <span>{{ i + 1 }}{{ suffix(i + 1) }}</span>
                <input class="form-control" type="number" min="0.01" step="0.01" [name]="'payout' + i"
                  [attr.aria-label]="'Place ' + (i + 1) + ' percentage'"
                  [ngModel]="share" (ngModelChange)="setPayout(i, +$event)" />
                <span>%</span>
                <button type="button" class="btn-icon" (click)="removePayout(i)" [disabled]="model().payouts.length <= 1"
                  [attr.aria-label]="'Remove place ' + (i + 1)">×</button>
              </label>
            }
            <div class="row-actions">
              <button type="button" class="btn btn-secondary btn-sm" (click)="addPayout()" data-cy="add-payout">Pay another place</button>
              <span class="payout-total numeric" [class.is-off]="payoutTotal() !== 100" data-cy="payout-total">Total {{ payoutTotal() }}%</span>
            </div>
          </div>
        } @else {
          <span class="field-hint">The number of places paid follows the number of entries, fixed once the field is final.</span>
        }
      </fieldset>

      <div class="field-row">
        <label class="field-group">
          <span class="field-label">Time bank (seconds)</span>
          <input class="form-control" type="number" name="timeBank" min="0" max="600"
            [ngModel]="model().timeBankSeconds" (ngModelChange)="set('timeBankSeconds', +$event)" data-cy="time-bank-input" />
          <span class="field-hint">Extra time each entry can spend when its turn clock runs out. 0 for none.</span>
        </label>
        <label class="field-group check">
          <input type="checkbox" name="waitlist" [ngModel]="model().waitlistEnabled"
            (ngModelChange)="set('waitlistEnabled', $event)" data-cy="waitlist-toggle" />
          <span>Waiting list when full</span>
        </label>
      </div>

      @if (problems().length && touched()) {
        <ul class="problems" role="alert" data-cy="form-problems">
          @for (problem of problems(); track problem) { <li>{{ problem }}</li> }
        </ul>
      }
      @if (error()) {
        <div class="error" role="alert" data-cy="create-error">{{ error() }}</div>
      }

      <div class="form-footer">
        <button type="button" class="btn btn-secondary" (click)="cancelled.emit()">Cancel</button>
        <button type="submit" class="btn btn-primary" [disabled]="busy() || !valid()" data-cy="create-submit">
          {{ busy() ? 'Saving…' : submitLabel() }}
        </button>
      </div>
    </form>
  `,
  styles: [`
    .tournament-form { display: flex; flex-direction: column; gap: var(--space-3); }
    .presets { display: grid; grid-template-columns: repeat(auto-fit, minmax(120px, 1fr)); gap: var(--space-2); }
    .preset {
      display: flex; flex-direction: column; gap: 2px; text-align: left;
      padding: var(--space-2) var(--space-3);
      background: var(--bg-inset); border: 1px solid var(--border-subtle); border-radius: var(--radius-md);
      color: var(--text-primary); cursor: pointer;
    }
    .preset span { font-size: var(--text-xs); color: var(--text-muted); }
    .preset.is-active { border-color: var(--accent); background: var(--accent-dim); }
    .field-group { display: flex; flex-direction: column; gap: var(--space-1); flex: 1; min-width: 0; }
    .field-group.check { flex-direction: row; align-items: center; gap: var(--space-2); color: var(--text-primary); font-size: var(--text-sm); }
    .field-row { display: flex; gap: var(--space-3); flex-wrap: wrap; }
    .field-row .field-group { min-width: 140px; }
    .field-hint { color: var(--text-muted); font-size: var(--text-xs); }
    .group { border: 1px solid var(--border-subtle); border-radius: var(--radius-md); padding: var(--space-3); margin: 0;
      display: flex; flex-direction: column; gap: var(--space-3); min-width: 0; }
    .group legend { padding: 0 var(--space-1); color: var(--text-secondary); font-size: var(--text-sm); }
    .radio-row { display: flex; gap: var(--space-4); flex-wrap: wrap; color: var(--text-primary); font-size: var(--text-sm); }

    .levels { display: flex; flex-direction: column; gap: var(--space-1); }
    .level-head, .level-row {
      display: grid; grid-template-columns: 2.5rem minmax(0, 1fr) minmax(0, 1fr) 5.5rem 2rem;
      gap: var(--space-2); align-items: center;
    }
    .level-head { color: var(--text-muted); font-size: var(--text-2xs); text-transform: uppercase; letter-spacing: 0.05em; }
    .level-no { color: var(--text-muted); font-size: var(--text-sm); }
    .ante-check { display: flex; align-items: center; gap: var(--space-1); color: var(--text-secondary); font-size: var(--text-sm); }
    .row-actions { display: flex; gap: var(--space-2); align-items: center; flex-wrap: wrap; margin-top: var(--space-1); }

    .payouts { display: flex; flex-direction: column; gap: var(--space-1); }
    .payout-row { display: grid; grid-template-columns: 2.5rem 7rem auto 2rem; gap: var(--space-2); align-items: center;
      color: var(--text-secondary); font-size: var(--text-sm); }
    .payout-total { color: var(--success); font-size: var(--text-sm); }
    .payout-total.is-off { color: var(--warning); }

    .problems { margin: 0; padding: var(--space-2) var(--space-3) var(--space-2) var(--space-6);
      border-radius: var(--radius-md); background: var(--warning-dim); color: var(--warning); font-size: var(--text-sm); }
    .error { padding: var(--space-2) var(--space-3); border-radius: var(--radius-md); background: var(--danger-dim); color: var(--danger); }
    .form-footer { display: flex; justify-content: flex-end; gap: var(--space-2); padding-top: var(--space-2); }

    @media (width <= 480px) {
      .level-head, .level-row { grid-template-columns: 2rem minmax(0, 1fr) minmax(0, 1fr) 4.5rem 2rem; gap: var(--space-1); }
    }
  `],
})
export class TournamentFormComponent {
  /** The tournament being changed; null to set up a new one. */
  readonly initial = input<TournamentDetail | null>(null);
  readonly submitLabel = input('Create tournament');
  readonly busy = input(false);
  readonly error = input<string | null>(null);

  readonly submitted = output<CreateTournamentRequest>();
  readonly cancelled = output<void>();

  readonly presets = FORMAT_PRESETS;
  /** A Sit & Go is one table of six at most; other formats choose 2 to 9 seats a table. */
  readonly sitAndGoSeats = MAX_SIT_AND_GO_SEATS;
  /** Nine at most: a tournament table never seats more. */
  readonly seatOptions = [2, 3, 4, 5, 6, 7, 8, 9];

  readonly model = signal<TournamentFormModel>(defaultModel());
  /** Problems are listed once the form has been changed or sent, not before anything is typed. */
  readonly touched = signal(false);

  readonly editing = computed(() => this.initial() !== null);
  readonly sitAndGo = computed(() => this.model().type === 'SIT_AND_GO');
  readonly problems = computed(() => problemsWith(this.model()));
  readonly valid = computed(() => this.problems().length === 0);
  readonly payoutTotal = computed(() => Math.round(this.model().payouts.reduce((sum, p) => sum + p, 0) * 100) / 100);
  readonly formatLabel = computed(() => FORMAT_PRESETS.find(p => p.apply.type === this.model().type)?.label ?? this.model().type);

  /** Editing starts from the tournament's own settings. */
  private readonly load = effect(() => {
    const initial = this.initial();
    untracked(() => {
      this.model.set(initial ? fromDetail(initial) : defaultModel());
      this.touched.set(false);
    });
  });

  set<K extends keyof TournamentFormModel>(key: K, value: TournamentFormModel[K]): void {
    this.model.update(m => ({ ...m, [key]: value }));
    if (key !== 'type') this.touched.set(true);
  }

  applyPreset(preset: FormatPreset): void {
    this.model.update(m => ({ ...m, ...preset.apply }));
  }

  setLevel(index: number, change: Partial<LevelRow>): void {
    this.model.update(m => ({ ...m, levels: m.levels.map((level, i) => (i === index ? { ...level, ...change } : level)) }));
    this.touched.set(true);
  }

  addLevel(): void {
    this.model.update(m => ({ ...m, levels: [...m.levels, nextLevel(m.levels[m.levels.length - 1])] }));
  }

  removeLevel(index: number): void {
    this.model.update(m => ({ ...m, levels: m.levels.filter((_, i) => i !== index) }));
  }

  resetLevels(): void {
    this.model.update(m => ({ ...m, levels: starterLevels() }));
  }

  setPayout(index: number, value: number): void {
    this.model.update(m => ({ ...m, payouts: m.payouts.map((p, i) => (i === index ? value : p)) }));
    this.touched.set(true);
  }

  addPayout(): void {
    this.model.update(m => ({ ...m, payouts: [...m.payouts, 0] }));
    this.touched.set(true);
  }

  removePayout(index: number): void {
    this.model.update(m => ({ ...m, payouts: m.payouts.filter((_, i) => i !== index) }));
  }

  seatLabel(seats: number): string {
    if (seats === 2) return '2 (heads-up)';
    if (seats === 6) return '6-max';
    if (seats === 9) return '9 (full ring)';
    return String(seats);
  }

  suffix(n: number): string {
    const mod100 = n % 100;
    if (mod100 >= 11 && mod100 <= 13) return 'th';
    return ['th', 'st', 'nd', 'rd'][n % 10] ?? 'th';
  }

  submit(): void {
    this.touched.set(true);
    if (!this.valid() || this.busy()) return;
    this.submitted.emit(toRequest(this.model()));
  }
}
