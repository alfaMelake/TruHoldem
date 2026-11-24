import { ChangeDetectionStrategy, Component, ElementRef, computed, inject, input, output } from '@angular/core';

/**
 * How much to bet, set by sliding: the whole stack at the top, the least that may be bet at
 * the bottom. Takes its height from whatever it is placed beside.
 *
 * <p>Pressing anywhere on it sends the knob there, and it follows the finger from then on,
 * wherever that goes.
 */
@Component({
  selector: 'app-bet-slider',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <span class="end" aria-hidden="true">Max</span>
    <div class="track" #track aria-hidden="true">
      <span class="fill" [style.height.%]="percent()"></span>
      <span class="knob" [style.bottom.%]="percent()"></span>
    </div>
    <span class="end" aria-hidden="true">Min</span>
  `,
  host: {
    role: 'slider',
    tabindex: '0',
    'aria-label': 'Bet amount',
    'aria-orientation': 'vertical',
    'data-cy': 'bet-slider',
    '[attr.aria-valuemin]': 'min()',
    '[attr.aria-valuemax]': 'max()',
    '[attr.aria-valuenow]': 'value()',
    '(pointerdown)': 'grab($event)',
    '(pointermove)': 'drag($event)',
    '(keydown)': 'onKey($event)',
  },
  styleUrls: ['./bet-slider.component.scss'],
})
export class BetSliderComponent {
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  readonly min = input.required<number>();
  readonly max = input.required<number>();
  readonly value = input.required<number>();

  /** What amounts go up in. Either end is exactly itself, whatever that is. */
  readonly step = input(1);

  readonly changed = output<number>();

  /** How far up it is. */
  readonly percent = computed(() => {
    const room = this.max() - this.min();
    return room <= 0 ? 0 : Math.min(1, Math.max(0, (this.value() - this.min()) / room)) * 100;
  });

  protected grab(event: PointerEvent): void {
    this.host.nativeElement.setPointerCapture?.(event.pointerId);
    this.moveTo(event.clientY);
  }

  protected drag(event: PointerEvent): void {
    if (this.host.nativeElement.hasPointerCapture?.(event.pointerId)) {
      this.moveTo(event.clientY);
    }
  }

  protected onKey(event: KeyboardEvent): void {
    const step = Math.max(1, this.step());
    const page = Math.max(step, (this.max() - this.min()) / 10);
    const to: Record<string, number> = {
      ArrowUp: this.value() + step,
      ArrowRight: this.value() + step,
      ArrowDown: this.value() - step,
      ArrowLeft: this.value() - step,
      PageUp: this.value() + page,
      PageDown: this.value() - page,
      Home: this.min(),
      End: this.max(),
    };
    if (event.key in to) {
      event.preventDefault();
      this.emit(to[event.key]);
    }
  }

  /** The knob to a height on screen. */
  private moveTo(y: number): void {
    const track = this.host.nativeElement.querySelector('.track')!.getBoundingClientRect();
    if (track.height <= 0) return;
    const up = Math.min(1, Math.max(0, (track.bottom - y) / track.height));
    this.emit(this.min() + up * (this.max() - this.min()));
  }

  private emit(amount: number): void {
    const step = Math.max(1, this.step());
    const stepped = amount >= this.max() - step / 2 ? this.max() : Math.round(amount / step) * step;
    this.changed.emit(Math.min(this.max(), Math.max(this.min(), stepped)));
  }
}
