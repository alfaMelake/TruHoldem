package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.truholdem.dto.GameViewDto;
import com.truholdem.dto.PlayerViewDto;
import com.truholdem.model.Card;
import com.truholdem.model.Game;
import com.truholdem.model.GameUpdateType;
import com.truholdem.model.HandHistory;
import com.truholdem.model.HandSettlement;
import com.truholdem.model.Player;
import com.truholdem.model.PlayerAction;
import com.truholdem.model.Pots;
import com.truholdem.model.RunItChoice;
import com.truholdem.model.RunItOutcome;
import com.truholdem.model.Suit;
import com.truholdem.model.Value;
import com.truholdem.repository.GameRepository;
import com.truholdem.repository.HandSettlementRepository;

/**
 * Running it once or twice, through the service: who is asked and when, the choice made
 * blind with the cards face down, the two boards, and each pot's halves paid on their own
 * boards. Every expected figure is worked out by hand.
 *
 * <p>Blinds 10/20; players sit in seats 0, 1, 2 in the order named, A first, and the first
 * hand puts the button on A. Heads-up, A is the button and small blind and acts first before
 * the flop; three-handed, A acts first before the flop, B posts the small blind, C the big.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Run it once or twice")
class RunItTwiceTest {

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
    @Mock
    private HandSettlementRepository settlementRepository;

    private final List<HandSettlement> records = new ArrayList<>();
    private final List<Game> tables = new ArrayList<>();
    private final Map<String, UUID> users = new HashMap<>();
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
        lenient().when(settlementRepository.save(any(HandSettlement.class))).thenAnswer(invocation -> {
            records.add(invocation.getArgument(0));
            return invocation.getArgument(0);
        });
        lenient().when(settlementRepository.existsByGameIdAndHandNumber(any(UUID.class), anyInt()))
                .thenAnswer(invocation -> records.stream().anyMatch(r -> r.getGameId().equals(invocation.getArgument(0))
                        && r.getHandNumber() == (int) invocation.getArgument(1)));
        service = build(0);
    }

    /** A service that runs boards at once ({@code stepMillis} 0) or a street at a time. */
    private PokerGameService build(long stepMillis) {
        PokerGameService built = new PokerGameService(gameRepository, new HandEvaluator(), handHistoryService,
                playerStatisticsService, notificationService, metricsService, new TablePresenceService(), 40,
                stepMillis, 300, null, new PlayRecorder());
        built.setFirstButton(n -> 0);
        built.setSettlementRecords(settlementRepository);
        built.setRunItTwice(true);
        return built;
    }

    /** No table may be left contradictory, and every settlement must balance. */
    @AfterEach
    void invariants() {
        for (Game table : tables) {
            assertThat(table.stateViolations()).as("state of " + table.getName()).isEmpty();
            assertThat(Pots.accountingProblems(table)).as("chips of " + table.getName()).isEmpty();
        }
        assertThat(records).allSatisfy(r -> assertThat(r.balances()).isTrue());
    }

    // ------------------------------------------------------------------ helpers --

    private Game table(int... stacks) {
        Game table = service.createTable("RIT " + tables.size(), 9, 10, 20);
        lenient().when(gameRepository.findById(table.getId())).thenReturn(Optional.of(table));
        for (int i = 0; i < stacks.length; i++) {
            UUID user = UUID.randomUUID();
            users.put(name(i), user);
            service.joinTable(table.getId(), name(i), stacks[i], user);
        }
        tables.add(table);
        return table;
    }

    private static String name(int i) {
        return String.valueOf((char) ('A' + i));
    }

    private static Player p(Game table, String name) {
        return table.getPlayers().stream().filter(x -> x.getName().equals(name)).findFirst().orElseThrow();
    }

    private static String nameOf(Game table, UUID id) {
        return table.getPlayers().stream().filter(x -> x.getId().equals(id)).findFirst().orElseThrow().getName();
    }

    private void act(Game table, String name, PlayerAction action, int amount) {
        service.playerAct(table.getId(), p(table, name).getId(), action, amount);
    }

    private void choose(Game table, String name, boolean twice) {
        service.decideRunIt(table.getId(), p(table, name).getId(), twice);
    }

    /** Everyone on the clock goes all in, in turn, until nobody is left to act. */
    private void allIn(Game table) {
        for (int i = 0; i < 20 && table.isHandInProgress() && table.getCurrentPlayer() != null; i++) {
            service.playerAct(table.getId(), table.getCurrentPlayer().getId(), PlayerAction.ALL_IN, 0);
        }
    }

    /** Gives each named seat its cards. */
    private static void hands(Game table, String... seatsAndCards) {
        for (int i = 0; i < seatsAndCards.length; i += 2) {
            p(table, seatsAndCards[i]).setHand(new ArrayList<>(cards(seatsAndCards[i + 1])));
        }
    }

    /** Stacks the deck exactly, burns included, then cards nobody will reach. */
    private static void deck(Game table, String order) {
        List<Card> deck = new ArrayList<>(cards(order));
        for (Card spare : cards("2d 2h 2s 3d 3h 3s 4d 4h")) {
            if (!deck.contains(spare)) {
                deck.add(spare);
            }
        }
        table.setDeck(deck);
    }

    private static List<Card> cards(String text) {
        return Arrays.stream(text.trim().split("\\s+")).map(RunItTwiceTest::card).toList();
    }

    private static Card card(String s) {
        Value value = switch (s.charAt(0)) {
            case 'A' -> Value.ACE; case 'K' -> Value.KING; case 'Q' -> Value.QUEEN; case 'J' -> Value.JACK;
            case 'T' -> Value.TEN; case '9' -> Value.NINE; case '8' -> Value.EIGHT; case '7' -> Value.SEVEN;
            case '6' -> Value.SIX; case '5' -> Value.FIVE; case '4' -> Value.FOUR; case '3' -> Value.THREE;
            default -> Value.TWO;
        };
        Suit suit = switch (s.charAt(1)) {
            case 'h' -> Suit.HEARTS; case 'd' -> Suit.DIAMONDS; case 'c' -> Suit.CLUBS; default -> Suit.SPADES;
        };
        return new Card(suit, value);
    }

    private static int chips(Game table) {
        return table.getPlayers().stream().mapToInt(x -> x.getChips() + x.getPendingTopUp()).sum()
                + table.getCurrentPot();
    }

    private HandSettlement record(Game table) {
        return records.stream().filter(r -> r.getGameId().equals(table.getId())
                && r.getHandNumber() == table.getHandNumber()).findFirst().orElseThrow();
    }

    /** What each seat was paid on one run, by name. */
    private static Map<String, Integer> paidOnRun(HandSettlement record, Game table, int run) {
        Map<String, Integer> paid = new HashMap<>();
        record.getPayouts().stream().filter(x -> x.getRunNumber() == run).forEach(x -> paid.merge(
                table.getPlayers().stream().filter(s -> s.getId().equals(x.getPlayerId())).findFirst().orElseThrow()
                        .getName(), x.getAmount(), Integer::sum));
        return paid;
    }

    /** Heads-up, 1000 each, both all in before the flop: the choice is open. */
    private Game headsUpAllInPreflop() {
        Game t = table(1000, 1000);
        service.startTableHand(t.getId());
        act(t, "A", PlayerAction.ALL_IN, 0);
        act(t, "B", PlayerAction.CALL, 0);
        assertThat(t.isRunItDecisionOpen()).isTrue();
        return t;
    }

    /** A wins the first board with aces; B wins the second with three kings. */
    private static void aWinsRunOneBWinsRunTwo(Game t) {
        hands(t, "A", "As Ah", "B", "Ks Kh");
        deck(t, "6c 2c 7d 9h 6d 4s 6h Jc 6s Kd 3c 8h 5c 5d 5h Tc");
    }

    // -------------------------------------------------------------------- tests --

    @Nested
    @DisplayName("being asked")
    class Asked {

        @Test
        @DisplayName("everyone all in is asked before any card is turned over or dealt")
        void askedBeforeAnythingIsShown() {
            Game t = headsUpAllInPreflop();

            assertThat(t.isCardsExposed()).isFalse();
            assertThat(t.getCommunityCards()).isEmpty();
            assertThat(t.getRunoutNextAt()).isNull();
            assertThat(t.getCurrentPot()).isEqualTo(2000);
            assertThat(t.getRunItDeadline()).isAfter(Instant.now().plusSeconds(8));

            // The table sees nobody's cards; each player sees only their own.
            GameViewDto broadcast = GameViewDto.forBroadcast(t);
            assertThat(broadcast.runItDeciding()).isTrue();
            assertThat(broadcast.runItSeconds()).isEqualTo(10);
            assertThat(broadcast.runItSecondsRemaining()).isBetween(8.0, 10.0);
            assertThat(broadcast.players()).allSatisfy(seat -> {
                assertThat(seat.hand()).isEmpty();
                assertThat(seat.revealed()).isFalse();
                assertThat(seat.runItChoice()).isEqualTo("PENDING");
            });
            GameViewDto aSees = GameViewDto.forViewer(t, users.get("A"));
            assertThat(seat(aSees, "A").hand()).hasSize(2);
            assertThat(seat(aSees, "B").hand()).isEmpty();
            verify(notificationService).broadcastRunIt(any(Game.class), eq(GameUpdateType.RUN_IT_OFFERED), any(), any());
        }

        @Test
        @DisplayName("nobody can act while the choice is open")
        void noActionsMeanwhile() {
            Game t = headsUpAllInPreflop();

            assertThatThrownBy(() -> act(t, "A", PlayerAction.CHECK, 0))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(service.passTurnOn(t.getId()).isRunItDecisionOpen()).isTrue();
        }

        @Test
        @DisplayName("a player who has answered is seen to have answered, but not how, until everyone has")
        void choicesAreBlind() {
            Game t = headsUpAllInPreflop();
            choose(t, "A", true);

            assertThat(seat(GameViewDto.forBroadcast(t), "A").runItChoice()).isEqualTo("DECIDED");
            assertThat(seat(GameViewDto.forBroadcast(t), "B").runItChoice()).isEqualTo("PENDING");
            assertThat(seat(GameViewDto.forViewer(t, users.get("A")), "A").runItChoice()).isEqualTo("TWICE");
            assertThat(seat(GameViewDto.forViewer(t, users.get("B")), "A").runItChoice()).isEqualTo("DECIDED");
            verify(notificationService).broadcastRunIt(any(Game.class), eq(GameUpdateType.RUN_IT_CHOSEN),
                    eq(Map.of("playerId", p(t, "A").getId())), any());

            aWinsRunOneBWinsRunTwo(t);
            choose(t, "B", false);

            // Made: every answer is public, with the cards.
            GameViewDto after = GameViewDto.forBroadcast(t);
            assertThat(seat(after, "A").runItChoice()).isEqualTo("TWICE");
            assertThat(seat(after, "B").runItChoice()).isEqualTo("ONCE");
            assertThat(after.runItDeciding()).isFalse();
            assertThat(after.players()).allSatisfy(seat -> assertThat(seat.revealed()).isTrue());
        }

        @Test
        @DisplayName("an answer cannot be changed or given twice")
        void answerIsFinal() {
            Game t = table(1000, 1000, 1000);
            service.startTableHand(t.getId());
            allIn(t);
            // Twice leaves the choice open for the others.
            choose(t, "A", true);

            assertThatThrownBy(() -> choose(t, "A", false))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("cannot be changed");
            assertThatThrownBy(() -> choose(t, "A", true))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("cannot be changed");
            assertThat(p(t, "A").getRunItChoice()).isEqualTo(RunItChoice.TWICE);
            assertThat(t.isRunItDecisionOpen()).isTrue();
        }

        @Test
        @DisplayName("the first to say once closes the choice there and then: nobody else, nor the clock, is waited for")
        void onceClosesAtOnce() {
            Game t = table(1000, 1000, 1000);
            service.startTableHand(t.getId());
            allIn(t);
            assertThat(t.isRunItDecisionOpen()).isTrue();

            choose(t, "B", false);

            assertThat(t.isRunItDecisionOpen()).isFalse();
            assertThat(t.getRunCount()).isEqualTo(1);
            assertThat(t.isFinished()).isTrue();
            assertThat(t.getSecondBoard()).isEmpty();
            assertThat(chips(t)).isEqualTo(3000);
            assertThat(record(t).getRuns()).hasSize(1);
            // Those who had yet to answer are not asked any more.
            assertThatThrownBy(() -> choose(t, "A", true))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("Nobody is being asked");
            verify(notificationService, never()).broadcastRunIt(any(Game.class), eq(GameUpdateType.RUN_IT_CHOSEN),
                    any(), any());
            // Those who never answered are told apart from the one who said once.
            verify(notificationService).broadcastRunIt(any(Game.class), eq(GameUpdateType.RUN_IT_DECIDED),
                    eq(Map.of("runCount", 1, "choices", Map.of(p(t, "A").getId(), "NO_ANSWER",
                            p(t, "B").getId(), "ONCE", p(t, "C").getId(), "NO_ANSWER"))), any());
            assertThat(seat(GameViewDto.forBroadcast(t), "A").runItChoice()).isEqualTo("NO_ANSWER");
            assertThat(record(t).getRunItOutcome()).isEqualTo(RunItOutcome.ONCE);
            assertThat(record(t).getSeats()).extracting(HandSettlement.Seat::getPlayerName, HandSettlement.Seat::getRunItChoice)
                    .containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple("A", RunItChoice.NO_ANSWER),
                            org.assertj.core.groups.Tuple.tuple("B", RunItChoice.ONCE),
                            org.assertj.core.groups.Tuple.tuple("C", RunItChoice.NO_ANSWER));
        }

        @Test
        @DisplayName("once after twice closes it too, with others still to answer")
        void onceAfterTwiceClosesAtOnce() {
            Game t = table(1000, 1000, 1000);
            service.startTableHand(t.getId());
            allIn(t);
            choose(t, "A", true);
            assertThat(t.isRunItDecisionOpen()).isTrue();

            choose(t, "C", false);

            assertThat(t.isRunItDecisionOpen()).isFalse();
            assertThat(t.getRunCount()).isEqualTo(1);
            assertThat(t.isFinished()).isTrue();
            assertThat(p(t, "B").getRunItChoice()).isEqualTo(RunItChoice.NO_ANSWER);
            assertThat(record(t).getRunItOutcome()).isEqualTo(RunItOutcome.ONCE);
        }

        @Test
        @DisplayName("a folded player is not asked and cannot answer")
        void foldedNotAsked() {
            Game t = table(1000, 1000, 1000);
            service.startTableHand(t.getId());
            act(t, "A", PlayerAction.FOLD, 0);
            act(t, "B", PlayerAction.ALL_IN, 0);
            act(t, "C", PlayerAction.CALL, 0);

            assertThat(t.isRunItDecisionOpen()).isTrue();
            assertThat(p(t, "A").getRunItChoice()).isNull();
            assertThat(seat(GameViewDto.forBroadcast(t), "A").runItChoice()).isNull();
            assertThatThrownBy(() -> choose(t, "A", true))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("not in this hand");
        }

        @Test
        @DisplayName("a river all-in has nothing left to run, and nobody is asked")
        void notOnTheRiver() {
            Game t = table(1000, 1000);
            service.startTableHand(t.getId());
            act(t, "A", PlayerAction.CALL, 0);
            for (int i = 0; i < 5; i++) {
                service.playerAct(t.getId(), t.getCurrentPlayer().getId(), PlayerAction.CHECK, 0);
            }
            assertThat(t.getCommunityCards()).hasSize(5);
            service.playerAct(t.getId(), t.getCurrentPlayer().getId(), PlayerAction.ALL_IN, 0);
            service.playerAct(t.getId(), t.getCurrentPlayer().getId(), PlayerAction.CALL, 0);

            assertThat(t.isFinished()).isTrue();
            assertThat(t.getRunCount()).isEqualTo(1);
            verify(notificationService, never()).broadcastRunIt(any(), any(), any(), any());
            assertThat(chips(t)).isEqualTo(2000);
        }

        @Test
        @DisplayName("a hand with betting still to come is not asked: one player all in, two still betting")
        void notWhileOthersCanBet() {
            Game t = table(300, 1000, 1000);
            service.startTableHand(t.getId());
            act(t, "A", PlayerAction.ALL_IN, 0);
            act(t, "B", PlayerAction.CALL, 0);
            act(t, "C", PlayerAction.CALL, 0);

            // B and C can still bet against each other on the flop.
            assertThat(t.isRunItDecisionOpen()).isFalse();
            assertThat(t.getCommunityCards()).hasSize(3);
            assertThat(t.getCurrentPlayer()).isNotNull();
        }

        @Test
        @DisplayName("a table where it is turned off runs every board once, without asking")
        void turnedOff() {
            service.setRunItTwice(false);
            Game t = table(1000, 1000);
            service.startTableHand(t.getId());
            act(t, "A", PlayerAction.ALL_IN, 0);
            act(t, "B", PlayerAction.CALL, 0);

            assertThat(t.isFinished()).isTrue();
            assertThat(t.getRunCount()).isEqualTo(1);
            verify(notificationService, never()).broadcastRunIt(any(), any(), any(), any());
        }

        @Test
        @DisplayName("a tournament table is never asked")
        void notInTournaments() {
            Game g = service.createTournamentTable(UUID.randomUUID(), "T", 6, 10, 20, 0);
            lenient().when(gameRepository.findById(g.getId())).thenReturn(Optional.of(g));
            service.seatTournamentPlayer(g.getId(), UUID.randomUUID(), "A", 1000, 0, 30);
            service.seatTournamentPlayer(g.getId(), UUID.randomUUID(), "B", 1000, 1, 30);
            service.startTournamentHand(g.getId(), 10, 20, 0);
            tables.add(g);
            allIn(g);

            assertThat(g.isRunItDecisionOpen()).isFalse();
            assertThat(g.isFinished()).isTrue();
            assertThat(g.getRunCount()).isEqualTo(1);
            assertThat(g.getSecondBoard()).isEmpty();
            verify(notificationService, never()).broadcastRunIt(any(), any(), any(), any());
        }
    }

    @Nested
    @DisplayName("the outcome")
    class Outcome {

        @Test
        @DisplayName("heads-up, both twice: two whole boards, each half of the pot won on its own")
        void headsUpTwice() {
            Game t = headsUpAllInPreflop();
            aWinsRunOneBWinsRunTwo(t);
            choose(t, "A", true);
            choose(t, "B", true);

            assertThat(t.isFinished()).isTrue();
            assertThat(t.getRunCount()).isEqualTo(2);
            assertThat(t.getRunItSharedCards()).isZero();
            assertThat(t.getCommunityCards()).containsExactlyElementsOf(cards("2c 7d 9h 4s Jc"));
            assertThat(t.getSecondBoard()).containsExactlyElementsOf(cards("Kd 3c 8h 5d Tc"));
            // 2000: 1000 a run. A's aces take the first, B's kings the second.
            assertThat(p(t, "A").getChips()).isEqualTo(1000);
            assertThat(p(t, "B").getChips()).isEqualTo(1000);

            HandSettlement r = record(t);
            assertThat(r.getRunCount()).isEqualTo(2);
            assertThat(r.getRuns()).extracting(HandSettlement.Run::getBoard)
                    .containsExactly("2c 7d 9h 4s Jc", "Kd 3c 8h 5d Tc");
            assertThat(paidOnRun(r, t, 1)).containsExactly(Map.entry("A", 1000));
            assertThat(paidOnRun(r, t, 2)).containsExactly(Map.entry("B", 1000));
            assertThat(t.getWinningHandDescription()).startsWith("Run ");
            verify(handHistoryService).recordRunCount(t.getId(), 2);
        }

        @Test
        @DisplayName("one player says once: the board runs once")
        void onceWins() {
            Game t = headsUpAllInPreflop();
            aWinsRunOneBWinsRunTwo(t);
            choose(t, "A", true);
            choose(t, "B", false);

            assertThat(t.isFinished()).isTrue();
            assertThat(t.getRunCount()).isEqualTo(1);
            assertThat(t.getSecondBoard()).isEmpty();
            assertThat(t.getCommunityCards()).containsExactlyElementsOf(cards("2c 7d 9h 4s Jc"));
            assertThat(p(t, "A").getChips()).isEqualTo(2000);
            assertThat(record(t).getRuns()).hasSize(1);
            verify(notificationService).broadcastRunIt(any(Game.class), eq(GameUpdateType.RUN_IT_DECIDED),
                    eq(Map.of("runCount", 1, "choices",
                            Map.of(p(t, "A").getId(), "TWICE", p(t, "B").getId(), "ONCE"))), any());
        }

        @Test
        @DisplayName("an all-in on the flop shares the flop: each run deals its own turn and river")
        void sharedFlop() {
            Game t = table(1000, 1000);
            service.startTableHand(t.getId());
            hands(t, "A", "As Ah", "B", "Ks Kh");
            deck(t, "6c 2c 7d 9h 6d 4s 6h Jc 6s Kd 5h 3c");
            act(t, "A", PlayerAction.CALL, 0);
            act(t, "B", PlayerAction.CHECK, 0);
            assertThat(t.getCommunityCards()).hasSize(3);
            service.playerAct(t.getId(), t.getCurrentPlayer().getId(), PlayerAction.ALL_IN, 0);
            service.playerAct(t.getId(), t.getCurrentPlayer().getId(), PlayerAction.CALL, 0);
            assertThat(t.isRunItDecisionOpen()).isTrue();
            choose(t, "A", true);
            choose(t, "B", true);

            assertThat(t.getRunItSharedCards()).isEqualTo(3);
            assertThat(t.getCommunityCards()).containsExactlyElementsOf(cards("2c 7d 9h 4s Jc"));
            assertThat(t.getSecondBoard()).containsExactlyElementsOf(cards("2c 7d 9h Kd 3c"));
            assertThat(p(t, "A").getChips()).isEqualTo(1000);
            assertThat(p(t, "B").getChips()).isEqualTo(1000);
        }

        @Test
        @DisplayName("three players, a side pot: each pot halved, each half won on its own board")
        void multiwaySidePots() {
            Game t = table(300, 600, 1000);
            service.startTableHand(t.getId());
            allIn(t);
            assertThat(t.isRunItDecisionOpen()).isTrue();
            // C's last 400 nobody matched: back before anyone is asked.
            assertThat(p(t, "C").getChips()).isEqualTo(400);
            hands(t, "A", "As Ah", "B", "Ks Kh", "C", "Qs Qh");
            deck(t, "6c 2c 7d 9h 6d 4s 6h Jc 6s Qd 3c 8h 5c 5d 5h Tc");
            choose(t, "A", true);
            choose(t, "B", true);
            choose(t, "C", true);

            // Main 900 (A, B, C), side 600 (B, C): 450 and 300 a run. Run 1: A's aces take
            // the main half, B's kings the side half. Run 2: C's three queens take both.
            assertThat(p(t, "A").getChips()).isEqualTo(450);
            assertThat(p(t, "B").getChips()).isEqualTo(300);
            assertThat(p(t, "C").getChips()).isEqualTo(400 + 450 + 300);
            assertThat(chips(t)).isEqualTo(1900);

            HandSettlement r = record(t);
            assertThat(paidOnRun(r, t, 1)).containsOnly(Map.entry("A", 450), Map.entry("B", 300));
            assertThat(paidOnRun(r, t, 2)).containsOnly(Map.entry("C", 750));
            assertThat(r.getPots()).extracting(HandSettlement.PotRecord::getAmount).containsExactly(900, 600);
        }

        @Test
        @DisplayName("a tie on one board splits that half, the odd chip left of the button")
        void tieOnOneRun() {
            Game t = table(501, 501);
            service.startTableHand(t.getId());
            act(t, "A", PlayerAction.ALL_IN, 0);
            act(t, "B", PlayerAction.CALL, 0);
            hands(t, "A", "2c 3d", "B", "4c 5d");
            // Run 1: a royal flush on the board, a tie. Run 2: A's two pair.
            deck(t, "6c As Ks Qs 6d Js 6h Ts 6s 2h 7s 9d 8c Jc 8d 3c");
            choose(t, "A", true);
            choose(t, "B", true);

            // 1002: 501 a run. Run 1 tied: 251 to B, first left of the button, 250 to A.
            assertThat(p(t, "A").getChips()).isEqualTo(250 + 501);
            assertThat(p(t, "B").getChips()).isEqualTo(251);
            assertThat(paidOnRun(record(t), t, 1)).containsOnly(Map.entry("A", 250), Map.entry("B", 251));
        }

        @Test
        @DisplayName("rake is taken once, from the whole pot, before it is halved")
        void rakeOnce() {
            service.setRakePolicy((game, pots) -> 100);
            Game t = headsUpAllInPreflop();
            aWinsRunOneBWinsRunTwo(t);
            choose(t, "A", true);
            choose(t, "B", true);

            assertThat(p(t, "A").getChips()).isEqualTo(950);
            assertThat(p(t, "B").getChips()).isEqualTo(950);
            assertThat(record(t).getTotalRake()).isEqualTo(100);
        }

        @Test
        @DisplayName("four-way, a folded blind, ties on both runs: every pot's halves to the chip, odd chips from the button")
        void fourWayTiesOnBothRuns() {
            // Button A, small blind B, big blind C, D first to act.
            Game t = table(777, 1000, 2000, 304);
            service.startTableHand(t.getId());
            act(t, "D", PlayerAction.ALL_IN, 0);
            act(t, "A", PlayerAction.ALL_IN, 0);
            act(t, "B", PlayerAction.FOLD, 0);
            act(t, "C", PlayerAction.CALL, 0);
            hands(t, "A", "Kc 7d", "B", "2c 3c", "C", "Qh 8c", "D", "Kd 6c");
            // Run 1 9h 9d 9c 9s 5h: four nines on the board, the king kicker ties D and A.
            // Run 2 As Ks Qs Js Ts: a royal flush on the board, everybody ties.
            deck(t, "4c 9h 9d 9c 5c 9s 6d 5h 8d As Ks Qs 6h Js 7h Ts");
            choose(t, "D", true);
            choose(t, "A", true);
            choose(t, "C", true);

            // Main 922 (304 x 3 + B's 10, folded): 461 a run. Side 946 (473 x 2, A and C): 473 a run.
            // Run 1: main tie D/A, 461 = 231 to D (first left of the button) + 230; side to A.
            // Run 2: main three ways, 461 = 154 + 154 + 153 in the order C, D, A; side tie, 237 C + 236 A.
            assertThat(p(t, "A").getChips()).isEqualTo(230 + 473 + 153 + 236);
            assertThat(p(t, "B").getChips()).isEqualTo(990);
            assertThat(p(t, "C").getChips()).isEqualTo(2000 - 777 + 154 + 237);
            assertThat(p(t, "D").getChips()).isEqualTo(231 + 154);
            assertThat(chips(t)).isEqualTo(4081);
            HandSettlement r = record(t);
            assertThat(r.getPots()).extracting(HandSettlement.PotRecord::getAmount).containsExactly(922, 946);
            assertThat(r.getPayouts()).extracting(HandSettlement.PayoutRecord::getRunNumber,
                    HandSettlement.PayoutRecord::getPotIndex, x -> nameOf(t, x.getPlayerId()), HandSettlement.PayoutRecord::getAmount)
                    .containsExactlyInAnyOrder(
                            org.assertj.core.groups.Tuple.tuple(1, 0, "D", 231), org.assertj.core.groups.Tuple.tuple(1, 0, "A", 230),
                            org.assertj.core.groups.Tuple.tuple(1, 1, "A", 473),
                            org.assertj.core.groups.Tuple.tuple(2, 0, "C", 154), org.assertj.core.groups.Tuple.tuple(2, 0, "D", 154),
                            org.assertj.core.groups.Tuple.tuple(2, 0, "A", 153),
                            org.assertj.core.groups.Tuple.tuple(2, 1, "C", 237), org.assertj.core.groups.Tuple.tuple(2, 1, "A", 236));
        }
    }

    @Nested
    @DisplayName("what is recorded")
    class Records {

        @Test
        @DisplayName("a tied seat a 1-chip share cannot reach is paid nothing, and is no winner: not in the winners, its loss a loss")
        void zeroChipShareIsNoWin() {
            // A all in 1,001, B all in 1,002, C calls: a side pot of 2 (B, C), 1 a run.
            Game t = table(1001, 1002, 2000);
            service.startTableHand(t.getId());
            act(t, "A", PlayerAction.ALL_IN, 0);
            act(t, "B", PlayerAction.ALL_IN, 0);
            act(t, "C", PlayerAction.CALL, 0);
            hands(t, "A", "Ah Ad", "B", "Kc 9d", "C", "Kh 8c");
            // Run 1 2c 2d 7h Js Qs: A's aces up take the main half; B and C tie on the side pot's 1 chip.
            // Run 2 3c 3d 4h 9h Ts: A again; B's nines and threes beat C for the other chip.
            deck(t, "5c 2c 2d 7h 5d Js 5h Qs 5s 3c 3d 4h 6c 9h 6d Ts");
            choose(t, "A", true);
            choose(t, "B", true);
            choose(t, "C", true);

            assertThat(p(t, "A").getChips()).isEqualTo(3003);
            assertThat(p(t, "B").getChips()).isEqualTo(2);
            assertThat(p(t, "C").getChips()).isEqualTo(998);
            HandSettlement r = record(t);
            assertThat(r.getPayouts()).allSatisfy(x -> assertThat(x.getAmount()).isPositive());
            assertThat(r.getPayouts()).noneMatch(x -> x.getPlayerId().equals(p(t, "C").getId()));
            assertThat(t.getWinnerIds()).containsExactlyInAnyOrder(p(t, "A").getId(), p(t, "B").getId());
            verify(playerStatisticsService).recordShowdown("C", false);
            verify(playerStatisticsService).recordLoss("C", 1002);
            verify(playerStatisticsService, never()).recordWin(eq("C"), anyInt());
            verify(playerStatisticsService).recordWin("B", 2);
        }

        @Test
        @DisplayName("each seat's answer and why the question closed are kept with the settlement; a folded seat was not asked")
        void answersKept() {
            Game t = table(1000, 1000, 1000);
            service.startTableHand(t.getId());
            act(t, "A", PlayerAction.FOLD, 0);
            act(t, "B", PlayerAction.ALL_IN, 0);
            act(t, "C", PlayerAction.CALL, 0);
            choose(t, "B", true);
            choose(t, "C", true);

            HandSettlement r = record(t);
            assertThat(r.getRunCount()).isEqualTo(2);
            assertThat(r.getRunItOutcome()).isEqualTo(RunItOutcome.ALL_TWICE);
            assertThat(r.getSeats()).extracting(HandSettlement.Seat::getPlayerName, HandSettlement.Seat::getRunItChoice)
                    .containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple("A", null),
                            org.assertj.core.groups.Tuple.tuple("B", RunItChoice.TWICE),
                            org.assertj.core.groups.Tuple.tuple("C", RunItChoice.TWICE));
        }

        @Test
        @DisplayName("a hand nobody was asked about records no answer and no reason")
        void notAskedRecordsNothing() {
            service.setRunItTwice(false);
            Game t = table(1000, 1000);
            service.startTableHand(t.getId());
            act(t, "A", PlayerAction.ALL_IN, 0);
            act(t, "B", PlayerAction.CALL, 0);

            assertThat(record(t).getRunItOutcome()).isNull();
            assertThat(record(t).getSeats()).allSatisfy(seat -> assertThat(seat.getRunItChoice()).isNull());
        }

        @Test
        @DisplayName("the hand history is given run 2's board and every share of every pot by run, with the hand that took it")
        @SuppressWarnings("unchecked")
        void historyGetsBothBoards() {
            Game t = headsUpAllInPreflop();
            aWinsRunOneBWinsRunTwo(t);
            choose(t, "A", true);
            choose(t, "B", true);

            org.mockito.ArgumentCaptor<List<Card>> board = org.mockito.ArgumentCaptor.forClass(List.class);
            org.mockito.ArgumentCaptor<List<HandHistory.ResultRecord>> results = org.mockito.ArgumentCaptor.forClass(List.class);
            verify(handHistoryService).recordRunResults(eq(t.getId()), board.capture(), results.capture());
            assertThat(board.getValue()).containsExactlyElementsOf(cards("Kd 3c 8h 5d Tc"));
            assertThat(results.getValue()).containsExactly(
                    new HandHistory.ResultRecord(1, 0, p(t, "A").getId(), "A", 1000, "One Pair, Aces"),
                    new HandHistory.ResultRecord(2, 0, p(t, "B").getId(), "B", 1000, "Three of a Kind, Kings"));
        }

        @Test
        @DisplayName("a hand run once gives the history no second board, and its results on run 1")
        @SuppressWarnings("unchecked")
        void historyOfAHandRunOnce() {
            Game t = headsUpAllInPreflop();
            aWinsRunOneBWinsRunTwo(t);
            choose(t, "A", false);

            org.mockito.ArgumentCaptor<List<HandHistory.ResultRecord>> results = org.mockito.ArgumentCaptor.forClass(List.class);
            verify(handHistoryService).recordRunResults(eq(t.getId()), eq(List.of()), results.capture());
            assertThat(results.getValue()).singleElement()
                    .isEqualTo(new HandHistory.ResultRecord(1, 0, p(t, "A").getId(), "A", 2000, "One Pair, Aces"));
        }
    }

    @Nested
    @DisplayName("time, leaving and duplicates")
    class TimeAndRaces {

        @Test
        @DisplayName("no answer by the time it is up is once, and a late answer is refused")
        void timeout() {
            Game t = headsUpAllInPreflop();
            aWinsRunOneBWinsRunTwo(t);
            choose(t, "A", true);
            t.setRunItDeadline(Instant.now().minusMillis(1));

            assertThatThrownBy(() -> choose(t, "B", true))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("time to choose is up");
            service.closeRunItDecision(t.getId());

            assertThat(p(t, "B").getRunItChoice()).isEqualTo(RunItChoice.NO_ANSWER);
            assertThat(t.getRunCount()).isEqualTo(1);
            assertThat(t.isFinished()).isTrue();
            assertThat(p(t, "A").getChips()).isEqualTo(2000);
            assertThat(record(t).getRunItOutcome()).isEqualTo(RunItOutcome.TIME_UP);
            assertThat(record(t).getSeats()).extracting(HandSettlement.Seat::getRunItChoice)
                    .containsExactly(RunItChoice.TWICE, RunItChoice.NO_ANSWER);
        }

        @Test
        @DisplayName("before the time is up, the table clock leaves the choice open")
        void notBeforeTime() {
            Game t = headsUpAllInPreflop();
            choose(t, "A", true);

            service.closeRunItDecision(t.getId());

            assertThat(t.isRunItDecisionOpen()).isTrue();
            assertThat(p(t, "B").getRunItChoice()).isNull();
        }

        @Test
        @DisplayName("a player who leaves while asked stays in the hand, and runs it once")
        void leavingWhileAsked() {
            Game t = table(300, 1000);
            service.startTableHand(t.getId());
            act(t, "A", PlayerAction.ALL_IN, 0);
            act(t, "B", PlayerAction.CALL, 0);
            hands(t, "A", "Ks Kh", "B", "As Ah");
            deck(t, "6c 2c 7d 9h 6d 4s 6h Jc 6s Kd 3c 8h 5c 5d 5h Tc");
            choose(t, "A", true);

            // B called with chips behind: no betting is left, so leaving does not fold B.
            Player b = p(t, "B");
            service.leaveTable(t.getId(), b.getId());

            assertThat(b.isFolded()).isFalse();
            assertThat(b.getRunItChoice()).isEqualTo(RunItChoice.LEFT);
            assertThat(record(t).getRunItOutcome()).isEqualTo(RunItOutcome.LEFT);
            assertThat(t.getRunCount()).isEqualTo(1);
            assertThat(t.isFinished()).isTrue();
            // B's aces win the 600 on the one board, and B takes them away from the table.
            assertThat(b.getChips()).isEqualTo(700 + 600);
            assertThat(t.getPlayers()).doesNotContain(b);
            assertThat(p(t, "A").getChips()).isZero();
        }

        @Test
        @DisplayName("a player who leaves while others have yet to answer closes the choice at once: once")
        void leavingClosesAtOnce() {
            Game t = table(1000, 1000, 1000);
            service.startTableHand(t.getId());
            allIn(t);
            assertThat(t.isRunItDecisionOpen()).isTrue();

            Player c = p(t, "C");
            service.leaveTable(t.getId(), c.getId());

            assertThat(c.isFolded()).isFalse();
            assertThat(t.isRunItDecisionOpen()).isFalse();
            assertThat(t.getRunCount()).isEqualTo(1);
            assertThat(t.isFinished()).isTrue();
        }

        @Test
        @DisplayName("everyone answering closes the choice once; closing it again deals nothing more")
        void closedOnce() {
            Game t = headsUpAllInPreflop();
            aWinsRunOneBWinsRunTwo(t);
            choose(t, "A", true);
            choose(t, "B", true);
            int deckLeft = t.getDeck().size();

            service.closeRunItDecision(t.getId());

            assertThat(t.getDeck()).hasSize(deckLeft);
            assertThat(t.getCommunityCards()).hasSize(5);
            assertThat(t.getSecondBoard()).hasSize(5);
            assertThat(records).hasSize(1);
            verify(notificationService, times(1)).broadcastRunIt(any(Game.class), eq(GameUpdateType.RUN_IT_DECIDED),
                    any(), any());
            verify(notificationService, times(1)).broadcastPotSettlement(any(), any());
        }

        @Test
        @DisplayName("the next hand starts clean: one board, nobody's answer kept")
        void nextHandClean() {
            Game t = headsUpAllInPreflop();
            aWinsRunOneBWinsRunTwo(t);
            choose(t, "A", true);
            choose(t, "B", true);

            service.startTableHand(t.getId());

            assertThat(t.getRunCount()).isEqualTo(1);
            assertThat(t.getSecondBoard()).isEmpty();
            assertThat(t.getRunItSharedCards()).isZero();
            assertThat(t.isRunItDecisionOpen()).isFalse();
            assertThat(t.getPlayers()).allSatisfy(seat -> assertThat(seat.getRunItChoice()).isNull());
        }
    }

    @Nested
    @DisplayName("a street at a time")
    class Paced {

        @Test
        @DisplayName("the first run's streets, then the second's, then the showdown: one at a time, each once")
        void streetByStreet() {
            service = build(60_000);
            Game t = table(1000, 1000);
            service.startTableHand(t.getId());
            hands(t, "A", "As Ah", "B", "Ks Kh");
            deck(t, "6c 2c 7d 9h 6d 4s 6h Jc 6s Kd 3c 8h 5c 5d 5h Tc");
            act(t, "A", PlayerAction.CALL, 0);
            act(t, "B", PlayerAction.CHECK, 0);
            service.playerAct(t.getId(), t.getCurrentPlayer().getId(), PlayerAction.ALL_IN, 0);
            service.playerAct(t.getId(), t.getCurrentPlayer().getId(), PlayerAction.CALL, 0);
            choose(t, "A", true);
            choose(t, "B", true);

            assertThat(t.isCardsExposed()).isTrue();
            assertThat(t.getRunoutNextAt()).isNotNull();
            int[][] expected = {{4, 3}, {5, 3}, {5, 4}, {5, 5}};
            for (int[] step : expected) {
                due(t);
                service.advanceRunout(t.getId());
                assertThat(t.getCommunityCards()).hasSize(step[0]);
                assertThat(t.getSecondBoard()).hasSize(step[1]);
                assertThat(t.isFinished()).isFalse();
                GameViewDto view = GameViewDto.forBroadcast(t);
                assertThat(view.secondBoard()).hasSize(step[1]);
                assertThat(view.runCount()).isEqualTo(2);
                assertThat(view.runItSharedCards()).isEqualTo(3);
            }
            // A step not yet due deals nothing.
            service.advanceRunout(t.getId());
            assertThat(t.isFinished()).isFalse();

            due(t);
            service.advanceRunout(t.getId());
            assertThat(t.isFinished()).isTrue();
            assertThat(t.getCommunityCards()).containsExactlyElementsOf(cards("2c 7d 9h 4s Jc"));
            assertThat(t.getSecondBoard()).containsExactlyElementsOf(cards("2c 7d 9h Kd 8h"));
            assertThat(p(t, "A").getChips()).isEqualTo(1000);
            assertThat(p(t, "B").getChips()).isEqualTo(1000);

            InOrder order = inOrder(notificationService);
            order.verify(notificationService).broadcastRunIt(any(Game.class), eq(GameUpdateType.RUN_IT_DECIDED), any(), any());
            order.verify(notificationService).broadcastPotSettlement(any(), any());
        }

        /** Makes the runout's next street due now. */
        private void due(Game t) {
            t.setRunoutNextAt(Instant.now().minusMillis(1));
        }
    }

    @Test
    @DisplayName("the two boards never share a card the runs dealt themselves")
    void boardsDistinct() {
        for (int hand = 0; hand < 200; hand++) {
            records.clear();
            Game t = table(1000, 1000);
            service.startTableHand(t.getId());
            act(t, "A", PlayerAction.ALL_IN, 0);
            act(t, "B", PlayerAction.CALL, 0);
            choose(t, "A", true);
            choose(t, "B", true);

            Set<Card> seen = new HashSet<>();
            t.getPlayers().forEach(seat -> seen.addAll(seat.getHand()));
            for (Card c : t.getCommunityCards()) {
                assertThat(seen.add(c)).as("card " + c + " dealt twice").isTrue();
            }
            for (Card c : t.getSecondBoard()) {
                assertThat(seen.add(c)).as("card " + c + " dealt twice").isTrue();
            }
            assertThat(chips(t)).isEqualTo(2000);
            assertThat(record(t).getRuns()).hasSize(2);
            tables.remove(t);
        }
    }

    private static PlayerViewDto seat(GameViewDto view, String name) {
        return view.players().stream().filter(s -> s.name().equals(name)).findFirst().orElseThrow();
    }

}
