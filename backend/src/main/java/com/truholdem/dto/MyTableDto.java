package com.truholdem.dto;

import java.util.UUID;

import com.truholdem.model.Game;
import com.truholdem.model.Player;
import com.truholdem.model.TableStatus;

/**
 * A table the caller is seated at, as "My Tables" lists it: the table, and the caller's
 * own seat there.
 *
 * <p>Nothing about anybody else's seat is in it beyond how many there are -- no names,
 * no stacks, no cards -- so it is the caller's own business only.
 *
 * @param seatPosition the caller's seat, counted from 0
 * @param chips        the caller's stack there
 * @param away         the caller is sitting out there, or has no chips left in front of them
 * @param yourTurn     a hand is being played there and the caller is the one being asked to act
 */
public record MyTableDto(
        UUID id,
        String name,
        TableStatus status,
        UUID tournamentId,
        int smallBlind,
        int bigBlind,
        int ante,
        int seatedPlayers,
        int maxSeats,
        int seatPosition,
        int chips,
        boolean away,
        boolean yourTurn) {

    /** The table as the given account sees its own place at it; that account must hold a seat there. */
    public static MyTableDto from(Game game, UUID userId) {
        Player seat = game.getPlayers().stream()
                .filter(p -> userId.equals(p.getUserId()) && !p.isLeaving())
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No seat at table " + game.getId()));

        int seated = (int) game.getPlayers().stream().filter(p -> !p.isLeaving()).count();

        Player acting = game.getTableStatus() == TableStatus.RUNNING && !game.isFinished()
                ? game.getCurrentPlayer()
                : null;
        boolean yourTurn = acting != null && acting.getId() != null && acting.getId().equals(seat.getId())
                && !acting.isFolded() && !acting.isAllIn();

        return new MyTableDto(
                game.getId(),
                game.getName(),
                game.getTableStatus(),
                game.getTournamentId(),
                game.getSmallBlind(),
                game.getBigBlind(),
                game.getAnte(),
                seated,
                game.getMaxSeats(),
                seat.getSeatPosition(),
                seat.getChips(),
                seat.isAway() || seat.getChips() <= 0,
                yourTurn);
    }
}
