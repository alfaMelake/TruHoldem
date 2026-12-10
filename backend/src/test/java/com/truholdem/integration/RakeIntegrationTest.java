package com.truholdem.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.truholdem.config.TestConfig;
import com.truholdem.dto.AdminWalletDto;
import com.truholdem.dto.AdminWalletRequest;
import com.truholdem.dto.UserRegistrationDto;
import com.truholdem.model.Game;
import com.truholdem.model.HandSettlement;
import com.truholdem.model.LedgerTransaction;
import com.truholdem.model.LedgerTransactionKind;
import com.truholdem.model.Player;
import com.truholdem.model.PlayerAction;
import com.truholdem.model.RakeRule;
import com.truholdem.model.ReconciliationRun;
import com.truholdem.model.TableMoneyMode;
import com.truholdem.model.User;
import com.truholdem.repository.HandSettlementRepository;
import com.truholdem.repository.LedgerTransactionRepository;
import com.truholdem.repository.RakeAttributionRepository;
import com.truholdem.service.AdminActor;
import com.truholdem.service.PokerGameService;
import com.truholdem.service.RakeService;
import com.truholdem.service.ReconciliationService;
import com.truholdem.service.TableSeatingService;
import com.truholdem.service.UserService;
import com.truholdem.service.WalletAdjustmentService;
import com.truholdem.service.WalletService;

/**
 * The rake at real-money tables, against a real database. Each test gives its own tables their own
 * rule, so no other table is raked.
 */
@SpringBootTest(properties = {
        "app.table.tick-ms=3600000",
        "app.table.runout-step-millis=1",
        "app.table.straddles=false",
        "app.table.run-it-twice=false"
})
@ActiveProfiles("test")
@Import(TestConfig.class)
@DisplayName("Rake against the database")
class RakeIntegrationTest {

    @Autowired private PokerGameService games;
    @Autowired private TableSeatingService seating;
    @Autowired private RakeService rake;
    @Autowired private WalletAdjustmentService adjustments;
    @Autowired private WalletService wallets;
    @Autowired private ReconciliationService reconciliation;
    @Autowired private UserService users;
    @Autowired private HandSettlementRepository settlements;
    @Autowired private LedgerTransactionRepository ledger;
    @Autowired private RakeAttributionRepository attributions;
    @Autowired private JdbcTemplate jdbc;

    private AdminActor admin;
    private final List<UUID> tables = new ArrayList<>();

    @BeforeEach
    void setUp() {
        User boss = account("boss");
        users.addRoleToUser(boss.getId(), "ADMIN");
        admin = new AdminActor(boss.getId(), boss.getUsername());
    }

    @AfterEach
    void cleanUp() {
        for (UUID id : tables) {
            try {
                Game table = games.loadGame(id).orElse(null);
                if (table != null && !table.isHandInProgress()) {
                    games.deleteTable(id);
                }
            } catch (RuntimeException ignored) {
                // left as it is: its money is still accounted for
            }
        }
        tables.clear();
    }

    private User account(String prefix) {
        String name = prefix + UUID.randomUUID().toString().substring(0, 6);
        String phone = "+2519" + String.format("%08d", (int) (Math.random() * 1e8));
        return users.createUser(new UserRegistrationDto(phone, name, "Passw0rd!long"));
    }

    private User funded(String birr) {
        User player = account("pat");
        adjustments.adjust(new AdminWalletRequest.Adjustment(player.getId(), "CREDIT", birr, "test funds",
                "fund-" + UUID.randomUUID()), admin);
        return player;
    }

    /** A real-money 50/100 table with its own rule: buy-ins of 4,000 to 10,000 chips. */
    private Game raked(int bp, int cap, boolean noFlopNoDrop) {
        Game table = games.createTable("Raked " + UUID.randomUUID().toString().substring(0, 4), 6, 50, 100);
        tables.add(table.getId());
        table = games.applyMoneyMode(table.getId(), TableMoneyMode.REAL);
        rake.changeForTable(table.getId(), table.getGameType(),
                new RakeService.RuleChange(bp, cap, 0, noFlopNoDrop, true, "test rule"), admin);
        return table;
    }

    private Game sit(Game table, User player, int buyIn) {
        return seating.takeSeat(table.getId(), player.getUsername(), buyIn, player.getId(), null);
    }

    private Game reload(UUID id) {
        return games.loadGame(id).orElseThrow();
    }

    private static Player seatOf(Game table, User player) {
        return table.getPlayers().stream().filter(p -> player.getId().equals(p.getUserId())).findFirst().orElseThrow();
    }

    /** Calls preflop and checks every later street to the showdown. */
    private Game checkDown(UUID id) {
        Game table = reload(id);
        while (table.isHandInProgress()) {
            Player turn = table.getCurrentPlayer();
            PlayerAction action = turn.getBetAmount() < table.getCurrentBet() ? PlayerAction.CALL : PlayerAction.CHECK;
            table = games.playerAct(id, turn.getId(), action, 0);
        }
        return table;
    }

