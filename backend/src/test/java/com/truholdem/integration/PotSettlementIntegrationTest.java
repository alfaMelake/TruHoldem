package com.truholdem.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import com.truholdem.config.TestConfig;
import com.truholdem.config.TestSecurityConfig;
import com.truholdem.exception.ChipAccountingException;
import com.truholdem.model.Game;
import com.truholdem.model.GamePhase;
import com.truholdem.model.HandSettlement;
import com.truholdem.model.Player;
import com.truholdem.model.PlayerAction;
import com.truholdem.model.Pots;
import com.truholdem.repository.GameRepository;
import com.truholdem.repository.HandSettlementRepository;
import com.truholdem.service.PokerGameService;

/**
 * Settlement against a real database: the permanent record, one hand settled once however
 * many requests end it at the same moment, a refused settlement leaving nothing behind, and a
 * runout picked up again after a restart paying exactly once.
 *
 * <p>The table clock is slowed right down here so the test drives every runout itself, and a
 * runout's pause is a millisecond: each call to advance it deals the next street.
 */
@SpringBootTest(properties = { "app.table.tick-ms=3600000", "app.table.runout-step-millis=1" })
@ActiveProfiles("test")
@Import({ TestConfig.class, TestSecurityConfig.class })
@DisplayName("Pot settlement against the database")
class PotSettlementIntegrationTest {

    @Autowired
    private PokerGameService pokerGameService;
    @Autowired
    private GameRepository gameRepository;
    @Autowired
    private HandSettlementRepository settlements;
    @Autowired
    private TransactionTemplate transactions;
    @Autowired
    private com.truholdem.service.ChipAccountingService accounting;

    private final List<UUID> tables = new ArrayList<>();

    @AfterEach
    void removeTables() {
        for (UUID id : tables) {
            settlements.deleteAll(settlements.findByGameIdOrderByHandNumberAsc(id));
            gameRepository.deleteById(id);
        }
    }

