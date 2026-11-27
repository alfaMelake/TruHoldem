package com.truholdem.service;

import com.truholdem.domain.event.TournamentEvent;
import com.truholdem.model.Game;
import com.truholdem.model.GamePhase;
import com.truholdem.model.Player;
import com.truholdem.model.PlayerAction;
import com.truholdem.model.TableStatus;
import com.truholdem.model.Tournament;
import com.truholdem.model.TournamentRegistration;
import com.truholdem.model.TournamentStatus;
import com.truholdem.model.TournamentTable;
import com.truholdem.repository.GameRepository;
import com.truholdem.repository.TournamentRegistrationRepository;
import com.truholdem.repository.TournamentRepository;
import com.truholdem.repository.TournamentTableRepository;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * A tournament room with no database: the real tournament service, director and poker
 * engine, over repositories that keep their rows in maps.
 *
 * <p>Lets a test register players, start a tournament, play its hands and watch the
 * director settle them, exactly as the server does -- only one step at a time, under the
 * test's control, rather than on a clock.
 */
class TournamentHarness {

    final Map<UUID, Tournament> tournaments = new HashMap<>();
    final Map<UUID, Game> games = new HashMap<>();
    final List<TournamentEvent> events = new ArrayList<>();

    final TournamentRepository tournamentRepository = mock(TournamentRepository.class);
    final GameRepository gameRepository = mock(GameRepository.class);
    final PokerGameService poker;
    final TournamentDirectorService director;
    final TournamentService service;
    final TournamentEvents tournamentEvents;

    TournamentHarness() {
        this(30);
    }

    @SuppressWarnings("unchecked")
    TournamentHarness(int rebuyWindowSeconds) {
        lenient().when(tournamentRepository.findById(any())).thenAnswer(i -> Optional.ofNullable(tournaments.get(i.getArgument(0))));
        lenient().when(tournamentRepository.findByIdForUpdate(any())).thenAnswer(i -> Optional.ofNullable(tournaments.get(i.getArgument(0))));
        lenient().when(tournamentRepository.save(any())).thenAnswer(i -> store(i.getArgument(0)));
        lenient().when(tournamentRepository.saveAndFlush(any())).thenAnswer(i -> store(i.getArgument(0)));
        lenient().when(tournamentRepository.findIdsInProgress()).thenAnswer(i -> tournaments.values().stream()
                .filter(t -> t.getStatus().isInProgress()).map(Tournament::getId).toList());
        lenient().when(tournamentRepository.findIdsDueToStart(any())).thenAnswer(i -> tournaments.values().stream()
                .filter(t -> t.getStatus() == TournamentStatus.REGISTERING && t.getScheduledStartTime() != null
                        && !t.getScheduledStartTime().isAfter(i.getArgument(0)))
                .map(Tournament::getId).toList());

        lenient().when(gameRepository.findById(any())).thenAnswer(i -> Optional.ofNullable(games.get(i.getArgument(0))));
        lenient().when(gameRepository.save(any(Game.class))).thenAnswer(i -> {
            Game game = i.getArgument(0);
            if (game.getId() == null) {
                game.setId(UUID.randomUUID());
            }
            games.put(game.getId(), game);
            return game;
        });
        lenient().when(gameRepository.findByTableStatusInOrderByCreatedAtDesc(any())).thenAnswer(i -> {
            Collection<TableStatus> statuses = i.getArgument(0);
            return games.values().stream().filter(g -> statuses.contains(g.getTableStatus())).toList();
        });

        TournamentTableRepository tableRepository = mock(TournamentTableRepository.class);
        lenient().when(tableRepository.save(any())).thenAnswer(i -> {
            TournamentTable table = i.getArgument(0);
            if (table.getId() == null) {
                setField(table, "id", UUID.randomUUID());
            }
            return table;
        });

        GameMetricsService metrics = mock(GameMetricsService.class);
        lenient().when(metrics.timeActionProcessing(any(Supplier.class)))
                .thenAnswer(i -> ((Supplier<?>) i.getArgument(0)).get());

        poker = new PokerGameService(gameRepository, new HandEvaluator(), mock(HandHistoryService.class),
                mock(PlayerStatisticsService.class), mock(GameNotificationService.class), metrics,
                new TablePresenceService(), 30);

        ApplicationEventPublisher recording = new ApplicationEventPublisher() {
            @Override
            public void publishEvent(Object event) {
                if (event instanceof TournamentEvent te) {
                    events.add(te);
                }
            }
        };

        TournamentLocks locks = new TournamentLocks();
        NoOpTransactions tx = new NoOpTransactions();
        tournamentEvents = new TournamentEvents(recording, mock(com.truholdem.repository.TournamentEventRecordRepository.class));
        director = new TournamentDirectorService(tournamentRepository, tableRepository, gameRepository, poker, tournamentEvents,
                locks, tx, 0, rebuyWindowSeconds, 15);
        TournamentRegistrationRepository registrationRepository = mock(TournamentRegistrationRepository.class);
        lenient().when(registrationRepository.save(any())).thenAnswer(i -> {
            TournamentRegistration reg = i.getArgument(0);
            if (reg.getId() == null) {
                setField(reg, "id", UUID.randomUUID());
            }
            return reg;
        });
        service = new TournamentService(tournamentRepository, registrationRepository,
                mock(TournamentTableRepository.class), tournamentEvents, director, locks, tx);
    }

