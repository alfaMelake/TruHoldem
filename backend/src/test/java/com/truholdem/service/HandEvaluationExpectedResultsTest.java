package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.truholdem.model.Card;
import com.truholdem.model.HandRanking;
import com.truholdem.model.Suit;
import com.truholdem.model.Value;

/**
 * Hand comparisons with the answer worked out from the hand rankings, not from the
 * evaluator: board-only hands, kickers, the wheel, flushes decided on the fifth card, full
 * houses from two sets of trips, best five of seven -- and the name each hand is given.
 */
@DisplayName("Hand evaluation: expected results")
class HandEvaluationExpectedResultsTest {

    private final HandEvaluator evaluator = new HandEvaluator();

    static Stream<Arguments> showdowns() {
        return Stream.of(
                // board, player 1, player 2, expected winner (1, 2, or 0 for a tie), player 1's hand name
                Arguments.of("As Ks Qs Js Ts", "2c 3d", "4h 5h", 0, "Royal Flush"),
                Arguments.of("Kc 9h 7d 4s 2c", "Ah Qd", "Ac Jd", 1, "Ace High"),
                Arguments.of("Js 9h 7d 4s 2c", "Jh Ad", "Jc Ah", 0, "One Pair, Jacks"),
                Arguments.of("Js 9h 7d 4s 2c", "Jh Ad", "Jc Kh", 1, "One Pair, Jacks"),
                Arguments.of("As 5d 4h 3c 9s", "2d Kc", "6s 2h", 2, "Straight, Five high"),
                Arguments.of("Ks As 2d 3c 4h", "Qh Jh", "9c 8c", 1, "Ace High"),
                Arguments.of("8h 8d 8c Ks 2d", "Kd 3c", "Ah 2c", 1, "Full House, Eights full of Kings"),
                Arguments.of("6h 6d 6c 2s 2d", "Ah Kc", "Qh Jc", 0, "Full House, Sixes full of Twos"),
                Arguments.of("7h 7d 7c 5s 5d", "5h Kc", "Ah Ac", 2, "Full House, Sevens full of Fives"),
                Arguments.of("Qh Jh 9h 4h 2s", "Ah 3c", "Kh Kc", 1, "Flush, Ace high"),
                Arguments.of("Ah Jh 9h 6h 2s", "5h 3c", "4h Kc", 1, "Flush, Ace high"),
                Arguments.of("Ks Kd 9h 9c 2s", "Ah 3c", "Qh 4c", 1, "Two Pair, Kings and Nines"),
                Arguments.of("Ks Kd 9h 9c 5s", "5h 3c", "Qh 4c", 2, "Two Pair, Kings and Nines"),
                Arguments.of("6s 6d 4h 4c 2s", "Ah 3c", "Ad 3d", 0, "Two Pair, Sixes and Fours"),
                Arguments.of("9s 9d 9h 4c 2s", "Ah Kc", "Ad Qd", 1, "Three of a Kind, Nines"),
                Arguments.of("Qs Qd Qh Qc 2s", "Ah 3c", "Kd Kc", 1, "Four of a Kind, Queens"),
                Arguments.of("9h 8h 7h 6h 2s", "5h 3c", "Th Kc", 2, "Straight Flush, Nine high"),
                Arguments.of("Ah 2h 3h 4h 9s", "5h Kc", "Kh Qh", 1, "Straight Flush, Five high"),
                Arguments.of("Kc As 2d 3s 4h", "Qh 9c", "Jh 9d", 1, "Ace High"),
                Arguments.of("Th Jh Qh Kh 2s", "Ah 3c", "9h 2c", 1, "Royal Flush"));
    }

    @ParameterizedTest(name = "{0} | {1} vs {2}")
    @MethodSource("showdowns")
    @DisplayName("ranks hands and names them as the table does")
    void ranks(String board, String hand1, String hand2, int winner, String name1) {
        HandRanking one = evaluator.evaluate(cards(hand1), cards(board));
        HandRanking two = evaluator.evaluate(cards(hand2), cards(board));

        int cmp = Integer.signum(one.compareTo(two));
        int expected = winner == 0 ? 0 : winner == 1 ? 1 : -1;
        assertThat(cmp).as("who wins").isEqualTo(expected);
        assertThat(one.getDescription()).isEqualTo(name1);
    }

    private static List<Card> cards(String text) {
        List<Card> cards = new ArrayList<>();
        for (String s : text.split(" ")) {
            Value value = switch (s.charAt(0)) {
                case 'A' -> Value.ACE; case 'K' -> Value.KING; case 'Q' -> Value.QUEEN; case 'J' -> Value.JACK;
                case 'T' -> Value.TEN; case '9' -> Value.NINE; case '8' -> Value.EIGHT; case '7' -> Value.SEVEN;
                case '6' -> Value.SIX; case '5' -> Value.FIVE; case '4' -> Value.FOUR; case '3' -> Value.THREE;
                default -> Value.TWO;
            };
            Suit suit = switch (s.charAt(1)) {
                case 's' -> Suit.SPADES; case 'h' -> Suit.HEARTS; case 'd' -> Suit.DIAMONDS; default -> Suit.CLUBS;
            };
            cards.add(new Card(suit, value));
        }
        return cards;
    }
}
