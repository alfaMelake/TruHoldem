package com.truholdem.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.truholdem.service.HandEvaluator;

/**
 * The rake: how much a rule takes from a hand, and how that one amount is taken from the pots --
 * main and side pots, split pots, all-ins, a board run twice -- so that the pots always come to
 * exactly what the players win plus the rake, and no hand is charged twice.
 */
@DisplayName("Rake calculation")
class RakeCalculationTest {

    private final HandEvaluator evaluator = new HandEvaluator();
    private final UUID a = UUID.randomUUID();
    private final UUID b = UUID.randomUUID();
    private final UUID c = UUID.randomUUID();

    private static RakeRule rule(int bp, Integer cap, int minPot, boolean noFlopNoDrop) {
        return new RakeRule(RakeRule.Scope.GLOBAL, GameType.NLHE, null, bp, cap, minPot, noFlopNoDrop, true,
                null, "test", "test");
    }

    private static Card card(String s) {
        Value value = switch (s.charAt(0)) {
            case 'A' -> Value.ACE; case 'K' -> Value.KING; case 'Q' -> Value.QUEEN; case 'J' -> Value.JACK;
            case 'T' -> Value.TEN; case '9' -> Value.NINE; case '8' -> Value.EIGHT; case '7' -> Value.SEVEN;
            case '6' -> Value.SIX; case '5' -> Value.FIVE; case '4' -> Value.FOUR; case '3' -> Value.THREE;
            default -> Value.TWO;
        };
        Suit suit = switch (s.charAt(1)) {
            case 's' -> Suit.SPADES; case 'h' -> Suit.HEARTS; case 'd' -> Suit.DIAMONDS; default -> Suit.CLUBS;
        };
        return new Card(suit, value);
    }

    private static List<Card> cards(String text) {
        return java.util.Arrays.stream(text.split(" ")).map(RakeCalculationTest::card).toList();
    }

    private PotDistribution.Ranker ranker(Map<UUID, String> holes) {
        return (seat, board) -> holes.get(seat) == null ? null : evaluator.evaluate(cards(holes.get(seat)), board);
    }

    private static long potsTotal(List<Pots.Pot> pots) {
        return pots.stream().mapToLong(Pots.Pot::amount).sum();
    }

    private static Map<UUID, Integer> wonBy(PotDistribution.Result result) {
        Map<UUID, Integer> won = new HashMap<>();
        result.payouts().forEach(p -> won.merge(p.playerId(), p.amount(), Integer::sum));
        return won;
    }

    @Nested
    @DisplayName("what a rule takes")
    class WhatARuleTakes {

        @Test
        @DisplayName("7% of the pots played for, rounded down to the chip: the house never rounds up")
        void sevenPercentRoundedDown() {
            RakeRule seven = rule(700, 1000, 0, false);
            assertThat(seven.rakeFor(200, true)).isEqualTo(14);
            assertThat(seven.rakeFor(30, true)).isEqualTo(2);    // 2.1
            assertThat(seven.rakeFor(14, true)).isZero();        // 0.98
            assertThat(seven.rakeFor(15, true)).isEqualTo(1);    // 1.05
            assertThat(seven.rakeFor(100_000, true)).isEqualTo(1000); // capped
            assertThat(rule(750, 10_000, 0, false).rakeFor(1000, true)).isEqualTo(75);
        }

        @Test
        @DisplayName("the cap, the smallest raked pot, and no flop no drop")
        void capMinimumAndNoFlop() {
            assertThat(rule(700, 5, 0, false).rakeFor(1000, true)).isEqualTo(5);
            assertThat(rule(700, 100, 200, false).rakeFor(199, true)).isZero();
            assertThat(rule(700, 100, 200, false).rakeFor(200, true)).isEqualTo(14);
            assertThat(rule(700, 100, 0, true).rakeFor(1000, false)).as("ended before the flop").isZero();
            assertThat(rule(700, 100, 0, true).rakeFor(1000, true)).isEqualTo(70);
            assertThat(rule(700, 100, 0, false).rakeFor(1000, false)).as("raked without the rule").isEqualTo(70);
        }

