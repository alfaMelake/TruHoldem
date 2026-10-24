package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.truholdem.model.Card;
import com.truholdem.model.Game;
import com.truholdem.model.GamePhase;
import com.truholdem.model.Player;
import com.truholdem.model.Suit;
import com.truholdem.model.TableStatus;
import com.truholdem.model.Value;

/**
 * A finished hand left on a table that cannot deal again.
 *
 * <p>The board stays up after a hand so the result can be read, and the next deal takes
 * it down. A table with one player left never deals, so without this the last flop stayed
 * on the felt for anyone who came back to it.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("An idle table's last hand")
class IdleTableBoardTest {

    @Mock
    private PokerGameService pokerGameService;

    private TablePresenceService presence;
    private Game table;
    private Player alice;

    @BeforeEach
    void setUp() {
        presence = new TablePresenceService();

        table = new Game();
        table.setId(UUID.randomUUID());
        table.setTableStatus(TableStatus.WAITING);

        alice = new Player("alice", 1000);
        alice.setUserId(UUID.randomUUID());
        alice.addCardToHand(new Card(Suit.HEARTS, Value.ACE));
        table.addPlayer(alice);
        presence.watch("session-alice", table.getId(), "alice");

        table.getCommunityCards().add(new Card(Suit.CLUBS, Value.TWO));
        table.getCommunityCards().add(new Card(Suit.CLUBS, Value.THREE));
        table.getCommunityCards().add(new Card(Suit.CLUBS, Value.FOUR));
        table.setWinnerName("alice");
        table.setPhase(GamePhase.SHOWDOWN);
        table.setFinished(true);
    }

    @Test
    @DisplayName("is cleared once the pause is over and nobody can be dealt in")
    void isClearedWhenTheTableCannotDeal() {
        TableClockService clock = new TableClockService(pokerGameService, presence, 0, 3600);
        when(pokerGameService.listLiveTables()).thenReturn(List.of(table));
        when(pokerGameService.readyPlayerCount(table)).thenReturn(1);

        clock.tick();

        verify(pokerGameService).clearFinishedHand(table.getId());
    }

    @Test
    @DisplayName("stays up for the pause, so the result can be read")
    void staysUpDuringThePause() {
        TableClockService clock = new TableClockService(pokerGameService, presence, 3600, 3600);
        when(pokerGameService.listLiveTables()).thenReturn(List.of(table));
        when(pokerGameService.readyPlayerCount(table)).thenReturn(1);

        clock.tick();

        verify(pokerGameService, never()).clearFinishedHand(table.getId());
    }

    @Test
    @DisplayName("takes the board, the result and the hole cards off the table")
    void clearsBoardResultAndHands() {
        table.clearFinishedHand();

        assertThat(table.getCommunityCards()).isEmpty();
        assertThat(table.isFinished()).isFalse();
        // Clients read SHOWDOWN as a finished hand and keep drawing the board for it.
        assertThat(table.getPhase()).isEqualTo(GamePhase.PRE_FLOP);
        assertThat(table.hasLeftoverHand()).isFalse();
        assertThat(table.getWinnerName()).isNull();
        assertThat(alice.getHand()).isEmpty();
        assertThat(table.getPlayers()).containsExactly(alice);
    }

    @Test
    @DisplayName("is also cleared from a table already stuck in the showdown phase")
    void isClearedFromATableLeftAtShowdown() {
        // What the first version of this cleanup left behind: result gone, phase not.
        table.setFinished(false);
        TableClockService clock = new TableClockService(pokerGameService, presence, 0, 3600);
        when(pokerGameService.listLiveTables()).thenReturn(List.of(table));
        when(pokerGameService.readyPlayerCount(table)).thenReturn(1);

        clock.tick();

        verify(pokerGameService).clearFinishedHand(table.getId());
    }
}
