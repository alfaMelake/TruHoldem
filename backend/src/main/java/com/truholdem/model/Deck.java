package com.truholdem.model;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A 52-card deck, shuffled.
 *
 * <p>Shuffled with {@link Collections#shuffle(List, java.util.Random)} -- a Fisher-Yates
 * shuffle, which is unbiased given an unbiased source -- driven by {@link SecureRandom}, a
 * cryptographically secure generator. The default {@code java.util.Random} it replaces had
 * 48 bits of state shared by every table: it could only ever produce a vanishing fraction of
 * the 52! possible decks, and its state could in principle be worked out from cards seen.
 * No client input reaches the shuffle.
 */
public class Deck {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final List<Card> cards = new ArrayList<>(52);

    public Deck() {
        resetDeck();
    }

    /** All 52 cards, freshly shuffled. */
    public void resetDeck() {
        cards.clear();
        for (Suit suit : Suit.values()) {
            for (Value value : Value.values()) {
                cards.add(new Card(suit, value));
            }
        }
        shuffle();
    }

    /**
     * The top card. A Hold'em hand uses at most 28 of the 52 cards, so the deck never runs
     * out; if it did, refusing is right -- starting a new deck mid-hand would deal cards that
     * are already out.
     */
    public Card drawCard() {
        if (cards.isEmpty()) {
            throw new IllegalStateException("The deck is empty");
        }
        return cards.remove(0);
    }

    public int cardsLeft() {
        return cards.size();
    }

    /** Shuffles the cards still in the deck. */
    public void shuffle() {
        Collections.shuffle(cards, RANDOM);
    }

    public List<Card> getCards() {
        return cards;
    }
}