        @Test
        @DisplayName("a rule switched off takes nothing; one cannot be switched on without a cap, or for 0%, or above 20%")
        void offAndGuards() {
            RakeRule off = new RakeRule(RakeRule.Scope.GLOBAL, GameType.NLHE, null, 700, null, 0, false, false,
                    null, "system", "initial");
            assertThat(off.rakeFor(1_000_000, true)).isZero();
            assertThatThrownBy(() -> new RakeRule(RakeRule.Scope.GLOBAL, GameType.NLHE, null, 700, null, 0, false, true,
                    null, "x", "x")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("cap");
            assertThatThrownBy(() -> rule(0, 10, 0, false)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> rule(2001, 10, 0, false)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> rule(700, 0, 0, false)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new RakeRule(RakeRule.Scope.TABLE, GameType.NLHE, null, 700, 10, 0, false, true,
                    null, "x", "x")).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    @DisplayName("taken from the pots once, and the pots always balance")
    class TakenOnce {

        @Test
        @DisplayName("11-12. one pot, one winner: the winner gets the pot less the rake; the loser loses only what they put in")
        void oneWinner() {
            List<Pots.Pot> pots = List.of(new Pots.Pot(200, List.of(a, b)));
            int rake = rule(700, 50, 0, false).rakeFor(potsTotal(pots), true);
            PotDistribution.Result result = PotDistribution.distribute(pots, rake,
                    List.of(new PotDistribution.Board(1, cards("2c 7d 9h Js Kc"))),
                    ranker(Map.of(a, "Ah Ad", b, "3s 4s")), List.of(a, b));

            assertThat(result.isValid()).isTrue();
            assertThat(rake).isEqualTo(14);
            assertThat(wonBy(result)).containsExactlyInAnyOrderEntriesOf(Map.of(a, 186));
            assertThat(result.paidOut() + result.rake()).isEqualTo(200);
        }

        @Test
        @DisplayName("13. a split pot: the rake comes off once, then the rest is shared")
        void splitPot() {
            List<Pots.Pot> pots = List.of(new Pots.Pot(400, List.of(a, b)));
            int rake = rule(700, 50, 0, false).rakeFor(potsTotal(pots), true);
            PotDistribution.Result result = PotDistribution.distribute(pots, rake,
                    List.of(new PotDistribution.Board(1, cards("As Ks Qs Js Ts"))),
                    ranker(Map.of(a, "2c 3d", b, "4h 5c")), List.of(a, b));

            assertThat(rake).isEqualTo(28);
            assertThat(wonBy(result)).containsExactlyInAnyOrderEntriesOf(Map.of(a, 186, b, 186));
            assertThat(result.paidOut() + result.rake()).isEqualTo(400);
        }

        @Test
        @DisplayName("14-16. side pots and all-ins: one rake for the hand, shared over the pots by size, each pot to its own seats")
        void sidePots() {
            // C all in for 100; A and B played on to 300 each: a main pot of 300 (all three) and a
            // side pot of 400 (A and B only).
            List<Pots.Pot> pots = List.of(new Pots.Pot(300, List.of(a, b, c)), new Pots.Pot(400, List.of(a, b)));
            int rake = rule(700, 1000, 0, false).rakeFor(potsTotal(pots), true);
            PotDistribution.Result result = PotDistribution.distribute(pots, rake,
                    List.of(new PotDistribution.Board(1, cards("2c 7d 9h Js 4s"))),
                    ranker(Map.of(a, "Kh Kd", b, "Qh Qd", c, "Ah Ad")), List.of(a, b, c));

            assertThat(result.isValid()).isTrue();
            assertThat(rake).isEqualTo(49);
            assertThat(result.pots()).extracting(PotDistribution.PotResult::rake).containsExactly(21, 28);
            // C's aces win the main pot only; A's kings beat B's queens for the side pot.
            assertThat(wonBy(result)).containsExactlyInAnyOrderEntriesOf(Map.of(c, 279, a, 372));
            assertThat(result.paidOut() + result.rake()).isEqualTo(700);
        }

        @Test
        @DisplayName("17. a board run twice: raked once, before the pot is divided between the runs")
        void runItTwice() {
            List<Pots.Pot> pots = List.of(new Pots.Pot(1000, List.of(a, b)));
            int rake = rule(700, 50, 0, false).rakeFor(potsTotal(pots), true);
            PotDistribution.Result result = PotDistribution.distribute(pots, rake,
                    List.of(new PotDistribution.Board(1, cards("Ac 7d 9h Js 2s")),
                            new PotDistribution.Board(2, cards("Kc 7d 9h Js 2s"))),
                    ranker(Map.of(a, "Ah 3d", b, "Kh 4d")), List.of(a, b));

            assertThat(rake).isEqualTo(50);
            assertThat(result.rake()).isEqualTo(50);
            assertThat(result.pots().get(0).runAmounts()).containsExactly(475, 475);
            assertThat(wonBy(result)).containsExactlyInAnyOrderEntriesOf(Map.of(a, 475, b, 475));
            assertThat(result.paidOut() + result.rake()).isEqualTo(1000);
        }

        @Test
        @DisplayName("any rake, any pots: the pots always come to the winnings plus the rake, and every pot's share adds up")
        void alwaysBalances() {
            java.util.Random random = new java.util.Random(7);
            for (int i = 0; i < 2000; i++) {
                int main = 2 + random.nextInt(5000);
                int side = random.nextInt(3000);
                List<Pots.Pot> pots = side > 0
                        ? List.of(new Pots.Pot(main, List.of(a, b, c)), new Pots.Pot(side, List.of(a, b)))
                        : List.of(new Pots.Pot(main, List.of(a, b, c)));
                RakeRule r = rule(1 + random.nextInt(2000), 1 + random.nextInt(500), random.nextInt(100), false);
                int rake = r.rakeFor(potsTotal(pots), true);
                PotDistribution.Result result = PotDistribution.distribute(pots, rake,
                        List.of(new PotDistribution.Board(1, cards("2c 7d 9h Js 4s"))),
                        ranker(Map.of(a, "Kh Kd", b, "Qh Qd", c, "Ah Ad")), List.of(a, b, c));
                assertThat(result.isValid()).isTrue();
                assertThat(result.paidOut() + result.rake()).isEqualTo(main + side);
                assertThat(result.pots().stream().mapToInt(PotDistribution.PotResult::rake).sum()).isEqualTo(rake);
                assertThat(rake).isLessThanOrEqualTo(r.getCapChips());
            }
        }
    }
}