    private List<LedgerTransaction> rakeFor(UUID tableId) {
        return ledger.findAll().stream()
                .filter(t -> t.getKind() == LedgerTransactionKind.RAKE && tableId.equals(t.getTableId())).toList();
    }

    private void assertBooksClean() {
        AdminWalletDto.ReconciliationRun run = reconciliation.run(ReconciliationRun.Trigger.MANUAL, "test");
        assertThat(run.issues()).as("reconciliation issues").isEmpty();
    }

    @Test
    @DisplayName("11-12. a hand to the showdown pays 7% of the pot to the house, once, as the settlement records it")
    void showdownRaked() {
        User pat = funded("20000");
        User sam = funded("20000");
        Game table = raked(700, 500, true);
        UUID id = table.getId();
        sit(table, pat, 5000);
        sit(reload(id), sam, 5000);
        long houseBefore = wallets.platformTotals().rake();

        games.startTableHand(id);
        Game after = checkDown(id);

        HandSettlement record = settlements.findByGameIdAndHandNumber(id, after.getHandNumber()).orElseThrow();
        assertThat(record.getMoneyMode()).isEqualTo(TableMoneyMode.REAL);
        assertThat(record.getEligiblePot()).isEqualTo(200);
        assertThat(record.getTotalRake()).isEqualTo(14);
        assertThat(record.getRakeBp()).isEqualTo(700);
        assertThat(record.getRakeCap()).isEqualTo(500);
        assertThat(record.getTotalPaid()).isEqualTo(186);
        assertThat(rakeFor(id)).singleElement().satisfies(t -> {
            assertThat(t.getHandNumber()).isEqualTo(after.getHandNumber());
            assertThat(t.getSettlementId()).isEqualTo(record.getId());
        });
        assertThat(wallets.platformTotals().rake() - houseBefore).isEqualTo(1400);
        assertThat(seatOf(after, pat).getChips() + seatOf(after, sam).getChips()).isEqualTo(10000 - 14);
        assertThat(attributions.findBySettlementId(record.getId()).stream().mapToInt(a -> a.getAmount()).sum())
                .isEqualTo(14);
        assertBooksClean();
    }

    @Test
    @DisplayName("no flop, no drop: a hand won before the flop pays nothing")
    void noFlopNoDrop() {
        User pat = funded("20000");
        User sam = funded("20000");
        Game table = raked(700, 500, true);
        UUID id = table.getId();
        sit(table, pat, 5000);
        sit(reload(id), sam, 5000);

        Game dealt = games.startTableHand(id);
        Game after = games.playerAct(id, dealt.getCurrentPlayer().getId(), PlayerAction.FOLD, 0);

        assertThat(after.isHandInProgress()).isFalse();
        assertThat(settlements.findByGameIdAndHandNumber(id, after.getHandNumber()).orElseThrow().getTotalRake()).isZero();
        assertThat(rakeFor(id)).isEmpty();
        assertBooksClean();
    }

    @Test
    @DisplayName("18. an uncalled bet goes back unraked: only the matched chips are raked")
    void uncalledNotRaked() {
        User pat = funded("20000");
        User sam = funded("20000");
        Game table = raked(700, 500, false);
        UUID id = table.getId();
        sit(table, pat, 5000);
        sit(reload(id), sam, 5000);

        Game dealt = games.startTableHand(id);
        Player opener = dealt.getCurrentPlayer();
        Game raised = games.playerAct(id, opener.getId(), PlayerAction.RAISE, 300);
        Game after = games.playerAct(id, raised.getCurrentPlayer().getId(), PlayerAction.FOLD, 0);

        HandSettlement record = settlements.findByGameIdAndHandNumber(id, after.getHandNumber()).orElseThrow();
        assertThat(record.getTotalRefunded()).isPositive();
        assertThat(record.getEligiblePot()).isEqualTo(200);
        assertThat(record.getTotalRake()).isEqualTo(14);
        assertThat(record.getTotalRefunded() + record.getTotalPaid() + record.getTotalRake()).isEqualTo(record.getTotalInPot());
        assertBooksClean();
    }

    @Test
    @DisplayName("24. a rule changed during a hand applies from the next hand, never to the one being played")
    void ruleChangeAppliesToNewHands() {
        User pat = funded("20000");
        User sam = funded("20000");
        Game table = raked(700, 500, false);
        UUID id = table.getId();
        sit(table, pat, 5000);
        sit(reload(id), sam, 5000);

        games.startTableHand(id);
        rake.changeForTable(id, table.getGameType(), new RakeService.RuleChange(1000, 500, 0, false, true, "now 10%"), admin);
        Game first = checkDown(id);
        assertThat(settlements.findByGameIdAndHandNumber(id, first.getHandNumber()).orElseThrow().getTotalRake())
                .as("dealt under 7%").isEqualTo(14);

        games.startTableHand(id);
        Game second = checkDown(id);
        assertThat(settlements.findByGameIdAndHandNumber(id, second.getHandNumber()).orElseThrow().getTotalRake())
                .as("dealt under 10%").isEqualTo(20);
        assertThat(rake.history(50)).filteredOn(r -> id.equals(r.getTableId()))
                .extracting(RakeRule::getPercentBp).contains(700, 1000);
        assertBooksClean();
    }

