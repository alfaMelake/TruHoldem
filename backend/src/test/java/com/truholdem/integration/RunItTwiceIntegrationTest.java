package com.truholdem.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import com.truholdem.config.TestConfig;
import com.truholdem.config.TestSecurityConfig;
import com.truholdem.dto.GameViewDto;
import com.truholdem.model.Game;
import com.truholdem.model.HandSettlement;
import com.truholdem.model.Player;
import com.truholdem.model.PlayerAction;
import com.truholdem.model.RunItChoice;
import com.truholdem.model.RunItOutcome;
import com.truholdem.repository.GameRepository;
import com.truholdem.repository.HandSettlementRepository;
import com.truholdem.service.ChipAccountingService;
import com.truholdem.service.PokerGameService;

/**
 * Running it once or twice against a real database: answers arriving at the same moment, an
 * answer racing the clock that closes the choice, and a two-board runout picked up after a
 * restart by several workers at once. The choice is closed once, the boards dealt once, and
 * the hand paid once.
 *
 * <p>The table clock is slowed right down so the test plays its part; a runout's pause is a
 * millisecond, so each call to advance it deals the next street.
 */
@SpringBootTest(properties = {
        "app.table.run-it-twice=true",
        "app.table.tick-ms=3600000",
        "app.table.runout-step-millis=1"
})
@ActiveProfiles("test")
@Import({ TestConfig.class, TestSecurityConfig.class })
@DisplayName("Run it twice against the database")
class RunItTwiceIntegrationTest {

    @Autowired
    private PokerGameService pokerGameService;
    @Autowired
    private GameRepository gameRepository;
    @Autowired
    private HandSettlementRepository settlements;
    @Autowired
    private TransactionTemplate transactions;
    @Autowired
    private ChipAccountingService accounting;
    @Autowired
    private com.truholdem.service.SettlementRecordService settlementRecords;

    private final List<UUID> tables = new ArrayList<>();

    @AfterEach
    void removeTables() {
        for (UUID id : tables) {
            settlements.deleteAll(settlements.findByGameIdOrderByHandNumberAsc(id));
            gameRepository.deleteById(id);
        }
    }

    /** Heads-up, 1000 each, both all in before the flop: the choice is open. */
    private Game askedTable() {
        Game table = pokerGameService.createTable("Run it", 6, 10, 20);
        tables.add(table.getId());
        for (int i = 0; i < 2; i++) {
            pokerGameService.joinTable(table.getId(), "rit" + i + "-" + UUID.randomUUID().toString().substring(0, 4),
                    1000, UUID.randomUUID());
        }
        table = pokerGameService.startTableHand(table.getId());
        table = pokerGameService.playerAct(table.getId(), table.getCurrentPlayer().getId(), PlayerAction.ALL_IN, 0);
        table = pokerGameService.playerAct(table.getId(), table.getCurrentPlayer().getId(), PlayerAction.CALL, 0);
        assertThat(table.isRunItDecisionOpen()).isTrue();
        return table;
    }

    private Game reload(UUID id) {
        return pokerGameService.loadGame(id).orElseThrow();
    }

    private static int chips(Game table) {
        return table.getPlayers().stream().mapToInt(p -> p.getChips() + p.getPendingTopUp()).sum()
                + table.getCurrentPot();
    }

    private List<HandSettlement> recordsOf(UUID id) {
        return transactions.execute(status -> {
            List<HandSettlement> found = settlements.findByGameIdOrderByHandNumberAsc(id);
            found.forEach(r -> {
                r.getRuns().size();
                r.getPayouts().size();
                r.getSeats().size();
                r.getRefunds().size();
                r.getPots().forEach(HandSettlement.PotRecord::getEligible);
            });
            return found;
        });
    }

