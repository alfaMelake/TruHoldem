import { measureAnchors, rotationOf } from './table-canvas.measure';

describe('table canvas measuring', () => {
  describe('rotationOf', () => {
    it('reads the angle out of a computed transform', () => {
      const angle = (-8 * Math.PI) / 180;
      const matrix = `matrix(${Math.cos(angle)}, ${Math.sin(angle)}, ${-Math.sin(angle)}, ${Math.cos(angle)}, 0, 2)`;

      expect(rotationOf(matrix)).toBeCloseTo(angle, 6);
    });

    it('reads a 3D matrix too', () => {
      expect(rotationOf('matrix3d(0, 1, 0, 0, -1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1)')).toBeCloseTo(Math.PI / 2, 6);
    });

    it('is level when there is no transform, or one it cannot read', () => {
      expect(rotationOf('none')).toBe(0);
      expect(rotationOf('')).toBe(0);
      expect(rotationOf(undefined)).toBe(0);
      expect(rotationOf('matrix(nonsense)')).toBe(0);
    });
  });

  describe('measureAnchors', () => {
    let felt: HTMLElement;

    /** Gives an element a box on screen, which jsdom does not lay out itself. */
    const at = (selector: string, left: number, top: number, width: number, height: number, index = 0) => {
      const el = felt.querySelectorAll<HTMLElement>(selector)[index];
      el.getBoundingClientRect = () => ({
        left, top, width, height, right: left + width, bottom: top + height, x: left, y: top, toJSON: () => ({}),
      });
    };

    beforeEach(() => {
      felt = document.createElement('div');
      felt.className = 'felt';
      felt.innerHTML = `
        <div class="table-centre">
          <div class="board">
            <app-playing-card data-cy="community-card"></app-playing-card>
            <app-playing-card data-cy="community-card"></app-playing-card>
            <app-playing-card data-cy="rabbit-card"></app-playing-card>
            <app-playing-card data-cy="card-placeholder"></app-playing-card>
          </div>
        </div>
        <div class="seat" data-player-id="hero">
          <div class="avatar-wrap">
            <div class="hole-cards">
              <app-playing-card></app-playing-card>
              <app-playing-card></app-playing-card>
            </div>
          </div>
          <div class="bet-stack"><span class="chip-stack"></span></div>
          <div class="dealer-button"></div>
        </div>
        <div class="seat" data-player-id="villain">
          <div class="avatar-wrap"><div class="hole-cards"></div></div>
          <div class="bet-stack"><span class="chip-stack"></span></div>
        </div>
        <div class="seat seat-empty"><div class="avatar-wrap"></div></div>`;
      document.body.appendChild(felt);

      felt.getBoundingClientRect = () => ({
        left: 100, top: 50, width: 800, height: 430, right: 900, bottom: 480, x: 100, y: 50, toJSON: () => ({}),
      });
      at('.table-centre', 400, 200, 200, 100);
      at('[data-cy="community-card"]', 410, 210, 50, 72, 0);
      at('[data-cy="community-card"]', 465, 210, 50, 72, 1);
      at('[data-cy="rabbit-card"]', 520, 210, 50, 72);
      at('[data-player-id="hero"] .avatar-wrap', 468, 440, 64, 64);
      at('[data-player-id="hero"] app-playing-card', 450, 400, 60, 87, 0);
      at('[data-player-id="hero"] app-playing-card', 500, 400, 60, 87, 1);
      at('.chip-stack', 491, 380, 18, 18);
      at('.dealer-button', 570, 500, 20, 20);
      at('[data-player-id="villain"] .avatar-wrap', 468, 20, 64, 64);
    });

    afterEach(() => felt.remove());

    const origin = { left: 0, top: 0, width: 1000, height: 600 } as DOMRect;

    it('finds every occupied seat by its player, and only those', () => {
      const anchors = measureAnchors(felt, origin);

      expect([...anchors.seats.keys()]).toEqual(['hero', 'villain']);
    });

    it("measures a seat's picture, cards, bet and button from their centres", () => {
      const hero = measureAnchors(felt, origin).seats.get('hero')!;

      expect(hero.avatar).toEqual(expect.objectContaining({ x: 500, y: 472, w: 64, h: 64 }));
      expect(hero.cards.map(card => card.x)).toEqual([480, 530]);
      expect(hero.bet).toEqual(expect.objectContaining({ x: 500, y: 389 }));
      expect(hero.dealer).toEqual(expect.objectContaining({ x: 580, y: 510 }));
    });

    it('leaves out chips the layout does not show, as a phone does not', () => {
      // The villain's chip slot is in the page but takes up no room: display: none.
      expect(measureAnchors(felt, origin).seats.get('villain')!.bet).toBeNull();
    });

    it('leaves out a bet or button a seat does not have', () => {
      const villain = measureAnchors(felt, origin).seats.get('villain')!;

      expect(villain.cards).toEqual([]);
      expect(villain.bet).toBeNull();
      expect(villain.dealer).toBeNull();
    });

    it('takes the board in order, rabbit cards after it, and no empty places', () => {
      const anchors = measureAnchors(felt, origin);

      expect(anchors.board.map(card => card.x)).toEqual([435, 490, 545]);
    });

    it("takes a second run's cards after the first run's, where they lie under them", () => {
      const run = document.createElement('div');
      run.className = 'second-run';
      run.innerHTML = '<app-playing-card data-cy="second-run-card"></app-playing-card>';
      felt.querySelector('.board')!.appendChild(run);
      at('[data-cy="second-run-card"]', 465, 226, 50, 72);

      const anchors = measureAnchors(felt, origin);

      expect(anchors.board.map(card => [card.x, card.y])).toEqual([[435, 246], [490, 246], [545, 246], [490, 262]]);
    });

    it('counts from the canvas, not the page', () => {
      const anchors = measureAnchors(felt, { left: 100, top: 50, width: 800, height: 500 } as DOMRect);

      expect(anchors.centre).toEqual({ x: 400, y: 200 });
      expect(anchors.width).toBe(800);
      expect(anchors.height).toBe(500);
    });

    it('has no pot until the table shows one', () => {
      expect(measureAnchors(felt, origin).pot).toBeNull();
    });
  });
});
