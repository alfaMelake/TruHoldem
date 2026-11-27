package com.truholdem.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * How the chips in a hand divide into pots, worked out from what each seat has put in.
 *
 * <p>The one place this arithmetic lives: the settlement of every hand, contested or not,
 * and the pots the table shows while a hand is being played both come from here, so what a
 * player is shown is what they are paid.
 *
 * <p>Pure functions of the table's state; nothing here changes it.
 */
public final class Pots {

    private Pots() {
    }

    /** A pot: its chips, and the seats that can win it. */
    public record Pot(int amount, List<UUID> eligible) {
    }

    /**
     * Chips nobody can win, to be given back to whoever put them in. Two cases, and only two:
     *
     * <ol>
     *   <li><b>An uncalled bet.</b> The seat still in the hand that put in the most, by more
     *       than anybody else at the table, gets the difference back: nobody called it.</li>
     *   <li><b>Chips above every all-in, with nobody left to win them.</b> When every seat still
     *       in the hand is all in, chips that folded seats put in above the highest of those
     *       all-ins can be won by nobody -- an all-in player wins at most what they matched
     *       from each opponent -- so they go back to the seats that put them in. This is the
     *       bet of a player who then left, or was dropped, with nobody calling it.</li>
     * </ol>
     *
     * <p>Otherwise a folded seat's chips stay in the pot, whether or not anybody matched them:
     * folding forfeits them. A big blind who walks away loses the blind to whoever is left.
     *
     * @return the amount to give back to each seat, only seats with something to come back
     */
    public static Map<Player, Integer> unmatched(Game game) {
        Map<Player, Integer> back = new LinkedHashMap<>();
        List<Player> players = game.getPlayers();
        List<Player> live = players.stream().filter(p -> !p.isFolded()).toList();
        if (live.isEmpty()) {
            return back;
        }

        // 1. The uncalled part of the biggest bet, when it belongs to a seat still in.
        Player top = null;
        int topAmount = -1;
        int second = 0;
        for (Player p : players) {
            int c = p.getTotalBetInRound();
            if (c > topAmount) {
                second = Math.max(second, topAmount);
                top = p;
                topAmount = c;
            } else {
                second = Math.max(second, c);
            }
        }
        if (top != null && !top.isFolded() && topAmount > second) {
            back.put(top, topAmount - second);
        }

        // 2. Chips above every all-in, when everybody still in is all in.
        if (live.stream().allMatch(Player::isAllIn)) {
            int highest = live.stream().mapToInt(p -> p.getTotalBetInRound() - back.getOrDefault(p, 0)).max().orElse(0);
            for (Player p : players) {
                int over = p.getTotalBetInRound() - back.getOrDefault(p, 0) - highest;
                if (p.isFolded() && over > 0) {
                    back.merge(p, over, Integer::sum);
                }
            }
        }
        return back;
    }

    /**
     * The pots: a main pot, and a side pot for each level a seat still in the hand is all in
     * at, with the chips above the highest all-in level in the last.
     *
     * <p>Every seat's chips go into each pot up to its level -- a seat that folded after
     * putting chips in leaves them there -- but only seats still in the hand can win: a seat
     * that is all in, the pots up to its own total; a seat that is not, every pot, since it
     * matched (or, mid-hand, can still match) all of them. Money that is nobody's bet (antes,
     * dead blinds) goes into the main pot. The pots always add up to the whole pot.
     *
     * <p>The same pots are shown while a hand is played and paid when it is settled; settlement
     * first gives back what {@link #unmatched} says nobody can win, so every pot it pays has
     * somebody eligible for it.
     */
    public static List<Pot> settle(Game game) {
        return live(game);
    }

    /** The pots as they stand while a hand is being played. See {@link #settle}. */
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
        return build(game, levels, true);
    }

    private static List<Pot> build(Game game, List<Integer> levels, boolean live) {
        List<Player> players = game.getPlayers();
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
                    .filter(p -> p.getTotalBetInRound() >= ceiling || (live && !p.isAllIn()))
                    .map(Player::getId)
                    .toList();
            if (amount > 0) {
                if (eligible.isEmpty() && !pots.isEmpty()) {
                    // Only reachable in the live view, from chips above every live seat's total
                    // that settlement would give back; shown with the pot below.
                    Pot last = pots.remove(pots.size() - 1);
                    pots.add(new Pot(last.amount() + amount, last.eligible()));
                } else {
                    pots.add(new Pot(amount, eligible));
                }
            }
            previous = level;
        }

        int inPots = pots.stream().mapToInt(Pot::amount).sum();
        int dead = Math.max(0, game.getCurrentPot() - inPots);
        if (pots.isEmpty()) {
            if (game.getCurrentPot() > 0) {
                List<UUID> stillIn = players.stream().filter(p -> !p.isFolded()).map(Player::getId).toList();
                pots.add(new Pot(game.getCurrentPot(), stillIn));
            }
        } else if (dead > 0) {
            Pot main = pots.remove(0);
            pots.add(0, new Pot(main.amount() + dead, main.eligible()));
        }
        return pots;
    }
}
