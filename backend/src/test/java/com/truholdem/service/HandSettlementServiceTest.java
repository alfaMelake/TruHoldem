package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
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

import com.truholdem.dto.PotSettlementDto;
import com.truholdem.exception.ChipAccountingException;
import com.truholdem.model.Card;
import com.truholdem.model.Game;
import com.truholdem.model.HandRanking;
import com.truholdem.model.HandSettlement;
import com.truholdem.model.Player;
import com.truholdem.model.PlayerAction;
import com.truholdem.model.Pots;
import com.truholdem.model.Suit;
import com.truholdem.model.TableStatus;
import com.truholdem.model.Value;
import com.truholdem.repository.GameRepository;
import com.truholdem.repository.HandSettlementRepository;

/**
 * Settling a hand through the service, end to end: real betting into real pots, then the
 * chips, the permanent settlement record, and the messages that report it. Every expected
 * figure is worked out by hand from the house rules in {@link Pots}.
 *
 * <p>Blinds are 10/20. Players sit in seats 0, 1, 2... in the order named, A first; the first
 * hand puts the button on A, so with three or more players B posts the small blind, C the big
 * blind, and the seat after C acts first before the flop.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Hand settlement through the service")
class HandSettlementServiceTest {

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

    /** The records the service wrote, as the database would keep them. */
    private final List<HandSettlement> records = new ArrayList<>();
    private final List<Game> tables = new ArrayList<>();
    private final CountingEvaluator evaluator = new CountingEvaluator();
    private PokerGameService service;

    /** The real evaluator, counting what it is asked, and failing on request. */
    static final class CountingEvaluator extends HandEvaluator {
        final AtomicInteger calls = new AtomicInteger();
        volatile boolean failing;

        @Override
        public HandRanking evaluate(List<Card> playerHand, List<Card> communityCards) {
            calls.incrementAndGet();
            return failing ? null : super.evaluate(playerHand, communityCards);
        }
    }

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
        service = new PokerGameService(gameRepository, evaluator, handHistoryService,
                playerStatisticsService, notificationService, metricsService, new TablePresenceService(), 40);
        service.setSettlementRecords(settlementRepository);
    }

    /** No table may be left in a contradictory state, and no settlement may fail to balance. */
    @AfterEach
    void invariants() {
        for (Game table : tables) {
            assertThat(table.stateViolations()).as("state of " + table.getName()).isEmpty();
        }
        assertThat(records).allSatisfy(r -> assertThat(r.balances()).as("record of hand " + r.getHandNumber()).isTrue());
    }

    // ------------------------------------------------------------------ helpers --

    private Game table(int... stacks) {
        Game table = service.createTable("Settle " + tables.size(), Math.max(stacks.length, 2), 10, 20);
        lenient().when(gameRepository.findById(table.getId())).thenReturn(Optional.of(table));
        for (int i = 0; i < stacks.length; i++) {
            service.joinTable(table.getId(), name(i), stacks[i], UUID.randomUUID());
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

    private void act(Game table, String name, PlayerAction action, int amount) {
        service.playerAct(table.getId(), p(table, name).getId(), action, amount);
    }

    private void deal(Game table) {
        service.startTableHand(table.getId());
    }

    /** Everyone on the clock goes all in, in turn, until nobody is left to act. */
    private void allIn(Game table) {
        for (int i = 0; i < 20 && table.isHandInProgress() && table.getCurrentPlayer() != null; i++) {
            service.playerAct(table.getId(), table.getCurrentPlayer().getId(), PlayerAction.ALL_IN, 0);
        }
    }

    /** Checks the hand down: every seat on the clock checks until it ends. */
    private void checkDown(Game table) {
        for (int i = 0; i < 40 && table.isHandInProgress() && table.getCurrentPlayer() != null; i++) {
            service.playerAct(table.getId(), table.getCurrentPlayer().getId(), PlayerAction.CHECK, 0);
        }
    }

    /** Gives each named seat its cards and stacks the deck: burn, flop, burn, turn, burn, river. */
    private static void rig(Game table, String board, String... seatsAndCards) {
        for (int i = 0; i < seatsAndCards.length; i += 2) {
            p(table, seatsAndCards[i]).setHand(new ArrayList<>(cards(seatsAndCards[i + 1])));
        }
        List<Card> b = cards(board);
        // Burn cards nobody holds and the board does not use.
        List<Card> burns = new ArrayList<>();
        for (Card candidate : cards("2h 2s 2c 3c 3s 3h 6d 6c 7h 8d 8h 9d")) {
            boolean used = b.contains(candidate)
                    || table.getPlayers().stream().anyMatch(s -> s.getHand().contains(candidate));
            if (!used && burns.size() < 3) {
                burns.add(candidate);
            }
        }
        table.setDeck(new ArrayList<>(List.of(burns.get(0), b.get(0), b.get(1), b.get(2),
                burns.get(1), b.get(3), burns.get(2), b.get(4))));
    }

    private static List<Card> cards(String text) {
        return Arrays.stream(text.trim().split("\\s+")).map(HandSettlementServiceTest::card).toList();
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

    /** Every chip at the table: stacks, top-ups waiting, and the pot. */
    private static long chipsAtTable(Game table) {
        return table.getPlayers().stream().mapToLong(x -> (long) x.getChips() + x.getPendingTopUp()).sum()
                + table.getCurrentPot();
    }

    private HandSettlement record(Game table) {
        return records.stream().filter(r -> r.getGameId().equals(table.getId())
                && r.getHandNumber() == table.getHandNumber()).findFirst().orElseThrow();
    }

    private static HandSettlement.Seat seat(HandSettlement record, Game table, String name) {
        UUID id = p(table, name).getId();
        return record.getSeats().stream().filter(s -> s.getPlayerId().equals(id)).findFirst().orElseThrow();
    }

    private static List<UUID> ids(Game table, String... names) {
        return Arrays.stream(names).map(n -> p(table, n).getId()).toList();
    }

    /** Who a pot's payouts went to, and how much each. */
    private static java.util.Map<UUID, Integer> paid(HandSettlement record, int pot) {
        java.util.Map<UUID, Integer> paid = new java.util.LinkedHashMap<>();
        record.getPayouts().stream().filter(x -> x.getPotIndex() == pot)
                .forEach(x -> paid.merge(x.getPlayerId(), x.getAmount(), Integer::sum));
        return paid;
    }

    // -------------------------------------------------------------------- tests --

    @Nested
    @DisplayName("side pots")
    class SidePots {

        @Test
        @DisplayName("nine players, nine stacks: eight pots, each to a different winner, and the top stack's excess back")
        void nineHandedEveryPotToADifferentWinner() {
            Game t = table(200, 300, 400, 500, 600, 700, 800, 900, 1000);
            deal(t);
            // Shorter stack, better hand: A's aces, B's queens, ... H's threes; I has king high.
            rig(t, "Ks Jd 8c 5h 2d",
                    "A", "As Ah", "B", "Qs Qh", "C", "Ts Th", "D", "9s 9h", "E", "7s 7h",
                    "F", "6s 6h", "G", "4s 4h", "H", "3s 3h", "I", "4c 3d");
            allIn(t);

            assertThat(t.isFinished()).isTrue();
            assertThat(chipsAtTable(t)).isEqualTo(5400);
            // Main pot 200 x 9 to A; each side pot k is 100 x (9 - k), won by the k-th seat.
            int[] expected = {1800, 800, 700, 600, 500, 400, 300, 200, 100};
            for (int i = 0; i < 9; i++) {
                assertThat(p(t, name(i)).getChips()).as(name(i)).isEqualTo(expected[i]);
            }

            HandSettlement r = record(t);
            assertThat(r.getOutcome()).isEqualTo(HandSettlement.Outcome.SHOWDOWN);
            assertThat(r.getTotalInPot()).isEqualTo(5400);
            assertThat(r.getTotalRefunded()).isEqualTo(100);
            assertThat(r.getTotalPaid()).isEqualTo(5300);
            assertThat(r.getTotalRake()).isZero();
            assertThat(r.getPots()).hasSize(8);
            for (int k = 0; k < 8; k++) {
                HandSettlement.PotRecord pot = r.getPots().get(k);
                assertThat(pot.getAmount()).as("pot " + k).isEqualTo(k == 0 ? 1800 : 100 * (9 - k));
                assertThat(pot.isContested()).isTrue();
                List<UUID> eligible = new ArrayList<>();
                for (int s = k; s < 9; s++) {
                    eligible.add(p(t, name(s)).getId());
                }
                assertThat(pot.getEligible()).as("eligible for pot " + k).containsExactlyInAnyOrderElementsOf(eligible);
                assertThat(paid(r, k)).as("pot " + k).containsExactly(
                        java.util.Map.entry(p(t, name(k)).getId(), pot.getAmount()));
            }
            assertThat(r.getRefunds()).singleElement().satisfies(refund -> {
                assertThat(refund.getPlayerId()).isEqualTo(p(t, "I").getId());
                assertThat(refund.getAmount()).isEqualTo(100);
                assertThat(refund.getReason()).isEqualTo(Pots.RefundReason.UNCALLED);
            });
            assertThat(r.getSeats()).hasSize(9);
            assertThat(seat(r, t, "I").getLiveContribution()).isEqualTo(1000);
            assertThat(seat(r, t, "I").getRefunded()).isEqualTo(100);
            assertThat(seat(r, t, "I").getWon()).isZero();
            assertThat(r.getRuns()).singleElement().satisfies(run -> {
                assertThat(run.getRunNumber()).isEqualTo(1);
                assertThat(run.getBoard()).isEqualTo("Ks Jd 8c 5h 2d");
            });
        }

        @Test
        @DisplayName("a big bet that folds is won only by the seat that matched it, unseen; the short all-in cannot win it")
        void foldedLargeContribution() {
            Game t = table(1000, 1000, 300);
            deal(t);
            rig(t, "Kd 8s 4h Jc 6s", "A", "7c 2d", "B", "9s 9h", "C", "As Ah");
            act(t, "A", PlayerAction.RAISE, 600);
            act(t, "B", PlayerAction.CALL, 0);
            act(t, "C", PlayerAction.ALL_IN, 0);
            act(t, "B", PlayerAction.CHECK, 0);
            act(t, "A", PlayerAction.BET, 400);
            evaluator.calls.set(0);
            act(t, "B", PlayerAction.FOLD, 0);

            // Main 300 x 3 = 900 (A, C; B folded): C's aces. Side 600, A's and B's next 300
            // each: only A can win it, and does without a card looked at. A's 400 nobody called.
            assertThat(p(t, "A").getChips()).isEqualTo(400 + 600);
            assertThat(p(t, "B").getChips()).isEqualTo(400);
            assertThat(p(t, "C").getChips()).isEqualTo(900);
            assertThat(chipsAtTable(t)).isEqualTo(2300);
            // The main pot's two hands were evaluated; the side pot needed none.
            assertThat(evaluator.calls.get()).isEqualTo(2);

            HandSettlement r = record(t);
            assertThat(r.getPots()).hasSize(2);
            assertThat(r.getPots().get(0).getAmount()).isEqualTo(900);
            assertThat(r.getPots().get(0).isContested()).isTrue();
            assertThat(r.getPots().get(0).getEligible()).containsExactlyInAnyOrderElementsOf(ids(t, "A", "C"));
            assertThat(r.getPots().get(1).getAmount()).isEqualTo(600);
            assertThat(r.getPots().get(1).isContested()).isFalse();
            assertThat(r.getPots().get(1).getEligible()).containsExactly(p(t, "A").getId());
            assertThat(paid(r, 0)).containsExactly(java.util.Map.entry(p(t, "C").getId(), 900));
            assertThat(paid(r, 1)).containsExactly(java.util.Map.entry(p(t, "A").getId(), 600));
            assertThat(r.getRefunds()).singleElement().satisfies(refund -> {
                assertThat(refund.getPlayerId()).isEqualTo(p(t, "A").getId());
                assertThat(refund.getAmount()).isEqualTo(400);
                assertThat(refund.getReason()).isEqualTo(Pots.RefundReason.UNCALLED);
            });
            HandSettlement.Seat b = seat(r, t, "B");
            assertThat(b.isFolded()).isTrue();
            assertThat(b.getLiveContribution()).isEqualTo(600);
            assertThat(b.getWon()).isZero();
            assertThat(b.isShown()).isFalse();
            assertThat(t.getWinnerIds()).doesNotContain(p(t, "B").getId());
        }

        @Test
        @DisplayName("a tie in a side pot splits it, the odd chip to the first winner left of the button")
        void tieAndOddChipInASidePot() {
            Game t = table(400, 801, 801, 801);
            deal(t);
            rig(t, "Js Td 4c 3h 2d", "A", "As Ah", "B", "Ks Qh", "C", "Kd Qc", "D", "7c 6h");
            allIn(t);

            // Main 400 x 4 = 1600 to A. Side 401 x 3 = 1203: B and C tie; B, nearer the
            // button's left, takes the odd chip.
            assertThat(p(t, "A").getChips()).isEqualTo(1600);
            assertThat(p(t, "B").getChips()).isEqualTo(602);
            assertThat(p(t, "C").getChips()).isEqualTo(601);
            assertThat(p(t, "D").getChips()).isZero();
            assertThat(chipsAtTable(t)).isEqualTo(400 + 3 * 801);

            HandSettlement r = record(t);
            assertThat(r.getPots()).hasSize(2);
            assertThat(r.getPots().get(1).getAmount()).isEqualTo(1203);
            assertThat(r.getPots().get(1).getEligible()).containsExactlyInAnyOrderElementsOf(ids(t, "B", "C", "D"));
            assertThat(paid(r, 1)).containsOnly(java.util.Map.entry(p(t, "B").getId(), 602),
                    java.util.Map.entry(p(t, "C").getId(), 601));
        }

        @Test
        @DisplayName("everybody folding to the big blind is paid without a hand being evaluated")
        void walk() {
            Game t = table(1000, 1000, 1000);
            deal(t);
            evaluator.calls.set(0);
            act(t, "A", PlayerAction.FOLD, 0);
            act(t, "B", PlayerAction.FOLD, 0);

            // C's 20: B matched 10 of it; the other 10 nobody matched.
            assertThat(p(t, "C").getChips()).isEqualTo(1010);
            assertThat(p(t, "B").getChips()).isEqualTo(990);
            assertThat(evaluator.calls.get()).isZero();
            HandSettlement r = record(t);
            assertThat(r.getOutcome()).isEqualTo(HandSettlement.Outcome.UNCONTESTED);
            assertThat(r.getPots()).singleElement().satisfies(pot -> {
                assertThat(pot.getAmount()).isEqualTo(20);
                assertThat(pot.isContested()).isFalse();
            });
            assertThat(r.getTotalRefunded()).isEqualTo(10);
            assertThat(t.getShowdownWinnerIds()).isEmpty();
        }
    }

    @Nested
    @DisplayName("players who leave")
    class Leaving {

        @Test
        @DisplayName("a raiser who stands up forfeits what was matched and gets the rest back")
        void departedRaiser() {
            Game t = table(1000, 1000, 1000);
            deal(t);
            act(t, "A", PlayerAction.RAISE, 100);
            act(t, "B", PlayerAction.CALL, 0);
            act(t, "C", PlayerAction.RAISE, 400);
            service.leaveTable(t.getId(), p(t, "C").getId());
            act(t, "A", PlayerAction.FOLD, 0);

            // B is left alone in the hand. C's matched 100 is in the pot B wins (100 from each
            // of the three); the 300 above it nobody left in the hand matched, and goes back.
            assertThat(p(t, "A").getChips()).isEqualTo(900);
            assertThat(p(t, "B").getChips()).isEqualTo(1200);
            assertThat(p(t, "C").getChips()).isEqualTo(900);
            assertThat(chipsAtTable(t)).isEqualTo(3000);

            HandSettlement r = record(t);
            assertThat(r.getRefunds()).singleElement().satisfies(refund -> {
                assertThat(refund.getPlayerId()).isEqualTo(p(t, "C").getId());
                assertThat(refund.getAmount()).isEqualTo(300);
                assertThat(refund.getReason()).isEqualTo(Pots.RefundReason.UNWINNABLE);
            });
            assertThat(seat(r, t, "C").isFolded()).isTrue();
            assertThat(seat(r, t, "C").getLiveContribution()).isEqualTo(400);

            // The seat goes at the next deal, taking its 900 with it.
            Player c = p(t, "C");
            deal(t);
            assertThat(t.getPlayers()).doesNotContain(c);
            assertThat(c.getChips()).isEqualTo(900);
        }

        @Test
        @DisplayName("a player who disconnects all in keeps a claim on every pot they are in")
        void disconnectedAllInStaysIn() {
            Game t = table(300, 1000, 1000);
            deal(t);
            rig(t, "Kd 8s 4h Jc 6s", "A", "As Ah", "B", "9s 9h", "C", "Qc Qd");
            act(t, "A", PlayerAction.ALL_IN, 0);
            service.leaveTable(t.getId(), p(t, "A").getId());
            act(t, "B", PlayerAction.CALL, 0);
            act(t, "C", PlayerAction.CALL, 0);
            checkDown(t);

            assertThat(t.isFinished()).isTrue();
            assertThat(p(t, "A").getChips()).isEqualTo(900);
            assertThat(chipsAtTable(t)).isEqualTo(2300);
            assertThat(record(t).getPots()).singleElement()
                    .satisfies(pot -> assertThat(pot.getEligible()).contains(p(t, "A").getId()));
        }

        @Test
        @DisplayName("a disconnected player whose clock runs out is folded, and the chips stay accounted for")
        void turnClockRunsOut() {
            Game t = table(1000, 1000, 1000);
            deal(t);
            Player a = p(t, "A");
            t.setTurnEndsAt(java.time.Instant.now().minusSeconds(1));
            service.playerActOnTimeout(t.getId(), a.getId(), PlayerAction.FOLD);

            assertThat(a.isFolded()).isTrue();
            assertThat(chipsAtTable(t)).isEqualTo(3000);
            act(t, "B", PlayerAction.FOLD, 0);
            assertThat(record(t).getTotalPaid() + record(t).getTotalRefunded()).isEqualTo(30);
            assertThat(chipsAtTable(t)).isEqualTo(3000);
        }

        @Test
        @DisplayName("a hand everybody walked out of gives every chip back to whoever put it in")
        void abandonedHand() {
            Game t = table(1000, 1000, 1000);
            deal(t);
            // B and C have already gone; A, on the clock, goes too.
            p(t, "B").setFolded(true);
            p(t, "C").setFolded(true);
            Player a = p(t, "A");
            service.leaveTable(t.getId(), a.getId());

            assertThat(t.isFinished()).isTrue();
            assertThat(t.getTableStatus()).isEqualTo(TableStatus.WAITING);
            assertThat(t.getCurrentPot()).isZero();
            assertThat(p(t, "B").getChips()).isEqualTo(1000);
            assertThat(p(t, "C").getChips()).isEqualTo(1000);
            assertThat(a.getChips()).isEqualTo(1000);

            HandSettlement r = records.get(0);
            assertThat(r.getOutcome()).isEqualTo(HandSettlement.Outcome.ABANDONED);
            assertThat(r.getTotalRefunded()).isEqualTo(30);
            assertThat(r.getTotalPaid()).isZero();
            assertThat(r.getRefunds()).allSatisfy(x -> assertThat(x.getReason()).isEqualTo(Pots.RefundReason.UNWINNABLE));
        }
    }

    @Nested
    @DisplayName("settling once, or not at all")
    class Once {

        /** Heads-up, checked down to the last action of the river. */
        private Game riverReady() {
            Game t = table(1000, 1000);
            deal(t);
            rig(t, "Kd 8s 4h Jc 6s", "A", "As Ah", "B", "9s 9h");
            act(t, "A", PlayerAction.CALL, 0);
            for (int i = 0; i < 6; i++) {
                service.playerAct(t.getId(), t.getCurrentPlayer().getId(), PlayerAction.CHECK, 0);
            }
            assertThat(t.getCommunityCards()).hasSize(5);
            assertThat(t.isHandInProgress()).isTrue();
            return t;
        }

        @Test
        @DisplayName("a hand that cannot be evaluated is refused, moves no chip, and raises an alert")
        void evaluationFailureIsRefused() {
            Game t = riverReady();
            long alerts = service.accounting().alertsRaised();
            evaluator.failing = true;

            assertThatThrownBy(() -> service.playerAct(t.getId(), t.getCurrentPlayer().getId(), PlayerAction.CHECK, 0))
                    .isInstanceOf(ChipAccountingException.class)
                    .hasMessageContaining("cannot be evaluated");

            assertThat(service.accounting().alertsRaised()).isEqualTo(alerts + 1);
            assertThat(t.isFinished()).isFalse();
            assertThat(t.getCurrentPot()).isEqualTo(40);
            assertThat(p(t, "A").getChips()).isEqualTo(980);
            assertThat(p(t, "B").getChips()).isEqualTo(980);
            assertThat(records).isEmpty();
            verify(notificationService, never()).broadcastPotSettlement(any(), any());
            verify(notificationService, never()).broadcastShowdown(any(), any());

            // Nothing was half-paid: once the hands can be read, the pot is paid exactly once.
            evaluator.failing = false;
            service.resolveShowdown(t);
            assertThat(p(t, "A").getChips()).isEqualTo(1020);
            assertThat(p(t, "B").getChips()).isEqualTo(980);
            assertThat(records).hasSize(1);
        }

        @Test
        @DisplayName("settling a settled hand again pays nobody")
        void settlingTwice() {
            Game t = riverReady();
            service.playerAct(t.getId(), t.getCurrentPlayer().getId(), PlayerAction.CHECK, 0);
            assertThat(p(t, "A").getChips()).isEqualTo(1020);

            var again = service.resolveShowdown(t);

            assertThat(again.getWinners()).isEmpty();
            assertThat(p(t, "A").getChips()).isEqualTo(1020);
            assertThat(p(t, "B").getChips()).isEqualTo(980);
            assertThat(records).hasSize(1);
            verify(notificationService, times(1)).broadcastPotSettlement(any(), any());
            verify(notificationService, times(1)).broadcastShowdown(any(), any());
        }

        @Test
        @DisplayName("a hand that already has a settlement record is refused, whatever the table row says")
        void alreadyRecorded() {
            Game t = riverReady();
            // Another request, or the server before a restart, settled this hand already.
            records.add(new HandSettlement(t, HandSettlement.Outcome.SHOWDOWN, java.time.Instant.now()));

            assertThatThrownBy(() -> service.resolveShowdown(t))
                    .isInstanceOf(ChipAccountingException.class)
                    .hasMessageContaining("already has a settlement record");
            assertThat(t.getCurrentPot()).isEqualTo(40);
            assertThat(p(t, "A").getChips()).isEqualTo(980);
            assertThat(p(t, "B").getChips()).isEqualTo(980);
            assertThat(records).hasSize(1);
        }

        @Test
        @DisplayName("a table whose pot does not add up refuses the next action before anything changes")
        void corruptedPot() {
            Game t = table(1000, 1000, 1000);
            deal(t);
            t.setCurrentPot(t.getCurrentPot() + 7);
            Player a = p(t, "A");
            clearInvocations(gameRepository, notificationService);

            assertThatThrownBy(() -> act(t, "A", PlayerAction.CALL, 0))
                    .isInstanceOf(ChipAccountingException.class)
                    .hasMessageContaining("the pot holds 37");
            assertThat(a.getChips()).isEqualTo(1000);
            assertThat(a.hasActed()).isFalse();
            assertThat(t.getCurrentPlayer()).isEqualTo(a);
            verify(gameRepository, never()).save(any(Game.class));
            verify(notificationService, never()).broadcastPlayerAction(any(), any(), any(), anyInt());
            // Put right, so the table's own check after the test passes.
            t.setCurrentPot(30);
        }
    }

    @Nested
    @DisplayName("rake and messages")
    class RakeAndMessages {

        @Test
        @DisplayName("rake is taken once, from all the pots in proportion, before they are paid")
        void rakeOnce() {
            Game t = table(300, 1000, 1000);
            service.setRakePolicy((game, pots) -> pots.stream().mapToInt(Pots.Pot::amount).sum() * 5 / 100);
            deal(t);
            rig(t, "Kd 8s 4h Jc 6s", "A", "As Ah", "B", "Qs Qh", "C", "9c 9d");
            allIn(t);

            // Main 900, side 1400: 2300 in all, rake 115 -- 45 from the main pot, 70 from the side.
            assertThat(p(t, "A").getChips()).isEqualTo(900 - 45);
            assertThat(p(t, "B").getChips()).isEqualTo(1400 - 70);
            assertThat(p(t, "C").getChips()).isZero();
            assertThat(chipsAtTable(t)).isEqualTo(2300 - 115);

            HandSettlement r = record(t);
            assertThat(r.getTotalRake()).isEqualTo(115);
            assertThat(r.getPots()).extracting(HandSettlement.PotRecord::getRake).containsExactly(45, 70);
            assertThat(r.getTotalPaid() + r.getTotalRake() + r.getTotalRefunded()).isEqualTo(r.getTotalInPot());
        }

        @Test
        @DisplayName("refunds, then the settlement, then the showdown: each reported once")
        void messagesInOrder() {
            Game t = table(300, 1000, 1000);
            deal(t);
            rig(t, "Kd 8s 4h Jc 6s", "A", "As Ah", "B", "Qs Qh", "C", "9c 9d");
            act(t, "A", PlayerAction.ALL_IN, 0);
            act(t, "B", PlayerAction.ALL_IN, 0);
            act(t, "C", PlayerAction.CALL, 0);

            InOrder order = inOrder(notificationService);
            order.verify(notificationService).broadcastPotSettlement(any(Game.class), any(PotSettlementDto.class));
            order.verify(notificationService).broadcastShowdown(any(Game.class), any());
            verify(notificationService, times(1)).broadcastPotSettlement(any(), any());
            verify(notificationService, times(1)).broadcastShowdown(any(), any());
            // Everybody called everything: no chip came back, so no refund was reported.
            verify(notificationService, never()).broadcastPotRefunds(any(), any());
        }

        @Test
        @DisplayName("an uncalled all-in is reported as given back before the board is run")
        void refundsReported() {
            Game t = table(300, 1000, 1000);
            deal(t);
            act(t, "A", PlayerAction.CALL, 0);
            act(t, "B", PlayerAction.FOLD, 0);
            act(t, "C", PlayerAction.ALL_IN, 0);
            act(t, "A", PlayerAction.CALL, 0);

            // C shoved 1000; A could only call 300 in all. 700 goes back to C.
            InOrder order = inOrder(notificationService);
            order.verify(notificationService).broadcastPotRefunds(any(Game.class),
                    org.mockito.ArgumentMatchers.argThat(refunds -> refunds.size() == 1
                            && refunds.get(0).amount() == 700
                            && refunds.get(0).playerId().equals(p(t, "C").getId())
                            && "UNCALLED".equals(refunds.get(0).reason())));
            order.verify(notificationService).broadcastPotSettlement(any(Game.class), any(PotSettlementDto.class));
            assertThat(record(t).getTotalRefunded()).isEqualTo(700);
            assertThat(chipsAtTable(t)).isEqualTo(2300);
        }
    }
}
