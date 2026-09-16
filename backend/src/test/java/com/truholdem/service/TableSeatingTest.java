package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.truholdem.model.Game;
import com.truholdem.model.Player;
import com.truholdem.model.TableStatus;
import com.truholdem.repository.GameRepository;

/**
 * Who is at a table, and what that means for whether it deals.
 *
 * <p>Two rules, and they are the same rule seen from either end: a table deals when two or
 * more people are there to play, and it stops when they are not. What makes that hard is
 * that "there" is not the same as "has a row in the players table" -- somebody who pressed
 * Leave, whose browser went away, or who busted out is still seated as far as the database
 * is concerned, and counting them is what leaves one real player playing hand after hand
 * against nobody.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Table seating")
class TableSeatingTest {

    @Mock
    private GameRepository gameRepository;

    @Mock
    private HandEvaluator handEvaluator;

    @Mock
    private HandHistoryService handHistoryService;

    @Mock
    private PlayerStatisticsService playerStatisticsService;

    @Mock
    private GameNotificationService notificationService;

    @Mock
    private GameMetricsService metricsService;

    private PokerGameService pokerGameService;

    private final UUID aliceUser = UUID.randomUUID();
    private final UUID bobUser = UUID.randomUUID();
    private final UUID carolUser = UUID.randomUUID();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        lenient().when(metricsService.timeGameCreation(any(Supplier.class)))
                .thenAnswer(invocation -> ((Supplier<?>) invocation.getArgument(0)).get());
        lenient().when(metricsService.timeActionProcessing(any(Supplier.class)))
                .thenAnswer(invocation -> ((Supplier<?>) invocation.getArgument(0)).get());

        pokerGameService = new PokerGameService(
                gameRepository,
                handEvaluator,
                handHistoryService,
                playerStatisticsService,
                notificationService,
                metricsService,
                new TablePresenceService());

        when(gameRepository.save(any(Game.class))).thenAnswer(invocation -> {
            Game game = invocation.getArgument(0);
            if (game.getId() == null) {
                game.setId(UUID.randomUUID());
            }
            return game;
        });
    }

    /** An empty table the repository will hand back by id. */
    private Game table() {
        Game table = pokerGameService.createTable("Seating Table", 6, 10, 20);
        lenient().when(gameRepository.findById(table.getId())).thenReturn(Optional.of(table));
        return table;
    }

    private Player seat(Game table, String name, UUID userId) {
        pokerGameService.joinTable(table.getId(), name, 1000, userId);
        return table.getPlayers().stream()
                .filter(p -> p.getName().equals(name))
                .findFirst()
                .orElseThrow();
    }

    @Nested
    @DisplayName("Dealing")
    class Dealing {

        @Test
        @DisplayName("refuses to deal to a lone player")
        void refusesToDealToALonePlayer() {
            Game table = table();
            seat(table, "alice", aliceUser);

            assertThatThrownBy(() -> pokerGameService.startTableHand(table.getId()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("At least 2 players");

            assertThat(table.getTableStatus()).isEqualTo(TableStatus.WAITING);
        }

        @Test
        @DisplayName("deals once a second player sits down")
        void dealsOnceASecondPlayerSitsDown() {
            Game table = table();
            seat(table, "alice", aliceUser);
            seat(table, "bob", bobUser);

            Game dealt = pokerGameService.startTableHand(table.getId());

            assertThat(dealt.getTableStatus()).isEqualTo(TableStatus.RUNNING);
            assertThat(pokerGameService.readyPlayerCount(dealt)).isEqualTo(2);
        }

        @Test
        @DisplayName("counts somebody waiting for the next hand as a player")
        void countsSomebodyWaitingForTheNextHandAsAPlayer() {
            // Sitting down mid-hand means watching the rest of it from your seat. You are
            // at the table and able to play, which is what the two-player rule is about.
            Game table = table();
            seat(table, "alice", aliceUser);
            seat(table, "bob", bobUser);
            pokerGameService.startTableHand(table.getId());

            Player carol = seat(table, "carol", carolUser);

            assertThat(carol.isSittingOut()).isTrue();
            assertThat(pokerGameService.readyPlayerCount(table)).isEqualTo(3);
        }
    }

    @Nested
    @DisplayName("Leaving")
    class Leaving {

        @Test
        @DisplayName("frees the seat straight away between hands")
        void freesTheSeatStraightAwayBetweenHands() {
            Game table = table();
            Player alice = seat(table, "alice", aliceUser);
            seat(table, "bob", bobUser);

            Game after = pokerGameService.leaveTable(table.getId(), alice.getId());

            assertThat(after.getPlayers()).extracting(Player::getName).containsExactly("bob");
        }

        @Test
        @DisplayName("stops a lone survivor from being dealt another hand")
        void stopsALoneSurvivorFromBeingDealtAnotherHand() {
            Game table = table();
            Player alice = seat(table, "alice", aliceUser);
            seat(table, "bob", bobUser);

            pokerGameService.leaveTable(table.getId(), alice.getId());

            assertThat(pokerGameService.readyPlayerCount(table)).isEqualTo(1);
            assertThatThrownBy(() -> pokerGameService.startTableHand(table.getId()))
                    .isInstanceOf(IllegalStateException.class);
        }

        @Test
        @DisplayName("folds a player out of the hand they walked away from")
        void foldsAPlayerOutOfTheHandTheyWalkedAwayFrom() {
            // The seat itself cannot go yet: the running hand is holding positions in the
            // player list, and deleting an element re-points them at somebody else.
            Game table = table();
            seat(table, "alice", aliceUser);
            seat(table, "bob", bobUser);
            Player carol = seat(table, "carol", carolUser);
            pokerGameService.startTableHand(table.getId());

            pokerGameService.leaveTable(table.getId(), carol.getId());

            assertThat(table.getPlayers()).contains(carol);
            assertThat(carol.isFolded()).isTrue();
            assertThat(carol.isLeaving()).isTrue();
            assertThat(pokerGameService.readyPlayerCount(table)).isEqualTo(2);
        }

        @Test
        @DisplayName("hands the pot to the last player standing when everyone else leaves")
        void handsThePotToTheLastPlayerStandingWhenEveryoneElseLeaves() {
            Game table = table();
            Player alice = seat(table, "alice", aliceUser);
            seat(table, "bob", bobUser);
            pokerGameService.startTableHand(table.getId());

            pokerGameService.leaveTable(table.getId(), alice.getId());

            assertThat(table.isFinished()).isTrue();
            assertThat(table.getWinnerName()).isEqualTo("bob");
            assertThat(table.getWinningAmount()).isPositive();
            // Back to WAITING, or nothing could ever be dealt here again.
            assertThat(table.getTableStatus()).isEqualTo(TableStatus.WAITING);
        }

        @Test
        @DisplayName("clears a departed seat away before the next hand is dealt")
        void clearsADepartedSeatAwayBeforeTheNextHandIsDealt() {
            Game table = table();
            seat(table, "alice", aliceUser);
            seat(table, "bob", bobUser);
            Player carol = seat(table, "carol", carolUser);
            pokerGameService.startTableHand(table.getId());

            pokerGameService.leaveTable(table.getId(), carol.getId());
            // The hand is still live between alice and bob; end it so the table is free.
            table.setFinished(true);
            table.setTableStatus(TableStatus.WAITING);

            Game next = pokerGameService.startTableHand(table.getId());

            assertThat(next.getPlayers()).extracting(Player::getName)
                    .containsExactlyInAnyOrder("alice", "bob");
        }

        @Test
        @DisplayName("does not leave a table stuck running when everybody walks out")
        void doesNotLeaveATableStuckRunningWhenEverybodyWalksOut() {
            // Nobody is owed the pot and nobody is left to act. The hand still has to be
            // closed out: a table left RUNNING can never deal again or be sat at.
            Game table = table();
            Player alice = seat(table, "alice", aliceUser);
            Player bob = seat(table, "bob", bobUser);
            pokerGameService.startTableHand(table.getId());

            pokerGameService.leaveTable(table.getId(), alice.getId());
            pokerGameService.leaveTable(table.getId(), bob.getId());

            assertThat(table.getTableStatus()).isEqualTo(TableStatus.WAITING);
            assertThat(table.isFinished()).isTrue();
        }
    }

    @Nested
    @DisplayName("Busted stacks")
    class BustedStacks {

        @Test
        @DisplayName("are not players the table can deal to")
        void areNotPlayersTheTableCanDealTo() {
            Game table = table();
            Player alice = seat(table, "alice", aliceUser);
            seat(table, "bob", bobUser);

            alice.setChips(0);

            assertThat(pokerGameService.readyPlayerCount(table)).isEqualTo(1);
        }
    }
}
