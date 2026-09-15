import { ComponentFixture, TestBed } from '@angular/core/testing';

import { PlayingCardComponent } from './playing-card.component';

describe('PlayingCardComponent', () => {
  let fixture: ComponentFixture<PlayingCardComponent>;
  let component: PlayingCardComponent;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [PlayingCardComponent],
    }).compileComponents();

    fixture = TestBed.createComponent(PlayingCardComponent);
    component = fixture.componentInstance;
  });

  const render = (inputs: Record<string, unknown>) => {
    Object.entries(inputs).forEach(([key, value]) => {
      fixture.componentRef.setInput(key, value);
    });
    fixture.detectChanges();
  };

  describe('face', () => {
    it('renders the rank and suit of a numbered card', () => {
      render({ card: { suit: 'HEARTS', value: 'TEN' } });

      expect(component.rank()).toBe('10');
      expect(component.suitGlyph()).toBe('♥');
      expect(component.isRed()).toBe(true);
      expect(component.isCourt()).toBe(false);
    });

    it('renders court cards without a pip grid', () => {
      render({ card: { suit: 'SPADES', value: 'QUEEN' } });

      expect(component.rank()).toBe('Q');
      expect(component.isRed()).toBe(false);
      expect(component.isCourt()).toBe(true);
      expect(component.pips().length).toBe(0);
    });

    it('lays out one pip per rank', () => {
      render({ card: { suit: 'CLUBS', value: 'SEVEN' } });
      expect(component.pips().length).toBe(7);
    });

    it('accepts lower-case suits and values', () => {
      render({ card: { suit: 'diamonds', value: 'ace' } });

      expect(component.rank()).toBe('A');
      expect(component.isRed()).toBe(true);
    });
  });

  describe('state classes', () => {
    it('marks a face-down card so it renders rotated', () => {
      render({ card: { suit: 'HEARTS', value: 'ACE' }, faceUp: false });
      expect(component.hostClasses()).toContain('is-face-down');
    });

    it('does not mark a face-up card as face-down', () => {
      render({ card: { suit: 'HEARTS', value: 'ACE' }, faceUp: true });
      expect(component.hostClasses()).not.toContain('is-face-down');
    });

    it('applies the winner highlight', () => {
      render({ card: { suit: 'HEARTS', value: 'ACE' }, highlight: true });
      expect(component.hostClasses()).toContain('is-highlighted');
    });

    it('carries the size variant', () => {
      render({ card: { suit: 'HEARTS', value: 'ACE' }, size: 'opponent' });
      expect(component.hostClasses()).toContain('size-opponent');
    });
  });

  describe('accessibility', () => {
    it('names the card it is showing', () => {
      render({ card: { suit: 'SPADES', value: 'KING' } });
      expect(component.ariaLabel()).toBe('K of spades');
    });

    it('does not name a card that is face down', () => {
      render({ card: { suit: 'SPADES', value: 'KING' }, faceUp: false });
      expect(component.ariaLabel()).toBe('Face-down card');
    });

    it('describes an undealt board position', () => {
      render({ placeholder: true });
      expect(component.ariaLabel()).toBe('Empty card position');
    });
  });
});