    private List<Object> raceAll(List<Callable<Game>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<Game> task : tasks) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        return task.call();
                    } catch (Exception e) {
                        return e;
                    }
                }));
            }
            start.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * What the table clock does: close a choice that is due, and deal the runout to the end.
     * Bounded by time rather than by a number of ticks, as a busy machine loses more of the
     * ticks' races; a hand that is really stuck still fails the test.
     */
    private void clockRunsTheHand(UUID id) throws Exception {
        long giveUpAt = System.currentTimeMillis() + 15_000;
        while (!reload(id).isFinished() && System.currentTimeMillis() < giveUpAt) {
            Thread.sleep(2);
            raceAll(List.of(
                    () -> pokerGameService.closeRunItDecision(id),
                    () -> pokerGameService.advanceRunout(id),
                    () -> pokerGameService.advanceRunout(id)));
        }
    }

    @Test
    @DisplayName("both answers at the same moment: twice, two boards dealt once, the hand paid once")
    void simultaneousAnswers() throws Exception {
        Game table = askedTable();
        UUID id = table.getId();
        long alerts = accounting.alertsRaised();
        // Nobody's cards are shown while the choice is open, even as stored.
        assertThat(GameViewDto.forBroadcast(reload(id)).players()).allSatisfy(seat -> assertThat(seat.hand()).isEmpty());

        List<Player> seats = table.getPlayers();
        List<Object> results = raceAll(List.of(
                () -> pokerGameService.decideRunIt(id, seats.get(0).getId(), true),
                () -> pokerGameService.decideRunIt(id, seats.get(1).getId(), true)));
        // An answer that lost a race for its row is sent again, as the client does.
        for (int i = 0; i < 2; i++) {
            if (results.get(i) instanceof ObjectOptimisticLockingFailureException) {
                pokerGameService.decideRunIt(id, seats.get(i).getId(), true);
            }
        }
        clockRunsTheHand(id);

        Game after = reload(id);
        assertThat(after.isFinished()).isTrue();
        assertThat(after.getRunCount()).isEqualTo(2);
        assertThat(after.getCommunityCards()).hasSize(5);
        assertThat(after.getSecondBoard()).hasSize(5);
        assertThat(after.getPlayers()).allSatisfy(p -> assertThat(p.getRunItChoice()).isEqualTo(RunItChoice.TWICE));
        assertThat(chips(after)).isEqualTo(2000);
        assertThat(recordsOf(id)).singleElement().satisfies(r -> {
            assertThat(r.getRuns()).hasSize(2);
            assertThat(r.getTotalPaid()).isEqualTo(2000);
            assertThat(r.getPayouts()).extracting(HandSettlement.PayoutRecord::getRunNumber).contains(1, 2);
            assertThat(r.balances()).isTrue();
            assertThat(r.getRunItOutcome()).isEqualTo(RunItOutcome.ALL_TWICE);
        });
        assertThat(accounting.alertsRaised()).isEqualTo(alerts);

        // Read back as an administrator finds it: listed under its table's name, and in full.
        assertThat(settlementRecords.list(id, null, 10)).singleElement().satisfies(line -> {
            assertThat(line.tableName()).isEqualTo("Run it");
            assertThat(line.runCount()).isEqualTo(2);
            assertThat(line.runItOutcome()).isEqualTo("ALL_TWICE");
            assertThat(settlementRecords.detail(line.id())).hasValueSatisfying(full -> {
                assertThat(full.runs()).hasSize(2);
                assertThat(full.seats()).allSatisfy(seat -> {
                    assertThat(seat.holeCards()).isNotBlank();
                    assertThat(seat.runItChoice()).isEqualTo("TWICE");
                });
            });
        });
    }

    @Test
    @DisplayName("once and twice at the same moment: once closes the choice there and then, runs once, pays once")
    void onceAgainstTwice() throws Exception {
        Game table = askedTable();
        UUID id = table.getId();
        long alerts = accounting.alertsRaised();
        List<Player> seats = table.getPlayers();

        List<Object> results = raceAll(List.of(
                () -> pokerGameService.decideRunIt(id, seats.get(0).getId(), false),
                () -> pokerGameService.decideRunIt(id, seats.get(1).getId(), true)));
        for (int i = 0; i < 2; i++) {
            boolean twice = i == 1;
            Object result = results.get(i);
            // An answer that lost a race for its row is sent again, as the client does.
            if (result instanceof ObjectOptimisticLockingFailureException) {
                try {
                    result = pokerGameService.decideRunIt(id, seats.get(i).getId(), twice);
                } catch (IllegalStateException closed) {
                    result = closed;
                }
            }
            // Once always counts; twice may find the choice already closed by it.
            if (twice) {
                assertThat(result).isInstanceOfAny(Game.class, IllegalStateException.class);
            } else {
                assertThat(result).isInstanceOf(Game.class);
            }
        }
        // Closed by the answers alone: nothing waited for the other player or the clock.
        assertThat(reload(id).isRunItDecisionOpen()).isFalse();
        clockRunsTheHand(id);

        Game after = reload(id);
        assertThat(after.isFinished()).isTrue();
        assertThat(after.getRunCount()).isEqualTo(1);
        assertThat(after.getSecondBoard()).isEmpty();
        assertThat(after.getCommunityCards()).hasSize(5);
        assertThat(chips(after)).isEqualTo(2000);
        assertThat(recordsOf(id)).singleElement().satisfies(r -> {
            assertThat(r.getRuns()).hasSize(1);
            assertThat(r.getTotalPaid()).isEqualTo(2000);
            assertThat(r.balances()).isTrue();
        });
        assertThat(accounting.alertsRaised()).isEqualTo(alerts);
    }

    @Test
    @DisplayName("an answer racing the clock after the time is up is refused: the board runs once")
    void lateAnswerAgainstTheClock() throws Exception {
        Game table = askedTable();
        UUID id = table.getId();
        Player first = table.getPlayers().get(0);
        Player late = table.getPlayers().get(1);
        pokerGameService.decideRunIt(id, first.getId(), true);
        Game expired = reload(id);
        expired.setRunItDeadline(Instant.now().minusMillis(1));
        gameRepository.save(expired);

        List<Object> results = raceAll(List.of(
                () -> pokerGameService.decideRunIt(id, late.getId(), true),
                () -> pokerGameService.closeRunItDecision(id)));
        assertThat(results.get(0)).isInstanceOfAny(IllegalStateException.class,
                ObjectOptimisticLockingFailureException.class);
        clockRunsTheHand(id);

        Game after = reload(id);
        assertThat(after.isFinished()).isTrue();
        assertThat(after.getRunCount()).isEqualTo(1);
        assertThat(after.getSecondBoard()).isEmpty();
        assertThat(after.getPlayers().stream().filter(p -> p.getId().equals(late.getId())).findFirst().orElseThrow()
                .getRunItChoice()).isEqualTo(RunItChoice.NO_ANSWER);
        assertThat(chips(after)).isEqualTo(2000);
        // Stored for good: each seat's part (one twice, one no answer), and why it closed.
        assertThat(recordsOf(id)).singleElement().satisfies(r -> {
            assertThat(r.getRuns()).hasSize(1);
            assertThat(r.getRunItOutcome()).isEqualTo(RunItOutcome.TIME_UP);
            assertThat(r.getSeats()).extracting(HandSettlement.Seat::getRunItChoice)
                    .containsExactlyInAnyOrder(RunItChoice.TWICE, RunItChoice.NO_ANSWER);
        });
    }

    @Test
    @DisplayName("a two-board runout picked up after a restart, by several workers at once, pays once")
    void restartMidSecondRun() throws Exception {
        Game table = askedTable();
        UUID id = table.getId();
        for (Player seat : table.getPlayers()) {
            pokerGameService.decideRunIt(id, seat.getId(), true);
        }
        // Deal into the second run, one street at a time, as the clock would.
        for (int step = 0; step < 20 && reload(id).getSecondBoard().size() < 3; step++) {
            Thread.sleep(2);
            pokerGameService.advanceRunout(id);
        }
        Game midway = reload(id);
        assertThat(midway.getCommunityCards()).hasSize(5);
        assertThat(midway.getSecondBoard()).hasSize(3);
        assertThat(midway.isFinished()).isFalse();
        long alerts = accounting.alertsRaised();

        // The server restarts: only what the database holds is left, and three workers find it due.
        clockRunsTheHand(id);

        Game after = reload(id);
        assertThat(after.isFinished()).isTrue();
        assertThat(after.getSecondBoard()).hasSize(5).startsWith(midway.getSecondBoard().toArray(new com.truholdem.model.Card[0]));
        assertThat(after.getCommunityCards()).containsExactlyElementsOf(midway.getCommunityCards());
        assertThat(chips(after)).isEqualTo(2000);
        assertThat(recordsOf(id)).singleElement().satisfies(r -> {
            assertThat(r.getRuns()).hasSize(2);
            assertThat(r.balances()).isTrue();
        });
        assertThat(accounting.alertsRaised()).isEqualTo(alerts);
    }
}