    /** A 10/20 table with a player on 1000 for each name, its first hand dealt. */
    private Game dealtTable(int players) {
        Game table = pokerGameService.createTable("Settlement", 6, 10, 20);
        tables.add(table.getId());
        for (int i = 0; i < players; i++) {
            pokerGameService.joinTable(table.getId(), "seat" + i + "-" + UUID.randomUUID().toString().substring(0, 4),
                    1000, UUID.randomUUID());
        }
        return pokerGameService.startTableHand(table.getId());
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
            // Read every part while the session is open.
            found.forEach(r -> {
                r.getSeats().size();
                r.getRefunds().size();
                r.getPots().forEach(HandSettlement.PotRecord::getEligible);
                r.getPayouts().size();
                r.getRuns().size();
            });
            return found;
        });
    }

    /** Heads-up, called and checked down to the last check of the river. */
    private Game atTheLastCheck() {
        Game table = dealtTable(2);
        UUID id = table.getId();
        table = pokerGameService.playerAct(id, table.getCurrentPlayer().getId(), PlayerAction.CALL, 0);
        for (int i = 0; i < 6; i++) {
            table = pokerGameService.playerAct(id, table.getCurrentPlayer().getId(), PlayerAction.CHECK, 0);
        }
        assertThat(table.getPhase()).isEqualTo(GamePhase.RIVER);
        assertThat(table.isHandInProgress()).isTrue();
        return table;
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

    @Test
    @DisplayName("a settled hand leaves one permanent record, complete, and the database allows no second")
    void recordPersisted() {
        Game table = dealtTable(3);
        UUID id = table.getId();
        table = pokerGameService.playerAct(id, table.getCurrentPlayer().getId(), PlayerAction.FOLD, 0);
        table = pokerGameService.playerAct(id, table.getCurrentPlayer().getId(), PlayerAction.FOLD, 0);
        // The button and the small blind folded: the big blind, the one seat left, wins.
        Player bigBlind = table.getPlayers().stream().filter(p -> !p.isFolded()).findFirst().orElseThrow();

        List<HandSettlement> records = recordsOf(id);
        assertThat(records).singleElement().satisfies(r -> {
            assertThat(r.getHandNumber()).isEqualTo(1);
            assertThat(r.getOutcome()).isEqualTo(HandSettlement.Outcome.UNCONTESTED);
            assertThat(r.getSmallBlind()).isEqualTo(10);
            assertThat(r.getBigBlind()).isEqualTo(20);
            assertThat(r.getSeats()).hasSize(3);
            assertThat(r.getPots()).singleElement().satisfies(pot -> {
                assertThat(pot.getAmount()).isEqualTo(20);
                assertThat(pot.getEligible()).containsExactly(bigBlind.getId());
            });
            assertThat(r.getPayouts()).singleElement().satisfies(payout -> {
                assertThat(payout.getPlayerId()).isEqualTo(bigBlind.getId());
                assertThat(payout.getAmount()).isEqualTo(20);
                assertThat(payout.getRunNumber()).isEqualTo(1);
            });
            assertThat(r.getRefunds()).singleElement().satisfies(refund -> {
                assertThat(refund.getPlayerId()).isEqualTo(bigBlind.getId());
                assertThat(refund.getAmount()).isEqualTo(10);
                assertThat(refund.getReason()).isEqualTo(Pots.RefundReason.UNCALLED);
            });
            assertThat(r.getRuns()).singleElement().satisfies(run -> assertThat(run.getRunNumber()).isEqualTo(1));
            assertThat(r.balances()).isTrue();
        });
        assertThat(chips(reload(id))).isEqualTo(3000);

        Game settled = reload(id);
        assertThatThrownBy(() -> settlements.saveAndFlush(
                new HandSettlement(settled, HandSettlement.Outcome.UNCONTESTED, Instant.now())))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("the hand-ending fold sent five times at once settles the hand once")
    void handEndingFoldManyTimes() throws Exception {
        Game table = dealtTable(3);
        UUID id = table.getId();
        table = pokerGameService.playerAct(id, table.getCurrentPlayer().getId(), PlayerAction.FOLD, 0);
        Player last = table.getCurrentPlayer();
        int sequence = table.getActionSequence();

        long alerts = accounting.alertsRaised();
        List<Callable<Game>> clicks = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            String actionId = "fold-" + i;
            clicks.add(() -> pokerGameService.playerAct(id, last.getId(), PlayerAction.FOLD, 0, actionId, sequence));
        }
        List<Object> results = raceAll(clicks);

        assertThat(results.stream().filter(Game.class::isInstance)).hasSize(1);
        // The rest were refused as stale, lost the race for the table row, or -- each having
        // settled the hand in its own transaction -- lost the race for the hand's one
        // settlement record. Every one of those rolled back.
        assertThat(results.stream().filter(r -> !(r instanceof Game))).allSatisfy(r -> assertThat(r)
                .isInstanceOfAny(IllegalStateException.class, ObjectOptimisticLockingFailureException.class,
                        DataIntegrityViolationException.class));
        Game after = reload(id);
        assertThat(after.isFinished()).isTrue();
        assertThat(chips(after)).isEqualTo(3000);
        assertThat(recordsOf(id)).hasSize(1);
        // A race is not an accounting problem: nobody is alerted.
        assertThat(accounting.alertsRaised()).isEqualTo(alerts);
    }

    @Test
    @DisplayName("the last check of the river from two tabs and the turn clock at once: one settlement")
    void lastActionRacingTheClock() throws Exception {
        Game table = atTheLastCheck();
        UUID id = table.getId();
        Player last = table.getCurrentPlayer();
        int sequence = table.getActionSequence();
        Game expired = reload(id);
        expired.setTurnEndsAt(Instant.now().minusSeconds(1));
        gameRepository.save(expired);
        long alerts = accounting.alertsRaised();

        List<Object> results = raceAll(List.of(
                () -> pokerGameService.playerAct(id, last.getId(), PlayerAction.CHECK, 0, "tab-1", sequence),
                () -> pokerGameService.playerAct(id, last.getId(), PlayerAction.CHECK, 0, "tab-2", sequence),
                () -> pokerGameService.playerActOnTimeout(id, last.getId(), PlayerAction.FOLD, sequence)));

        assertThat(results.stream().filter(Game.class::isInstance)).hasSize(1);
        Game after = reload(id);
        assertThat(after.isFinished()).isTrue();
        assertThat(chips(after)).isEqualTo(2000);
        assertThat(recordsOf(id)).singleElement().satisfies(r -> {
            assertThat(r.getTotalPaid()).isEqualTo(40);
            assertThat(r.balances()).isTrue();
        });
        assertThat(accounting.alertsRaised()).isEqualTo(alerts);
    }

    @Test
    @DisplayName("a settlement that is refused rolls the whole action back: the table is as it was")
    void refusedSettlementRollsBack() {
        Game table = atTheLastCheck();
        UUID id = table.getId();
        Player last = table.getCurrentPlayer();
        // Another server already settled this hand and recorded it.
        HandSettlement elsewhere = settlements.saveAndFlush(
                new HandSettlement(reload(id), HandSettlement.Outcome.SHOWDOWN, Instant.now()));

        long alerts = accounting.alertsRaised();
        assertThatThrownBy(() -> pokerGameService.playerAct(id, last.getId(), PlayerAction.CHECK, 0))
                .isInstanceOf(ChipAccountingException.class);
        // The table has not moved on and still holds a hand already paid: that is reported.
        assertThat(accounting.alertsRaised()).isEqualTo(alerts + 1);

        Game after = reload(id);
        assertThat(after.isFinished()).isFalse();
        assertThat(after.getPhase()).isEqualTo(GamePhase.RIVER);
        assertThat(after.getCurrentPlayer().getId()).isEqualTo(last.getId());
        assertThat(after.getCurrentPot()).isEqualTo(40);
        assertThat(after.getPlayers()).allSatisfy(p -> assertThat(p.getChips()).isEqualTo(980));
        assertThat(recordsOf(id)).extracting(HandSettlement::getId).containsExactly(elsewhere.getId());

        // With the conflicting record gone, the same action settles the hand, once.
        settlements.delete(elsewhere);
        pokerGameService.playerAct(id, last.getId(), PlayerAction.CHECK, 0);
        assertThat(reload(id).isFinished()).isTrue();
        assertThat(recordsOf(id)).hasSize(1);
        assertThat(chips(reload(id))).isEqualTo(2000);
    }

    @Test
    @DisplayName("a runout picked up after a restart, by several workers at once, pays out exactly once")
    void runoutRecoveredOnce() throws Exception {
        Game table = dealtTable(3);
        UUID id = table.getId();
        for (int i = 0; i < 3 && table.isHandInProgress() && table.getCurrentPlayer() != null; i++) {
            table = pokerGameService.playerAct(id, table.getCurrentPlayer().getId(), PlayerAction.ALL_IN, 0);
        }
        Game paused = reload(id);
        assertThat(paused.getRunoutNextAt()).as("the runout is under way").isNotNull();
        assertThat(paused.isFinished()).isFalse();

        long alerts = accounting.alertsRaised();
        // The server restarts: what was on the table is only what the database holds. Three
        // clock workers then find the runout due at the same moment, again and again.
        for (int round = 0; round < 40 && !reload(id).isFinished(); round++) {
            Thread.sleep(2);
            raceAll(List.of(
                    () -> pokerGameService.advanceRunout(id),
                    () -> pokerGameService.advanceRunout(id),
                    () -> pokerGameService.advanceRunout(id)));
        }

        Game after = reload(id);
        assertThat(after.isFinished()).isTrue();
        assertThat(after.getCommunityCards()).hasSize(5);
        assertThat(after.getRunoutNextAt()).isNull();
        assertThat(after.getCurrentPot()).isZero();
        assertThat(chips(after)).isEqualTo(3000);
        List<HandSettlement> records = recordsOf(id);
        assertThat(records).singleElement().satisfies(r -> {
            assertThat(r.getTotalPaid()).isEqualTo(3000);
            assertThat(r.getRuns()).singleElement()
                    .satisfies(run -> assertThat(run.getBoard().split(" ")).hasSize(5));
            assertThat(r.balances()).isTrue();
        });

        // A late tick after the hand is over changes nothing.
        pokerGameService.advanceRunout(id);
        assertThat(chips(reload(id))).isEqualTo(3000);
        assertThat(recordsOf(id)).hasSize(1);
        assertThat(accounting.alertsRaised()).isEqualTo(alerts);
    }
}
