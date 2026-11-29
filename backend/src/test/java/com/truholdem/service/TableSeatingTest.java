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
import com.truholdem.model.PlayerAction;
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

    /** The turn limit the service stamps onto each turn's deadline. */
    private static final int TURN_SECONDS = 30;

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
                new TablePresenceService(),
                TURN_SECONDS);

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
    @DisplayName("Buying in")
    class BuyingIn {

        @Test
        @DisplayName("seats a player in the seat they picked, with the stack they chose")
        void seatsInThePickedSeat() {
            Game table = table();

            pokerGameService.takeSeat(table.getId(), "alice", 1600, aliceUser, 4);

            Player alice = table.getPlayers().get(0);
            assertThat(alice.getSeatPosition()).isEqualTo(4);
            assertThat(alice.getChips()).isEqualTo(1600);
        }

        @Test
        @DisplayName("takes the first free seat when none is picked")
        void takesTheFirstFreeSeat() {
            Game table = table();
            pokerGameService.takeSeat(table.getId(), "alice", 1000, aliceUser, 0);

            pokerGameService.takeSeat(table.getId(), "bob", 1000, bobUser, null);

            assertThat(table.getPlayers()).extracting(Player::getSeatPosition).containsExactlyInAnyOrder(0, 1);
        }

        @Test
        @DisplayName("keeps a buy-in between 40 and 100 big blinds")
        void keepsTheBuyInInRange() {
            Game table = table();

            assertThatThrownBy(() -> pokerGameService.takeSeat(table.getId(), "alice", 799, aliceUser, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("between 800 and 2000");
            assertThatThrownBy(() -> pokerGameService.takeSeat(table.getId(), "alice", 2001, aliceUser, null))
                    .isInstanceOf(IllegalArgumentException.class);

            pokerGameService.takeSeat(table.getId(), "alice", 800, aliceUser, null);
            pokerGameService.takeSeat(table.getId(), "bob", 2000, bobUser, null);
            assertThat(table.getPlayers()).hasSize(2);
        }

        @Test
        @DisplayName("refuses a seat that is taken, or that the table does not have")
        void refusesATakenOrMissingSeat() {
            Game table = table();
            pokerGameService.takeSeat(table.getId(), "alice", 1000, aliceUser, 2);

            assertThatThrownBy(() -> pokerGameService.takeSeat(table.getId(), "bob", 1000, bobUser, 2))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("taken");
            assertThatThrownBy(() -> pokerGameService.takeSeat(table.getId(), "bob", 1000, bobUser, 6))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> pokerGameService.takeSeat(table.getId(), "bob", 1000, bobUser, -1))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        @DisplayName("refuses a second seat for a player already seated")
        void refusesASecondSeat() {
            Game table = table();
            pokerGameService.takeSeat(table.getId(), "alice", 1000, aliceUser, 0);

            assertThatThrownBy(() -> pokerGameService.takeSeat(table.getId(), "alice", 1000, aliceUser, 3))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("already seated");
        }

        @Test
        @DisplayName("writes the table row on every seating, so simultaneous ones conflict")
        void touchesTheTableRow() throws InterruptedException {
            Game table = table();
            java.time.Instant before = table.getUpdatedAt();
            Thread.sleep(2);

            pokerGameService.takeSeat(table.getId(), "alice", 1000, aliceUser, 1);

            assertThat(table.getUpdatedAt()).isNotNull().isNotEqualTo(before);
        }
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
            while (table.isHandInProgress()) {
                pokerGameService.playerAct(table.getId(), table.getCurrentPlayer().getId(), PlayerAction.FOLD, 0);
            }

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
    @DisplayName("Rejoining")
    class Rejoining {

        @Test
        @DisplayName("lets a player who left between hands sit down again")
        void letsAPlayerWhoLeftBetweenHandsSitDownAgain() {
            Game table = table();
            Player alice = seat(table, "alice", aliceUser);
            seat(table, "bob", bobUser);

            pokerGameService.leaveTable(table.getId(), alice.getId());
            seat(table, "alice", aliceUser);

            assertThat(table.getPlayers()).extracting(Player::getName)
                    .containsExactlyInAnyOrder("alice", "bob");
        }

        @Test
        @DisplayName("hands back the seat somebody gave up mid-hand rather than refusing them")
        void handsBackTheSeatSomebodyGaveUpMidHandRatherThanRefusingThem() {
            // The seat carol walked away from cannot be deleted while the hand she left
            // is still being played, so it is still sitting there wearing her name. It is
            // hers, and coming back has to give it back rather than turn her away from
            // the table she just left.
            Game table = table();
            seat(table, "alice", aliceUser);
            seat(table, "bob", bobUser);
            Player carol = seat(table, "carol", carolUser);
            pokerGameService.startTableHand(table.getId());

            pokerGameService.leaveTable(table.getId(), carol.getId());
            pokerGameService.joinTable(table.getId(), "carol", 1000, carolUser);

            assertThat(table.getPlayers()).extracting(Player::getName)
                    .containsExactlyInAnyOrder("alice", "bob", "carol");
            assertThat(carol.isLeaving()).isFalse();
            assertThat(carol.getChips()).isEqualTo(1000);
            // Back mid-hand, so dealt in from the next one -- same as any other arrival.
            assertThat(carol.isSittingOut()).isTrue();
            assertThat(pokerGameService.readyPlayerCount(table)).isEqualTo(3);
        }

        @Test
        @DisplayName("releases the seat of a player whose exit ended the hand")
        void releasesTheSeatOfAPlayerWhoseExitEndedTheHand() {
            // Heads-up, alice leaving hands bob the pot there and then. Nothing is
            // holding positions in the player list any more, so her seat goes now --
            // waiting for the next deal would mean waiting forever, since a table down
            // to one player never deals.
            Game table = table();
            Player alice = seat(table, "alice", aliceUser);
            seat(table, "bob", bobUser);
            pokerGameService.startTableHand(table.getId());

            pokerGameService.leaveTable(table.getId(), alice.getId());

            assertThat(table.getPlayers()).extracting(Player::getName).containsExactly("bob");
        }

        @Test
        @DisplayName("still refuses a seat already held under the same name by somebody else")
        void stillRefusesASeatAlreadyHeldUnderTheSameNameBySomebodyElse() {
            Game table = table();
            seat(table, "alice", aliceUser);

            assertThatThrownBy(() -> pokerGameService.joinTable(table.getId(), "alice", 1000, bobUser))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("already at this table");
        }

        @Test
        @DisplayName("still refuses a second seat to somebody already sitting down")
        void stillRefusesASecondSeatToSomebodyAlreadySittingDown() {
            Game table = table();
            seat(table, "alice", aliceUser);

            assertThatThrownBy(() -> pokerGameService.joinTable(table.getId(), "alice2", 1000, aliceUser))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("already seated");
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
