import { Component, ChangeDetectionStrategy, computed, inject, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { HttpErrorResponse } from '@angular/common/http';

import { BlindStructureType, CreateTournamentRequest, TournamentDetail, TournamentType } from '../../model/tournament';
import { TournamentService } from '../../services/tournament.service';

interface Preset {
  label: string;
  hint: string;
  apply: Partial<FormModel>;
}

interface FormModel {
  name: string;
  type: TournamentType;
  buyIn: number;
  startingChips: number;
  minPlayers: number;
  maxPlayers: number;
  seatsPerTable: number;
  blindStructureType: BlindStructureType;
  levelDurationMinutes: number | null;
  startMode: 'manual' | 'scheduled';
  scheduledStart: string;
  lateRegistrationLevels: number;
  breakEveryLevels: number;
  breakDurationMinutes: number;
  rebuyAmount: number;
  rebuyDeadlineLevel: number;
  maxRebuys: number;
  addOnAmount: number;
  addOnChips: number;
  bountyAmount: number;
}

/**
 * Sets up a tournament. Whoever creates it is its organiser: they can start it early,
 * pause it, and call it off. Every option maps onto a server-side rule; the defaults are
 * the usual online ones, so a name and a click is enough.
 */
@Component({
  selector: 'app-tournament-create',
  standalone: true,
  imports: [FormsModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="modal-backdrop" role="dialog" aria-modal="true" aria-labelledby="create-title" data-cy="create-tournament">
      <form class="modal-panel create-panel" (ngSubmit)="submit()" #form="ngForm">
        <div class="modal-header">
          <h2 class="modal-title" id="create-title">New tournament</h2>
          <button type="button" class="btn-icon" (click)="closed.emit()" aria-label="Close">×</button>
        </div>

        <div class="modal-body">
          <div class="presets" role="group" aria-label="Format">
            @for (preset of presets; track preset.label) {
              <button type="button" class="preset" [class.is-active]="model().type === preset.apply.type"
                (click)="applyPreset(preset)" [attr.data-cy]="'preset-' + preset.apply.type">
                <strong>{{ preset.label }}</strong>
                <span>{{ preset.hint }}</span>
              </button>
            }
          </div>

          <label class="field">
            <span class="field-label">Name</span>
            <input class="form-control" name="name" required minlength="3" maxlength="100"
              [ngModel]="model().name" (ngModelChange)="set('name', $event)" data-cy="name-input" />
          </label>

          <div class="field-row">
            <label class="field">
              <span class="field-label">Buy-in</span>
              <input class="form-control" type="number" name="buyIn" min="0"
                [ngModel]="model().buyIn" (ngModelChange)="set('buyIn', +$event)" />
            </label>
            <label class="field">
              <span class="field-label">Starting stack</span>
              <input class="form-control" type="number" name="startingChips" min="100" max="100000"
                [ngModel]="model().startingChips" (ngModelChange)="set('startingChips', +$event)" />
            </label>
          </div>

          <div class="field-row">
            <label class="field">
              <span class="field-label">Min players</span>
              <input class="form-control" type="number" name="minPlayers" min="2"
                [ngModel]="model().minPlayers" (ngModelChange)="set('minPlayers', +$event)" />
            </label>
            <label class="field">
              <span class="field-label">Max players</span>
              <input class="form-control" type="number" name="maxPlayers" min="2" max="1000"
                [ngModel]="model().maxPlayers" (ngModelChange)="set('maxPlayers', +$event)" />
            </label>
            <label class="field">
              <span class="field-label">Seats per table</span>
              <select class="form-control" name="seatsPerTable"
                [ngModel]="model().seatsPerTable" (ngModelChange)="set('seatsPerTable', +$event)">
                <option [ngValue]="2">2 (heads-up)</option>
                <option [ngValue]="6">6-max</option>
                <option [ngValue]="8">8</option>
                <option [ngValue]="9">9 (full ring)</option>
                <option [ngValue]="10">10</option>
              </select>
            </label>
          </div>

          <div class="field-row">
            <label class="field">
              <span class="field-label">Blind structure</span>
              <select class="form-control" name="structure"
                [ngModel]="model().blindStructureType" (ngModelChange)="set('blindStructureType', $event)">
                <option value="TURBO">Turbo (5 min levels)</option>
                <option value="STANDARD">Standard (15 min levels)</option>
                <option value="DEEP">Deep stack (20 min levels)</option>
              </select>
            </label>
            <label class="field">
              <span class="field-label">Level length (min)</span>
              <input class="form-control" type="number" name="levelDuration" min="1" max="120" placeholder="Structure default"
                [ngModel]="model().levelDurationMinutes" (ngModelChange)="set('levelDurationMinutes', $event === null || $event === '' ? null : +$event)" />
            </label>
          </div>

          @if (model().type !== 'SIT_AND_GO') {
            <fieldset class="group">
              <legend>Start</legend>
              <div class="radio-row">
                <label><input type="radio" name="startMode" value="manual"
                  [ngModel]="model().startMode" (ngModelChange)="set('startMode', $event)" /> When I start it</label>
                <label><input type="radio" name="startMode" value="scheduled"
                  [ngModel]="model().startMode" (ngModelChange)="set('startMode', $event)" /> At a set time</label>
              </div>
              @if (model().startMode === 'scheduled') {
                <label class="field">
                  <span class="field-label">Start time</span>
                  <input class="form-control" type="datetime-local" name="scheduledStart" required
                    [ngModel]="model().scheduledStart" (ngModelChange)="set('scheduledStart', $event)" data-cy="start-time" />
                  <span class="field-hint">Starts by itself then if the minimum has registered; otherwise it is cancelled.
                    You can still start it early.</span>
                </label>
              }
              <label class="field">
                <span class="field-label">Late registration (levels)</span>
                <input class="form-control" type="number" name="lateReg" min="0" max="20"
                  [ngModel]="model().lateRegistrationLevels" (ngModelChange)="set('lateRegistrationLevels', +$event)" />
                <span class="field-hint">Players can still enter, with a full stack, until this level ends. 0 for none.</span>
              </label>
            </fieldset>
          } @else {
            <p class="field-hint">A Sit &amp; Go starts on its own as soon as it is full.</p>
          }

          <div class="field-row">
            <label class="field">
              <span class="field-label">Break every (levels)</span>
              <input class="form-control" type="number" name="breakEvery" min="0"
                [ngModel]="model().breakEveryLevels" (ngModelChange)="set('breakEveryLevels', +$event)" />
            </label>
            <label class="field">
              <span class="field-label">Break length (min)</span>
              <input class="form-control" type="number" name="breakLength" min="1" max="60"
                [ngModel]="model().breakDurationMinutes" (ngModelChange)="set('breakDurationMinutes', +$event)" />
            </label>
          </div>

          @if (model().type === 'REBUY') {
            <fieldset class="group">
              <legend>Rebuys &amp; add-on</legend>
              <div class="field-row">
                <label class="field">
                  <span class="field-label">Rebuy price</span>
                  <input class="form-control" type="number" name="rebuyAmount" min="1"
                    [ngModel]="model().rebuyAmount" (ngModelChange)="set('rebuyAmount', +$event)" />
                </label>
                <label class="field">
                  <span class="field-label">Rebuys until level</span>
                  <input class="form-control" type="number" name="rebuyDeadline" min="1"
                    [ngModel]="model().rebuyDeadlineLevel" (ngModelChange)="set('rebuyDeadlineLevel', +$event)" />
                </label>
                <label class="field">
                  <span class="field-label">Max rebuys</span>
                  <input class="form-control" type="number" name="maxRebuys" min="1"
                    [ngModel]="model().maxRebuys" (ngModelChange)="set('maxRebuys', +$event)" />
                </label>
              </div>
              <div class="field-row">
                <label class="field">
                  <span class="field-label">Add-on price (0 = none)</span>
                  <input class="form-control" type="number" name="addOnAmount" min="0"
                    [ngModel]="model().addOnAmount" (ngModelChange)="set('addOnAmount', +$event)" />
                </label>
                <label class="field">
                  <span class="field-label">Add-on chips</span>
                  <input class="form-control" type="number" name="addOnChips" min="1"
                    [ngModel]="model().addOnChips" (ngModelChange)="set('addOnChips', +$event)" />
                </label>
              </div>
              <span class="field-hint">A rebuy buys a starting stack while you are at or below one. The add-on is sold
                once, at the break when the rebuy period ends.</span>
            </fieldset>
          }

          @if (model().type === 'BOUNTY') {
            <label class="field">
              <span class="field-label">Bounty per player</span>
              <input class="form-control" type="number" name="bounty" min="1" [max]="model().buyIn"
                [ngModel]="model().bountyAmount" (ngModelChange)="set('bountyAmount', +$event)" />
              <span class="field-hint">Taken from each buy-in and paid to whoever knocks that player out.</span>
            </label>
          }

          @if (error()) {
            <div class="error" role="alert" data-cy="create-error">{{ error() }}</div>
          }
        </div>

        <div class="modal-footer">
          <button type="button" class="btn btn-secondary" (click)="closed.emit()">Cancel</button>
          <button type="submit" class="btn btn-primary" [disabled]="saving() || !valid()" data-cy="create-submit">
            {{ saving() ? 'Creating…' : 'Create tournament' }}
          </button>
        </div>
      </form>
    </div>
  `,
  styles: [`
    .create-panel { width: min(640px, calc(100vw - 32px)); max-height: calc(100vh - 48px); display: flex; flex-direction: column; }
    .modal-body { overflow-y: auto; display: flex; flex-direction: column; gap: var(--space-3); }
    .presets { display: grid; grid-template-columns: repeat(auto-fit, minmax(110px, 1fr)); gap: var(--space-2); }
    .preset {
      display: flex; flex-direction: column; gap: 2px; text-align: left;
      padding: var(--space-2) var(--space-3);
      background: var(--bg-inset); border: 1px solid var(--border-subtle); border-radius: var(--radius-md);
      color: var(--text-primary); cursor: pointer;
    }
    .preset span { font-size: var(--text-xs); color: var(--text-muted); }
    .preset.is-active { border-color: var(--accent); background: var(--accent-dim); }
    .field { display: flex; flex-direction: column; gap: var(--space-1); flex: 1; min-width: 0; }
    .field-row { display: flex; gap: var(--space-3); flex-wrap: wrap; }
    .field-row .field { min-width: 140px; }
    .group { border: 1px solid var(--border-subtle); border-radius: var(--radius-md); padding: var(--space-3); margin: 0;
      display: flex; flex-direction: column; gap: var(--space-3); }
    .group legend { padding: 0 var(--space-1); color: var(--text-secondary); font-size: var(--text-sm); }
    .radio-row { display: flex; gap: var(--space-4); flex-wrap: wrap; color: var(--text-primary); font-size: var(--text-sm); }
    .error { padding: var(--space-2) var(--space-3); border-radius: var(--radius-md); background: var(--danger-dim); color: var(--danger); }
  `]
})
export class TournamentCreateComponent {
  private readonly api = inject(TournamentService);

  readonly created = output<TournamentDetail>();
  readonly closed = output<void>();

  readonly presets: Preset[] = [
    { label: 'Sit & Go', hint: 'One table, starts when full', apply: {
      type: 'SIT_AND_GO', minPlayers: 2, maxPlayers: 6, seatsPerTable: 6, blindStructureType: 'TURBO',
      startingChips: 1500, lateRegistrationLevels: 0, breakEveryLevels: 0 } },
    { label: 'Freezeout', hint: 'One stack, no rebuys', apply: {
      type: 'FREEZEOUT', minPlayers: 2, maxPlayers: 27, seatsPerTable: 9, blindStructureType: 'STANDARD',
      startingChips: 3000, lateRegistrationLevels: 2, breakEveryLevels: 4 } },
    { label: 'Rebuy', hint: 'Rebuys early, add-on at the break', apply: {
      type: 'REBUY', minPlayers: 2, maxPlayers: 27, seatsPerTable: 9, blindStructureType: 'STANDARD',
      startingChips: 1500, lateRegistrationLevels: 2, breakEveryLevels: 4 } },
    { label: 'Knockout', hint: 'A bounty on every head', apply: {
      type: 'BOUNTY', minPlayers: 2, maxPlayers: 27, seatsPerTable: 9, blindStructureType: 'STANDARD',
      startingChips: 3000, lateRegistrationLevels: 2, breakEveryLevels: 4 } },
  ];

  readonly model = signal<FormModel>({
    name: '',
    type: 'SIT_AND_GO',
    buyIn: 100,
    startingChips: 1500,
    minPlayers: 2,
    maxPlayers: 6,
    seatsPerTable: 6,
    blindStructureType: 'TURBO',
    levelDurationMinutes: null,
    startMode: 'manual',
    scheduledStart: '',
    lateRegistrationLevels: 0,
    breakEveryLevels: 0,
    breakDurationMinutes: 5,
    rebuyAmount: 100,
    rebuyDeadlineLevel: 4,
    maxRebuys: 3,
    addOnAmount: 100,
    addOnChips: 1500,
    bountyAmount: 50,
  });

  readonly saving = signal(false);
  readonly error = signal<string | null>(null);

  readonly valid = computed(() => {
    const m = this.model();
    if (m.name.trim().length < 3) return false;
    if (m.minPlayers < 2 || m.maxPlayers < m.minPlayers) return false;
    if (m.startingChips < 100) return false;
    if (m.type !== 'SIT_AND_GO' && m.startMode === 'scheduled' && !m.scheduledStart) return false;
    return true;
  });

  set<K extends keyof FormModel>(key: K, value: FormModel[K]): void {
    this.model.update(m => ({ ...m, [key]: value }));
  }

  applyPreset(preset: Preset): void {
    this.model.update(m => ({ ...m, ...preset.apply }));
  }

  submit(): void {
    if (!this.valid() || this.saving()) return;
    this.saving.set(true);
    this.error.set(null);

    this.api.create(this.toRequest(this.model())).subscribe({
      next: detail => {
        this.saving.set(false);
        this.created.emit(detail);
      },
      error: (err: HttpErrorResponse) => {
        this.saving.set(false);
        const fieldErrors = err.error?.fieldErrors ?? err.error?.errors;
        this.error.set(err.error?.message
          ?? (fieldErrors ? JSON.stringify(fieldErrors) : null)
          ?? 'The tournament could not be created.');
      },
    });
  }

  private toRequest(m: FormModel): CreateTournamentRequest {
    const sitAndGo = m.type === 'SIT_AND_GO';
    return {
      name: m.name.trim(),
      type: m.type,
      buyIn: m.buyIn,
      startingChips: m.startingChips,
      minPlayers: sitAndGo ? m.maxPlayers : m.minPlayers,
      maxPlayers: m.maxPlayers,
      seatsPerTable: sitAndGo ? Math.min(10, Math.max(2, m.maxPlayers)) : m.seatsPerTable,
      blindStructureType: m.blindStructureType,
      levelDurationMinutes: m.levelDurationMinutes || null,
      scheduledStartTime: !sitAndGo && m.startMode === 'scheduled' && m.scheduledStart
        ? new Date(m.scheduledStart).toISOString() : null,
      lateRegistrationLevels: sitAndGo ? 0 : m.lateRegistrationLevels,
      breakEveryLevels: m.breakEveryLevels,
      breakDurationMinutes: m.breakDurationMinutes,
      rebuyAmount: m.type === 'REBUY' ? m.rebuyAmount : null,
      rebuyDeadlineLevel: m.type === 'REBUY' ? m.rebuyDeadlineLevel : null,
      maxRebuys: m.type === 'REBUY' ? m.maxRebuys : null,
      addOnAmount: m.type === 'REBUY' ? m.addOnAmount : null,
      addOnChips: m.type === 'REBUY' ? m.addOnChips : null,
      bountyAmount: m.type === 'BOUNTY' ? m.bountyAmount : null,
    };
  }
}
