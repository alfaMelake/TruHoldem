package com.truholdem.integration;

import com.truholdem.config.TestConfig;
import com.truholdem.config.TestSecurityConfig;
import com.truholdem.dto.AdminTournamentDto;
import com.truholdem.dto.CreateTournamentRequest;
import com.truholdem.model.Game;
import com.truholdem.model.Player;
import com.truholdem.model.PlayerAction;
import com.truholdem.model.RegistrationStatus;
import com.truholdem.model.TableStatus;
import com.truholdem.model.Tournament;
import com.truholdem.model.TournamentEventRecord;
import com.truholdem.model.TournamentRegistration;
import com.truholdem.model.TournamentStatus;
import com.truholdem.model.TournamentTable;
import com.truholdem.model.TournamentType;
import com.truholdem.repository.AdminAuditRepository;
import com.truholdem.repository.GameRepository;
import com.truholdem.repository.TournamentEventRecordRepository;
import com.truholdem.repository.TournamentRegistrationRepository;
import com.truholdem.repository.TournamentRepository;
import com.truholdem.repository.TournamentTableRepository;
import com.truholdem.service.AdminTournamentService;
import com.truholdem.service.PokerGameService;
import com.truholdem.service.TournamentActor;
import com.truholdem.service.TournamentDirectorService;
import com.truholdem.service.TournamentEvents;
import com.truholdem.service.TournamentLocks;
import com.truholdem.service.TournamentService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Tournaments against a real database, with real transactions and real threads: what has to
 * hold when requests arrive together, when more than one server runs the tournament director,
 * when a transaction is rolled back, and when the server was down.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import({ TestConfig.class, TestSecurityConfig.class })
@TestPropertySource(properties = {
        "app.tournament.deal-delay-seconds=0",
        "app.table.turn-seconds=60",
        // Its all-in boards are run out by the table clock, as on a server: it ticks here, while
        // the other tests' contexts keep theirs still (application-test.properties).
        "app.table.tick-ms=1000",
        // ...and on a database of its own: the other contexts share one, where a running clock
        // would deal and run out boards at their tables.
        "spring.datasource.url=jdbc:h2:mem:truholdem_tournaments;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;"
                + "DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;LOCK_TIMEOUT=10000"
})
@DisplayName("Tournaments against the database")
class TournamentDatabaseIntegrationTest {

    @Autowired private TournamentService service;
    @Autowired private AdminTournamentService admin;
    @Autowired private TournamentRepository tournaments;
    @Autowired private TournamentRegistrationRepository registrations;
    @Autowired private TournamentTableRepository tables;
    @Autowired private TournamentEventRecordRepository eventRecords;
    @Autowired private AdminAuditRepository audit;
    @Autowired private TournamentDirectorService director;
    @Autowired private TournamentEvents events;
    @Autowired private PokerGameService poker;
    @Autowired private GameRepository games;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private SimpMessagingTemplate messaging;

