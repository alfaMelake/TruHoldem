package com.truholdem.model;

import com.truholdem.model.HandType;
import com.truholdem.model.Value;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public class HandRanking implements Comparable<HandRanking> {

    private final HandType handType;
    private final List<Value> rankValues;
    private final List<Value> kickerValues;

    public HandRanking(HandType handType, List<Value> rankValues, List<Value> kickerValues) {
        this.handType = handType;
        
        
        this.rankValues = List.copyOf(rankValues);
        this.kickerValues = kickerValues.stream().sorted(Comparator.reverseOrder()).toList();
    }

    public HandType getHandType() {
        return handType;
    }

    public List<Value> getRankValues() {
        return rankValues;
    }

    public List<Value> getKickerValues() {
        return kickerValues;
    }

    
    /**
     * The hand's name as the table shows it: "One Pair, Kings", "Two Pair, Kings and Fives",
     * "Full House, Sixes full of Twos", "Flush, Ace high", "Ace High".
     *
     * <p>Word for word what the client's own labels say ({@code hand-strength.ts},
     * {@code describeBestHand}), so a hand is called the same thing on the felt while it is
     * played and in the result once it is settled.
     */
    public String getDescription() {
        return switch (handType) {
            case ROYAL_FLUSH -> "Royal Flush";
            case STRAIGHT_FLUSH -> "Straight Flush, " + one(rank(0)) + " high";
            case FOUR_OF_A_KIND -> "Four of a Kind, " + many(rank(0));
            case FULL_HOUSE -> "Full House, " + many(rank(0)) + " full of " + many(rank(1));
            case FLUSH -> "Flush, " + one(kicker(0)) + " high";
            case STRAIGHT -> "Straight, " + one(rank(0)) + " high";
            case THREE_OF_A_KIND -> "Three of a Kind, " + many(rank(0));
            case TWO_PAIR -> "Two Pair, " + many(rank(0)) + " and " + many(rank(1));
            case ONE_PAIR -> "One Pair, " + many(rank(0));
            case HIGH_CARD -> one(kicker(0)) + " High";
        };
    }

    private Value rank(int i) {
        return i < rankValues.size() ? rankValues.get(i) : null;
    }

    private Value kicker(int i) {
        return i < kickerValues.size() ? kickerValues.get(i) : null;
    }

    private static String one(Value value) {
        if (value == null) {
            return "?";
        }
        return switch (value) {
            case ACE -> "Ace";
            case KING -> "King";
            case QUEEN -> "Queen";
            case JACK -> "Jack";
            case TEN -> "Ten";
            case NINE -> "Nine";
            case EIGHT -> "Eight";
            case SEVEN -> "Seven";
            case SIX -> "Six";
            case FIVE -> "Five";
            case FOUR -> "Four";
            case THREE -> "Three";
            case TWO -> "Two";
        };
    }

    private static String many(Value value) {
        if (value == null) {
            return "?";
        }
        return value == Value.SIX ? "Sixes" : one(value) + "s";
    }

    @Override
    public int compareTo(HandRanking other) {
        int typeComparison = Integer.compare(this.handType.ordinal(), other.handType.ordinal());
        if (typeComparison != 0) {
            return typeComparison;
        }

        for (int i = 0; i < Math.min(this.rankValues.size(), other.rankValues.size()); i++) {
            int rankValueComparison = Integer.compare(
                this.rankValues.get(i).ordinal(),
                other.rankValues.get(i).ordinal()
            );
            if (rankValueComparison != 0) {
                return rankValueComparison;
            }
        }

        for (int i = 0; i < Math.min(this.kickerValues.size(), other.kickerValues.size()); i++) {
            int kickerComparison = Integer.compare(
                this.kickerValues.get(i).ordinal(),
                other.kickerValues.get(i).ordinal()
            );
            if (kickerComparison != 0) {
                return kickerComparison;
            }
        }

        return 0;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        HandRanking that = (HandRanking) o;
        return handType == that.handType &&
               Objects.equals(rankValues, that.rankValues) &&
               Objects.equals(kickerValues, that.kickerValues);
    }

    @Override
    public int hashCode() {
        return Objects.hash(handType, rankValues, kickerValues);
    }

    @Override
    public String toString() {
        return getDescription();
    }
}
