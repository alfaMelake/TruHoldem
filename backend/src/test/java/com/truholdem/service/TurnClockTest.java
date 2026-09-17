package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import java.time.Instant;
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
import com.truholdem.model.Game;
import com.truholdem.model.Player;
import com.truholdem.model.PlayerAction;
import com.truholdem.repository.GameRepository;

/**
 * When the seat on the clock runs out of time, and who gets to know.
 *
 * <p>The deadline used to live in the table clock's memory and nowhere else, so each
 * client drew its timer bar from the moment it happened to hear the action had moved.
 * That is fine until two people watch the same turn: a phone and a laptop start counting
 * at different moments, from limits each of them decided locally, and show two visibly
 * different amounts of time left for one seat's single decision.
 *
 * <p>So the deadline belongs to the table, and what every client is sent is how much of
 * it is left. These tests pin down that it is put there when the action moves, taken away
 * when nobody is being asked to act, and reported to whoever asks.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Turn clock")
class TurnClockTest {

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

    /** The turn limit the table under test is created with. */
    private static final int TURN_SECONDS = 30;

    private PokerGameService pokerGameService;

    private final UUID aliceUser = UUID.randomUUID();
    private final UUID bobUser = UUID.randomUUID();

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

    /** A table with two players seated, ready to be dealt. */
    private Game seatedTable() {
        Game table = pokerGameService.createTable("Clock Table", 6, 10, 20);
        lenient().when(gameRepository.findById(table.getId())).thenReturn(Optional.of(table));

        pokerGameService.joinTable(table.getId(), "alice", 1000, aliceUser);
        pokerGameService.joinTable(table.getId(), "bob", 1000, bobUser);
        return table;
    }

    @Nested
    @DisplayName("The deadline on the table")
    class TheDeadlineOnTheTable {

        @Test
        @DisplayName("is set when the first seat is asked to act")
        void isSetWhenTheFirstSeatIsAskedToAct() {
            Game table = seatedTable();

            Instant before = Instant.now();
            pokerGameService.startTableHand(table.getId());

            assertThat(table.getTurnEndsAt())
                    .isNotNull()
                    .isBetween(before.plusSeconds(TURN_SECONDS - 1),
                            Instant.now().plusSeconds(TURN_SECONDS));
        }

        @Test
        @DisplayName("is nothing at all until a hand is dealt")
        void isNothingAtAllUntilAHandIsDealt() {
            Game table = seatedTable();

            assertThat(table.getTurnEndsAt()).isNull();
        }

        @Test
        @DisplayName("moves on with the action")
        void movesOnWithTheAction() {
            Game table = seatedTable();
            pokerGameService.startTableHand(table.getId());

            Instant first = table.getTurnEndsAt();
            Player toAct = table.getCurrentPlayer();
            pokerGameService.playerAct(table.getId(), toAct.getId(), PlayerAction.CALL, 0);

            // A fresh decision gets a fresh clock, rather than inheriting what was left
            // of the last player's.
            assertThat(table.getTurnEndsAt()).isNotNull().isAfterOrEqualTo(first);
            assertThat(table.getCurrentPlayer()).isNotEqualTo(toAct);
        }

        @Test
        @DisplayName("is taken away once the hand is over")
        void isTakenAwayOnceTheHandIsOver() {
            // Nobody is being asked to act while the result is on screen. A deadline left
            // behind here is a timer draining away over the winner's seat.
            Game table = seatedTable();
            pokerGameService.startTableHand(table.getId());

            pokerGameService.playerAct(table.getId(),
                    table.getCurrentPlayer().getId(), PlayerAction.FOLD, 0);

            assertThat(table.isFinished()).isTrue();
            assertThat(table.getTurnEndsAt()).isNull();
        }

        @Test
        @DisplayName("keeps the limit the table was created with")
        void keepsTheLimitTheTableWasCreatedWith() {
            Game table = seatedTable();

            assertThat(table.getTurnSeconds()).isEqualTo(TURN_SECONDS);
        }
    }

    @Nested
    @DisplayName("What clients are told")
    class WhatClientsAreTold {

        @Test
        @DisplayName("is how much time is left, not when time is up")
        void isHowMuchTimeIsLeftNotWhenTimeIsUp() {
            // A deadline has to be read against a clock, and the client's clock is not
            // the server's -- a phone a few seconds out of step would draw a different
            // bar from the same timestamp. A remaining duration needs no shared clock.
            Game table = seatedTable();
            pokerGameService.startTableHand(table.getId());

            GameViewDto view = GameViewDto.forBroadcast(table);

            assertThat(view.turnSeconds()).isEqualTo(TURN_SECONDS);
            assertThat(view.turnSecondsRemaining())
                    .isNotNull()
                    .isBetween(TURN_SECONDS - 1.0, (double) TURN_SECONDS);
        }

        @Test
        @DisplayName("is nothing when nobody is on the clock")
        void isNothingWhenNobodyIsOnTheClock() {
            Game table = seatedTable();

            assertThat(GameViewDto.forBroadcast(table).turnSecondsRemaining()).isNull();
        }

        @Test
        @DisplayName("never counts past zero")
        void neverCountsPastZero() {
            // The server acts for a seat that runs out, but a client can ask for state in
            // the moment between the deadline passing and the clock noticing.
            Game table = seatedTable();
            pokerGameService.startTableHand(table.getId());
            table.setTurnEndsAt(Instant.now().minusSeconds(5));

            assertThat(GameViewDto.forBroadcast(table).turnSecondsRemaining()).isEqualTo(0.0);
        }

        @Test
        @DisplayName("is the same figure for every viewer of the same table")
        void isTheSameFigureForEveryViewerOfTheSameTable() {
            // The whole point: two devices watching one seat's decision are reporting the
            // server's number, not each timing the turn from when they heard about it.
            Game table = seatedTable();
            pokerGameService.startTableHand(table.getId());

            Double onePhone = GameViewDto.forViewer(table, aliceUser).turnSecondsRemaining();
            Double oneLaptop = GameViewDto.forViewer(table, bobUser).turnSecondsRemaining();

            assertThat(onePhone).isNotNull();
            assertThat(oneLaptop).isNotNull();
            assertThat(Math.abs(onePhone - oneLaptop)).isLessThan(0.5);
        }
    }
}
