import { FOUR_COLOR_SUITS, isFourColorCard, recolor } from './four-color-deck';

const SIZE = 100;

/** A square card, every pixel `fill`. */
function card(fill: [number, number, number]): Uint8ClampedArray {
  const data = new Uint8ClampedArray(SIZE * SIZE * 4);
  for (let i = 0; i < SIZE * SIZE; i++) data.set([...fill, 255], i * 4);
  return data;
}

/** Row 50, column `x`: well inside the border. */
const at = (x: number, y = 50) => y * SIZE + x;

function set(data: Uint8ClampedArray, i: number, rgb: [number, number, number]): void {
  data.set([...rgb, 255], i * 4);
}

function pixel(data: Uint8ClampedArray, i: number): number[] {
  return Array.from(data.slice(i * 4, i * 4 + 3));
}

describe('four-color deck', () => {
  const blue = FOUR_COLOR_SUITS['DIAMONDS'];
  const green = FOUR_COLOR_SUITS['CLUBS'];

  it('reprints diamonds and clubs only', () => {
    expect(isFourColorCard({ suit: 'DIAMONDS', value: 'TWO' })).toBe(true);
    expect(isFourColorCard({ suit: 'clubs', value: 'ACE' })).toBe(true);
    expect(isFourColorCard({ suit: 'HEARTS', value: 'TWO' })).toBe(false);
    expect(isFourColorCard(null)).toBe(false);
  });

  it('turns red ink blue and leaves white and black alone', () => {
    const data = card([255, 255, 255]);
    set(data, at(10), [221, 0, 0]);
    set(data, at(11), [238, 128, 128]);
    set(data, at(12), [0, 0, 0]);

    recolor(data, SIZE, SIZE, blue, true, false);

    expect(pixel(data, at(10))).toEqual(blue);
    // Half-covered at an anti-aliased edge: half blue on white.
    const half = pixel(data, at(11));
    expect(half[2]).toBeGreaterThan(half[0]);
    expect(pixel(data, at(12))).toEqual([0, 0, 0]);
    expect(pixel(data, at(20))).toEqual([255, 255, 255]);
  });

  it('turns black ink green, but not coloured art', () => {
    const data = card([255, 255, 255]);
    set(data, at(10), [0, 0, 0]);
    set(data, at(11), [221, 0, 0]);

    recolor(data, SIZE, SIZE, green, false, false);

    expect(pixel(data, at(10))).toEqual(green);
    expect(pixel(data, at(11))).toEqual([221, 0, 0]);
  });

  it('leaves the printed border alone', () => {
    const data = card([0, 0, 0]);
    recolor(data, SIZE, SIZE, green, false, false);
    expect(pixel(data, at(0))).toEqual([0, 0, 0]);
    expect(pixel(data, at(99))).toEqual([0, 0, 0]);
    expect(pixel(data, at(50, 0))).toEqual([0, 0, 0]);
    expect(pixel(data, at(50))).toEqual(green);
  });

  it('on a court card, reprints the corners and not the picture', () => {
    const data = card([0, 0, 0]);

    recolor(data, SIZE, SIZE, green, false, true);

    expect(pixel(data, at(5, 5))).toEqual(green);
    expect(pixel(data, at(95, 95))).toEqual(green);
    expect(pixel(data, at(50))).toEqual([0, 0, 0]);
  });
});
