package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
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
import com.truholdem.model.PotShare;
import com.truholdem.repository.GameRepository;

/**
 * Thousands of random hands, checking after every single step that the table still adds up
 * and is never in a contradictory state.
 *
 * <p>The actions are random -- legal and illegal alike -- at cash tables (with straddles,
 * players sitting down mid-session, sitting out, coming back, posting, and leaving mid-hand)
 * and at tournament tables with antes. Whatever happens, the chips on the table plus the pot
 * must always equal what the table started the hand with; the pot must be empty when a hand
 * ends, and every chip in it must have been paid to somebody; no seat may be in a
 * contradictory state; and a hand must never be left with nobody able to move it on.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Chip conservation under random play")
class ChipConservationFuzzTest {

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
    private final Map<UUID, Game> store = new HashMap<>();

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
            store.put(game.getId(), game);
            return game;
        });
        lenient().when(gameRepository.findById(any(UUID.class)))
                .thenAnswer(invocation -> Optional.ofNullable(store.get((UUID) invocation.getArgument(0))));
        service = new PokerGameService(gameRepository, new HandEvaluator(), handHistoryService,
                playerStatisticsService, notificationService, metricsService, new TablePresenceService(), 40);
    }

    @Test
    @DisplayName("keeps every chip, every step, over 3,000 random hands")
    void conservesChips() {
        Random rnd = new Random(20261126L);
        int hands = 0;
        int actions = 0;
        while (hands < 3000) {
            boolean tournament = rnd.nextInt(4) == 0;
            Game t = tournament ? tournamentTable(rnd) : cashTable(rnd);
            for (int hand = 0; hand < 30 && hands < 3000; hand++) {
                if (!tournament) {
                    shuffleSeats(t, rnd);
                }
                if (service.readyPlayerCount(t) < 2) {
                    break;
                }
                if (tournament) {
                    service.startTournamentHand(t.getId(), 10, 20, rnd.nextBoolean() ? 20 : 0);
                } else {
                    service.startTableHand(t.getId());
                }
                hands++;
                int total = chips(t);
                assertClean(t, total, "after the deal");

                for (int step = 0; step < 300 && t.isHandInProgress(); step++) {
                    if (!tournament && rnd.nextInt(100) < 3) {
                        List<Player> in = t.getPlayers().stream().filter(p -> !p.isFolded()).toList();
                        Player leaver = in.get(rnd.nextInt(in.size()));
                        service.leaveTable(t.getId(), leaver.getId());
                        if (!t.getPlayers().contains(leaver)) {
                            // Their leaving ended the hand, so the seat went at once -- and with
                            // it their stack, which leaves the table with them (there is no wallet).
                            total -= leaver.getChips();
                        }
                        assertClean(t, total, "after a player left");
                        continue;
                    }
                    if (t.getRunoutNextAt() != null) {
                        break;
                    }
                    Player current = t.getCurrentPlayer();
                    if (t.isStraddleOpen()) {
                        service.decideStraddle(t.getId(), current.getId(), rnd.nextBoolean());
                    } else {
                        tryAction(t, current, rnd);
                    }
                    actions++;
                    assertClean(t, total, "after an action");
                }
                assertThat(t.isHandInProgress()).as("hand %d finished", hands).isFalse();
                assertThat(t.getCurrentPot()).as("pot after the hand").isZero();
                assertThat(chips(t)).as("chips after the hand").isEqualTo(total);
                int paid = t.getPotShares().stream()
                        .filter(s -> s.getWon() > 0).mapToInt(PotShare::getWon).sum();
                int pots = t.getPotShares().stream()
                        .map(s -> s.getPotIndex() + ":" + s.getPotAmount()).distinct()
                        .mapToInt(s -> Integer.parseInt(s.split(":")[1])).sum();
                assertThat(paid).as("every pot paid in full").isEqualTo(pots);
            }
        }
        assertThat(actions).isGreaterThan(5000);
    }

    private Game cashTable(Random rnd) {
        service.setStraddles(rnd.nextBoolean());
        Game t = service.createTable("Fuzz", 9, 10, 20);
        int players = 2 + rnd.nextInt(7);
        for (int i = 0; i < players; i++) {
            service.joinTable(t.getId(), "P" + i, 50 + rnd.nextInt(3000), UUID.randomUUID());
        }
        return t;
    }

    private Game tournamentTable(Random rnd) {
        Game t = service.createTournamentTable(UUID.randomUUID(), "Fuzz T", 9, 10, 20, 0);
        int players = 2 + rnd.nextInt(7);
        for (int i = 0; i < players; i++) {
            service.seatTournamentPlayer(t.getId(), UUID.randomUUID(), "T" + i, 50 + rnd.nextInt(3000), -1);
        }
        return t;
    }

    /** Between hands at a cash table: somebody sits down, sits out, comes back, or posts. */
    private void shuffleSeats(Game t, Random rnd) {
        int roll = rnd.nextInt(10);
        List<Player> seated = t.getPlayers().stream().filter(p -> !p.isLeaving()).toList();
        if (roll == 0 && t.getOpenSeats() > 0) {
            service.joinTable(t.getId(), "N" + UUID.randomUUID().toString().substring(0, 6),
                    100 + rnd.nextInt(2000), UUID.randomUUID());
        } else if (roll == 1 && !seated.isEmpty()) {
            Player p = seated.get(rnd.nextInt(seated.size()));
            service.setSittingOut(t.getId(), p.getId(), !p.isAway());
        } else if (roll == 2) {
            seated.stream().filter(Player::isWaitingForBigBlind).findFirst()
                    .ifPresent(p -> service.postBlindNow(t.getId(), p.getId(), true));
        }
    }

    private void tryAction(Game t, Player current, Random rnd) {
        int bb = t.getBigBlind();
        int r = rnd.nextInt(100);
        PlayerAction action;
        int amount = 0;
        if (r < 15) {
            action = PlayerAction.FOLD;
        } else if (r < 40) {
            action = PlayerAction.CHECK;
        } else if (r < 70) {
            action = PlayerAction.CALL;
        } else if (r < 82) {
            action = PlayerAction.RAISE;
            amount = t.getCurrentBet() + bb * (1 + rnd.nextInt(10));
        } else if (r < 92) {
            action = PlayerAction.BET;
            amount = bb * (1 + rnd.nextInt(10));
        } else {
            action = PlayerAction.ALL_IN;
        }
        try {
            service.playerAct(t.getId(), current.getId(), action, amount);
        } catch (IllegalStateException | IllegalArgumentException refused) {
            // Refused as it should be: answer with what is always allowed.
            PlayerAction fallback = t.getCurrentBet() > current.getBetAmount() ? PlayerAction.FOLD : PlayerAction.CHECK;
            service.playerAct(t.getId(), current.getId(), fallback, 0);
        }
    }

    private static int chips(Game t) {
        return t.getPlayers().stream().mapToInt(Player::getChips).sum() + t.getCurrentPot();
    }

    private static void assertClean(Game t, int total, String when) {
        assertThat(chips(t)).as("chips " + when).isEqualTo(total);
        assertThat(t.stateViolations()).as("state " + when).isEmpty();
    }
}
