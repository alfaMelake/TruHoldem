package com.truholdem.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * How the chips in a hand divide into pots, worked out from what each seat has put in.
 *
 * <p>The one place this arithmetic lives. Two views of it:
 * <ul>
 *   <li>{@link #plan} -- the settlement: what goes back to whom, and the pots that are
 *       played for, with exactly who can win each. Every hand is paid from this.</li>
 *   <li>{@link #live} -- the pots as a hand in progress shows them, while seats that are
 *       not all in can still match more.</li>
 * </ul>
 *
 * <h2>House rules for the money in a pot</h2>
 * <ol>
 *   <li><b>A seat wins from each opponent at most what it put in itself.</b> Every pot is a
 *       band of chips between two levels; a seat can win it only if it is still in the hand
 *       and put in at least the band's top level. This is the same for every seat, all in or
 *       not: eligibility comes from contributions, never from whether a seat could still bet.</li>
 *   <li><b>Folding forfeits matched chips.</b> A seat that folds -- or leaves, or is folded out
 *       for absence -- leaves every chip it put in that somebody still in the hand matched; it
 *       can never win any of them back.</li>
 *   <li><b>Chips nobody matched go back.</b> The part of the biggest bet nobody called goes
 *       back to the seat that bet it (an <i>uncalled bet</i>). Chips above everything any seat
 *       still in the hand put in -- a bet from a seat that then left, say -- can be won by
 *       nobody, and go back to whoever put them in (<i>unwinnable chips</i>), folded or not.</li>
 *   <li><b>Dead money is in the main pot.</b> A missed small blind posted dead, a tournament's
 *       big-blind ante: no part of anybody's bet, never a level of its own, never uncalled;
 *       won with the main pot. Only when nobody at all is left in the hand does it go back to
 *       whoever posted it.</li>
 * </ol>
 *
 * <p>Pure functions of the table's state; nothing here changes it.
 */
public final class Pots {

    private Pots() {
    }

    /** A pot: its chips, and the seats that can win it, in seat order. */
    public record Pot(int amount, List<UUID> eligible) {
    }

    /** Why chips go back to the seat that put them in. */
    public enum RefundReason {
        /** The part of the biggest bet that nobody still in the hand called. */
        UNCALLED,
        /** Chips above everything any seat still in the hand put in: nobody can win them. */
        UNWINNABLE
    }

    /**
     * Chips going back to a seat: {@code live} out of its bets, {@code dead} out of dead money
     * it posted (only when nobody is left in the hand to win it).
     */
    public record Refund(Player player, int live, int dead, RefundReason reason) {
        public int amount() {
            return live + dead;
        }
    }

    /**
     * A hand's settlement worked out: what goes back, and the pots that are played for.
     *
     * @param refunds  what goes back to whom, at most one entry per seat and reason
     * @param pots     the main pot first, then each side pot; empty when nothing is played for
     * @param inPot    every chip the seats have in the pot: their bets and their dead money
     */
    public record Plan(List<Refund> refunds, List<Pot> pots, int inPot) {

        public int refunded() {
            return refunds.stream().mapToInt(Refund::amount).sum();
        }

        public int playedFor() {
            return pots.stream().mapToInt(Pot::amount).sum();
        }

        /** Whether every chip in the pot is either going back or being played for -- exactly once. */
        public boolean accountsFor(int pot) {
            return refunded() + playedFor() == pot && inPot == pot;
        }
    }

    /**
     * The settlement of a hand as it now stands (House rules above).
     *
     * <p>Every distinct contribution of every seat, folded or not, is a level. Each band between
     * two levels holds every seat's chips inside it, and can be won by the seats still in the
     * hand that reached the band's top. A band nobody can win goes back to its contributors; a
     * band only one seat put chips into, which only that seat can win, is that seat's uncalled
     * bet and goes back to it. The rest are pots -- adjacent bands with the same seats able to win
     * them merge into one -- and dead money joins the first, the main pot.
     *
     * <p>The plan's pots and refunds add up to everything in the pot by construction; whether
     * that is also what the table's {@code currentPot} holds is for the caller to check
     * ({@link Plan#accountsFor}, {@link #accountingProblems}).
     */
    public static Plan plan(Game game) {
        List<Player> players = game.getPlayers();
        List<Integer> levels = players.stream()
                .map(Player::getTotalBetInRound)
                .filter(c -> c > 0)
                .distinct()
                .sorted()
                .toList();

        Map<Player, int[]> uncalled = new LinkedHashMap<>();
        Map<Player, int[]> unwinnable = new LinkedHashMap<>();
        List<Pot> pots = new ArrayList<>();
        int previous = 0;
        for (int level : levels) {
            List<Player> contributors = new ArrayList<>();
            int amount = 0;
            for (Player p : players) {
                int part = Math.min(p.getTotalBetInRound(), level) - previous;
                if (part > 0) {
                    contributors.add(p);
                    amount += part;
                }
            }
            final int top = level;
            List<Player> eligible = players.stream()
                    .filter(p -> !p.isFolded() && p.getTotalBetInRound() >= top)
                    .toList();

            if (eligible.isEmpty()) {
                // Above everything any seat still in the hand put in: nobody can win it.
                for (Player p : contributors) {
                    unwinnable.computeIfAbsent(p, k -> new int[2])[0] += Math.min(p.getTotalBetInRound(), level) - previous;
                }
            } else if (contributors.size() == 1 && eligible.size() == 1 && contributors.get(0) == eligible.get(0)) {
                // Only the one seat that can win it put anything in: its bet, uncalled.
                uncalled.computeIfAbsent(eligible.get(0), k -> new int[2])[0] += amount;
            } else {
                List<UUID> ids = eligible.stream().map(Player::getId).toList();
                Pot last = pots.isEmpty() ? null : pots.get(pots.size() - 1);
                if (last != null && last.eligible().equals(ids)) {
                    pots.set(pots.size() - 1, new Pot(last.amount() + amount, ids));
                } else {
                    pots.add(new Pot(amount, ids));
                }
            }
            previous = level;
        }

        int dead = players.stream().mapToInt(Player::getDeadInHand).sum();
        List<UUID> stillIn = players.stream().filter(p -> !p.isFolded()).map(Player::getId).toList();
        if (dead > 0) {
            if (!pots.isEmpty()) {
                Pot main = pots.get(0);
                pots.set(0, new Pot(main.amount() + dead, main.eligible()));
            } else if (!stillIn.isEmpty()) {
                // Every bet went back, but the dead money is still played for.
                pots.add(new Pot(dead, stillIn));
            } else {
                // Nobody is left in the hand to win anything: dead money goes back to its owners.
                for (Player p : players) {
                    if (p.getDeadInHand() > 0) {
                        unwinnable.computeIfAbsent(p, k -> new int[2])[1] += p.getDeadInHand();
                    }
                }
            }
        }

        List<Refund> refunds = new ArrayList<>();
        uncalled.forEach((p, parts) -> refunds.add(new Refund(p, parts[0], parts[1], RefundReason.UNCALLED)));
        unwinnable.forEach((p, parts) -> refunds.add(new Refund(p, parts[0], parts[1], RefundReason.UNWINNABLE)));
        int inPot = players.stream().mapToInt(Player::getInPot).sum();
        return new Plan(List.copyOf(refunds), List.copyOf(pots), inPot);
    }

    /** The pots a settlement now would pay: {@link #plan}'s pots, as if its refunds had been made. */
    public static List<Pot> settle(Game game) {
        return plan(game).pots();
    }

    /**
     * What is wrong with the money on the table, if anything: an empty list when the pot is
     * exactly what the seats put into it (during a hand) or empty (between hands), and nobody's
     * stack, bet or contribution is negative. Anything here means chips were created or lost.
     */
    public static List<String> accountingProblems(Game game) {
        List<String> problems = new ArrayList<>();
        int inPot = 0;
        for (Player p : game.getPlayers()) {
            if (p.getChips() < 0) {
                problems.add(p.getName() + " has a negative stack (" + p.getChips() + ")");
            }
            if (p.getPendingTopUp() < 0) {
                problems.add(p.getName() + " has a negative top-up waiting (" + p.getPendingTopUp() + ")");
            }
            if (p.getBetAmount() < 0 || p.getTotalBetInRound() < 0 || p.getDeadInHand() < 0 || p.getRefundedInHand() < 0) {
                problems.add(p.getName() + " has a negative contribution");
            }
            if (p.getBetAmount() > p.getTotalBetInRound()) {
                problems.add(p.getName() + " has more in front of them this street than in the whole hand");
            }
            inPot += p.getInPot();
        }
        boolean handLive = game.isHandInProgress();
        if (game.getCurrentPot() < 0) {
            problems.add("the pot is negative (" + game.getCurrentPot() + ")");
        }
        if (handLive && game.getCurrentPot() != inPot) {
            problems.add("the pot holds " + game.getCurrentPot() + " but the seats put in " + inPot);
        }
        if (!handLive && game.getCurrentPot() != 0) {
            problems.add("no hand is being played but " + game.getCurrentPot() + " chips are in the pot");
        }
        return problems;
    }

    /**
     * The pots as they stand while a hand is being played, for the table to show: a main pot,
     * and a side pot for each level a seat still in the hand is all in at, with the chips above
     * the highest all-in level in the last.
     *
     * <p>A display, not a settlement. A seat that is not all in can still match more, so it is
     * shown as able to win every pot; settlement ({@link #plan}) never assumes that.
     */
    public static List<Pot> live(Game game) {
        List<Player> players = game.getPlayers();
        List<Integer> levels = new ArrayList<>(players.stream()
                .filter(p -> !p.isFolded() && p.isAllIn())
                .map(Player::getTotalBetInRound)
                .distinct()
                .sorted()
                .toList());
        int top = players.stream().mapToInt(Player::getTotalBetInRound).max().orElse(0);
        if (levels.isEmpty() || levels.get(levels.size() - 1) < top) {
            levels.add(top);
        }

        List<Pot> pots = new ArrayList<>();
        int previous = 0;
        for (int level : levels) {
            int amount = 0;
            for (Player p : players) {
                amount += Math.max(0, Math.min(p.getTotalBetInRound(), level) - previous);
            }
            final int ceiling = level;
            List<UUID> eligible = players.stream()
                    .filter(p -> !p.isFolded())
                    .filter(p -> p.getTotalBetInRound() >= ceiling || !p.isAllIn())
                    .map(Player::getId)
                    .toList();
            if (amount > 0) {
                if (eligible.isEmpty() && !pots.isEmpty()) {
                    // Chips above every live seat's total, which settlement gives back; shown
                    // with the pot below until then.
                    Pot last = pots.remove(pots.size() - 1);
                    pots.add(new Pot(last.amount() + amount, last.eligible()));
                } else {
                    pots.add(new Pot(amount, eligible));
                }
            }
            previous = level;
        }

        int dead = players.stream().mapToInt(Player::getDeadInHand).sum();
        if (dead > 0) {
            if (pots.isEmpty()) {
                List<UUID> stillIn = players.stream().filter(p -> !p.isFolded()).map(Player::getId).toList();
                pots.add(new Pot(dead, stillIn));
            } else {
                Pot main = pots.remove(0);
                pots.add(0, new Pot(main.amount() + dead, main.eligible()));
            }
        }
        return pots;
    }
}