    @Test
    @DisplayName("19-20, 22. a settlement that fails after the rake is posted takes the rake back with it; settled again, it pays once")
    void interruptedSettlement() {
        User pat = funded("20000");
        User sam = funded("20000");
        Game table = raked(700, 500, false);
        UUID id = table.getId();
        sit(table, pat, 5000);
        sit(reload(id), sam, 5000);
        Game atRiver = games.startTableHand(id);
        // Heads-up, called and checked down: seven actions leave the last check of the river.
        for (int i = 0; i < 7; i++) {
            Player turn = atRiver.getCurrentPlayer();
            PlayerAction action = turn.getBetAmount() < atRiver.getCurrentBet() ? PlayerAction.CALL : PlayerAction.CHECK;
            atRiver = games.playerAct(id, turn.getId(), action, 0);
        }
        assertThat(atRiver.getPhase()).isEqualTo(com.truholdem.model.GamePhase.RIVER);
        assertThat(atRiver.isHandInProgress()).isTrue();

        // Break the table's escrow so the settlement's own check fails after the rake was posted.
        UUID escrow = jdbc.queryForObject("SELECT id FROM ledger_accounts WHERE account_key = ?", UUID.class,
                "TABLE_ESCROW:" + id);
        UUID house = jdbc.queryForObject("SELECT id FROM ledger_accounts WHERE account_key = 'HOUSE_ADJUSTMENTS'", UUID.class);
        UUID tamper = UUID.randomUUID();
        jdbc.update("INSERT INTO ledger_transactions (id, kind, idempotency_key, created_at, business_date) "
                + "VALUES (?, 'ADMIN_DEBIT', ?, CURRENT_TIMESTAMP, CURRENT_DATE)", tamper, "tamper:" + tamper);
        jdbc.update("INSERT INTO ledger_entries (id, transaction_id, account_id, amount, entry_order) VALUES (?, ?, ?, -1, 0)",
                UUID.randomUUID(), tamper, escrow);
        jdbc.update("INSERT INTO ledger_entries (id, transaction_id, account_id, amount, entry_order) VALUES (?, ?, ?, 1, 1)",
                UUID.randomUUID(), tamper, house);
        Game finalTurn = atRiver;
        try {
            assertThatThrownBy(() -> games.playerAct(id, finalTurn.getCurrentPlayer().getId(), PlayerAction.CHECK, 0))
                    .isInstanceOf(com.truholdem.exception.ChipAccountingException.class);
            assertThat(rakeFor(id)).as("rolled back with the settlement").isEmpty();
            assertThat(settlements.findByGameIdAndHandNumber(id, finalTurn.getHandNumber())).isEmpty();
            assertThat(reload(id).isHandInProgress()).isTrue();
        } finally {
            jdbc.update("DELETE FROM ledger_entries WHERE transaction_id = ?", tamper);
            jdbc.update("DELETE FROM ledger_transactions WHERE id = ?", tamper);
        }

        Game settled = checkDown(id);
        assertThat(settled.isHandInProgress()).isFalse();
        assertThat(rakeFor(id)).hasSize(1);
        // Settling the finished hand again moves nothing, and the rake cannot be collected twice.
        games.resolveShowdown(reload(id));
        assertThat(rakeFor(id)).hasSize(1);
        HandSettlement record = settlements.findByGameIdAndHandNumber(id, settled.getHandNumber()).orElseThrow();
        assertThatThrownBy(() -> jdbc.update("INSERT INTO ledger_transactions (id, kind, idempotency_key, created_at, business_date) "
                + "VALUES (?, 'RAKE', ?, CURRENT_TIMESTAMP, CURRENT_DATE)", UUID.randomUUID(),
                "rake:" + id + ":" + record.getHandNumber()))
                .as("the database refuses a second rake for the same hand").isInstanceOf(Exception.class);
        assertBooksClean();
    }

    @Test
    @DisplayName("the house's rake is exactly what the players lost: their wallets and the house add up to what they brought")
    void houseAndPlayersBalance() {
        User pat = funded("20000");
        User sam = funded("20000");
        Game table = raked(700, 30, false);
        UUID id = table.getId();
        sit(table, pat, 5000);
        sit(reload(id), sam, 5000);
        long houseBefore = wallets.platformTotals().rake();

        int hands = 0;
        for (int i = 0; i < 6; i++) {
            games.startTableHand(id);
            checkDown(id);
            hands++;
        }
        Game end = reload(id);
        games.leaveTable(id, seatOf(end, pat).getId());
        games.leaveTable(id, seatOf(reload(id), sam).getId());

        long houseTook = wallets.platformTotals().rake() - houseBefore;
        assertThat(rakeFor(id)).hasSize(hands);
        assertThat(houseTook).isEqualTo(hands * 1400L);
        long players = wallets.summary(pat.getId()).available() + wallets.summary(sam.getId()).available();
        assertThat(players + houseTook).isEqualTo(4_000_000L);
        assertBooksClean();
    }
}
