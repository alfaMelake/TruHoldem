import { LOCALE_ID, Pipe, PipeTransform, inject } from '@angular/core';
import { formatNumber } from '@angular/common';

/**
 * A chip amount as the player has chosen to read it: chips, as the `number` pipe prints
 * them, or -- given the table's big blind -- big blinds, to one decimal place.
 *
 * `{{ player.chips | chips: chipUnit() }}`, where the unit is the big blind when amounts
 * are shown in big blinds and 0 otherwise. A third argument of `false` leaves the thousands
 * unseparated, for the little room a nameplate has.
 */
@Pipe({ name: 'chips', standalone: true })
export class ChipsPipe implements PipeTransform {
  private readonly locale = inject(LOCALE_ID);

  transform(amount: number | null | undefined, bigBlind = 0, grouped = true): string | null {
    if (amount === null || amount === undefined || Number.isNaN(Number(amount))) return null;
    if (bigBlind > 0) {
      return `${formatNumber(Number(amount) / bigBlind, this.locale, '1.0-1')} BB`;
    }
    return grouped ? formatNumber(Number(amount), this.locale, '1.0-3') : String(+Number(amount).toFixed(3));
  }
}
