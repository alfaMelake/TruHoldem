package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.truholdem.model.Game;
import com.truholdem.model.Player;
import com.truholdem.model.TableStatus;
import com.truholdem.repository.GameRepository;

/**
 * Which table Quick Join offers.
 *
 * <p>The player asked to be seated, not to browse: so a table they can actually sit at,
 * as like the one they are looking at as the room has, where they will be dealt in soonest.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Quick Join")
class QuickJoinTest {

    @Mock
    private GameRepository gameRepository;

    private PokerGameService pokerGameService;

    private final UUID me = UUID.randomUUID();
    private final List<Game> lobby = new ArrayList<>();

    @BeforeEach
    void setUp() {
        pokerGameService = new PokerGameService(gameRepository, null, null, null, null, null,
                new TablePresenceService(), 30);
        lenient().when(gameRepository.findLobbyTables(anyCollection())).thenReturn(lobby);
        lenient().when(gameRepository.findById(any(UUID.class))).thenAnswer(invocation -> lobby.stream()
                .filter(table -> table.getId().equals(invocation.getArgument(0)))
                .findFirst());
    }

    private Game table(String name, int smallBlind, int bigBlind, int seated) {
        Game table = new Game();
        table.setId(UUID.randomUUID());
        table.setName(name);
        table.setMaxSeats(6);
        table.setSmallBlind(smallBlind);
        table.setBigBlind(bigBlind);
        table.setTableStatus(TableStatus.WAITING);
        for (int i = 0; i < seated; i++) {
            Player player = new Player(name + "-player-" + i, 1000);
            player.setUserId(UUID.randomUUID());
            player.setSeatPosition(i);
            table.addPlayer(player);
        }
        lobby.add(table);
        return table;
    }

    private Optional<String> quickJoinNear(Game near) {
        return pokerGameService.findQuickJoinTable(me, near == null ? null : near.getId()).map(Game::getName);
    }

    @Test
    @DisplayName("picks a table at the same stakes that already has players")
    void picksATableWithPlayersAtTheSameStakes() {
        Game watching = table("Watching", 10, 20, 0);
        table("Empty", 10, 20, 0);
        table("Busy", 10, 20, 2);
        table("Higher", 20, 40, 3);

        assertThat(quickJoinNear(watching)).contains("Busy");
    }

    @Test
    @DisplayName("takes an empty table at the same stakes before players at other stakes")
    void takesAnEmptyTableAtTheSameStakesFirst() {
        Game watching = table("Low", 10, 20, 0);
        table("Higher", 20, 40, 3);

        assertThat(quickJoinNear(watching)).contains("Low");
    }

    @Test
    @DisplayName("prefers the busier of two tables with players, so the hand comes soonest")
    void prefersTheBusierTable() {
        Game watching = table("Quiet", 10, 20, 1);
        table("Busy", 10, 20, 4);

        assertThat(quickJoinNear(watching)).contains("Busy");
    }

    @Test
    @DisplayName("never offers a full table")
    void neverOffersAFullTable() {
        Game watching = table("Full", 10, 20, 6);
        table("Higher", 20, 40, 1);

        assertThat(quickJoinNear(watching)).contains("Higher");
    }

    @Test
    @DisplayName("never offers a table the player is already at, or still leaving")
    void neverOffersATableThePlayerIsAt() {
        Game seated = table("Seated", 10, 20, 2);
        Player mine = new Player("me", 1000);
        mine.setUserId(me);
        mine.setSeatPosition(4);
        seated.addPlayer(mine);

        Game left = table("Left", 10, 20, 2);
        Player leaving = new Player("me", 1000);
        leaving.setUserId(me);
        leaving.setSeatPosition(4);
        leaving.setLeaving(true);
        left.addPlayer(leaving);

        table("Other", 10, 20, 1);

        assertThat(quickJoinNear(seated)).contains("Other");
    }

    @Test
    @DisplayName("falls back to the nearest stakes when none at the same stakes has a seat")
    void fallsBackToTheNearestStakes() {
        Game watching = table("Full", 20, 40, 6);
        table("Lower", 10, 20, 1);
        table("Much higher", 100, 200, 3);

        assertThat(quickJoinNear(watching)).contains("Lower");
    }

    @Test
    @DisplayName("finds nothing when every table is full or already the player's")
    void findsNothingWhenNoSeatIsFree() {
        table("Full", 10, 20, 6);
        Game mine = table("Mine", 10, 20, 1);
        Player seat = new Player("me", 1000);
        seat.setUserId(me);
        seat.setSeatPosition(3);
        mine.addPlayer(seat);

        assertThat(quickJoinNear(mine)).isEmpty();
    }

    @Test
    @DisplayName("with no table to match, takes any table with players")
    void withNoTableToMatch() {
        table("Empty", 10, 20, 0);
        table("Busy", 20, 40, 2);

        assertThat(quickJoinNear(null)).contains("Busy");
        when(gameRepository.findById(any(UUID.class))).thenReturn(Optional.empty());
        assertThat(pokerGameService.findQuickJoinTable(me, UUID.randomUUID()).map(Game::getName)).contains("Busy");
    }
}
