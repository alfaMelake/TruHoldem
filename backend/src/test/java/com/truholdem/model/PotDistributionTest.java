package com.truholdem.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.truholdem.service.HandEvaluator;

/**
 * Paying the pots ({@link PotDistribution}): ties and odd chips inside side pots, pots only one
 * seat can win, hands played on more than one board, rake taken once before any split, and a
 * hand that cannot be evaluated reported rather than guessed at.
 */
@DisplayName("Pot distribution")
class PotDistributionTest {

    private final HandEvaluator evaluator = new HandEvaluator();
    private final UUID a = UUID.randomUUID();
    private final UUID b = UUID.randomUUID();
    private final UUID c = UUID.randomUUID();
    private final UUID d = UUID.randomUUID();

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
        return java.util.Arrays.stream(text.split(" ")).map(PotDistributionTest::card).toList();
    }

    /** Ranks from the given hole cards, counting how many hands it was asked to rank. */
    private PotDistribution.Ranker ranker(Map<UUID, String> holes, AtomicInteger asked) {
        return (seat, board) -> {
            asked.incrementAndGet();
            String hole = holes.get(seat);
            return hole == null ? null : evaluator.evaluate(cards(hole), board);
        };
    }

    private static PotDistribution.Board board(int run, String text) {
        return new PotDistribution.Board(run, cards(text));
    }

    private static Map<UUID, Integer> won(PotDistribution.Result result, int pot, int run) {
        Map<UUID, Integer> won = new HashMap<>();
        result.payouts().stream().filter(p -> p.pot() == pot && p.run() == run)
                .forEach(p -> won.merge(p.playerId(), p.amount(), Integer::sum));
        return won;
    }

    @Nested
    @DisplayName("one board")
    class OneBoard {

        @Test
        @DisplayName("a pot only one seat can win is paid without looking at a single card")
        void uncontestedNotEvaluated() {
            AtomicInteger asked = new AtomicInteger();
            PotDistribution.Result result = PotDistribution.distribute(
                    List.of(new Pots.Pot(700, List.of(c))), 0, List.of(board(1, "2c 7d 9h Js Kc")),
                    ranker(Map.of(), asked), List.of(a, b, c));

            assertThat(result.isValid()).isTrue();
            assertThat(asked.get()).isZero();
            assertThat(result.payouts()).containsExactly(new PotDistribution.Payout(1, 0, c, 700, null));
            assertThat(result.contestedWinners()).isEmpty();
            assertThat(result.hands()).isEmpty();
        }

        @Test
        @DisplayName("each side pot is decided among its own seats: different winners, a tie with an odd chip inside a side pot")
        void sidePotTieWithOddChip() {
            // A has a full house (main pot only); B and C share a king-high straight; D the worst.
            Map<UUID, String> holes = Map.of(a, "Ks Kd", b, "Th Jd", c, "Tc Js", d, "2s 3d");
            String board = "Kc 9h 8d Qs 8c";
            List<Pots.Pot> pots = List.of(
                    new Pots.Pot(400, List.of(a, b, c, d)),
                    new Pots.Pot(301, List.of(b, c, d)),
                    new Pots.Pot(200, List.of(c, d)));
            // The button is on D: odd chips go round from A.
            PotDistribution.Result result = PotDistribution.distribute(pots, 0, List.of(board(1, board)),
                    ranker(holes, new AtomicInteger()), List.of(a, b, c, d));

            assertThat(result.isValid()).isTrue();
            assertThat(won(result, 0, 1)).containsOnly(Map.entry(a, 400));
            // 301 between B and C: B, nearer the button's left, takes the odd chip.
            assertThat(won(result, 1, 1)).containsOnly(Map.entry(b, 151), Map.entry(c, 150));
            assertThat(won(result, 2, 1)).containsOnly(Map.entry(c, 200));
            assertThat(result.paidOut()).isEqualTo(901);
            assertThat(result.contestedWinners()).containsExactlyInAnyOrder(a, b, c);
        }

        @Test
        @DisplayName("odd chips go round from the button's left, whatever order the seats are listed in")
        void oddChipsFollowTheButton() {
            Map<UUID, String> holes = Map.of(a, "2c 3d", b, "4c 5d", c, "6c 7d");
            List<Pots.Pot> pots = List.of(new Pots.Pot(902, List.of(a, b, c)));
            // Board plays: a three-way tie. The button order starts at C, then A.
            PotDistribution.Result result = PotDistribution.distribute(pots, 0, List.of(board(1, "As Ks Qs Js Ts")),
                    ranker(holes, new AtomicInteger()), List.of(c, a, b));

            assertThat(won(result, 0, 1)).containsOnly(Map.entry(c, 301), Map.entry(a, 301), Map.entry(b, 300));
        }

        @Test
        @DisplayName("a 2-chip pot tied three ways pays the first two from the button 1 each; the third is paid nothing, no 0-chip row")
        void threeWayTieOnTwoChips() {
            Map<UUID, String> holes = Map.of(a, "2c 3d", b, "4c 5d", c, "6c 7d");
            List<Pots.Pot> pots = List.of(new Pots.Pot(2, List.of(a, b, c)));
            PotDistribution.Result result = PotDistribution.distribute(pots, 0,
                    List.of(board(1, "As Ks Qs Js Ts")), ranker(holes, new AtomicInteger()), List.of(c, a, b));

            assertThat(result.isValid()).isTrue();
            assertThat(result.payouts()).extracting(PotDistribution.Payout::playerId, PotDistribution.Payout::amount)
                    .containsExactly(org.assertj.core.groups.Tuple.tuple(c, 1), org.assertj.core.groups.Tuple.tuple(a, 1));
            assertThat(result.wonBy()).doesNotContainKey(b);
            assertThat(result.paidOut()).isEqualTo(2);
        }
    }

    @Nested
    @DisplayName("more than one board (ready for Run It Twice)")
    class Runs {

        @Test
        @DisplayName("each pot is split between the runs, the odd chip to run 1, and each run is decided on its own board")
        void twoBoards() {
            // A wins on the first board (a pair of aces), B on the second (a flush).
            Map<UUID, String> holes = Map.of(a, "Ac Ad", b, "Kh Qh");
            List<Pots.Pot> pots = List.of(new Pots.Pot(1001, List.of(a, b)), new Pots.Pot(300, List.of(b)));
            PotDistribution.Result result = PotDistribution.distribute(pots, 0,
                    List.of(board(1, "2c 7d 9s Js 3c"), board(2, "2h 7h 9h Js 3c")),
                    ranker(holes, new AtomicInteger()), List.of(a, b));

            assertThat(result.isValid()).isTrue();
            assertThat(result.pots().get(0).runAmounts()).containsExactly(501, 500);
            assertThat(won(result, 0, 1)).containsOnly(Map.entry(a, 501));
            assertThat(won(result, 0, 2)).containsOnly(Map.entry(b, 500));
            // B alone can win the side pot: half on each run, no cards looked at.
            assertThat(won(result, 1, 1)).containsOnly(Map.entry(b, 150));
            assertThat(won(result, 1, 2)).containsOnly(Map.entry(b, 150));
            assertThat(result.hands().get(1)).containsKeys(a, b);
            assertThat(result.hands().get(2)).containsKeys(a, b);
            assertThat(result.paidOut()).isEqualTo(1301);
        }

        @Test
        @DisplayName("a tie on one run splits only that run's share, odd chips from the button")
        void tieOnOneRun() {
            Map<UUID, String> holes = Map.of(a, "2c 3d", b, "4c 5d");
            List<Pots.Pot> pots = List.of(new Pots.Pot(7, List.of(a, b)));
            // Run 1: the board plays (tie). Run 2: a straight for B (4 5 + 6 7 8).
            PotDistribution.Result result = PotDistribution.distribute(pots, 0,
                    List.of(board(1, "As Ks Qs Js Ts"), board(2, "6h 7h 8c Kd Kc")),
                    ranker(holes, new AtomicInteger()), List.of(b, a));

            assertThat(result.pots().get(0).runAmounts()).containsExactly(4, 3);
            assertThat(won(result, 0, 1)).containsOnly(Map.entry(b, 2), Map.entry(a, 2));
            assertThat(won(result, 0, 2)).containsOnly(Map.entry(b, 3));
        }

        @Test
        @DisplayName("a 1-chip share tied between two goes to the first from the button; the other is paid nothing, no 0-chip row")
        void oneChipShareTied() {
            Map<UUID, String> holes = Map.of(a, "2c 3d", b, "4c 5d");
            List<Pots.Pot> pots = List.of(new Pots.Pot(2, List.of(a, b)));
            // Both runs play the board: a tie on each 1-chip share.
            PotDistribution.Result result = PotDistribution.distribute(pots, 0,
                    List.of(board(1, "As Ks Qs Js Ts"), board(2, "Ah Kh Qh Jh Th")),
                    ranker(holes, new AtomicInteger()), List.of(b, a));

            assertThat(result.isValid()).isTrue();
            assertThat(result.pots().get(0).runAmounts()).containsExactly(1, 1);
            assertThat(result.payouts()).hasSize(2).allSatisfy(p -> {
                assertThat(p.playerId()).isEqualTo(b);
                assertThat(p.amount()).isEqualTo(1);
            });
            assertThat(result.wonBy()).containsOnly(Map.entry(b, 2));
            assertThat(result.contestedWinners()).containsExactly(b);
        }

        @Test
        @DisplayName("every run's payouts make its share, over 5,000 random pots and up to four boards")
        void runsAddUp() {
            Random rnd = new Random(11L);
            UUID[] seats = {a, b, c, d};
            Map<UUID, String> holes = Map.of(a, "Ac Ad", b, "Kh Qh", c, "7s 7c", d, "2d 9c");
            String[] boards = {"2c 7d 9s Js 3c", "2h 7h 9h Js 3c", "As Kd 4c 4h Tc", "Qd Qc 8h 5s 6d"};
            for (int i = 0; i < 5_000; i++) {
                int runs = 1 + rnd.nextInt(4);
                int eligible = 1 + rnd.nextInt(4);
                List<UUID> who = List.of(seats).subList(0, eligible);
                int amount = 1 + rnd.nextInt(10_000);
                int rake = rnd.nextInt(Math.min(amount, 50) + 1);
                List<PotDistribution.Board> runBoards = new java.util.ArrayList<>();
                for (int r = 0; r < runs; r++) {
                    runBoards.add(board(r + 1, boards[r]));
                }
                PotDistribution.Result result = PotDistribution.distribute(List.of(new Pots.Pot(amount, who)), rake,
                        runBoards, ranker(holes, new AtomicInteger()), List.of(seats));

                assertThat(result.isValid()).isTrue();
                PotDistribution.PotResult pot = result.pots().get(0);
                assertThat(pot.runAmounts().stream().mapToInt(Integer::intValue).sum() + pot.rake()).isEqualTo(amount);
                assertThat(pot.rake()).isEqualTo(rake);
                for (int r = 1; r <= runs; r++) {
                    int share = pot.runAmounts().get(r - 1);
                    assertThat(won(result, 0, r).values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(share);
                }
                // Run amounts differ by at most one chip, the odd ones on the earliest runs.
                for (int r = 1; r < runs; r++) {
                    assertThat(pot.runAmounts().get(r - 1)).isBetween(pot.runAmounts().get(r), pot.runAmounts().get(r) + 1);
                }
                assertThat(result.paidOut() + result.rake()).isEqualTo(amount);
                // Nobody is ever "paid" nothing: every payout is at least a chip.
                assertThat(result.payouts()).allSatisfy(p -> assertThat(p.amount()).isPositive());
            }
        }
    }

    @Nested
    @DisplayName("rake")
    class Rake {

        @Test
        @DisplayName("is taken once from the whole hand, shared over the pots by size, before any split into runs")
        void onceBeforeTheSplit() {
            Map<UUID, String> holes = Map.of(a, "Ac Ad", b, "Kh Qh", c, "7s 7c");
            List<Pots.Pot> pots = List.of(new Pots.Pot(900, List.of(a, b, c)), new Pots.Pot(100, List.of(b, c)));
            PotDistribution.Result result = PotDistribution.distribute(pots, 50,
                    List.of(board(1, "2c 7d 9s Js 3c"), board(2, "2h 7h 9h Js 3c")),
                    ranker(holes, new AtomicInteger()), List.of(a, b, c));

            assertThat(result.isValid()).isTrue();
            assertThat(result.rake()).isEqualTo(50);
            assertThat(result.pots()).extracting(PotDistribution.PotResult::rake).containsExactly(45, 5);
            assertThat(result.pots().get(0).runAmounts()).containsExactly(428, 427);
            assertThat(result.pots().get(1).runAmounts()).containsExactly(48, 47);
            assertThat(result.paidOut()).isEqualTo(950);
        }

        @Test
        @DisplayName("shares out in whole chips that always add up to the rake")
        void sharesAddUp() {
            Random rnd = new Random(3L);
            for (int i = 0; i < 10_000; i++) {
                int n = 1 + rnd.nextInt(6);
                int[] sizes = new int[n];
                int total = 0;
                for (int k = 0; k < n; k++) {
                    sizes[k] = 1 + rnd.nextInt(5_000);
                    total += sizes[k];
                }
                int rake = rnd.nextInt(Math.min(total, 500) + 1);
                int[] shares = PotDistribution.shareOut(rake, sizes);
                assertThat(java.util.Arrays.stream(shares).sum()).isEqualTo(rake);
                for (int k = 0; k < n; k++) {
                    assertThat(shares[k]).isBetween(0, sizes[k]);
                }
            }
        }

        @Test
        @DisplayName("more than the pots hold is refused, not taken")
        void tooMuch() {
            PotDistribution.Result result = PotDistribution.distribute(List.of(new Pots.Pot(100, List.of(a))), 101,
                    List.of(board(1, "2c 7d 9s Js 3c")), ranker(Map.of(), new AtomicInteger()), List.of(a));
            assertThat(result.isValid()).isFalse();
            assertThat(result.payouts()).isEmpty();
        }
    }

    @Test
    @DisplayName("a hand that cannot be evaluated is reported, and that pot is not split as a guess")
    void evaluationFailureIsReported() {
        // B has no cards to evaluate.
        Map<UUID, String> holes = Map.of(a, "Ac Ad");
        PotDistribution.Result result = PotDistribution.distribute(List.of(new Pots.Pot(500, List.of(a, b))), 0,
                List.of(board(1, "2c 7d 9s Js 3c")), ranker(holes, new AtomicInteger()), List.of(a, b));

        assertThat(result.isValid()).isFalse();
        assertThat(result.problems()).anyMatch(p -> p.contains("cannot be evaluated"));
        assertThat(result.payouts()).isEmpty();
    }

    @Test
    @DisplayName("a short board is reported rather than settled")
    void shortBoard() {
        Map<UUID, String> holes = Map.of(a, "Ac Ad", b, "Kc Kd");
        PotDistribution.Result result = PotDistribution.distribute(List.of(new Pots.Pot(500, List.of(a, b))), 0,
                List.of(board(1, "2c 7d 9s")), ranker(holes, new AtomicInteger()), List.of(a, b));

        assertThat(result.isValid()).isFalse();
        assertThat(result.payouts()).isEmpty();
    }
}
