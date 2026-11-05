package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.truholdem.model.Game;
import com.truholdem.model.Player;
import com.truholdem.model.PlayerAction;
import com.truholdem.model.TableStatus;
import com.truholdem.repository.GameRepository;

/**
 * A table dealing again after it sat with one player.
 *
 * <p>When a table is down to one player the clock takes the last hand off the felt, which
 * clears its finished flag. The deal used to read that flag as "no hand has ever been
 * played here", so the next hand went out as the table's first: the same hand number as
 * the last, the button where it was. Every client tells hands apart by that number, and
 * read the new hand as the old one still being played.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("A table dealing again after sitting idle")
class TableRestartTest {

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

        service = new PokerGameService(gameRepository, new HandEvaluator(), handHistoryService,
                playerStatisticsService, notificationService, metricsService, new TablePresenceService(), 30);
        table = service.createTable("Restart Table", 6, 10, 20);
        lenient().when(gameRepository.findById(table.getId())).thenReturn(Optional.of(table));
    }

    private Player seat(String name) {
        service.joinTable(table.getId(), name, 1000, UUID.randomUUID());
        return table.getPlayers().stream().filter(p -> p.getName().equals(name)).findFirst().orElseThrow();
    }

    /** Whoever is on the clock folds, which ends a heads-up hand. */
    private void foldHand() {
        Player onTheClock = table.getCurrentPlayer();
        service.playerAct(table.getId(), onTheClock.getId(), PlayerAction.FOLD, 0);
        assertThat(table.isFinished()).isTrue();
    }

    @Test
    @DisplayName("has dealt no hand until it deals its first, which is hand 1")
    void firstHandIsHandOne() {
        seat("alice");
        seat("bob");
        assertThat(table.getHandNumber()).isZero();

        service.startTableHand(table.getId());

        assertThat(table.getHandNumber()).isEqualTo(1);
        assertThat(table.getTableStatus()).isEqualTo(TableStatus.RUNNING);
    }

    @Test
    @DisplayName("deals the next hand number, not hand 1 again, once a player is back")
    void numbersOnFromTheLastHand() {
        seat("alice");
        Player bob = seat("bob");
        service.startTableHand(table.getId());
        foldHand();

        // Bob goes; with one player left, the clock clears the last hand off the felt.
        service.leaveTable(table.getId(), bob.getId());
        service.clearFinishedHand(table.getId());
        assertThat(table.isFinished()).isFalse();

        seat("bob");
        service.startTableHand(table.getId());

        assertThat(table.getHandNumber()).isEqualTo(2);
        assertThat(table.getTableStatus()).isEqualTo(TableStatus.RUNNING);
        assertThat(table.isFinished()).isFalse();
        assertThat(table.getPlayers()).allSatisfy(p -> assertThat(p.getHand()).hasSize(2));
    }

    @Test
    @DisplayName("moves the button on, as it does between any two hands")
    void movesTheButtonOn() {
        seat("alice");
        seat("bob");
        seat("carol");
        service.startTableHand(table.getId());
        int firstButton = table.getButtonSeatPosition();
        Player onTheClock = table.getCurrentPlayer();
        service.playerAct(table.getId(), onTheClock.getId(), PlayerAction.FOLD, 0);
        Player next = table.getCurrentPlayer();
        service.playerAct(table.getId(), next.getId(), PlayerAction.FOLD, 0);
        assertThat(table.isFinished()).isTrue();

        service.clearFinishedHand(table.getId());
        service.startTableHand(table.getId());

        assertThat(table.getButtonSeatPosition()).isNotEqualTo(firstButton);
    }

    @Test
    @DisplayName("starts the new hand's clock afresh rather than on the old hand's deadline")
    void startsTheTurnClockAfresh() {
        seat("alice");
        Player bob = seat("bob");
        service.startTableHand(table.getId());
        foldHand();
        table.setTurnEndsAt(java.time.Instant.now().minusSeconds(600));

        service.leaveTable(table.getId(), bob.getId());
        service.clearFinishedHand(table.getId());
        seat("bob");
        service.startTableHand(table.getId());

        assertThat(table.getTurnEndsAt()).isAfter(java.time.Instant.now());
    }
}
