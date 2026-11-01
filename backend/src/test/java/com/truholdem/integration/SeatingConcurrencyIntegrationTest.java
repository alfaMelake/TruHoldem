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
import com.truholdem.repository.GameRepository;
import com.truholdem.service.PokerGameService;
import com.truholdem.service.TableSeatingService;

/**
 * Players sitting down at the same moment, against a real database.
 *
 * <p>Not transactional, unlike most integration tests here: the point is what happens
 * when separate transactions commit against each other, so each seating has to really
 * commit, on its own thread, as it does when two browsers press Join together.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import({ TestConfig.class, TestSecurityConfig.class })
@DisplayName("Seating at the same moment")
class SeatingConcurrencyIntegrationTest {

    @Autowired
    private PokerGameService pokerGameService;

    @Autowired
    private TableSeatingService seatingService;

    @Autowired
    private GameRepository gameRepository;

    private final List<UUID> tables = new ArrayList<>();

    @AfterEach
    void removeTables() {
        tables.forEach(gameRepository::deleteById);
    }

    private Game newTable() {
        Game table = pokerGameService.createTable("Race Table", 6, 10, 20);
        tables.add(table.getId());
        return table;
    }

    /** Runs every task at once, released together, and collects what each one did. */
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
    @DisplayName("gives one seat to exactly one of the players reaching for it")
    void givesOneSeatToOnePlayer() throws Exception {
        Game table = newTable();
        List<Callable<Game>> grabs = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            String name = "racer" + i;
            grabs.add(() -> seatingService.takeSeat(table.getId(), name, 1000, UUID.randomUUID(), 2));
        }

        List<Object> results = raceAll(grabs);

        Game after = pokerGameService.getGame(table.getId()).orElseThrow();
        assertThat(after.getPlayers()).hasSize(1);
        assertThat(after.getPlayers().get(0).getSeatPosition()).isEqualTo(2);

        long seated = results.stream().filter(Game.class::isInstance).count();
        assertThat(seated).isEqualTo(1);
        // Everyone else was told the seat had gone -- never seated anywhere else, never a 500.
        assertThat(results.stream().filter(r -> !(r instanceof Game)))
                .allSatisfy(r -> assertThat(r).isInstanceOfAny(
                        IllegalStateException.class, ObjectOptimisticLockingFailureException.class));
    }

    @Test
    @DisplayName("seats every player taking a different seat at the same moment")
    void seatsEveryoneInDifferentSeats() throws Exception {
        Game table = newTable();
        List<Callable<Game>> grabs = new ArrayList<>();
        for (int seat = 0; seat < 4; seat++) {
            String name = "player" + seat;
            int chosen = seat;
            grabs.add(() -> seatingService.takeSeat(table.getId(), name, 1000, UUID.randomUUID(), chosen));
        }

        List<Object> results = raceAll(grabs);

        assertThat(results).allSatisfy(r -> assertThat(r).isInstanceOf(Game.class));
        Game after = pokerGameService.getGame(table.getId()).orElseThrow();
        assertThat(after.getPlayers()).extracting(Player::getSeatPosition).containsExactlyInAnyOrder(0, 1, 2, 3);
    }

    @Test
    @DisplayName("seats one account once, however many times it presses Join together")
    void seatsOneAccountOnce() throws Exception {
        Game table = newTable();
        UUID account = UUID.randomUUID();
        List<Callable<Game>> grabs = new ArrayList<>();
        for (int seat = 0; seat < 4; seat++) {
            int chosen = seat;
            grabs.add(() -> seatingService.takeSeat(table.getId(), "eager", 1000, account, chosen));
        }

        raceAll(grabs);

        Game after = pokerGameService.getGame(table.getId()).orElseThrow();
        assertThat(after.getPlayers()).hasSize(1);
    }
}
