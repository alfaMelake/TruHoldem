package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.lenient;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.truholdem.model.Game;
import com.truholdem.model.HandSettlement;
import com.truholdem.model.Player;
import com.truholdem.model.PlayerAction;
import com.truholdem.model.Pots;

/**
 * Random cash tables of two to nine players, played through the service with everything a
 * real table does mid-hand -- folds, calls, raises, all-ins, players standing up, topping up
 * and timing out, busted stacks refilling, newcomers sitting down -- and checked after every
 * single call:
 *
 * <ul>
 *   <li>every chip ever bought in is still on the table, in a pot, or left with the seat that
 *       took it away, less only the rake recorded;</li>
 *   <li>each hand has exactly one settlement record, and it balances;</li>
 *   <li>no folded seat wins anything, a seat still in only ever gets back a bet nobody matched,
 *       and no seat wins more than the chips it could have matched;</li>
 *   <li>no accounting alert is raised.</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Settlement fuzz: random tables keep every chip")
class SettlementFuzzTest {

    private static final int TABLES = 300;
    private static final int BIG_BLIND = 20;

    @Mock
    private com.truholdem.repository.GameRepository gameRepository;
    @Mock
    private HandHistoryService handHistoryService;
    @Mock
    private PlayerStatisticsService playerStatisticsService;
    @Mock
    private GameNotificationService notificationService;
    @Mock
    private GameMetricsService metricsService;
    @Mock
    private com.truholdem.repository.HandSettlementRepository settlementRepository;

    private final List<HandSettlement> records = new ArrayList<>();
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
        service = new PokerGameService(gameRepository, new HandEvaluator(), handHistoryService,
                playerStatisticsService, notificationService, metricsService, new TablePresenceService(), 40);
        service.setSettlementRecords(settlementRepository);
    }

    /** One table's money: what came in, and every seat it ever had. */
    private final class Table {
        final Game game;
        final List<Player> everSeated = new ArrayList<>();
        long boughtIn;
        int seatsMade;
        int handsSettled;

        Table(Game game) {
            this.game = game;
        }

        void sit(Random rnd) {
            int stack = BIG_BLIND * (40 + rnd.nextInt(61));
            String name = "P" + (seatsMade++);
            service.joinTable(game.getId(), name, stack, UUID.randomUUID());
            everSeated.add(game.getPlayers().stream().filter(p -> p.getName().equals(name)).findFirst().orElseThrow());
            boughtIn += stack;
        }

        long raked() {
            return records.stream().filter(r -> r.getGameId().equals(game.getId()))
                    .mapToLong(HandSettlement::getTotalRake).sum();
        }

        /** Seated stacks, waiting top-ups, the pot, and what departed seats took away. */
        long accountedFor() {
            return everSeated.stream().mapToLong(p -> (long) p.getChips() + p.getPendingTopUp()).sum()
                    + game.getCurrentPot();
        }

        void check(String after) {
            assertThat(accountedFor()).as("chips after " + after).isEqualTo(boughtIn - raked());
            assertThat(everSeated).as("no negative stack after " + after)
                    .allSatisfy(p -> assertThat(p.getChips()).isNotNegative());
            assertThat(game.stateViolations()).as("state after " + after).isEmpty();
            assertThat(service.accounting().alertsRaised()).as("alerts after " + after).isZero();
        }
    }

    @Test
    @DisplayName("2 to 9 players, hundreds of tables: conservation, one balanced record per hand, fair pots")
    void randomTables() {
        Random rnd = new Random(20261128L);
        int hands = 0;
        int showdowns = 0;
        int maxPots = 0;
        for (int i = 0; i < TABLES; i++) {
            Table table = play(rnd, 2 + rnd.nextInt(8), i % 3 == 0);
            hands += table.handsSettled;
            for (HandSettlement r : records) {
                if (r.getGameId().equals(table.game.getId())) {
                    maxPots = Math.max(maxPots, r.getPots().size());
                    showdowns += r.getOutcome() == HandSettlement.Outcome.SHOWDOWN ? 1 : 0;
                }
            }
        }
        // The run covered what it is meant to: many hands, showdowns, and deep side pots.
        assertThat(hands).isGreaterThan(TABLES * 4);
        assertThat(showdowns).isGreaterThan(TABLES);
        assertThat(maxPots).isGreaterThanOrEqualTo(4);
    }

    private Table play(Random rnd, int players, boolean raked) {
        Game game = service.createTable("Fuzz", 9, BIG_BLIND / 2, BIG_BLIND);
        lenient().when(gameRepository.findById(game.getId())).thenReturn(Optional.of(game));
        Table table = new Table(game);
        if (raked) {
            // No flop, no drop; 5% of the pots up to three big blinds.
            service.setRakePolicy((g, pots) -> g.getCommunityCards().size() < 3 ? 0
                    : Math.min(3 * BIG_BLIND, pots.stream().mapToInt(Pots.Pot::amount).sum() * 5 / 100));
        } else {
            service.setRakePolicy(null);
        }
        for (int i = 0; i < players; i++) {
            table.sit(rnd);
        }
        table.check("seating");

        int handsToPlay = 4 + rnd.nextInt(9);
        for (int h = 0; h < handsToPlay; h++) {
            if (!prepare(rnd, table)) {
                break;
            }
            int before = game.getHandNumber();
            service.startTableHand(game.getId());
            table.check("dealing");
            assertThat(game.getHandNumber()).isEqualTo(before + 1);
            playHand(rnd, table);
            assertThat(game.isHandInProgress()).isFalse();
            checkRecord(table);
            table.handsSettled++;
        }
        long recorded = records.stream().filter(r -> r.getGameId().equals(game.getId())).count();
        assertThat(recorded).as("one record per hand").isEqualTo(table.handsSettled);
        Set<Integer> numbers = new HashSet<>();
        records.stream().filter(r -> r.getGameId().equals(game.getId()))
                .forEach(r -> assertThat(numbers.add(r.getHandNumber())).as("hand " + r.getHandNumber()).isTrue());
        return table;
    }

    /**
     * Between hands: busted stacks refill, and newcomers keep the table to two or more players.
     * A seat given up mid-hand holds its place until the next deal sweeps it, so a table full of
     * them has no room for anybody new: that table's play ends there.
     */
    private boolean prepare(Random rnd, Table table) {
        Game game = table.game;
        for (Player p : List.copyOf(game.getPlayers())) {
            if (p.getChips() == 0 && !p.isLeaving()) {
                int amount = BIG_BLIND * (40 + rnd.nextInt(61));
                service.refill(game.getId(), p.getId(), amount);
                table.boughtIn += amount;
                table.check("a refill");
            }
        }
        long staying = game.getPlayers().stream().filter(p -> !p.isLeaving()).count();
        while (game.getPlayers().size() < 9 && (staying < 2 || rnd.nextInt(5) == 0)) {
            table.sit(rnd);
            table.check("a newcomer sitting down");
            staying++;
        }
        return staying >= 2;
    }

    private void playHand(Random rnd, Table table) {
        Game game = table.game;
        for (int step = 0; step < 300 && game.isHandInProgress(); step++) {
            Player current = game.getCurrentPlayer();
            assertThat(current).as("somebody is on the clock while the hand is played").isNotNull();
            int roll = rnd.nextInt(100);
            if (roll < 3) {
                standUp(rnd, table);
            } else if (roll < 6) {
                topUp(rnd, table);
            } else if (roll < 8) {
                game.setTurnEndsAt(Instant.now().minusSeconds(1));
                service.playerActOnTimeout(game.getId(), current.getId(), PlayerAction.FOLD);
                table.check("a timeout");
            } else {
                act(rnd, table, current);
            }
        }
    }

    private void standUp(Random rnd, Table table) {
        Game game = table.game;
        List<Player> seated = game.getPlayers().stream().filter(p -> !p.isLeaving()).toList();
        if (seated.isEmpty()) {
            return;
        }
        Player leaver = seated.get(rnd.nextInt(seated.size()));
        service.leaveTable(game.getId(), leaver.getId());
        table.check(leaver.getName() + " standing up");
    }

    private void topUp(Random rnd, Table table) {
        Game game = table.game;
        List<Player> seated = game.getPlayers().stream()
                .filter(p -> !p.isLeaving() && p.getChips() > 0).toList();
        if (seated.isEmpty()) {
            return;
        }
        Player p = seated.get(rnd.nextInt(seated.size()));
        int room = BIG_BLIND * PokerGameService.MAX_BUY_IN_BIG_BLINDS - p.getChips() - p.getPendingTopUp();
        if (room <= 0) {
            return;
        }
        int amount = 1 + rnd.nextInt(room);
        service.topUp(game.getId(), p.getId(), amount);
        table.boughtIn += amount;
        table.check(p.getName() + " topping up " + amount);
    }

    /** A legal action, chosen at random. */
    private void act(Random rnd, Table table, Player p) {
        Game game = table.game;
        int toCall = game.getCurrentBet() - p.getBetAmount();
        int stack = p.getChips();
        int roll = rnd.nextInt(100);
        PlayerAction action;
        int amount = 0;
        boolean canRaise = stack > Math.max(0, toCall) && game.mayRaise(p);
        if (toCall <= 0) {
            if (roll < 60 || stack == 0) {
                action = PlayerAction.CHECK;
            } else if (roll < 92 && canRaise) {
                if (game.getCurrentBet() == 0) {
                    action = PlayerAction.BET;
                    amount = Math.min(stack, BIG_BLIND + rnd.nextInt(Math.max(1, stack)));
                } else {
                    action = PlayerAction.RAISE;
                    amount = raiseTo(rnd, game, p);
                }
            } else {
                action = PlayerAction.ALL_IN;
            }
        } else if (roll < 30) {
            action = PlayerAction.FOLD;
        } else if (roll < 75 || !canRaise) {
            action = roll >= 95 ? PlayerAction.ALL_IN : PlayerAction.CALL;
        } else if (roll < 93) {
            action = PlayerAction.RAISE;
            amount = raiseTo(rnd, game, p);
        } else {
            action = PlayerAction.ALL_IN;
        }
        // A shove that would raise is a raise: a seat the betting has not been reopened to may
        // only call (all in for less, if that is all it has) or fold.
        boolean shoveRaises = stack + p.getBetAmount() > game.getCurrentBet();
        if (action == PlayerAction.ALL_IN && shoveRaises && !game.mayRaise(p)) {
            action = toCall <= 0 ? PlayerAction.CHECK : PlayerAction.CALL;
        }
        service.playerAct(game.getId(), p.getId(), action, amount);
        table.check(action + " " + amount + " by " + p.getName());
    }

    private static int raiseTo(Random rnd, Game game, Player p) {
        int most = p.getBetAmount() + p.getChips();
        int least = Math.min(most, game.minRaiseTo());
        return least + rnd.nextInt(Math.max(1, most - least + 1));
    }

    /** The hand just played: one record, balanced, and fair. */
    private void checkRecord(Table table) {
        Game game = table.game;
        List<HandSettlement> mine = records.stream()
                .filter(r -> r.getGameId().equals(game.getId()) && r.getHandNumber() == game.getHandNumber())
                .toList();
        assertThat(mine).as("records of hand " + game.getHandNumber()).hasSize(1);
        HandSettlement r = mine.get(0);
        assertThat(r.balances()).as("record balances").isTrue();

        int deadMoney = r.getSeats().stream().mapToInt(HandSettlement.Seat::getDeadContribution).sum();
        for (HandSettlement.Seat s : r.getSeats()) {
            int in = s.getLiveContribution() + s.getDeadContribution();
            assertThat(s.getRefunded()).as(s.getPlayerName() + " refunded").isBetween(0, in);
            if (s.isFolded()) {
                assertThat(s.getWon()).as(s.getPlayerName() + " folded and won").isZero();
            }
            // A seat wins from each opponent at most what it put in itself, and any dead money.
            int net = in - s.getRefunded();
            int canWin = deadMoney;
            for (HandSettlement.Seat t : r.getSeats()) {
                canWin += Math.min(net, t.getLiveContribution() + t.getDeadContribution() - t.getRefunded());
            }
            assertThat(s.getWon()).as(s.getPlayerName() + " won").isLessThanOrEqualTo(canWin);
        }
        Set<UUID> folded = new HashSet<>();
        r.getSeats().stream().filter(HandSettlement.Seat::isFolded).forEach(s -> folded.add(s.getPlayerId()));
        for (HandSettlement.Refund refund : r.getRefunds()) {
            if (!folded.contains(refund.getPlayerId())) {
                assertThat(refund.getReason()).as("a seat still in gets back only a bet nobody matched")
                        .isEqualTo(Pots.RefundReason.UNCALLED);
            }
        }
        for (HandSettlement.PotRecord pot : r.getPots()) {
            assertThat(pot.getAmount()).isPositive();
            assertThat(pot.getEligible()).as("eligible for pot " + pot.getPotIndex()).isNotEmpty()
                    .noneMatch(folded::contains);
            assertThat(pot.isContested()).isEqualTo(pot.getEligible().size() >= 2);
        }
        for (HandSettlement.PayoutRecord payout : r.getPayouts()) {
            HandSettlement.PotRecord pot = r.getPots().stream()
                    .filter(x -> x.getPotIndex() == payout.getPotIndex()).findFirst().orElseThrow();
            assertThat(pot.getEligible()).as("paid from pot " + pot.getPotIndex()).contains(payout.getPlayerId());
        }
    }
}
