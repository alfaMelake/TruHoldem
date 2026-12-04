package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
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

import com.truholdem.dto.GameViewDto;
import com.truholdem.dto.PlayerViewDto;
import com.truholdem.model.Card;
import com.truholdem.model.Game;
import com.truholdem.model.GamePhase;
import com.truholdem.model.Player;
import com.truholdem.model.PlayerAction;
import com.truholdem.model.Suit;
import com.truholdem.model.User;
import com.truholdem.model.Value;
import com.truholdem.repository.GameRepository;
import com.truholdem.repository.UserRepository;

/**
 * What a seated player can do at a cash table besides act on their turn, and the all-in
 * runout: sitting out, refilling a busted stack, showing cards after the hand, the rabbit
 * hunt, and cards going face up when nobody is left to bet.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Table extras")
class TableExtrasTest {

    @Mock
    private GameRepository gameRepository;

    @Mock
    private HandHistoryService handHistoryService;

    @Mock
    private PlayerStatisticsService playerStatisticsService;

    @Mock
    private GameNotificationService notificationService;

    @Mock
    private GameMetricsService metricsService;

    @Mock
    private UserRepository userRepository;

    private final UUID aliceUser = UUID.randomUUID();
    private final UUID bobUser = UUID.randomUUID();
    private final UUID carolUser = UUID.randomUUID();

    /** Deals runouts at once, as the unit tests elsewhere expect. */
    private PokerGameService instant;

    /** Paces runouts a street at a time, as the live server does. */
    private PokerGameService paced;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        lenient().when(metricsService.timeActionProcessing(any(Supplier.class)))
                .thenAnswer(invocation -> ((Supplier<?>) invocation.getArgument(0)).get());
        lenient().when(gameRepository.save(any(Game.class))).thenAnswer(invocation -> {
            Game game = invocation.getArgument(0);
            if (game.getId() == null) {
                game.setId(UUID.randomUUID());
            }
            return game;
        });
        lenient().when(userRepository.findById(any(UUID.class))).thenReturn(Optional.empty());

        instant = new PokerGameService(gameRepository, new HandEvaluator(), handHistoryService,
                playerStatisticsService, notificationService, metricsService, new TablePresenceService(), 30);
        paced = new PokerGameService(gameRepository, new HandEvaluator(), handHistoryService,
                playerStatisticsService, notificationService, metricsService, new TablePresenceService(), 30,
                60_000, 300, userRepository, new PlayRecorder());
    }

    private Game table(PokerGameService service) {
        Game table = service.createTable("Extras Table", 6, 10, 20);
        lenient().when(gameRepository.findById(table.getId())).thenReturn(Optional.of(table));
        return table;
    }

    private Player seat(PokerGameService service, Game table, String name, UUID userId) {
        service.joinTable(table.getId(), name, 1000, userId);
        return table.getPlayers().stream().filter(p -> p.getName().equals(name)).findFirst().orElseThrow();
    }

    private static Card card(Value value, Suit suit) {
        return new Card(suit, value);
    }

    /**
     * Gives alice pocket aces, bob seven-deuce, and stacks the deck with a board that helps
     * neither, so the result of a showdown is known in advance.
     */
    private void rig(Game table, Player alice, Player bob) {
        alice.setHand(new ArrayList<>(List.of(card(Value.ACE, Suit.SPADES), card(Value.ACE, Suit.HEARTS))));
        bob.setHand(new ArrayList<>(List.of(card(Value.SEVEN, Suit.CLUBS), card(Value.TWO, Suit.DIAMONDS))));
        table.setDeck(new ArrayList<>(List.of(
                card(Value.JACK, Suit.CLUBS),
                card(Value.KING, Suit.CLUBS), card(Value.QUEEN, Suit.DIAMONDS), card(Value.NINE, Suit.HEARTS),
                card(Value.EIGHT, Suit.SPADES),
                card(Value.FOUR, Suit.CLUBS),
                card(Value.FIVE, Suit.SPADES),
                card(Value.THREE, Suit.DIAMONDS))));
    }

    /** The player on the clock shoves and the other calls. */
    private void allInAndCall(PokerGameService service, Game table) {
        Player first = table.getCurrentPlayer();
        service.playerAct(table.getId(), first.getId(), PlayerAction.ALL_IN, 0);
        Player second = table.getCurrentPlayer();
        service.playerAct(table.getId(), second.getId(), PlayerAction.CALL, 0);
    }

    private static PlayerViewDto broadcastSeat(Game table, Player player) {
        return GameViewDto.forBroadcast(table).players().stream()
                .filter(p -> p.id().equals(player.getId()))
                .findFirst()
                .orElseThrow();
    }

    /** A seat as its own player sees it. */
    private static PlayerViewDto ownSeat(Game table, Player player, UUID userId) {
        return GameViewDto.forViewer(table, userId).players().stream()
                .filter(p -> p.id().equals(player.getId()))
                .findFirst()
                .orElseThrow();
    }

    @Nested
    @DisplayName("All-in runout")
    class Runout {

        @Test
        @DisplayName("turns the hands face up before the flop and holds the board back")
        void turnsTheHandsFaceUpBeforeTheFlop() {
            Game table = table(paced);
            Player alice = seat(paced, table, "alice", aliceUser);
            Player bob = seat(paced, table, "bob", bobUser);
            paced.startTableHand(table.getId());
            rig(table, alice, bob);

            allInAndCall(paced, table);

            assertThat(table.isCardsExposed()).isTrue();
            assertThat(table.getRunoutNextAt()).isNotNull();
            assertThat(table.getCommunityCards()).isEmpty();
            assertThat(table.getCurrentPlayer()).isNull();

            // Everybody watching the table sees both hands, not just their own.
            assertThat(broadcastSeat(table, alice).hand()).hasSize(2);
            assertThat(broadcastSeat(table, bob).hand()).hasSize(2);
            assertThat(broadcastSeat(table, bob).revealed()).isTrue();
            assertThat(GameViewDto.forBroadcast(table).runningOut()).isTrue();
        }

        @Test
        @DisplayName("deals one street per step, then settles the hand")
        void dealsOneStreetPerStep() {
            Game table = table(paced);
            Player alice = seat(paced, table, "alice", aliceUser);
            Player bob = seat(paced, table, "bob", bobUser);
            paced.startTableHand(table.getId());
            rig(table, alice, bob);
            allInAndCall(paced, table);

            // Not before the pause is over.
            paced.advanceRunout(table.getId());
            assertThat(table.getCommunityCards()).isEmpty();

            int[] boardAfterEachStep = {3, 4, 5};
            for (int expected : boardAfterEachStep) {
                table.setRunoutNextAt(Instant.now().minusMillis(1));
                paced.advanceRunout(table.getId());
                assertThat(table.getCommunityCards()).hasSize(expected);
                assertThat(table.isFinished()).isFalse();
            }

            table.setRunoutNextAt(Instant.now().minusMillis(1));
            paced.advanceRunout(table.getId());

            assertThat(table.getPhase()).isEqualTo(GamePhase.SHOWDOWN);
            assertThat(table.isFinished()).isTrue();
            assertThat(table.getRunoutNextAt()).isNull();
            assertThat(table.getWinnerIds()).containsExactly(alice.getId());
        }

        @Test
        @DisplayName("refuses actions while the board is being run out")
        void refusesActionsDuringTheRunout() {
            Game table = table(paced);
            Player alice = seat(paced, table, "alice", aliceUser);
            Player bob = seat(paced, table, "bob", bobUser);
            paced.startTableHand(table.getId());
            rig(table, alice, bob);
            allInAndCall(paced, table);

            assertThatThrownBy(() -> paced.playerAct(table.getId(), alice.getId(), PlayerAction.CHECK, 0))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("run out");
        }
    }

    @Nested
    @DisplayName("Refilling")
    class Refilling {

        @Test
        @DisplayName("holds a busted seat for a refill instead of removing it")
        void holdsABustedSeat() {
            Game table = table(instant);
            Player alice = seat(instant, table, "alice", aliceUser);
            Player bob = seat(instant, table, "bob", bobUser);
            instant.startTableHand(table.getId());
            rig(table, alice, bob);
            allInAndCall(instant, table);

            assertThat(bob.getChips()).isZero();
            assertThat(bob.getRefillDeadline()).isAfter(Instant.now().plusSeconds(290));
            assertThat(broadcastSeat(table, bob).refillSecondsRemaining()).isGreaterThan(290.0);

            // The next deal does not sweep the seat away, though it cannot deal to it.
            assertThatThrownBy(() -> instant.startTableHand(table.getId()))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(table.getPlayers()).contains(bob);
        }

        @Test
        @DisplayName("puts a refilled player back in the game")
        void putsARefilledPlayerBack() {
            Game table = table(instant);
            Player alice = seat(instant, table, "alice", aliceUser);
            Player bob = seat(instant, table, "bob", bobUser);
            instant.startTableHand(table.getId());
            rig(table, alice, bob);
            allInAndCall(instant, table);

            instant.refill(table.getId(), bob.getId(), 1000);

            assertThat(bob.getChips()).isEqualTo(1000);
            assertThat(bob.getRefillDeadline()).isNull();
            assertThat(instant.readyPlayerCount(table)).isEqualTo(2);
        }

        @Test
        @DisplayName("keeps a refill within 20 to 100 big blinds, and only for an empty stack")
        void keepsARefillInRange() {
            Game table = table(instant);
            Player alice = seat(instant, table, "alice", aliceUser);
            Player bob = seat(instant, table, "bob", bobUser);

            assertThatThrownBy(() -> instant.refill(table.getId(), alice.getId(), 1000))
                    .isInstanceOf(IllegalStateException.class);

            bob.setChips(0);
            assertThatThrownBy(() -> instant.refill(table.getId(), bob.getId(), 100))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> instant.refill(table.getId(), bob.getId(), 2001))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    @DisplayName("Adding chips")
    class AddingChips {

        @Test
        @DisplayName("between hands, puts the chips straight onto the stack")
        void addsBetweenHands() {
            Game table = table(instant);
            Player alice = seat(instant, table, "alice", aliceUser);
            seat(instant, table, "bob", bobUser);

            instant.topUp(table.getId(), alice.getId(), 500);

            assertThat(alice.getChips()).isEqualTo(1500);
            assertThat(alice.getPendingTopUp()).isZero();
        }

        @Test
        @DisplayName("keeps the stack within 100 big blinds, and leaves an empty stack to a refill")
        void keepsTheStackInRange() {
            Game table = table(instant);
            Player alice = seat(instant, table, "alice", aliceUser);
            Player bob = seat(instant, table, "bob", bobUser);

            // 1000 chips at a 20 big blind: room for 1000 more.
            assertThatThrownBy(() -> instant.topUp(table.getId(), alice.getId(), 1001))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("at most 1000");
            assertThatThrownBy(() -> instant.topUp(table.getId(), alice.getId(), 0))
                    .isInstanceOf(IllegalArgumentException.class);

            instant.topUp(table.getId(), alice.getId(), 1000);
            assertThatThrownBy(() -> instant.topUp(table.getId(), alice.getId(), 1))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("maximum");

            bob.setChips(0);
            assertThatThrownBy(() -> instant.topUp(table.getId(), bob.getId(), 100))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("refill");
        }

        @Test
        @DisplayName("during a hand, holds the chips back until it ends")
        void waitsForTheHandToEnd() {
            Game table = table(instant);
            Player alice = seat(instant, table, "alice", aliceUser);
            Player bob = seat(instant, table, "bob", bobUser);
            instant.startTableHand(table.getId());
            int stackInHand = alice.getChips();

            instant.topUp(table.getId(), alice.getId(), 300);

            assertThat(alice.getChips()).isEqualTo(stackInHand);
            assertThat(alice.getPendingTopUp()).isEqualTo(300);
            assertThat(broadcastSeat(table, alice).pendingTopUp()).isEqualTo(300);

            rig(table, alice, bob);
            allInAndCall(instant, table);

            assertThat(table.isFinished()).isTrue();
            // Alice won bob's stack too; the top-up only adds what still fits under 2000.
            assertThat(alice.getChips()).isEqualTo(2000);
            // What does not fit is not thrown away: it waits, still hers, and shows on her seat.
            assertThat(alice.getPendingTopUp()).isEqualTo(300);
            assertThat(broadcastSeat(table, alice).pendingTopUp()).isEqualTo(300);
        }

        @Test
        @DisplayName("adds a top-up that did not fit once the stack has room for it")
        void carriesWhatDidNotFitForward() {
            Game table = table(instant);
            Player alice = seat(instant, table, "alice", aliceUser);
            Player bob = seat(instant, table, "bob", bobUser);
            instant.startTableHand(table.getId());
            instant.topUp(table.getId(), alice.getId(), 300);
            rig(table, alice, bob);
            allInAndCall(instant, table);
            assertThat(alice.getPendingTopUp()).isEqualTo(300);

            // Bob refills and wins the next hand's 1000 each: alice is down to 1000, and the 300
            // that waited now fits and joins her stack.
            instant.refill(table.getId(), bob.getId(), 1000);
            instant.startTableHand(table.getId());
            rig(table, bob, alice);
            allInAndCall(instant, table);

            assertThat(table.isFinished()).isTrue();
            assertThat(bob.getChips()).isEqualTo(2000);
            assertThat(alice.getChips()).isEqualTo(1000 + 300);
            assertThat(alice.getPendingTopUp()).isZero();
        }

        @Test
        @DisplayName("keeps a player who added chips mid-hand and then lost it in the game")
        void keepsAToppedUpLoserPlaying() {
            Game table = table(instant);
            Player alice = seat(instant, table, "alice", aliceUser);
            Player bob = seat(instant, table, "bob", bobUser);
            instant.startTableHand(table.getId());
            instant.topUp(table.getId(), bob.getId(), 400);

            rig(table, alice, bob);
            allInAndCall(instant, table);

            assertThat(bob.getChips()).isEqualTo(400);
            assertThat(bob.getRefillDeadline()).isNull();
        }
    }

    @Nested
    @DisplayName("Sitting out")
    class SittingOut {

        @Test
        @DisplayName("is not dealt in, and does not count towards the two players a table needs")
        void isNotDealtIn() {
            Game table = table(instant);
            seat(instant, table, "alice", aliceUser);
            seat(instant, table, "bob", bobUser);
            Player carol = seat(instant, table, "carol", carolUser);

            instant.setSittingOut(table.getId(), carol.getId(), true);
            assertThat(instant.readyPlayerCount(table)).isEqualTo(2);

            instant.startTableHand(table.getId());

            assertThat(carol.getHand()).isEmpty();
            assertThat(carol.isFolded()).isTrue();
            assertThat(carol.isSittingOut()).isTrue();
            assertThat(table.getCurrentPlayer()).isNotEqualTo(carol);
            assertThat(table.getPlayers().get(table.getDealerPosition())).isNotEqualTo(carol);
        }

        @Test
        @DisplayName("is dealt in again after coming back")
        void isDealtInAfterComingBack() {
            Game table = table(instant);
            Player alice = seat(instant, table, "alice", aliceUser);
            seat(instant, table, "bob", bobUser);

            instant.setSittingOut(table.getId(), alice.getId(), true);
            assertThatThrownBy(() -> instant.startTableHand(table.getId()))
                    .isInstanceOf(IllegalStateException.class);

            instant.setSittingOut(table.getId(), alice.getId(), false);
            instant.startTableHand(table.getId());

            assertThat(alice.getHand()).hasSize(2);
        }

        @Test
        @DisplayName("between hands, starts the away countdown at once")
        void startsTheCountdownBetweenHands() {
            Game table = table(instant);
            Player alice = seat(instant, table, "alice", aliceUser);
            seat(instant, table, "bob", bobUser);

            instant.setSittingOut(table.getId(), alice.getId(), true);

            assertThat(alice.getRefillDeadline()).isAfter(Instant.now().plusSeconds(290));
            assertThat(broadcastSeat(table, alice).refillSecondsRemaining()).isGreaterThan(290.0);
        }

        @Test
        @DisplayName("during a hand, lets it play out and starts the countdown when it ends")
        void waitsForTheHandToEnd() {
            Game table = table(instant);
            Player alice = seat(instant, table, "alice", aliceUser);
            Player bob = seat(instant, table, "bob", bobUser);
            instant.startTableHand(table.getId());

            instant.setSittingOut(table.getId(), alice.getId(), true);

            // Still in the hand, cards and all, with no countdown yet.
            assertThat(alice.getHand()).hasSize(2);
            assertThat(alice.isFolded()).isFalse();
            assertThat(alice.getRefillDeadline()).isNull();

            rig(table, alice, bob);
            allInAndCall(instant, table);

            assertThat(table.isFinished()).isTrue();
            assertThat(alice.getRefillDeadline()).isAfter(Instant.now().plusSeconds(290));
        }

        @Test
        @DisplayName("coming back cancels the countdown, but not for an empty stack")
        void comingBackCancelsTheCountdown() {
            Game table = table(instant);
            Player alice = seat(instant, table, "alice", aliceUser);
            Player bob = seat(instant, table, "bob", bobUser);

            instant.setSittingOut(table.getId(), alice.getId(), true);
            instant.setSittingOut(table.getId(), alice.getId(), false);
            assertThat(alice.getRefillDeadline()).isNull();

            bob.setChips(0);
            bob.setRefillDeadline(Instant.now().plusSeconds(300));
            instant.setSittingOut(table.getId(), bob.getId(), false);
            assertThat(bob.getRefillDeadline()).isNotNull();
        }

        @Test
        @DisplayName("gives the seat up when the away countdown runs out, and not before")
        void givesTheSeatUpWhenTheCountdownRunsOut() {
            Game table = table(instant);
            Player alice = seat(instant, table, "alice", aliceUser);
            Player bob = seat(instant, table, "bob", bobUser);
            seat(instant, table, "carol", carolUser);
            when(gameRepository.findByTableStatusInOrderByCreatedAtDesc(any())).thenReturn(List.of(table));
            TableClockService clock = new TableClockService(instant, new TablePresenceService(), 5, 180);

            instant.setSittingOut(table.getId(), alice.getId(), true);
            instant.setSittingOut(table.getId(), bob.getId(), true);
            bob.setRefillDeadline(Instant.now().minusSeconds(1));

            clock.tick();

            assertThat(table.getPlayers()).contains(alice).doesNotContain(bob);
        }

        @Test
        @DisplayName("refilling an empty stack also brings a sat-out player back")
        void refillingBringsThePlayerBack() {
            Game table = table(instant);
            Player alice = seat(instant, table, "alice", aliceUser);
            seat(instant, table, "bob", bobUser);

            instant.setSittingOut(table.getId(), alice.getId(), true);
            alice.setChips(0);
            instant.refill(table.getId(), alice.getId(), 1000);

            assertThat(alice.isAway()).isFalse();
            assertThat(alice.getRefillDeadline()).isNull();
            assertThat(instant.readyPlayerCount(table)).isEqualTo(2);
        }
    }

    @Nested
    @DisplayName("Showing cards to the table")
    class ShowingCards {

        private Player foldPreflop(Game table) {
            Player first = table.getCurrentPlayer();
            instant.playerAct(table.getId(), first.getId(), PlayerAction.FOLD, 0);
            return table.getPlayers().stream().filter(p -> !p.equals(first)).findFirst().orElseThrow();
        }

        @Test
        @DisplayName("shows just the card the winner chose")
        void showsJustTheChosenCard() {
            Game table = table(instant);
            seat(instant, table, "alice", aliceUser);
            seat(instant, table, "bob", bobUser);
            instant.startTableHand(table.getId());
            Player winner = foldPreflop(table);

            assertThat(broadcastSeat(table, winner).hand()).isEmpty();

            instant.showCards(table.getId(), winner.getId(), 0b10, true);

            PlayerViewDto view = broadcastSeat(table, winner);
            assertThat(view.shownCards()).isEqualTo(0b10);
            assertThat(view.hand()).containsExactly(winner.getHand().get(1));

            instant.showCards(table.getId(), winner.getId(), 0b01, true);
            assertThat(broadcastSeat(table, winner).hand()).containsExactlyElementsOf(winner.getHand());
        }

        @Test
        @DisplayName("shows a card while the hand is still being played, and hides it again")
        void showsAndHidesMidHand() {
            Game table = table(instant);
            Player alice = seat(instant, table, "alice", aliceUser);
            seat(instant, table, "bob", bobUser);
            instant.startTableHand(table.getId());

            instant.showCards(table.getId(), alice.getId(), 0b01, true);

            PlayerViewDto shown = broadcastSeat(table, alice);
            assertThat(shown.shownCards()).isEqualTo(0b01);
            assertThat(shown.hand()).containsExactly(alice.getHand().get(0));

            instant.showCards(table.getId(), alice.getId(), 0b01, false);

            PlayerViewDto hidden = broadcastSeat(table, alice);
            assertThat(hidden.shownCards()).isZero();
            assertThat(hidden.hand()).isEmpty();
        }

        @Test
        @DisplayName("tells your own seat only the cards you chose to show, though the table sees a hand turned over whole")
        void ownSeatIsToldWhatItChoseToShow() {
            Game table = table(paced);
            Player alice = seat(paced, table, "alice", aliceUser);
            Player bob = seat(paced, table, "bob", bobUser);
            paced.startTableHand(table.getId());
            paced.showCards(table.getId(), alice.getId(), 0b10, true);

            // All in and called: the runout turns both hands face up for everyone.
            allInAndCall(paced, table);

            PlayerViewDto aliceToTable = broadcastSeat(table, alice);
            assertThat(aliceToTable.revealed()).isTrue();
            assertThat(aliceToTable.shownCards()).isEqualTo(0b11);
            assertThat(aliceToTable.hand()).containsExactlyElementsOf(alice.getHand());

            PlayerViewDto aliceToHerself = ownSeat(table, alice, aliceUser);
            assertThat(aliceToHerself.revealed()).isTrue();
            assertThat(aliceToHerself.shownCards()).isEqualTo(0b10);
            assertThat(aliceToHerself.hand()).containsExactlyElementsOf(alice.getHand());

            // Bob showed nothing himself: nothing is marked on his own screen.
            assertThat(ownSeat(table, bob, bobUser).shownCards()).isZero();
            assertThat(broadcastSeat(table, bob).shownCards()).isEqualTo(0b11);
        }

        @Test
        @DisplayName("hides one card and leaves the other showing")
        void hidesOneCardOnly() {
            Game table = table(instant);
            seat(instant, table, "alice", aliceUser);
            seat(instant, table, "bob", bobUser);
            instant.startTableHand(table.getId());
            Player winner = foldPreflop(table);

            instant.showCards(table.getId(), winner.getId(), 0b11, true);
            instant.showCards(table.getId(), winner.getId(), 0b01, false);

            PlayerViewDto view = broadcastSeat(table, winner);
            assertThat(view.shownCards()).isEqualTo(0b10);
            assertThat(view.hand()).containsExactly(winner.getHand().get(1));
        }

        @Test
        @DisplayName("is refused to a seat that holds no cards")
        void isRefusedWithoutCards() {
            Game table = table(instant);
            Player alice = seat(instant, table, "alice", aliceUser);
            seat(instant, table, "bob", bobUser);

            assertThatThrownBy(() -> instant.showCards(table.getId(), alice.getId(), 0b11, true))
                    .isInstanceOf(IllegalStateException.class);
        }

        @Test
        @DisplayName("offers the rabbit hunt: the board that would have come")
        void offersTheRabbitHunt() {
            Game table = table(instant);
            Player alice = seat(instant, table, "alice", aliceUser);
            Player bob = seat(instant, table, "bob", bobUser);
            instant.startTableHand(table.getId());
            rig(table, alice, bob);
            foldPreflop(table);

            assertThat(GameViewDto.forBroadcast(table).rabbitCards()).containsExactly(
                    card(Value.KING, Suit.CLUBS), card(Value.QUEEN, Suit.DIAMONDS), card(Value.NINE, Suit.HEARTS),
                    card(Value.FOUR, Suit.CLUBS), card(Value.THREE, Suit.DIAMONDS));
        }
    }

    @Test
    @DisplayName("copies the account's picture onto the seat")
    void copiesTheAccountsPicture() {
        User user = new User();
        user.setAvatarUrl("https://example.test/alice.png");
        when(userRepository.findById(aliceUser)).thenReturn(Optional.of(user));

        Game table = table(paced);
        Player alice = seat(paced, table, "alice", aliceUser);

        assertThat(alice.getAvatarUrl()).isEqualTo("https://example.test/alice.png");
        assertThat(broadcastSeat(table, alice).avatarUrl()).isEqualTo("https://example.test/alice.png");
    }
}