    private TransactionTemplate tx;
    private final UUID organiserId = UUID.randomUUID();
    private TournamentActor organiser;
    private final TournamentActor administrator = TournamentActor.admin(UUID.randomUUID(), "floor");

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(transactionManager);
        organiser = TournamentActor.player(organiserId, "organiser");
    }

    private Tournament create(CreateTournamentRequest request) {
        return service.createTournament(request, organiser);
    }

    private Tournament read(UUID id) {
        return service.getTournament(id);
    }

    private List<Object> raceAll(List<Callable<Object>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<Object> task : tasks) {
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
            for (Future<Object> f : futures) {
                results.add(f.get(60, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("ten players racing for the last four places: exactly four get in")
    void raceForTheLastPlaces() throws Exception {
        Tournament t = create(CreateTournamentRequest.builder("Race", TournamentType.FREEZEOUT).players(2, 4).build());
        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            UUID player = UUID.randomUUID();
            String name = "racer" + i;
            tasks.add(() -> service.registerPlayer(t.getId(), player, name));
        }
        List<Object> results = raceAll(tasks);
        assertThat(results.stream().filter(TournamentRegistration.class::isInstance)).hasSize(4);
        assertThat(read(t.getId()).getEntryCount()).isEqualTo(4);
    }

    @Test
    @DisplayName("one account registering six times at once has one entry")
    void sameAccountAtOnce() throws Exception {
        Tournament t = create(CreateTournamentRequest.builder("Dupes", TournamentType.FREEZEOUT).players(2, 9).build());
        UUID player = UUID.randomUUID();
        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            tasks.add(() -> service.registerPlayer(t.getId(), player, "twin"));
        }
        raceAll(tasks);
        assertThat(read(t.getId()).getEntryCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("the database itself refuses a second active entry, or a repeated entry number, for one player")
    void databaseConstraints() {
        Tournament t = create(CreateTournamentRequest.builder("Keys", TournamentType.REENTRY).players(2, 9)
                .lateRegistration(2).build());
        UUID player = UUID.randomUUID();
        service.registerPlayer(t.getId(), player, "keyholder");

        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            Tournament managed = tournaments.findById(t.getId()).orElseThrow();
            registrations.saveAndFlush(new TournamentRegistration(managed, player, "keyholder", 2));
        })).isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            Tournament managed = tournaments.findById(t.getId()).orElseThrow();
            registrations.saveAndFlush(new TournamentRegistration(managed, player, "keyholder", 1));
        })).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("a registration rolled back sends nothing; one committed is sent, numbered after the last")
    void eventsOnlyAfterCommit() {
        Tournament t = create(CreateTournamentRequest.builder("Commit", TournamentType.FREEZEOUT).players(2, 9).build());
        clearInvocations(messaging);

        tx.executeWithoutResult(status -> {
            service.registerPlayer(t.getId(), UUID.randomUUID(), "ghost");
            status.setRollbackOnly();
        });
        verify(messaging, never()).convertAndSend(eq("/topic/tournament/" + t.getId()), any(Object.class));
        assertThat(read(t.getId()).getEntryCount()).isZero();

        service.registerPlayer(t.getId(), UUID.randomUUID(), "real");
        verify(messaging, atLeastOnce()).convertAndSend(eq("/topic/tournament/" + t.getId()), any(Object.class));
        List<TournamentEventRecord> log = eventRecords.findByTournamentIdOrderBySequenceDesc(t.getId(), PageRequest.of(0, 10));
        assertThat(log.get(0).getType()).isEqualTo("PLAYER_REGISTERED");
        assertThat(log.get(0).getSequence()).isEqualTo(read(t.getId()).getEventSequence());
    }

    @Test
    @DisplayName("two servers' directors running at once play a tournament to a correct finish")
    void twoDirectors() throws Exception {
        Tournament t = create(CreateTournamentRequest.builder("Two servers", TournamentType.FREEZEOUT)
                .players(2, 20).seats(6).startingChips(500).buyIn(100).build());
        for (int i = 0; i < 12; i++) {
            service.registerPlayer(t.getId(), UUID.randomUUID(), "p" + i);
        }
        service.startTournament(t.getId(), organiser);

        // Another server: its own in-process locks, the same database.
        TournamentDirectorService other = new TournamentDirectorService(tournaments, tables, games, poker, events,
                new TournamentLocks(), transactionManager, 0, 30, 15);
        AtomicBoolean done = new AtomicBoolean(false);
        Instant deadline = Instant.now().plusSeconds(150);
        List<Callable<Object>> loops = List.of(
                () -> directLoop(director, t.getId(), done, deadline),
                () -> directLoop(other, t.getId(), done, deadline),
                () -> playLoop(t.getId(), done, deadline));
        raceAll(loops);

        Tournament end = read(t.getId());
        assertThat(end.getStatus()).isEqualTo(TournamentStatus.COMPLETED);
        assertPlacesComplete(end);
        assertThat(end.getPrizesAwarded()).isEqualTo(1200);
        List<TournamentEventRecord> log = new ArrayList<>(eventRecords.findByTournamentIdOrderBySequenceDesc(t.getId(),
                PageRequest.of(0, 5000)));
        assertThat(log).isNotEmpty();
        assertThat(log.get(0).getSequence()).isEqualTo(log.size()).isEqualTo(end.getEventSequence());
    }

    private Object directLoop(TournamentDirectorService d, UUID id, AtomicBoolean done, Instant deadline) {
        while (!done.get() && Instant.now().isBefore(deadline)) {
            try {
                d.processTournament(id);
            } catch (Exception ignored) {
                // A clash with the other server or a player's action: the next round redoes it.
            }
            if (read(id).getStatus() == TournamentStatus.COMPLETED) {
                done.set(true);
            }
            sleep(20);
        }
        return null;
    }

    private Object playLoop(UUID id, AtomicBoolean done, Instant deadline) {
        while (!done.get() && Instant.now().isBefore(deadline)) {
            Tournament t = read(id);
            for (TournamentTable table : t.getActiveTables()) {
                try {
                    Game game = poker.getGame(table.getGameId()).orElse(null);
                    if (game == null || game.getTableStatus() != TableStatus.RUNNING || game.isFinished()) {
                        continue;
                    }
                    Player current = game.getCurrentPlayer();
                    if (current == null || !current.canAct()) {
                        continue;
                    }
                    PlayerAction action = current.getChips() > 0 ? PlayerAction.ALL_IN : PlayerAction.CHECK;
                    poker.playerAct(game.getId(), current.getId(), action, 0);
                } catch (Exception ignored) {
                    // Out of turn after a director round moved on, or an optimistic clash: try again.
                }
            }
            sleep(10);
        }
        return null;
    }

    @Test
    @DisplayName("after a restart, the level keeps the time it had when the server went down")
    void restartGivesTheTimeBack() {
        Tournament t = create(CreateTournamentRequest.builder("Restart", TournamentType.FREEZEOUT).players(2, 9)
                .levelMinutes(15).build());
        service.registerPlayer(t.getId(), UUID.randomUUID(), "a");
        service.registerPlayer(t.getId(), UUID.randomUUID(), "b");
        service.startTournament(t.getId(), organiser);

        // The server stopped two minutes ago, five minutes before the end of level 1.
        Instant stopped = Instant.now().minusSeconds(120);
        tx.executeWithoutResult(s -> {
            Tournament managed = tournaments.findById(t.getId()).orElseThrow();
            managed.setClockCheckedAt(stopped);
            ReflectionTestUtils.setField(managed, "levelStartTime", stopped.minus(Duration.ofMinutes(10)));
            tournaments.save(managed);
        });

        director.processTournament(t.getId());
        Tournament after = read(t.getId());
        assertThat(after.getCurrentLevel()).isEqualTo(1);
        assertThat(after.getSecondsLeftInLevel(Instant.now())).isBetween(295L, 300L);
        assertThat(eventRecords.findByTournamentIdOrderBySequenceDesc(t.getId(), PageRequest.of(0, 50)))
                .anyMatch(e -> e.getType().equals("CLOCK_RESUMED"));
    }

    @Test
    @DisplayName("an administrator's exceptional actions: void a stuck hand, disqualify, move chips -- each audited, the books still balanced")
    void administratorActions() {
        Tournament t = create(CreateTournamentRequest.builder("Floor", TournamentType.FREEZEOUT).players(2, 9)
                .startingChips(1000).buyIn(100).build());
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            UUID id = UUID.randomUUID();
            ids.add(id);
            service.registerPlayer(t.getId(), id, "f" + i);
        }
        service.startTournament(t.getId(), organiser);
        director.processTournament(t.getId());

        admin.pause(t.getId(), "Investigating a report", administrator);
        Tournament paused = read(t.getId());
        TournamentTable table = paused.getActiveTables().get(0);
        Game game = poker.getGame(table.getGameId()).orElseThrow();
        if (game.getTableStatus() == TableStatus.RUNNING && !game.isFinished()) {
            admin.voidHand(t.getId(), table.getId(), "Interrupted hand", administrator);
        }
        director.processTournament(t.getId());

        Map<UUID, UUID> entryByPlayer = new HashMap<>();
        read(t.getId()).getRegistrations().forEach(r -> entryByPlayer.put(r.getPlayerId(), r.getId()));
        assertThatThrownBy(() -> admin.disqualify(t.getId(), entryByPlayer.get(ids.get(0)), " ", administrator))
                .as("a reason is required").isInstanceOf(IllegalArgumentException.class);
        admin.disqualify(t.getId(), entryByPlayer.get(ids.get(0)), "Collusion", administrator);
        admin.transferChips(t.getId(), entryByPlayer.get(ids.get(1)), entryByPlayer.get(ids.get(2)), 100,
                "Mis-settled pot", administrator);
        assertThatThrownBy(() -> admin.transferChips(t.getId(), entryByPlayer.get(ids.get(1)),
                entryByPlayer.get(ids.get(2)), 100000, "Too much", administrator))
                .isInstanceOf(IllegalArgumentException.class);
        admin.resume(t.getId(), "Resolved", administrator);
        director.processTournament(t.getId());

        Tournament after = read(t.getId());
        TournamentRegistration dq = after.getRegistrations().stream().filter(r -> r.getPlayerId().equals(ids.get(0)))
                .findFirst().orElseThrow();
        assertThat(dq.getStatus()).isEqualTo(RegistrationStatus.DISQUALIFIED);
        assertThat(dq.getChipsRemoved()).isPositive();
        assertThat(dq.getFinishPosition()).as("placed: the field is final").isEqualTo(4);

        AdminTournamentDto.Detail detail = admin.detail(t.getId());
        assertThat(detail.integrity().chipsAccountedFor()).isEqualTo(detail.integrity().chipsExpected());
        assertThat(detail.integrity().ok()).isTrue();
        assertThat(audit.findByTournamentIdOrderByCreatedAtDesc(t.getId(), PageRequest.of(0, 20)))
                .extracting(a -> a.getAction())
                .contains("TOURNAMENT_PAUSED", "ENTRY_DISQUALIFIED", "CHIPS_CORRECTED", "TOURNAMENT_RESUMED")
                .doesNotContain("CHIPS_CORRECTED_TWICE");
        assertThat(audit.findByTournamentIdOrderByCreatedAtDesc(t.getId(), PageRequest.of(0, 20)))
                .allMatch(a -> "floor".equals(a.getActorName()));
    }

    private static void assertPlacesComplete(Tournament t) {
        TreeMap<Integer, Integer> counts = new TreeMap<>();
        t.getRegistrations().forEach(r -> {
            assertThat(r.getFinishPosition()).as("%s placed", r.getPlayerName()).isNotNull();
            counts.merge(r.getFinishPosition(), 1, Integer::sum);
        });
        Map<Integer, Integer> covered = new HashMap<>();
        counts.forEach((place, count) -> {
            for (int p = place; p < place + count; p++) {
                covered.merge(p, 1, Integer::sum);
            }
        });
        for (int p = 1; p <= t.getEntryCount(); p++) {
            assertThat(covered.get(p)).as("place %d in %s", p, counts).isEqualTo(1);
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
