package com.truholdem.service;

import com.truholdem.model.Game;
import com.truholdem.model.Player;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Where players sit when the tournament moves them, under the dead-button rules a
 * tournament table plays by (see {@code PokerGameService}): the big blind moves on every
 * hand to the next player after last hand's big blind; the small blind is posted from last
 * hand's big blind's seat; the button is last hand's small blind's seat.
 *
 * <p>Balancing follows the TDA: the player who would be big blind next is the one who moves,
 * and they take the worst seat at their new table -- the free seat the big blind reaches
 * first -- never the small blind's or the button's seat when another is free. A newcomer who
 * has to take one of those seats sits that one hand out.
 */
final class TournamentSeating {

    private TournamentSeating() {
    }

    /** Occupied seats with chips, in seat order. */
    private static List<Player> liveSeats(Game game) {
        return game.getPlayers().stream()
                .filter(p -> p.getChips() > 0 && !p.isLeaving())
                .sorted(Comparator.comparingInt(Player::getSeatPosition))
                .toList();
    }

    private static Player nextAfterSeat(List<Player> players, int seat) {
        return players.stream().filter(p -> p.getSeatPosition() > seat).findFirst().orElse(players.get(0));
    }

    /** The account of the player who would post the big blind on the next hand. */
    static Optional<UUID> nextBigBlind(Game game) {
        List<Player> seats = liveSeats(game);
        if (seats.isEmpty()) {
            return Optional.empty();
        }
        if (seats.size() == 1) {
            return Optional.ofNullable(seats.get(0).getUserId());
        }
        int lastBig = game.getLastBigBlindSeat();
        if (lastBig < 0) {
            // No hand dealt yet: the first button is drawn, so nobody is due the blind yet.
            return Optional.ofNullable(seats.get(seats.size() - 1).getUserId());
        }
        if (seats.size() == 2) {
            // Heads-up the big blind goes to whoever did not post it last hand.
            Player lastBigPlayer = seats.stream().filter(p -> p.getSeatPosition() == lastBig).findFirst().orElse(null);
            Player next = lastBigPlayer != null
                    ? seats.stream().filter(p -> p != lastBigPlayer).findFirst().orElseThrow()
                    : nextAfterSeat(seats, lastBig);
            return Optional.ofNullable(next.getUserId());
        }
        return Optional.ofNullable(nextAfterSeat(seats, lastBig).getUserId());
    }

    /**
     * The free seat a player joining this table should take: the one the big blind reaches
     * soonest, avoiding the next hand's small blind and button seats while another is free.
     * At a table that has not dealt yet, the lowest free seat (the first button is drawn).
     *
     * @return the seat number, or -1 if the table has no free seat
     */
    static int worstFreeSeat(Game game) {
        Set<Integer> taken = new HashSet<>();
        game.getPlayers().forEach(p -> taken.add(p.getSeatPosition()));
        List<Integer> free = new java.util.ArrayList<>();
        for (int seat = 0; seat < game.getMaxSeats(); seat++) {
            if (!taken.contains(seat)) {
                free.add(seat);
            }
        }
        if (free.isEmpty()) {
            return -1;
        }
        int lastBig = game.getLastBigBlindSeat();
        if (lastBig < 0) {
            return free.get(0);
        }
        int max = game.getMaxSeats();
        int smallBlindSeat = lastBig;
        int buttonSeat = game.getLastSmallBlindSeat() >= 0 ? game.getLastSmallBlindSeat() : game.getButtonSeatPosition();
        // In the order the big blind reaches them: the seats after last hand's big blind.
        List<Integer> inBlindOrder = free.stream()
                .sorted(Comparator.comparingInt(seat -> {
                    int offset = Math.floorMod(seat - lastBig, max);
                    return offset == 0 ? max : offset;
                }))
                .toList();
        return inBlindOrder.stream()
                .filter(seat -> seat != smallBlindSeat && seat != buttonSeat)
                .findFirst()
                .orElse(inBlindOrder.get(0));
    }
}
