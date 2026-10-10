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
 * Where players sit when the tournament moves them, following the TDA balancing rule
 * (rule 11): the player who would be big blind next is the one who moves, and they take
 * the worst seat at their new table -- the one that will be big blind soonest, but never
 * the small blind.
 *
 * <p>Positions are worked out from seat numbers and the button, the same way the table
 * moves its button: the next hand's button is the first occupied seat after the current
 * one, and the blinds are the occupied seats after that.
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

    /** Index into {@code seats} of the next hand's button. */
    private static int nextButtonIndex(Game game, List<Player> seats) {
        int button = game.getButtonSeatPosition();
        for (int i = 0; i < seats.size(); i++) {
            if (seats.get(i).getSeatPosition() > button) {
                return i;
            }
        }
        return 0;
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
        int button = nextButtonIndex(game, seats);
        // Heads-up the button is the small blind, so the big blind is the other seat.
        int offset = seats.size() == 2 ? 1 : 2;
        return Optional.ofNullable(seats.get((button + offset) % seats.size()).getUserId());
    }

    /**
     * The free seat a player joining this table should take: the one that reaches the big
     * blind soonest without being the next small blind. Falls back to any free seat when
     * the table has too few players for positions to mean anything.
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

        List<Player> seats = liveSeats(game);
        if (seats.size() < 2) {
            return free.get(0);
        }

        int buttonSeat = seats.get(nextButtonIndex(game, seats)).getSeatPosition();
        int best = -1;
        int bestDistance = Integer.MAX_VALUE;
        for (int candidate : free) {
            int distance = distanceFromButton(buttonSeat, candidate, seats, game.getMaxSeats());
            // 1 would make them the next small blind -- never the worst position.
            if (distance >= 2 && distance < bestDistance) {
                bestDistance = distance;
                best = candidate;
            }
        }
        return best >= 0 ? best : free.get(free.size() - 1);
    }

    /**
     * How many seats clockwise from the next button the candidate would be, counting the
     * occupied seats in between plus the candidate itself. 1 is the small blind, 2 the
     * big blind, and so on round to the button.
     */
    private static int distanceFromButton(int buttonSeat, int candidate, List<Player> seats, int maxSeats) {
        int candidateOffset = Math.floorMod(candidate - buttonSeat, maxSeats);
        int between = 0;
        for (Player p : seats) {
            int offset = Math.floorMod(p.getSeatPosition() - buttonSeat, maxSeats);
            if (offset > 0 && offset < candidateOffset) {
                between++;
            }
        }
        return between + 1;
    }
}
