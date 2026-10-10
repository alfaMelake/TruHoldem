package com.truholdem.service;

import com.truholdem.model.Game;
import com.truholdem.model.PayoutCalculator;
import com.truholdem.model.Player;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Where the tournament puts the players it moves (TDA rule 11), and how it splits a pool.
 */
@DisplayName("Tournament seating and payouts")
class TournamentSeatingTest {

    private static Game tableWithSeats(int maxSeats, int buttonSeat, int... occupied) {
        Game game = new Game();
        game.setMaxSeats(maxSeats);
        game.setButtonSeatPosition(buttonSeat);
        for (int seat : occupied) {
            Player p = new Player("seat" + seat, 1000);
            p.setSeatPosition(seat);
            p.setUserId(UUID.randomUUID());
            game.addPlayer(p);
        }
        game.getPlayers().stream().filter(p -> p.getSeatPosition() == buttonSeat).findFirst()
                .ifPresent(p -> game.setDealerPosition(game.getPlayers().indexOf(p)));
        return game;
    }

    @Test
    @DisplayName("the player who moves is the one who would be big blind next")
    void nextBigBlindMoves() {
        // Button on seat 0: next hand the button is seat 2, small blind 4, big blind 6.
        Game game = tableWithSeats(9, 0, 0, 2, 4, 6, 8);
        UUID bigBlind = game.getPlayers().stream().filter(p -> p.getSeatPosition() == 6)
                .findFirst().orElseThrow().getUserId();

        assertThat(TournamentSeating.nextBigBlind(game)).contains(bigBlind);
    }

    @Test
    @DisplayName("heads-up, the big blind is the seat that is not the button")
    void headsUpBigBlind() {
        Game game = tableWithSeats(6, 1, 1, 3);
        UUID other = game.getPlayers().stream().filter(p -> p.getSeatPosition() == 1)
                .findFirst().orElseThrow().getUserId();
        // The button moves from seat 1 to seat 3, so seat 1 posts the big blind.
        assertThat(TournamentSeating.nextBigBlind(game)).contains(other);
    }

    @Test
    @DisplayName("a moved player takes the seat that is big blind soonest, never the small blind")
    void worstSeat() {
        // Next button seat 2. Seat 3 would be the small blind; seat 5 sits between the
        // small blind (4) and seat 6, so it would be big blind next.
        Game game = tableWithSeats(9, 0, 0, 2, 4, 6, 8);
        assertThat(TournamentSeating.worstFreeSeat(game)).isEqualTo(5);
    }

    @Test
    @DisplayName("a full table has no seat to offer")
    void fullTable() {
        Game game = tableWithSeats(3, 0, 0, 1, 2);
        assertThat(TournamentSeating.worstFreeSeat(game)).isEqualTo(-1);
    }

    @Test
    @DisplayName("every payout pays the whole pool, to fewer places than there are players")
    void payoutsAddUp() {
        for (int entrants = 2; entrants <= 500; entrants++) {
            var payout = PayoutCalculator.percentagesFor(entrants);
            assertThat(payout.stream().mapToInt(Integer::intValue).sum()).as("%d entrants", entrants).isEqualTo(100);
            assertThat(payout).allMatch(p -> p > 0);
            assertThat(payout.size()).isLessThan(Math.max(2, entrants));
            for (int i = 1; i < payout.size(); i++) {
                assertThat(payout.get(i)).isLessThanOrEqualTo(payout.get(i - 1));
            }
        }
    }
}
