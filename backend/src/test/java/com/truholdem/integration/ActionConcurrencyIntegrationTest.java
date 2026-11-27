package com.truholdem.integration;

import static org.assertj.core.api.Assertions.assertThat;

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

import com.truholdem.config.TestConfig;
import com.truholdem.config.TestSecurityConfig;
import com.truholdem.model.Game;
import com.truholdem.model.Player;
import com.truholdem.model.PlayerAction;
import com.truholdem.repository.GameRepository;
import com.truholdem.service.PokerGameService;

/**
 * Actions arriving at the same moment, against a real database: double clicks, a resent
 * request, two tabs, a player racing their own turn clock. Each runs in its own committed
 * transaction on its own thread, as concurrent requests do.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import({ TestConfig.class, TestSecurityConfig.class })
@DisplayName("Actions at the same moment")
class ActionConcurrencyIntegrationTest {

    @Autowired
    private PokerGameService pokerGameService;
    @Autowired
    private GameRepository gameRepository;

    private final List<UUID> tables = new ArrayList<>();

    @AfterEach
    void removeTables() {
        tables.forEach(gameRepository::deleteById);
    }

    /** A 10/20 table with three players on 1000, its first hand dealt: the first seat is to act. */
    private Game dealtTable() {
        Game table = pokerGameService.createTable("Action Race", 6, 10, 20);
        tables.add(table.getId());
        for (int i = 0; i < 3; i++) {
            pokerGameService.joinTable(table.getId(), "racer" + i + "-" + UUID.randomUUID().toString().substring(0, 4),
                    1000, UUID.randomUUID());
        }
        return pokerGameService.startTableHand(table.getId());
    }

    private Game reload(UUID id) {
        return pokerGameService.loadGame(id).orElseThrow();
    }

    private static int chips(Game table) {
        return table.getPlayers().stream().mapToInt(Player::getChips).sum() + table.getCurrentPot();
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
    @DisplayName("the same call sent five times at once is applied once")
    void sameActionManyTimes() throws Exception {
        Game table = dealtTable();
        UUID tableId = table.getId();
        Player first = table.getCurrentPlayer();
        int before = chips(table);
        int sequence = table.getActionSequence();

        List<Callable<Game>> clicks = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            clicks.add(() -> pokerGameService.playerAct(tableId, first.getId(), PlayerAction.CALL, 0, "same-click", sequence));
        }
        List<Object> results = raceAll(clicks);

        Game after = reload(tableId);
        Player them = after.getPlayers().stream().filter(p -> p.getId().equals(first.getId())).findFirst().orElseThrow();
        assertThat(them.getBetAmount()).isEqualTo(20);
        assertThat(them.getChips()).isEqualTo(980);
        assertThat(after.getCurrentPot()).isEqualTo(50);
        assertThat(chips(after)).isEqualTo(before);
        assertThat(after.getCurrentPlayer().getId()).isNotEqualTo(first.getId());
        // The rest were recognised as repeats, refused as stale, or lost the race for the row.
        assertThat(results.stream().filter(r -> !(r instanceof Game)))
                .allSatisfy(r -> assertThat(r).isInstanceOfAny(
                        IllegalStateException.class, ObjectOptimisticLockingFailureException.class));
    }

    @Test
    @DisplayName("a call and a fold sent at the same moment from two tabs: exactly one of them happens")
    void twoTabs() throws Exception {
        Game table = dealtTable();
        UUID tableId = table.getId();
        Player first = table.getCurrentPlayer();
        int before = chips(table);
        int sequence = table.getActionSequence();

        List<Object> results = raceAll(List.of(
                () -> pokerGameService.playerAct(tableId, first.getId(), PlayerAction.CALL, 0, "tab-1", sequence),
                () -> pokerGameService.playerAct(tableId, first.getId(), PlayerAction.FOLD, 0, "tab-2", sequence)));

        Game after = reload(tableId);
        Player them = after.getPlayers().stream().filter(p -> p.getId().equals(first.getId())).findFirst().orElseThrow();
        boolean called = them.getBetAmount() == 20 && !them.isFolded();
        boolean folded = them.isFolded() && them.getBetAmount() == 0;
        assertThat(called ^ folded).as("exactly one of call and fold happened").isTrue();
        assertThat(chips(after)).isEqualTo(before);
        assertThat(results.stream().filter(Game.class::isInstance)).hasSize(1);
    }

    @Test
    @DisplayName("the player's own action and the turn clock's at the same moment: only one applies")
    void playerAndClock() throws Exception {
        Game table = dealtTable();
        UUID tableId = table.getId();
        Player first = table.getCurrentPlayer();
        int sequence = table.getActionSequence();
        // The turn has just run out.
        Game expired = reload(tableId);
        expired.setTurnEndsAt(java.time.Instant.now().minusSeconds(1));
        gameRepository.save(expired);

        raceAll(List.of(
                () -> pokerGameService.playerAct(tableId, first.getId(), PlayerAction.CALL, 0, "late-call", sequence),
                () -> pokerGameService.playerActOnTimeout(tableId, first.getId(), PlayerAction.FOLD, sequence)));

        Game after = reload(tableId);
        Player them = after.getPlayers().stream().filter(p -> p.getId().equals(first.getId())).findFirst().orElseThrow();
        boolean called = them.getBetAmount() == 20 && !them.isFolded();
        boolean folded = them.isFolded() && them.getBetAmount() == 0;
        assertThat(called ^ folded).as("either the call or the timeout, never both").isTrue();
        assertThat(after.getActionSequence()).isEqualTo(sequence + 1);
    }
}
