import { Box, SceneAnchors, SeatAnchors } from './table-canvas.model';

/**
 * Reads where the table's DOM has put everything the canvas draws.
 *
 * The stylesheet stays the one place the table is laid out -- three screen shapes, two to
 * nine seats each -- and the canvas follows it. The cards, chips and button it replaces
 * are still in the DOM, laid out but transparent, so this measures them where they are.
 *
 * @param felt  the `.felt` element the seats are laid out in
 * @param origin the canvas's own box on screen, which canvas coordinates count from
 */
export function measureAnchors(felt: HTMLElement, origin: DOMRect): SceneAnchors {
  const boxOf = (el: Element) => measureBox(el as HTMLElement, origin);

  const seats = new Map<string, SeatAnchors>();
  felt.querySelectorAll<HTMLElement>('.seat[data-player-id]').forEach(seat => {
    const id = seat.dataset['playerId'];
    const avatar = seat.querySelector('.avatar-wrap');
    if (!id || !avatar) return;
    // Either can be styled away -- a phone shows a bet as its amount alone -- and then
    // the canvas draws none either.
    const bet = laidOut(seat.querySelector('.bet-stack .chip-stack'));
    const dealer = laidOut(seat.querySelector('.dealer-button'));
    seats.set(id, {
      avatar: boxOf(avatar),
      cards: Array.from(seat.querySelectorAll('.hole-cards app-playing-card'), boxOf),
      bet: bet ? boxOf(bet) : null,
      dealer: dealer ? boxOf(dealer) : null,
    });
  });

  const board = Array.from(
    felt.querySelectorAll(
      '.board [data-cy="community-card"], .board [data-cy="rabbit-card"], .board [data-cy="second-run-card"]',
    ),
    boxOf,
  );
  const potEl = felt.querySelector('[data-cy="pot-display"]');
  const pileEl = laidOut(felt.querySelector('.pot-pile .chip-stack'));
  const centreEl = felt.querySelector('.table-centre');
  const centre = centreEl ? boxOf(centreEl) : null;
  const feltBox = boxOf(felt);

  return {
    width: origin.width,
    height: origin.height,
    centre: centre ? { x: centre.x, y: centre.y } : { x: feltBox.x, y: feltBox.y },
    board,
    pot: potEl ? boxOf(potEl) : null,
    pile: pileEl ? boxOf(pileEl) : null,
    seats,
  };
}

/**
 * An element's centre relative to `origin`, with its layout size and its own rotation.
 *
 * The bounding rect of a rotated element is the box round it, not the element, so the
 * size comes from its layout box and the angle from its computed transform.
 */
export function measureBox(el: HTMLElement, origin: { left: number; top: number }): Box {
  const rect = el.getBoundingClientRect();
  return {
    x: rect.left + rect.width / 2 - origin.left,
    y: rect.top + rect.height / 2 - origin.top,
    w: el.offsetWidth || rect.width,
    h: el.offsetHeight || rect.height,
    rotation: rotationOf(getComputedStyle(el).transform),
  };
}

/** The element, if it takes up any room on screen; not if it is missing or not displayed. */
function laidOut(el: Element | null): Element | null {
  if (!el) return null;
  const rect = el.getBoundingClientRect();
  return rect.width > 0 || rect.height > 0 ? el : null;
}

/** The rotation in a computed `transform`, in radians: `matrix(a, b, c, d, e, f)`. */
export function rotationOf(transform: string | null | undefined): number {
  if (!transform || transform === 'none') return 0;
  const values = /matrix(?:3d)?\(([^)]+)\)/.exec(transform)?.[1].split(',').map(Number);
  if (!values || values.length < 2 || values.some(Number.isNaN)) return 0;
  return Math.atan2(values[1], values[0]);
}