    // ------------------------------------------------------------------ setup --

    /** Registers {@code count} players named p0, p1, ... and returns their account ids. */
    List<UUID> register(Tournament t, int count) {
        List<UUID> ids = new ArrayList<>();
        int offset = t.getRegistrations().size();
        for (int i = 0; i < count; i++) {
            UUID id = UUID.randomUUID();
            service.registerPlayer(t.getId(), id, "p" + (offset + i));
            ids.add(id);
        }
        return ids;
    }

    Tournament save(Tournament t) {
        return store(t);
    }

    Tournament reload(Tournament t) {
        return tournaments.get(t.getId());
    }

    // ------------------------------------------------------------------- play --

    /** One round of the director's work. */
    void direct(Tournament t) {
        director.processTournament(t.getId());
    }

    /** The poker table a tournament table is dealt at. */
    Game gameOf(TournamentTable table) {
        return games.get(table.getGameId());
    }

    /**
     * Plays out every hand in progress: every player to act moves all in (or calls an all-in,
     * or checks), which settles hands fast and busts players quickly.
     */
    void playHandsAllIn(Tournament t) {
        for (TournamentTable table : t.getActiveTables()) {
            Game game = gameOf(table);
            int guard = 0;
            while (game.getTableStatus() == TableStatus.RUNNING && !game.isFinished() && guard++ < 50) {
                Player current = game.getCurrentPlayer();
                if (current == null || !current.canAct()) {
                    break;
                }
                PlayerAction action = current.getChips() > 0 ? PlayerAction.ALL_IN : PlayerAction.CHECK;
                poker.playerAct(game.getId(), current.getId(), action, 0);
            }
        }
    }

    /** Plays out every hand in progress with everybody folding to the big blind. */
    void playHandsFolding(Tournament t) {
        for (TournamentTable table : t.getActiveTables()) {
            Game game = gameOf(table);
            int guard = 0;
            while (game.getTableStatus() == TableStatus.RUNNING && !game.isFinished() && guard++ < 50) {
                Player current = game.getCurrentPlayer();
                if (current == null || !current.canAct()) {
                    break;
                }
                boolean free = game.getCurrentBet() - current.getBetAmount() <= 0;
                poker.playerAct(game.getId(), current.getId(), free ? PlayerAction.CHECK : PlayerAction.FOLD, 0);
            }
        }
    }

    /** Directs and plays all-in hands until the tournament is over, or the round limit. */
    int playToTheEnd(Tournament t, int maxRounds) {
        int rounds = 0;
        while (reload(t).getStatus() != TournamentStatus.COMPLETED && rounds++ < maxRounds) {
            direct(t);
            playHandsAllIn(reload(t));
        }
        return rounds;
    }

    /** Every chip in the tournament: on tables, and bought but not yet on a table. */
    long chipsInPlay(Tournament t) {
        return t.getRegistrations().stream()
                .filter(TournamentRegistration::isActive)
                .mapToLong(r -> r.getCurrentChips() + r.getPendingChips())
                .sum();
    }

    /** Chips actually sitting at the tournament's tables, live hands included. */
    long chipsOnTables(Tournament t) {
        long total = 0;
        for (TournamentTable table : t.getActiveTables()) {
            Game game = gameOf(table);
            total += game.getPlayers().stream().mapToLong(Player::getChips).sum() + game.getCurrentPot();
        }
        return total;
    }

    /** Ends the current level now, as though its time had run out. */
    void expireLevel(Tournament t) {
        setField(t, "levelStartTime", Instant.now().minusSeconds(t.getLevelDurationSeconds() + 1));
    }

    void expireBreak(Tournament t) {
        setField(t, "breakEndsAt", Instant.now().minusSeconds(1));
    }

    <E extends TournamentEvent> List<E> eventsOf(Class<E> type) {
        return events.stream().filter(type::isInstance).map(type::cast).toList();
    }

    boolean allBetweenHands(Tournament t) {
        return t.getActiveTables().stream().allMatch(tt -> gameOf(tt).getTableStatus() != TableStatus.RUNNING
                || gameOf(tt).getPhase() == GamePhase.SHOWDOWN);
    }

    // --------------------------------------------------------------- plumbing --

    private Tournament store(Tournament t) {
        if (t.getId() == null) {
            setField(t, "id", UUID.randomUUID());
        }
        for (TournamentTable table : t.getTables()) {
            if (table.getId() == null) {
                setField(table, "id", UUID.randomUUID());
            }
        }
        for (TournamentRegistration reg : t.getRegistrations()) {
            if (reg.getId() == null) {
                setField(reg, "id", UUID.randomUUID());
            }
        }
        tournaments.put(t.getId(), t);
        return t;
    }

    static void setField(Object target, String name, Object value) {
        try {
            Class<?> type = target.getClass();
            Field field = null;
            while (field == null && type != null) {
                try {
                    field = type.getDeclaredField(name);
                } catch (NoSuchFieldException e) {
                    type = type.getSuperclass();
                }
            }
            if (field == null) {
                throw new IllegalArgumentException("No field " + name);
            }
            field.setAccessible(true);
            field.set(target, value);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Transactions that do nothing: the maps are the database. */
    static class NoOpTransactions extends AbstractPlatformTransactionManager {
        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }
}
