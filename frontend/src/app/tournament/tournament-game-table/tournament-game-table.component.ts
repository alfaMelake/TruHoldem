import { DecimalPipe, NgClass, NgFor, NgIf, NgTemplateOutlet } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';

import { GameTableComponent } from '../../game-table/game-table.component';
import { BetSliderComponent } from '../../game-table/bet-slider/bet-slider.component';
import { TableCanvasComponent } from '../../game-table/table-canvas/table-canvas.component';
import { TableChatComponent } from '../../game-table/table-chat/table-chat.component';
import { TableChatService } from '../../game-table/table-chat/table-chat.service';
import { TableFxComponent } from '../../game-table/table-reactions/table-fx.component';
import { TableReactionsService } from '../../game-table/table-reactions/table-reactions.service';
import { ChipsPipe } from '../../shared/chips.pipe';
import { IconComponent } from '../../shared/icon/icon.component';
import { PlayingCardComponent } from '../../shared/playing-card/playing-card.component';
import { GameStore } from '../../store/game.store';

/**
 * One table of a tournament, as the tournament page shows it.
 *
 * <p>The hand is played exactly as at a cash table -- the same store, the same server
 * calls, the same canvas, betting controls and turn clock -- so this extends the cash
 * table's component for all of that rather than repeating any of it. What differs is the
 * template: no buying in, taking a seat, adding chips, sitting out, straddling or rabbit
 * hunting, which a tournament has none of; and the big blind ante, the time bank and a
 * dead button, which only a tournament has.
 *
 * <p>A tournament seat is never given up: chips stay in play until the player is out. So
 * leaving goes back to the tournament instead of releasing the seat, and a table closing
 * (the player was moved, the table broken up, or the tournament over) is reported to the
 * page, which finds the player's new table.
 */
@Component({
  selector: 'app-tournament-game-table',
  standalone: true,
  templateUrl: './tournament-game-table.component.html',
  styleUrls: ['../../game-table/game-table.component.scss', './tournament-game-table.component.scss'],
  imports: [
    NgFor, NgIf, NgClass, NgTemplateOutlet, DecimalPipe, PlayingCardComponent, IconComponent, TableChatComponent,
    TableCanvasComponent, TableFxComponent, ChipsPipe, BetSliderComponent,
  ],
  providers: [GameStore, TableChatService, TableReactionsService],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    '(document:keydown.escape)': 'closePopups()',
    '(document:click)': 'onDocumentClick($event)',
  },
})
export class TournamentGameTableComponent extends GameTableComponent {
  /** The table's number in the tournament, for its bar. */
  readonly tableNumber = input<number | null>(null);

  /** The player asked to go back to the tournament lobby. */
  readonly exitTable = output<void>();

  /** This table was closed underneath the page: the player was moved, or it was broken up. */
  readonly tableClosed = output<void>();

  /** The seat a dead button is on (an empty one), or null when the button is on a player. */
  readonly deadButtonSeat = computed(() => {
    const game = this.game();
    return game?.deadButton && game.buttonSeat !== undefined && game.buttonSeat >= 0 ? game.buttonSeat : null;
  });

  /** A tournament table stays on the tournament's page. */
  protected override redirectsTournamentTables(): boolean {
    return false;
  }

  /** Nothing to give up: the seat stays, and is blinded off if nobody comes back. */
  override askToLeave(): void {
    this.exitTable.emit();
  }

  /** The page picks the table; with none yet, there is nothing to open. */
  protected override noTableToOpen(): void {
    // The page shows why there is no table.
  }

  protected override onTableClosed(): void {
    this.tableClosed.emit();
  }

  protected override leftTable(): void {
    this.tableClosed.emit();
  }
}
