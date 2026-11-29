package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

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
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.truholdem.dto.GameViewDto;
import com.truholdem.dto.PlayerViewDto;
import com.truholdem.dto.ShowdownResult;
import com.truholdem.model.Card;
import com.truholdem.model.Game;
import com.truholdem.model.GamePhase;
import com.truholdem.model.HandHistory;
import com.truholdem.model.HandViewer;
import com.truholdem.model.Player;
import com.truholdem.model.PlayerAction;
import com.truholdem.model.Suit;
import com.truholdem.model.TableStatus;
import com.truholdem.model.Value;
import com.truholdem.repository.GameRepository;
import com.truholdem.repository.HandHistoryRepository;

/**
 * How a hand comes out: who is said to have won it, what is counted for each player, and
 * what is kept of it. The recording of hands is the real one, saving to a stand-in.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("How a hand comes out")
class HandResultTest {

    @Mock
    private GameRepository gameRepository;

    @Mock
    private HandHistoryRepository handHistoryRepository;

    @Mock
    private PlayerStatisticsService statistics;

    @Mock
    private GameNotificationService notificationService;

    @Mock
    private GameMetricsService metricsService;

    private PokerGameService service;
    private Game table;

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
        lenient().when(handHistoryRepository.save(any(HandHistory.class))).thenAnswer(i -> i.getArgument(0));
        service = new PokerGameService(gameRepository, new HandEvaluator(),
                new HandHistoryService(handHistoryRepository), statistics, notificationService, metricsService,
                new TablePresenceService(), 30);
        table = service.createTable("Results", 6, 10, 20);
        lenient().when(gameRepository.findById(table.getId())).thenReturn(Optional.of(table));
    }

    private Player seat(String name, int chips, int position) {
        service.joinTable(table.getId(), name, 1000, UUID.randomUUID());
        Player player = table.getPlayers().stream().filter(p -> p.getName().equals(name)).findFirst().orElseThrow();
        player.setChips(chips);
        player.setSeatPosition(position);
        return player;
    }

    private static Card card(Value value, Suit suit) {
        return new Card(suit, value);
    }

    /** The best hand goes to the first, the next best to the second, and so on; the board helps nobody. */
    private void deal(Player... best) {
        service.startTableHand(table.getId());
        Value[] pairs = { Value.ACE, Value.KING, Value.TEN };
        for (int i = 0; i < best.length; i++) {
            best[i].setHand(new ArrayList<>(List.of(card(pairs[i], Suit.SPADES), card(pairs[i], Suit.HEARTS))));
        }
        Card burn = card(Value.TWO, Suit.CLUBS);
        table.setDeck(new ArrayList<>(List.of(
                burn, card(Value.THREE, Suit.CLUBS), card(Value.SEVEN, Suit.DIAMONDS), card(Value.NINE, Suit.HEARTS),
                burn, card(Value.FOUR, Suit.SPADES),
                burn, card(Value.JACK, Suit.DIAMONDS))));
    }

    private void act(PlayerAction action, int amount) {
        service.playerAct(table.getId(), table.getCurrentPlayer().getId(), action, amount);
    }

    private HandHistory saved() {
        ArgumentCaptor<HandHistory> captor = ArgumentCaptor.forClass(HandHistory.class);
        verify(handHistoryRepository).save(captor.capture());
        return captor.getValue();
    }

    @Nested
    @DisplayName("an all-in nobody could match")
    class Uncalled {

        @Test
        @DisplayName("gives back what was not called, and the shorter stack with the better hand is the winner")
        void shorterStackWins() {
            Player rich = seat("rich", 2000, 0);
            Player poor = seat("poor", 500, 1);
            deal(poor, rich);

            // Heads-up: the button, rich, acts first.
            act(PlayerAction.ALL_IN, 0);
            act(PlayerAction.ALL_IN, 0);

            assertThat(table.isFinished()).isTrue();
            assertThat(poor.getChips()).isEqualTo(1000);
            assertThat(rich.getChips()).isEqualTo(1500);
            assertThat(table.getWinnerName()).isEqualTo("poor");
            assertThat(table.getWinningAmount()).isEqualTo(1000);
            assertThat(table.getWinnerIds()).containsExactly(poor.getId());

            ArgumentCaptor<ShowdownResult> result = ArgumentCaptor.forClass(ShowdownResult.class);
            verify(notificationService).broadcastShowdown(any(), result.capture());
            assertThat(result.getValue().getWinners()).extracting(ShowdownResult.WinnerInfo::getPlayerName)
                    .containsExactly("poor");
            assertThat(result.getValue().getTotalPot()).isEqualTo(1000);
        }

        @Test
        @DisplayName("is given back when the betting ends, so the pot is what is being played for")
        void potWhileTheBoardIsRunOut() {
            service = new PokerGameService(gameRepository, new HandEvaluator(),
                    new HandHistoryService(handHistoryRepository), statistics, notificationService, metricsService,
                    new TablePresenceService(), 30, 60_000, 300, null, new PlayRecorder());
            Player rich = seat("rich", 2000, 0);
            Player poor = seat("poor", 500, 1);
            deal(poor, rich);
            act(PlayerAction.ALL_IN, 0);
            act(PlayerAction.ALL_IN, 0);

            assertThat(table.getRunoutNextAt()).isNotNull();
            assertThat(table.getCurrentPot()).isEqualTo(1000);
            assertThat(rich.getChips()).isEqualTo(1500);
            assertThat(rich.isAllIn()).isFalse();
            assertThat(poor.isAllIn()).isTrue();
            // Nothing is left to act on.
            assertThatThrownBy(() -> service.playerAct(table.getId(), rich.getId(), PlayerAction.CHECK, 0))
                    .isInstanceOf(IllegalStateException.class);
        }

        @Test
        @DisplayName("leaves what a player who then folded had put in")
        void foldedChipsAreNotGivenBack() {
            Player a = seat("a", 2000, 0);
            Player b = seat("b", 300, 1);
            Player c = seat("c", 2000, 2);
            deal(b, a, c);
            // Three-handed the button, a, acts first; b has the small blind, c the big.
            act(PlayerAction.RAISE, 600);
            act(PlayerAction.ALL_IN, 0);
            act(PlayerAction.CALL, 0);
            // The flop: c, then a, for the side pot between them.
            act(PlayerAction.BET, 400);
            act(PlayerAction.FOLD, 0);

            // The main pot is b's. c takes the side pot, with nobody left to contest it,
            // and has the 400 nobody called back.
            assertThat(b.getChips()).isEqualTo(900);
            assertThat(c.getChips()).isEqualTo(2000);
            assertThat(a.getChips()).isEqualTo(1400);
            assertThat(table.getWinnerName()).isEqualTo("b");
            assertThat(table.getWinnerIds()).containsExactlyInAnyOrder(b.getId(), c.getId());
        }

        @Test
        @DisplayName("leaves everybody's chips adding up")
        void chipsAddUp() {
            Player a = seat("a", 1370, 0);
            Player b = seat("b", 215, 1);
            Player c = seat("c", 777, 2);
            deal(b, c, a);
            act(PlayerAction.ALL_IN, 0);
            act(PlayerAction.ALL_IN, 0);
            act(PlayerAction.ALL_IN, 0);

            assertThat(a.getChips() + b.getChips() + c.getChips()).isEqualTo(1370 + 215 + 777);
            assertThat(b.getChips()).isEqualTo(215 * 3);
            assertThat(c.getChips()).isEqualTo((777 - 215) * 2);
            assertThat(a.getChips()).isEqualTo(1370 - 777);
        }
    }

    @Nested
    @DisplayName("what is counted")
    class Counted {

        @Test
        @DisplayName("one hand for everybody dealt in, won by the winner and lost by the rest")
        void everyHandCounts() {
            Player a = seat("a", 1000, 0);
            Player b = seat("b", 1000, 1);
            Player c = seat("c", 1000, 2);
            deal(a, b, c);
            act(PlayerAction.RAISE, 60);
            act(PlayerAction.CALL, 0);
            act(PlayerAction.FOLD, 0);
            // The flop, the turn and the river: b, then a.
            for (int street = 0; street < 3; street++) {
                act(PlayerAction.CHECK, 0);
                act(PlayerAction.CHECK, 0);
            }

            verify(statistics).recordHandPlayed("a", true, true);
            verify(statistics).recordHandPlayed("b", true, false);
            verify(statistics).recordHandPlayed("c", false, false);
            verify(statistics).recordWin("a", 140);
            verify(statistics).recordCost("a", 60);
            verify(statistics).recordLoss("b", 60);
            verify(statistics).recordLoss("c", 20);
            verify(statistics).recordShowdown("a", true);
            verify(statistics).recordShowdown("b", false);
            verify(statistics, never()).recordShowdown("c", false);
        }

        @Test
        @DisplayName("one win for a player who takes the main pot and a side pot")
        void severalPotsAreOneWin() {
            Player a = seat("a", 1000, 0);
            Player b = seat("b", 200, 1);
            Player c = seat("c", 1000, 2);
            deal(a, b, c);
            act(PlayerAction.ALL_IN, 0);
            act(PlayerAction.ALL_IN, 0);
            act(PlayerAction.ALL_IN, 0);

            assertThat(a.getChips()).isEqualTo(2200);
            verify(statistics, times(1)).recordWin("a", 2200);
            verify(statistics, times(1)).recordShowdown("a", true);
            verify(statistics).recordLoss("b", 200);
            verify(statistics).recordLoss("c", 1000);
            assertThat(table.getWinningAmount()).isEqualTo(2200);
        }

        @Test
        @DisplayName("the hand of a player who left it and sat back down before it was over")
        void leftAndCameBack() {
            Player a = seat("a", 1000, 0);
            Player b = seat("b", 1000, 1);
            Player c = seat("c", 1000, 2);
            deal(a, b, c);
            act(PlayerAction.RAISE, 60);
            service.leaveTable(table.getId(), c.getId());
            service.takeSeat(table.getId(), "c", 2000, c.getUserId(), null);
            act(PlayerAction.FOLD, 0);

            verify(statistics).recordHandPlayed("c", false, false);
            verify(statistics).recordLoss("c", 20);
            // What they came back with is theirs.
            assertThat(c.getChips()).isEqualTo(2000);
            HandHistory hand = saved();
            // a's raise to 60 was only ever matched up to c's blind of 20: 40 of it comes back.
            assertThat(hand.getPlayers()).extracting(HandHistory.HandHistoryPlayer::getChipsBet).containsExactly(20, 10, 20);
            assertThat(hand.getFinalPot()).isEqualTo(50);
        }

        @Test
        @DisplayName("nothing for a player who was not dealt in")
        void sittingOutIsNotPlaying() {
            Player a = seat("a", 1000, 0);
            Player b = seat("b", 1000, 1);
            Player watcher = seat("watcher", 1000, 2);
            watcher.setAway(true);
            deal(a, b);
            act(PlayerAction.FOLD, 0);

            verify(statistics).recordHandPlayed("a", false, false);
            verify(statistics).recordHandPlayed("b", false, false);
            verify(statistics, never()).recordHandPlayed(org.mockito.ArgumentMatchers.eq("watcher"),
                    org.mockito.ArgumentMatchers.anyBoolean(), org.mockito.ArgumentMatchers.anyBoolean());
            verify(statistics, never()).recordLoss(org.mockito.ArgumentMatchers.eq("watcher"), anyInt());
        }
    }

    @Nested
    @DisplayName("what is kept")
    class Kept {

        @Test
        @DisplayName("the blinds, what each player did, the board that came, and how it came out")
        void theWholeHand() {
            Player a = seat("a", 1000, 0);
            Player b = seat("b", 1000, 1);
            Player c = seat("c", 1000, 2);
            deal(a, b, c);
            act(PlayerAction.RAISE, 60);
            act(PlayerAction.CALL, 0);
            act(PlayerAction.FOLD, 0);
            act(PlayerAction.CHECK, 0);
            act(PlayerAction.BET, 100);
            act(PlayerAction.FOLD, 0);

            HandHistory hand = saved();
            // a's flop bet of 100 was never called, so it comes back rather than being "won".
            assertThat(hand.getActions()).extracting(HandHistory.ActionRecord::playerName)
                    .containsExactly("b", "c", "a", "b", "c", "b", "a", "b", "a");
            assertThat(hand.getActions()).extracting(HandHistory.ActionRecord::action)
                    .containsExactly("BLIND", "BLIND", "RAISE", "CALL", "FOLD", "CHECK", "BET", "FOLD", "UNCALLED");
            assertThat(hand.getActions()).extracting(HandHistory.ActionRecord::amount)
                    .containsExactly(10, 20, 60, 50, 0, 0, 100, 0, 100);
            // It ended on the flop.
            assertThat(hand.getBoard()).hasSize(3);
            assertThat(hand.getPlayers()).extracting(HandHistory.HandHistoryPlayer::getStartingChips).containsOnly(1000);
            assertThat(hand.getPlayers()).extracting(HandHistory.HandHistoryPlayer::getChipsBet)
                    .containsExactly(60, 60, 20);
            assertThat(hand.getPlayers()).extracting(HandHistory.HandHistoryPlayer::getChipsWon)
                    .containsExactly(140, 0, 0);
            assertThat(hand.getFinalPot()).isEqualTo(140);
            assertThat(hand.getSettlement())
                    .isEqualTo("Returned 100 to a (nobody matched it). Main pot 140, eligible [a] -> a 140.");
            // Nobody showed.
            assertThat(hand.getPlayers()).noneMatch(HandHistory.HandHistoryPlayer::isShown);
        }

        @Test
        @DisplayName("a player sees their own cards and the winner's, and not those that were folded or mucked")
        void onlyWhatWasShown() {
            Player a = seat("a", 1000, 0);
            Player b = seat("b", 1000, 1);
            Player c = seat("c", 1000, 2);
            deal(a, b, c);
            act(PlayerAction.CALL, 0);
            act(PlayerAction.FOLD, 0);
            act(PlayerAction.CHECK, 0);
            for (int street = 0; street < 3; street++) {
                act(PlayerAction.CHECK, 0);
                act(PlayerAction.CHECK, 0);
            }
            HandHistory hand = saved();
            lenient().when(handHistoryRepository.findById(any())).thenReturn(Optional.of(hand));
            HandHistoryService history = new HandHistoryService(handHistoryRepository);

            var seenByB = history.generateReplayData(UUID.randomUUID(), new HandViewer(b.getUserId(), "b"));
            assertThat(seenByB.players()).extracting(HandHistoryService.PlayerSnapshot::name).containsExactly("a", "b", "c");
            List<String> dealt = hand.getPlayers().stream()
                    .map(p -> p.getHoleCard1Value() + " of " + p.getHoleCard1Suit())
                    .toList();
            assertThat(seenByB.players()).extracting(HandHistoryService.PlayerSnapshot::holeCard1)
                    .containsExactly(dealt.get(0), dealt.get(1), null);
            assertThat(seenByB.players()).extracting(HandHistoryService.PlayerSnapshot::dealtIn).containsOnly(true);

            assertThat(history.viewHand(UUID.randomUUID(), new HandViewer(c.getUserId(), "c")).orElseThrow().players())
                    .extracting(seat -> seat.holeCard1Value() == null ? null : seat.holeCard1Value() + " of " + seat.holeCard1Suit())
                    .containsExactly(dealt.get(0), null, dealt.get(2));

            // Nobody else has any business with it -- not even somebody now using the name.
            HandViewer stranger = new HandViewer(UUID.randomUUID(), "b");
            assertThat(history.generateReplayData(UUID.randomUUID(), stranger)).isNull();
            assertThat(history.viewHand(UUID.randomUUID(), stranger)).isEmpty();
        }

        @Test
        @DisplayName("everybody's cards, when the hands were turned over for an all-in")
        void allInsAreSeen() {
            Player a = seat("a", 1000, 0);
            Player b = seat("b", 600, 1);
            deal(a, b);
            act(PlayerAction.ALL_IN, 0);
            act(PlayerAction.ALL_IN, 0);

            HandHistory hand = saved();
            assertThat(hand.getPlayers()).allMatch(HandHistory.HandHistoryPlayer::isShown);
            assertThat(hand.getActions()).extracting(HandHistory.ActionRecord::action)
                    .containsExactly("BLIND", "BLIND", "ALL_IN", "ALL_IN", "UNCALLED");
            assertThat(hand.getActions().get(4).amount()).isEqualTo(400);
            assertThat(hand.getFinalPot()).isEqualTo(1200);
            assertThat(hand.getBoard()).hasSize(5);
        }

        @Test
        @DisplayName("the fold of a player who walks out of it")
        void leavingIsAFold() {
            Player a = seat("a", 1000, 0);
            Player b = seat("b", 1000, 1);
            Player c = seat("c", 1000, 2);
            deal(a, b, c);
            service.leaveTable(table.getId(), c.getId());
            act(PlayerAction.FOLD, 0);

            HandHistory hand = saved();
            // House rule 3: b, the only seat left, never matched the second half of c's big
            // blind, so it goes back to c and is recorded as such.
            assertThat(hand.getActions()).extracting(r -> r.playerName() + " " + r.action())
                    .containsExactly("b BLIND", "c BLIND", "c FOLD", "a FOLD", "c UNCALLED");
        }

        @Test
        @DisplayName("a raise before the flop, whichever way the chips went in")
        void preFlopRaises() {
            HandHistory hand = new HandHistory();
            hand.setBigBlind(20);
            Player raiser = new Player("raiser", 1000);
            Player caller = new Player("caller", 1000);
            Player blind = new Player("blind", 1000);
            Player late = new Player("late", 1000);
            hand.recordAction(raiser, PlayerAction.ALL_IN, 500, GamePhase.PRE_FLOP);
            hand.recordAction(caller, PlayerAction.ALL_IN, 300, GamePhase.PRE_FLOP);
            hand.recordAction(blind, PlayerAction.CALL, 0, GamePhase.PRE_FLOP);
            hand.recordAction(late, PlayerAction.RAISE, 80, GamePhase.FLOP);

            assertThat(hand.raisedPreFlop(raiser.getId())).isTrue();
            assertThat(hand.putInVoluntarily(raiser.getId())).isTrue();
            // All in for less is a call.
            assertThat(hand.raisedPreFlop(caller.getId())).isFalse();
            assertThat(hand.putInVoluntarily(caller.getId())).isTrue();
            assertThat(hand.putInVoluntarily(blind.getId())).isFalse();
            assertThat(hand.raisedPreFlop(late.getId())).isFalse();
            assertThat(hand.putInVoluntarily(late.getId())).isFalse();
        }
    }

    @Nested
    @DisplayName("a hand that is not being played")
    class NotPlaying {

        @Test
        @DisplayName("cannot be acted in before the first deal")
        void beforeTheFirstDeal() {
            Player a = seat("a", 1000, 0);
            seat("b", 1000, 1);

            for (PlayerAction action : PlayerAction.values()) {
                assertThatThrownBy(() -> service.playerAct(table.getId(), a.getId(), action, 100))
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessage("No hand is being played at this table");
            }
            assertThat(a.getChips()).isEqualTo(1000);
            assertThat(table.getCurrentPot()).isZero();
        }

        @Test
        @DisplayName("cannot be acted in once it is over")
        void afterItIsOver() {
            Player a = seat("a", 1000, 0);
            Player b = seat("b", 1000, 1);
            deal(a, b);
            act(PlayerAction.FOLD, 0);
            assertThat(table.getTableStatus()).isEqualTo(TableStatus.WAITING);

            assertThatThrownBy(() -> service.playerAct(table.getId(), a.getId(), PlayerAction.BET, 100))
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> service.playerAct(table.getId(), b.getId(), PlayerAction.BET, 100))
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Nested
    @DisplayName("somebody sitting down mid-hand")
    class MidHand {

        @Test
        @DisplayName("leaves the turn and the button where they are, in whatever seat they take")
        void turnAndButtonStay() {
            Player a = seat("a", 1000, 2);
            Player b = seat("b", 1000, 4);
            deal(a, b);
            Player toAct = table.getCurrentPlayer();
            Player dealer = table.getPlayers().get(table.getDealerPosition());

            service.takeSeat(table.getId(), "early", 1000, UUID.randomUUID(), 0);
            service.takeSeat(table.getId(), "between", 1000, UUID.randomUUID(), 3);

            // The order the table is read back from the database in.
            assertThat(table.getPlayers()).extracting(Player::getSeatPosition).containsExactly(0, 2, 3, 4);
            assertThat(table.getCurrentPlayer()).isSameAs(toAct);
            assertThat(table.getPlayers().get(table.getDealerPosition())).isSameAs(dealer);

            GameViewDto view = GameViewDto.forBroadcast(table);
            assertThat(view.players().get(view.currentPlayerIndex())).extracting(PlayerViewDto::name)
                    .isEqualTo(toAct.getName());

            act(PlayerAction.CALL, 0);
            assertThat(table.getCurrentPlayer()).isSameAs(toAct == a ? b : a);
        }

        @Test
        @DisplayName("and somebody leaving between hands, leaves the button on the player it is on")
        void leavingKeepsTheButton() {
            Player a = seat("a", 1000, 0);
            Player b = seat("b", 1000, 1);
            Player c = seat("c", 1000, 2);
            table.setDealerPosition(2);

            service.leaveTable(table.getId(), a.getId());
            assertThat(table.getPlayers().get(table.getDealerPosition())).isSameAs(c);
            service.leaveTable(table.getId(), c.getId());
            assertThat(table.getPlayers().get(table.getDealerPosition())).isSameAs(b);
        }
    }

    @Nested
    @DisplayName("a turn nobody can take")
    class Stuck {

        @Test
        @DisplayName("is moved on to somebody who can")
        void movedOn() {
            Player a = seat("a", 1000, 0);
            Player b = seat("b", 1000, 1);
            Player newcomer = seat("newcomer", 1000, 2);
            newcomer.setAway(true);
            deal(a, b);
            Player toAct = table.getCurrentPlayer();
            table.setCurrentPlayerIndex(table.getPlayers().indexOf(newcomer));

            service.passTurnOn(table.getId());

            assertThat(table.getCurrentPlayer()).isIn(a, b);
            assertThat(table.getCurrentPlayer().canAct()).isTrue();
            assertThat(table.getTurnEndsAt()).isNotNull();
            assertThat(toAct).isNotNull();
        }

        @Test
        @DisplayName("a turn somebody can take is left with them")
        void leftAlone() {
            Player a = seat("a", 1000, 0);
            Player b = seat("b", 1000, 1);
            deal(a, b);
            Player toAct = table.getCurrentPlayer();
            service.passTurnOn(table.getId());
            assertThat(table.getCurrentPlayer()).isSameAs(toAct);
        }
    }
}
