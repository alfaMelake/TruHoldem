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

    /** A table whose last hand had its small blind at {@code lastSmall} and big blind at {@code lastBig}. */
    private static Game tableWithSeats(int maxSeats, int lastSmall, int lastBig, int... occupied) {
        Game game = new Game();
        game.setMaxSeats(maxSeats);
        game.setLastSmallBlindSeat(lastSmall);
        game.setLastBigBlindSeat(lastBig);
        for (int seat : occupied) {
            Player p = new Player("seat" + seat, 1000);
            p.setSeatPosition(seat);
            p.setUserId(UUID.randomUUID());
            game.addPlayer(p);
        }
        return game;
    }

    private static UUID at(Game game, int seat) {
        return game.getPlayers().stream().filter(p -> p.getSeatPosition() == seat).findFirst().orElseThrow().getUserId();
    }

    @Test
    @DisplayName("the player who moves is the one who would be big blind next")
    void nextBigBlindMoves() {
        // Last hand: small blind seat 2, big blind seat 4. The big blind moves on to seat 6.
        Game game = tableWithSeats(9, 2, 4, 0, 2, 4, 6, 8);
        assertThat(TournamentSeating.nextBigBlind(game)).contains(at(game, 6));
    }

    @Test
    @DisplayName("heads-up, the big blind goes to whoever did not post it last hand")
    void headsUpBigBlind() {
        Game game = tableWithSeats(6, 1, 3, 1, 3);
        assertThat(TournamentSeating.nextBigBlind(game)).contains(at(game, 1));
    }

    @Test
    @DisplayName("a moved player takes the seat the big blind reaches first")
    void worstSeat() {
        // Last big blind on seat 4: free seat 5 is the next big blind's seat.
        Game game = tableWithSeats(9, 2, 4, 0, 2, 4, 6, 8);
        assertThat(TournamentSeating.worstFreeSeat(game)).isEqualTo(5);
    }

    @Test
    @DisplayName("a moved player avoids the next small blind's seat while another is free")
    void notTheSmallBlindSeat() {
        // The big blind (seat 1) has gone: seat 1 is next hand's small blind seat, so seat 4 is taken.
        Game game = tableWithSeats(6, 0, 1, 0, 2, 3, 5);
        assertThat(TournamentSeating.worstFreeSeat(game)).isEqualTo(4);
        // With only that seat free, it is given (the newcomer sits that hand out).
        Game full = tableWithSeats(4, 0, 1, 0, 2, 3);
        assertThat(TournamentSeating.worstFreeSeat(full)).isEqualTo(1);
    }

    @Test
    @DisplayName("a full table has no seat to offer")
    void fullTable() {
        Game game = tableWithSeats(3, 0, 1, 0, 1, 2);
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
