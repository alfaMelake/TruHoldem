package com.truholdem.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Who is paid what from a hand's pots: the step after {@link Pots#plan}.
 *
 * <p>Built for any number of boards ("runs"), although a table deals one today:
 * <ol>
 *   <li><b>Rake, once.</b> Whatever the house takes is taken from the whole of the pots, once,
 *       before anything is split -- shared out over the pots in proportion to their size, the
 *       chips that do not divide evenly going to the earliest pots. Never per run.</li>
 *   <li><b>Each pot into runs.</b> What is left of a pot is divided evenly between the runs;
 *       a chip that does not divide goes to the first run, then the second, and so on.</li>
 *   <li><b>Each run on its own board.</b> A pot only one seat can win is that seat's on every
 *       run, without looking at a card. Otherwise each run's share goes to the best hand
 *       among the pot's seats on that run's board, split evenly between tied hands; a chip
 *       that does not divide goes one each to the winners nearest the button's left (TDA 20).</li>
 * </ol>
 *
 * <p>Pure: nothing here changes the table. Anything that cannot be decided -- a hand that
 * cannot be evaluated, sums that do not add up -- is reported in {@link Result#problems}, and
 * nothing that depends on it is guessed at. The caller must not pay out a result with problems.
 */
public final class PotDistribution {

    private PotDistribution() {
    }

    /** A board the pots are played on: run 1, run 2, ... */
    public record Board(int run, List<Card> cards) {
    }

    /**
     * One seat's share of one pot on one run, and the hand that took it (null when no cards were
     * needed). Always at least one chip: a tied seat whose part of a share rounds to nothing --
     * a 1-chip share between two, say -- has no payout, and so has won nothing.
     */
    public record Payout(int run, int pot, UUID playerId, int amount, String handDescription) {
    }

    /**
     * One pot as it was played: its chips, the rake taken from them, what each run was worth,
     * who could win it, and whether cards had to decide it.
     */
    public record PotResult(int pot, int amount, int rake, List<Integer> runAmounts, List<UUID> eligible,
                            boolean contested) {
    }

    /**
     * The whole distribution. Pay it out only when {@link #problems} is empty.
     *
     * @param hands every hand that had to be looked at, by run then seat: its name ("Two Pair,
     *              Kings and Fives"). Seats that only took pots nobody else could win are not in it.
     */
    public record Result(List<PotResult> pots, List<Payout> payouts, int rake, List<String> problems,
                         Map<Integer, Map<UUID, String>> hands) {

        public boolean isValid() {
            return problems.isEmpty();
        }

        /** What each seat takes in all, over every pot and run, in the order they were paid. */
        public Map<UUID, Integer> wonBy() {
            Map<UUID, Integer> won = new LinkedHashMap<>();
            payouts.forEach(p -> won.merge(p.playerId(), p.amount(), Integer::sum));
            return won;
        }

        /** The seats that won a share of a pot cards decided -- the hands a showdown shows. */
        public Set<UUID> contestedWinners() {
            Set<Integer> contested = new LinkedHashSet<>();
            pots.stream().filter(PotResult::contested).forEach(p -> contested.add(p.pot()));
            Set<UUID> winners = new LinkedHashSet<>();
            payouts.stream()
                    .filter(p -> contested.contains(p.pot()) && p.amount() > 0)
                    .forEach(p -> winners.add(p.playerId()));
            return winners;
        }

        /** Every chip paid to a seat, over every pot and run (the rake is not paid to anybody). */
        public int paidOut() {
            return payouts.stream().mapToInt(Payout::amount).sum();
        }
    }

    /** Ranks a seat's hand on a board; null when it cannot be ranked (no cards, short board). */
    @FunctionalInterface
    public interface Ranker {
        HandRanking rank(UUID playerId, List<Card> board);
    }

    /**
     * Distributes the pots.
     *
     * @param pots        the pots from {@link Pots#plan}, main pot first
     * @param rake        what the house takes from this hand, in all; 0 for none
     * @param boards      the board of each run, run 1 first; one board for an ordinary hand
     * @param ranker      ranks a seat's hand on a board
     * @param buttonOrder every seat, in the order odd chips go round: the first seat left of
     *                    the button first
     */
    public static Result distribute(List<Pots.Pot> pots, int rake, List<Board> boards, Ranker ranker,
                                    List<UUID> buttonOrder) {
        List<String> problems = new ArrayList<>();
        if (boards.isEmpty()) {
            problems.add("no board to play the pots on");
            return new Result(List.of(), List.of(), 0, problems, Map.of());
        }
        int total = pots.stream().mapToInt(Pots.Pot::amount).sum();
        if (rake < 0 || rake > total) {
            problems.add("rake of " + rake + " from pots of " + total);
            return new Result(List.of(), List.of(), 0, problems, Map.of());
        }

        int[] rakes = shareOut(rake, pots.stream().mapToInt(Pots.Pot::amount).toArray());
        Map<UUID, Integer> seatOrder = new HashMap<>();
        for (int i = 0; i < buttonOrder.size(); i++) {
            seatOrder.put(buttonOrder.get(i), i);
        }

        List<PotResult> results = new ArrayList<>();
        List<Payout> payouts = new ArrayList<>();
        Map<Integer, Map<UUID, String>> hands = new LinkedHashMap<>();
        for (int i = 0; i < pots.size(); i++) {
            Pots.Pot pot = pots.get(i);
            int net = pot.amount() - rakes[i];
            List<Integer> runAmounts = new ArrayList<>();
            for (int r = 0; r < boards.size(); r++) {
                runAmounts.add(net / boards.size() + (r < net % boards.size() ? 1 : 0));
            }
            boolean contested = pot.eligible().size() >= 2;
            results.add(new PotResult(i, pot.amount(), rakes[i], List.copyOf(runAmounts), pot.eligible(), contested));
            if (pot.eligible().isEmpty()) {
                problems.add("pot " + (i + 1) + " of " + pot.amount() + " has nobody to win it");
                continue;
            }

            for (int r = 0; r < boards.size(); r++) {
                Board board = boards.get(r);
                int share = runAmounts.get(r);
                List<UUID> winners;
                Map<UUID, HandRanking> ranked = new HashMap<>();
                if (!contested) {
                    winners = pot.eligible();
                } else {
                    boolean failed = false;
                    for (UUID seat : pot.eligible()) {
                        HandRanking ranking = ranker.rank(seat, board.cards());
                        if (ranking == null) {
                            problems.add("pot " + (i + 1) + ", run " + board.run() + ": the hand of " + seat
                                    + " cannot be evaluated on a board of " + board.cards().size() + " cards");
                            failed = true;
                        } else {
                            ranked.put(seat, ranking);
                            hands.computeIfAbsent(board.run(), k -> new LinkedHashMap<>())
                                    .putIfAbsent(seat, ranking.getDescription());
                        }
                    }
                    if (failed) {
                        continue;
                    }
                    HandRanking best = Collections.max(ranked.values());
                    winners = pot.eligible().stream().filter(s -> ranked.get(s).compareTo(best) == 0).toList();
                }
                List<UUID> ordered = new ArrayList<>(winners);
                ordered.sort(Comparator.comparingInt(s -> seatOrder.getOrDefault(s, Integer.MAX_VALUE)));
                int each = share / ordered.size();
                int odd = share % ordered.size();
                int paid = 0;
                for (int w = 0; w < ordered.size(); w++) {
                    UUID seat = ordered.get(w);
                    int amount = each + (w < odd ? 1 : 0);
                    // A tied seat a share too small to reach it is paid nothing: it has not won
                    // anything, and is not recorded as a winner of this share.
                    if (amount == 0) {
                        continue;
                    }
                    HandRanking ranking = ranked.get(seat);
                    payouts.add(new Payout(board.run(), i, seat, amount, ranking == null ? null : ranking.getDescription()));
                    paid += amount;
                }
                if (paid != share) {
                    problems.add("pot " + (i + 1) + ", run " + board.run() + ": paid " + paid + " of " + share);
                }
            }
            int runs = runAmounts.stream().mapToInt(Integer::intValue).sum();
            if (runs + rakes[i] != pot.amount()) {
                problems.add("pot " + (i + 1) + ": runs of " + runs + " and rake of " + rakes[i]
                        + " do not make " + pot.amount());
            }
        }
        return new Result(List.copyOf(results), List.copyOf(payouts), rake, List.copyOf(problems), hands);
    }

    /**
     * Shares {@code amount} out over parts in proportion to their sizes, in whole chips: each
     * part its share rounded down, then the chips left over one each to the parts with the
     * largest remainders, the earliest first on a tie. Adds up to {@code amount} exactly.
     */
    static int[] shareOut(int amount, int[] sizes) {
        int[] shares = new int[sizes.length];
        long total = 0;
        for (int size : sizes) {
            total += size;
        }
        if (amount == 0 || total == 0) {
            return shares;
        }
        long[] remainders = new long[sizes.length];
        int given = 0;
        for (int i = 0; i < sizes.length; i++) {
            long exact = (long) amount * sizes[i];
            shares[i] = (int) (exact / total);
            remainders[i] = exact % total;
            given += shares[i];
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < sizes.length; i++) {
            order.add(i);
        }
        order.sort(Comparator.comparingLong((Integer i) -> -remainders[i]).thenComparingInt(i -> i));
        for (int k = 0; given < amount; k++) {
            shares[order.get(k % order.size())]++;
            given++;
        }
        return shares;
    }
}
