package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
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
import com.truholdem.model.Game;
import com.truholdem.model.GamePhase;
import com.truholdem.model.Player;
import com.truholdem.model.PlayerAction;
import com.truholdem.model.TableStatus;
import com.truholdem.repository.GameRepository;

/**
 * Straddles at a cash table: the seat after the big blind may put in a blind raise of two
 * big blinds before the betting, the seat after it may double that, and so on round to the
 * button; each has five seconds, nobody sees their cards meanwhile, and the betting then
 * starts after the last straddler, who acts last.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Straddles")
class StraddleTest {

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

    private PokerGameService service;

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

        service = new PokerGameService(gameRepository, new HandEvaluator(), handHistoryService,
                playerStatisticsService, notificationService, metricsService, new TablePresenceService(), 40);
        service.setStraddles(true);
    }

    /** A 10/20 table with {@code players} seated on 1000 each, and the first hand dealt. */
    private Game dealt(int players) {
        Game table = service.createTable("Straddle Table", 6, 10, 20);
        lenient().when(gameRepository.findById(table.getId())).thenReturn(Optional.of(table));
        for (int i = 0; i < players; i++) {
            service.joinTable(table.getId(), "p" + i, 1000, UUID.randomUUID());
        }
        service.startTableHand(table.getId());
        return table;
    }

    /** The seat {@code places} to the left of the button: 1 the small blind, 2 the big, 3 under the gun. */
    private static Player fromButton(Game table, int places) {
        List<Player> players = table.getPlayers();
        return players.get((table.getDealerPosition() + places) % players.size());
    }

    private void straddle(Game table, Player player) {
        service.decideStraddle(table.getId(), player.getId(), true);
    }

    private void decline(Game table, Player player) {
        service.decideStraddle(table.getId(), player.getId(), false);
    }

    private void act(Game table, Player player, PlayerAction action, int amount) {
        service.playerAct(table.getId(), player.getId(), action, amount);
    }

    @Nested
    @DisplayName("are offered")
    class AreOffered {

        @Test
        @DisplayName("first to the seat after the big blind, for two big blinds, on a five-second clock")
        void toTheSeatAfterTheBigBlind() {
            Instant before = Instant.now();
            Game table = dealt(4);

            assertThat(table.isStraddleOpen()).isTrue();
            assertThat(table.getCurrentPlayer()).isEqualTo(fromButton(table, 3));
            assertThat(table.straddleAmount()).isEqualTo(40);
            assertThat(table.getTurnEndsAt())
                    .isBetween(before.plusSeconds(Game.STRADDLE_SECONDS - 1), Instant.now().plusSeconds(Game.STRADDLE_SECONDS));
        }

        @Test
        @DisplayName("blind: nobody is sent their own cards until the straddles are settled")
        void blind() {
            Game table = dealt(4);
            Player utg = fromButton(table, 3);

            GameViewDto view = GameViewDto.forViewer(table, utg.getUserId());
            assertThat(view.straddleOpen()).isTrue();
            assertThat(view.straddleAmount()).isEqualTo(40);
            assertThat(view.straddleSeconds()).isEqualTo(5);
            PlayerViewDto own = view.players().stream().filter(p -> p.id().equals(utg.getId())).findFirst().orElseThrow();
            assertThat(own.hand()).isEmpty();
            assertThat(own.cardCount()).isEqualTo(2);

            decline(table, utg);

            GameViewDto after = GameViewDto.forViewer(table, utg.getUserId());
            assertThat(after.straddleOpen()).isFalse();
            assertThat(after.straddleAmount()).isZero();
            assertThat(after.players().stream().filter(p -> p.id().equals(utg.getId())).findFirst().orElseThrow().hand())
                    .hasSize(2);
        }

        @Test
        @DisplayName("never heads-up, where there is no seat between the blinds")
        void neverHeadsUp() {
            Game table = dealt(2);

            assertThat(table.isStraddleOpen()).isFalse();
        }

        @Test
        @DisplayName("not to a seat without more chips than the straddle")
        void notWithoutTheChips() {
            Game table = service.createTable("Short Table", 6, 10, 20);
            when(gameRepository.findById(table.getId())).thenReturn(Optional.of(table));
            for (int i = 0; i < 4; i++) {
                service.joinTable(table.getId(), "p" + i, 1000, UUID.randomUUID());
            }
            // The first hand puts the button on the first seat, which makes the fourth under the gun.
            table.getPlayers().get(3).setChips(40);
            service.startTableHand(table.getId());

            assertThat(fromButton(table, 3)).isEqualTo(table.getPlayers().get(3));
            assertThat(table.isStraddleOpen()).isFalse();
            assertThat(table.getCurrentPlayer()).isEqualTo(fromButton(table, 3));
        }

        @Test
        @DisplayName("not at all where the server has them turned off")
        void notWhenTurnedOff() {
            service.setStraddles(false);
            Game table = dealt(4);

            assertThat(table.isStraddleOpen()).isFalse();
            assertThat(table.getCurrentPlayer()).isEqualTo(fromButton(table, 3));
        }
    }

    @Nested
    @DisplayName("once taken")
    class OnceTaken {

        @Test
        @DisplayName("put two big blinds in, and offer the next seat twice that")
        void doubleAndGoRound() {
            Game table = dealt(4);
            Player utg = fromButton(table, 3);

            straddle(table, utg);

            assertThat(utg.getBetAmount()).isEqualTo(40);
            assertThat(utg.getChips()).isEqualTo(960);
            assertThat(table.getCurrentPot()).isEqualTo(70);
            assertThat(table.getCurrentBet()).isEqualTo(40);
            assertThat(table.isStraddleOpen()).isTrue();
            assertThat(table.getCurrentPlayer()).isEqualTo(fromButton(table, 0));
            assertThat(table.straddleAmount()).isEqualTo(80);
            verify(handHistoryService).recordStraddle(table.getId(), utg, 40);
            verify(notificationService).broadcastPlayerAction(table, utg, "STRADDLE", 40);
        }

        @Test
        @DisplayName("stop at the button, and the betting starts after the last straddler with the straddle as the big blind")
        void stopBeforeTheBlinds() {
            Game table = dealt(4);
            Player utg = fromButton(table, 3);
            Player button = fromButton(table, 0);
            Player small = fromButton(table, 1);

            straddle(table, utg);
            Instant before = Instant.now();
            straddle(table, button);

            assertThat(button.getBetAmount()).isEqualTo(80);
            assertThat(table.isStraddleOpen()).isFalse();
            assertThat(table.getCurrentPlayer()).isEqualTo(small);
            assertThat(table.getTurnEndsAt()).isAfterOrEqualTo(before.plusSeconds(39));
            // The least raise over a straddle of 80 is to 160.
            assertThatThrownBy(() -> act(table, small, PlayerAction.RAISE, 150))
                    .isInstanceOf(IllegalArgumentException.class);
            act(table, small, PlayerAction.RAISE, 160);
            assertThat(small.getBetAmount()).isEqualTo(160);
        }

        @Test
        @DisplayName("leave the last straddler the last word before the flop")
        void lastWord() {
            Game table = dealt(4);
            Player utg = fromButton(table, 3);
            Player button = fromButton(table, 0);
            Player small = fromButton(table, 1);
            Player big = fromButton(table, 2);

            straddle(table, utg);
            decline(table, button);

            assertThat(table.getCurrentPlayer()).isEqualTo(button);
            act(table, button, PlayerAction.CALL, 0);
            act(table, small, PlayerAction.CALL, 0);
            act(table, big, PlayerAction.CALL, 0);

            assertThat(table.getPhase()).isEqualTo(GamePhase.PRE_FLOP);
            assertThat(table.getCurrentPlayer()).isEqualTo(utg);
            act(table, utg, PlayerAction.CHECK, 0);
            assertThat(table.getPhase()).isEqualTo(GamePhase.FLOP);
            assertThat(table.getCurrentPot()).isEqualTo(160);
        }

        @Test
        @DisplayName("are not offered on to a seat without more chips than the next")
        void notOnWithoutTheChips() {
            Game table = dealt(4);
            Player utg = fromButton(table, 3);
            Player button = fromButton(table, 0);
            button.setChips(80);

            straddle(table, utg);

            assertThat(table.isStraddleOpen()).isFalse();
            assertThat(table.getCurrentPlayer()).isEqualTo(button);
        }
    }

    @Nested
    @DisplayName("declined")
    class Declined {

        @Test
        @DisplayName("end the straddles, and the seat that declined acts first")
        void endThem() {
            Game table = dealt(4);
            Player utg = fromButton(table, 3);

            decline(table, utg);

            assertThat(table.isStraddleOpen()).isFalse();
            assertThat(table.getCurrentBet()).isEqualTo(20);
            assertThat(utg.getBetAmount()).isZero();
            assertThat(table.getCurrentPlayer()).isEqualTo(utg);
            verify(handHistoryService, never()).recordStraddle(any(), any(), anyInt());
        }

        @Test
        @DisplayName("when the five seconds run out")
        void byTheClock() {
            Game table = dealt(4);
            Player utg = fromButton(table, 3);

            service.straddleTimedOut(table.getId());

            assertThat(table.isStraddleOpen()).isFalse();
            assertThat(table.getCurrentPlayer()).isEqualTo(utg);
            assertThat(utg.getConsecutiveTimeouts()).isZero();
        }

        @Test
        @DisplayName("when the seat deciding leaves the table, and the next seat bets first")
        void byLeaving() {
            Game table = dealt(4);
            Player utg = fromButton(table, 3);

            service.leaveTable(table.getId(), utg.getId());

            assertThat(table.isStraddleOpen()).isFalse();
            assertThat(utg.isFolded()).isTrue();
            assertThat(table.getCurrentPlayer()).isEqualTo(fromButton(table, 0));
        }
    }

    @Nested
    @DisplayName("while being decided")
    class WhileBeingDecided {

        @Test
        @DisplayName("hold up the betting")
        void holdUpBetting() {
            Game table = dealt(4);
            Player utg = fromButton(table, 3);

            assertThatThrownBy(() -> act(table, utg, PlayerAction.CALL, 0))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(utg.getBetAmount()).isZero();
        }

        @Test
        @DisplayName("are only the seat on the clock's to decide")
        void onlyTheirs() {
            Game table = dealt(4);
            Player button = fromButton(table, 0);

            assertThatThrownBy(() -> straddle(table, button))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(button.getBetAmount()).isZero();
        }

        @Test
        @DisplayName("keep cards from being shown to the table")
        void keepCardsDown() {
            Game table = dealt(4);
            Player button = fromButton(table, 0);

            assertThatThrownBy(() -> service.showCards(table.getId(), button.getId(), 3, true))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(button.getShownCards()).isZero();
        }

        @Test
        @DisplayName("cannot be decided again once settled")
        void notTwice() {
            Game table = dealt(4);
            Player utg = fromButton(table, 3);
            decline(table, utg);

            assertThatThrownBy(() -> straddle(table, utg))
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Nested
    @DisplayName("at the table clock")
    class AtTheTableClock {

        private final PokerGameService games = mock(PokerGameService.class);
        private final TableClockService clock = new TableClockService(games, new TablePresenceService(), 3600, 3600);

        private Game deciding(Instant deadline) {
            Game table = new Game();
            table.setId(UUID.randomUUID());
            table.setTableStatus(TableStatus.RUNNING);
            table.setStraddleOpen(true);
            table.setTurnEndsAt(deadline);
            when(games.listLiveTables()).thenReturn(List.of(table));
            return table;
        }

        @Test
        @DisplayName("declines a straddle whose five seconds are up")
        void declinesWhenDue() {
            Game table = deciding(Instant.now().minusMillis(100));

            clock.tick();

            verify(games).straddleTimedOut(table.getId());
            verify(games, never()).playerActOnTimeout(any(), any(), any());
        }

        @Test
        @DisplayName("leaves one with time left alone")
        void waitsOtherwise() {
            deciding(Instant.now().plusSeconds(3));

            clock.tick();

            verify(games, never()).straddleTimedOut(any());
            verify(games, never()).passTurnOn(any());
            verify(games, never()).playerActOnTimeout(any(), any(), any());
        }
    }
}
