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
    it('maps a numbered card to its deck image', () => {
      render({ card: { suit: 'HEARTS', value: 'TEN' } });

      expect(component.rank()).toBe('10');
      expect(component.isRed()).toBe(true);
      expect(component.faceSrc()).toBe('assets/cards/10_of_hearts.png');
    });

    it('names court cards and the ace by rank', () => {
      render({ card: { suit: 'SPADES', value: 'QUEEN' } });
      expect(component.faceSrc()).toBe('assets/cards/queen_of_spades.png');

      render({ card: { suit: 'CLUBS', value: 'KING' } });
      expect(component.faceSrc()).toBe('assets/cards/king_of_clubs.png');

      render({ card: { suit: 'CLUBS', value: 'ACE' } });
      expect(component.faceSrc()).toBe('assets/cards/ace_of_clubs.png');
    });

    it('accepts lower-case suits and values', () => {
      render({ card: { suit: 'diamonds', value: 'ace' } });

      expect(component.rank()).toBe('A');
      expect(component.isRed()).toBe(true);
      expect(component.faceSrc()).toBe('assets/cards/ace_of_diamonds.png');
    });
  });

  describe('back', () => {
    it('draws the back that matches the Settings colour', () => {
      render({ card: null, faceUp: false, backColor: '#7f1d1d' });
      expect(component.backSrc()).toBe('assets/cards/Back-R.png');
    });

    it('falls back to the blue back for an unknown colour', () => {
      render({ card: null, faceUp: false, backColor: '#14532d' });
      expect(component.backSrc()).toBe('assets/cards/Back-B.png');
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
