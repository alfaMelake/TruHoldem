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
import com.truholdem.exception.InsufficientFundsException;
import com.truholdem.model.Game;
import com.truholdem.model.LedgerTransactionKind;
import com.truholdem.model.Player;
import com.truholdem.model.PlayerAction;
import com.truholdem.model.ReconciliationRun;
import com.truholdem.model.SettingKey;
import com.truholdem.model.TableMoneyMode;
import com.truholdem.model.TableSession;
import com.truholdem.model.User;
import com.truholdem.repository.LedgerTransactionRepository;
import com.truholdem.repository.TableSessionRepository;
import com.truholdem.repository.UserRepository;
import com.truholdem.service.AdminActor;
import com.truholdem.service.PlatformSettingsService;
import com.truholdem.service.PokerGameService;
import com.truholdem.service.ReconciliationService;
import com.truholdem.service.TableModeService;
import com.truholdem.service.TableSeatingService;
import com.truholdem.service.UserService;
import com.truholdem.service.WalletAdjustmentService;
import com.truholdem.service.WalletService;

/**
 * Cash tables playing for money, against a real database: every chip at a real-money table is a
 * birr taken from a wallet, every seat that ends gives its stack back, and the table's escrow always
 * holds exactly the money behind its chips.
 *
 * <p>The clock is slowed right down so the tests deal and act themselves; straddles and Run It
 * Twice are off so a hand goes the way the test plays it.
 */
@SpringBootTest(properties = {
        "app.table.tick-ms=3600000",
        "app.table.runout-step-millis=1",
        "app.table.straddles=false",
        "app.table.run-it-twice=false"
})
@ActiveProfiles("test")
@Import(TestConfig.class)
@DisplayName("Cash tables on the wallet")
class CashTableWalletIntegrationTest {

    @Autowired private PokerGameService games;
    @Autowired private TableSeatingService seating;
    @Autowired private TableModeService modes;
    @Autowired private WalletAdjustmentService adjustments;
    @Autowired private WalletService wallets;
    @Autowired private ReconciliationService reconciliation;
    @Autowired private PlatformSettingsService settings;
    @Autowired private UserService users;
    @Autowired private UserRepository userRepository;
    @Autowired private TableSessionRepository sessions;
    @Autowired private LedgerTransactionRepository ledger;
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
                // a table mid-hand is left; its money is still accounted for
            }
        }
        tables.clear();
    }

    private User account(String prefix) {
        String name = prefix + UUID.randomUUID().toString().substring(0, 6);
        String phone = "+2519" + String.format("%08d", (int) (Math.random() * 1e8));
        return users.createUser(new UserRegistrationDto(phone, name, "Passw0rd!long"));
    }

    /** A player with this many birr available. */
    private User funded(String birr) {
        User player = account("pat");
        adjustments.adjust(new AdminWalletRequest.Adjustment(player.getId(), "CREDIT", birr, "test funds",
                "fund-" + UUID.randomUUID()), admin);
        return player;
    }

    /** An empty 5/10 table playing for money: buy-ins of 400 to 1000 chips. */
    private Game realTable() {
        Game table = games.createTable("Real " + UUID.randomUUID().toString().substring(0, 4), 6, 5, 10);
        tables.add(table.getId());
        return games.applyMoneyMode(table.getId(), TableMoneyMode.REAL);
    }

    private Game sit(Game table, User player, int buyIn) {
        return seating.takeSeat(table.getId(), player.getUsername(), buyIn, player.getId(), null);
    }

    private long available(User player) {
        return wallets.summary(player.getId()).available();
    }

    private Player seatOf(Game table, User player) {
        return table.getPlayers().stream().filter(p -> player.getId().equals(p.getUserId())).findFirst().orElseThrow();
    }

    private Game reload(UUID id) {
        return games.loadGame(id).orElseThrow();
    }

    /** Plays the hand to its end by folding whoever is to act, until one player holds the pot. */
    private Game foldAround(UUID id) {
        Game table = reload(id);
        while (table.isHandInProgress() && table.getRunoutNextAt() == null && table.getCurrentPlayer() != null) {
            table = games.playerAct(id, table.getCurrentPlayer().getId(), PlayerAction.FOLD, 0);
        }
        return table;
    }

    /** Whoever is to act goes all in and everyone else calls; the board is run out. */
    private Game allInAndCall(UUID id) throws InterruptedException {
        Game table = reload(id);
        table = games.playerAct(id, table.getCurrentPlayer().getId(), PlayerAction.ALL_IN, 0);
        while (table.isHandInProgress() && table.getRunoutNextAt() == null && table.getCurrentPlayer() != null) {
            table = games.playerAct(id, table.getCurrentPlayer().getId(), PlayerAction.CALL, 0);
        }
        for (int i = 0; i < 20 && table.isHandInProgress(); i++) {
            Thread.sleep(3);
            try {
                table = games.advanceRunout(id);
            } catch (org.springframework.dao.DataIntegrityViolationException
                     | org.springframework.orm.ObjectOptimisticLockingFailureException e) {
                // The test database is shared by every cached test context, and the table clock of
                // one running the default tick can run this board out first. Its step stands (the
                // hand is settled once: the database refuses a second settlement); this one is
                // refused whole. Carry on from the table as it now stands.
                table = reload(id);
            }
        }
        assertThat(table.isHandInProgress()).as("the board ran out").isFalse();
        return table;
    }

    private void assertBooksClean() {
        AdminWalletDto.ReconciliationRun run = reconciliation.run(ReconciliationRun.Trigger.MANUAL, "test");
        assertThat(run.issues()).as("reconciliation issues").isEmpty();
    }

    // -------------------------------------------------------------------------------------

    @Test
    @DisplayName("6. a buy-in is paid from the wallet into the table's escrow before the seat counts")
    void buyIn() {
        User pat = funded("1000");
        Game table = sit(realTable(), pat, 400);

        assertThat(available(pat)).isEqualTo(60000);
        assertThat(wallets.summary(pat.getId()).atTables()).isEqualTo(40000);
        Player seat = seatOf(table, pat);
        TableSession session = sessions.findById(seat.getSessionId()).orElseThrow();
        assertThat(session.getStatus()).isEqualTo(TableSession.Status.OPEN);
        assertThat(session.getBoughtIn()).isEqualTo(400);
        assertThat(session.getMoneyMode()).isEqualTo(TableMoneyMode.REAL);
        assertThat(ledger.findAll()).filteredOn(t -> session.getId().equals(t.getSessionId()))
                .extracting(t -> t.getKind()).containsExactly(LedgerTransactionKind.BUY_IN);
        assertBooksClean();
    }

    @Test
    @DisplayName("a buy-in the wallet cannot cover is refused, and nothing is seated or taken")
    void buyInNotCovered() {
        User pat = funded("100");
        Game table = realTable();
        assertThatThrownBy(() -> sit(table, pat, 400)).isInstanceOf(InsufficientFundsException.class);
        assertThat(reload(table.getId()).getPlayers()).isEmpty();
        assertThat(available(pat)).isEqualTo(10000);
        assertThat(sessions.findByUserIdOrderByStartedAtDesc(pat.getId(), org.springframework.data.domain.Pageable.unpaged())).isEmpty();
    }

    @Test
    @DisplayName("7. leaving gives the stack back; a played hand moves money between the players, never out of the table")
    void cashOutAfterPlay() {
        User pat = funded("1000");
        User sam = funded("1000");
        Game table = realTable();
        UUID id = table.getId();
        sit(table, pat, 500);
        sit(reload(id), sam, 500);

        games.startTableHand(id);
        Game after = foldAround(id);
        int patStack = seatOf(after, pat).getChips();
        int samStack = seatOf(after, sam).getChips();
        assertThat(patStack + samStack).isEqualTo(1000);
        assertThat(patStack).isNotEqualTo(500);

        games.leaveTable(id, seatOf(after, pat).getId());
        games.leaveTable(id, seatOf(reload(id), sam).getId());

        assertThat(available(pat)).isEqualTo(50000 + 100L * patStack);
        assertThat(available(sam)).isEqualTo(50000 + 100L * samStack);
        assertThat(available(pat) + available(sam)).isEqualTo(200000);
        List<TableSession> ended = sessions.findByTableIdAndStatus(id, TableSession.Status.CLOSED);
        assertThat(ended).hasSize(2).allSatisfy(s -> assertThat(s.getEndReason()).isEqualTo(TableSession.EndReason.LEFT));
        assertBooksClean();
    }

    @Test
    @DisplayName("8. a top-up and a refill are paid from the wallet; the same top-up sent twice adds once")
    void topUpAndRefill() throws InterruptedException {
        User pat = funded("3000");
        User sam = funded("3000");
        Game table = realTable();
        UUID id = table.getId();
        sit(table, pat, 400);
        sit(reload(id), sam, 1000);

        games.topUp(id, seatOf(reload(id), pat).getId(), 200, "top-1");
        games.topUp(id, seatOf(reload(id), pat).getId(), 200, "top-1");
        assertThat(seatOf(reload(id), pat).getChips()).isEqualTo(600);
        assertThat(available(pat)).isEqualTo(240000);
        assertThatThrownBy(() -> games.topUp(id, seatOf(reload(id), pat).getId(), 500, "top-2"))
                .isInstanceOf(IllegalArgumentException.class);

        // Play all-in hands until somebody busts, then refill the busted seat.
        User busted = null;
        for (int hand = 0; hand < 30 && busted == null; hand++) {
            games.startTableHand(id);
            Game after = allInAndCall(id);
            if (seatOf(after, pat).getChips() == 0) {
                busted = pat;
            } else if (seatOf(after, sam).getChips() == 0) {
                busted = sam;
            }
        }
        assertThat(busted).as("someone busts within 30 all-in hands").isNotNull();
        long before = available(busted);
        UUID bustedSeat = seatOf(reload(id), busted).getId();
        games.refill(id, bustedSeat, 500, "refill-1");
        games.refill(id, bustedSeat, 500, "refill-1");
        assertThat(seatOf(reload(id), busted).getChips()).isEqualTo(500);
        assertThat(available(busted)).isEqualTo(before - 50000);
        assertBooksClean();
    }

    @Test
    @DisplayName("9. a player who loses the connection mid-hand keeps every chip: the stack goes back once the hand is over")
    void disconnectedMidHand() {
        User pat = funded("1000");
        User sam = funded("1000");
        User kim = funded("1000");
        Game table = realTable();
        UUID id = table.getId();
        sit(table, pat, 500);
        sit(reload(id), sam, 500);
        sit(reload(id), kim, 500);
        Game dealt = games.startTableHand(id);

        // Kim's page closes: the table gives up the seat while the hand goes on.
        Player kimSeat = seatOf(dealt, kim);
        games.leaveTable(id, kimSeat.getId(), TableSession.EndReason.ABSENT);
        Game during = reload(id);
        if (during.getPlayers().stream().anyMatch(p -> p.getId().equals(kimSeat.getId()))) {
            assertThat(seatOf(during, kim).isLeaving()).isTrue();
        }
        Game after = foldAround(id);
        int kimStack = after.getPlayers().stream().filter(p -> p.getId().equals(kimSeat.getId()))
                .mapToInt(p -> p.getChips() + p.getPendingTopUp()).sum();

        // Between hands the clock hands the stack back, without waiting for a next deal.
        games.releaseDepartedSeats(id);

        Game cleared = reload(id);
        assertThat(cleared.getPlayers()).noneMatch(p -> p.getId().equals(kimSeat.getId()));
        TableSession kimSession = sessions.findById(kimSeat.getSessionId()).orElseThrow();
        assertThat(kimSession.getStatus()).isEqualTo(TableSession.Status.CLOSED);
        long kimBack = available(kim) - 50000;
        assertThat(kimBack).isEqualTo(100L * kimSession.getCashedOut());
        if (kimStack > 0) {
            assertThat(kimSession.getCashedOut()).isEqualTo(kimStack);
        }
        assertBooksClean();
    }

    @Test
    @DisplayName("10. coming back after leaving between hands is a new stay with a new buy-in; the old stack went back first")
    void reconnectWithNewBuyIn() {
        User pat = funded("2000");
        User sam = funded("1000");
        Game table = realTable();
        UUID id = table.getId();
        sit(table, pat, 500);
        sit(reload(id), sam, 500);
        games.startTableHand(id);
        foldAround(id);

        Player patSeat = seatOf(reload(id), pat);
        int stack = patSeat.getChips();
        games.leaveTable(id, patSeat.getId());
        assertThat(available(pat)).isEqualTo(150000 + 100L * stack);

        sit(reload(id), pat, 700);
        assertThat(available(pat)).isEqualTo(150000 + 100L * stack - 70000);
        assertThat(sessions.findByUserIdOrderByStartedAtDesc(pat.getId(), org.springframework.data.domain.Pageable.unpaged()))
                .hasSize(2);
        assertBooksClean();
    }

    @Test
    @DisplayName("21. buying in at two tables at once with money for one: one seat, never both")
    void simultaneousBuyIns() throws Exception {
        User pat = funded("500");
        Game first = realTable();
        Game second = realTable();

        List<Object> outcomes = race(List.of(() -> sit(first, pat, 500), () -> sit(second, pat, 500)));

        assertThat(outcomes).filteredOn(o -> o instanceof Game).hasSize(1);
        assertThat(outcomes).filteredOn(o -> o instanceof Throwable)
                .singleElement().isInstanceOf(InsufficientFundsException.class);
        assertThat(available(pat)).isZero();
        assertThat(reload(first.getId()).getPlayers().size() + reload(second.getId()).getPlayers().size()).isEqualTo(1);
        assertBooksClean();
    }

    @Test
    @DisplayName("22. a seating refused at the last moment takes its money back with it")
    void refusedSeatingRollsBackMoney() throws Exception {
        User pat = funded("1000");
        User sam = funded("1000");
        Game table = realTable();

        List<Object> outcomes = race(List.of(
                () -> games.takeSeat(table.getId(), pat.getUsername(), 400, pat.getId(), 0),
                () -> games.takeSeat(table.getId(), sam.getUsername(), 400, sam.getId(), 0)));

        assertThat(outcomes).filteredOn(o -> o instanceof Game).hasSize(1);
        assertThat(reload(table.getId()).getPlayers()).hasSize(1);
        assertThat(available(pat) + available(sam)).isEqualTo(160000);
        assertBooksClean();
    }

    @Test
    @DisplayName("removing a table gives every seated player their stack back, and leaves its escrow empty")
    void removingATable() {
        User pat = funded("1000");
        User sam = funded("1000");
        Game table = realTable();
        UUID id = table.getId();
        sit(table, pat, 400);
        sit(reload(id), sam, 800);

        games.deleteTable(id);
        tables.remove(id);

        assertThat(available(pat)).isEqualTo(100000);
        assertThat(available(sam)).isEqualTo(100000);
        assertThat(sessions.findByTableIdAndStatus(id, TableSession.Status.CLOSED))
                .allSatisfy(s -> assertThat(s.getEndReason()).isEqualTo(TableSession.EndReason.TABLE_REMOVED));
        assertBooksClean();
    }

    @Test
    @DisplayName("real money switched on: an empty table changes at once; a table with players waits until it is empty")
    void realMoneySwitch() {
        User pat = funded("1000");
        Game empty = games.createTable("Empty " + UUID.randomUUID().toString().substring(0, 4), 6, 5, 10);
        Game busy = games.createTable("Busy " + UUID.randomUUID().toString().substring(0, 4), 6, 5, 10);
        tables.add(empty.getId());
        tables.add(busy.getId());
        assertThat(empty.getMoneyMode()).isEqualTo(TableMoneyMode.PLAY);
        sit(busy, pat, 400);
        assertThat(available(pat)).as("free chips cost nothing").isEqualTo(100000);

        settings.change(SettingKey.CASH_REAL_MONEY, "true", "test: real money on", admin);
        try {
            assertThat(reload(empty.getId()).getMoneyMode()).isEqualTo(TableMoneyMode.REAL);
            Game waiting = reload(busy.getId());
            assertThat(waiting.getMoneyMode()).isEqualTo(TableMoneyMode.PLAY);
            assertThat(waiting.getPendingMoneyMode()).isEqualTo(TableMoneyMode.REAL);
            assertThat(waiting.isTakingNewPlayers()).isFalse();
            User sam = funded("1000");
            assertThatThrownBy(() -> sit(waiting, sam, 400)).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("real money");

            games.leaveTable(busy.getId(), seatOf(waiting, pat).getId());
            assertThat(available(pat)).as("free chips are not money").isEqualTo(100000);
            Game changed = reload(busy.getId());
            assertThat(changed.getMoneyMode()).isEqualTo(TableMoneyMode.REAL);
            assertThat(changed.getPendingMoneyMode()).isNull();
            assertThat(changed.isTakingNewPlayers()).isTrue();

            Game made = games.createTable("New " + UUID.randomUUID().toString().substring(0, 4), 6, 5, 10);
            tables.add(made.getId());
            assertThat(made.getMoneyMode()).isEqualTo(TableMoneyMode.REAL);
        } finally {
            settings.change(SettingKey.CASH_REAL_MONEY, "false", "test: restore", admin);
        }
        assertThat(reload(empty.getId()).getMoneyMode()).isEqualTo(TableMoneyMode.PLAY);
        assertThat(modes.applyToAllTables()).isGreaterThanOrEqualTo(0);
        assertBooksClean();
    }

    @Test
    @DisplayName("a player restricted from cash games cannot take a seat or buy more chips")
    void restricted() {
        User pat = funded("1000");
        User sam = funded("1000");
        Game table = realTable();
        sit(table, sam, 400);
        User stored = userRepository.findById(sam.getId()).orElseThrow();
        stored.blockCashGames(Instant.now().plusSeconds(3600), "Under review", admin.username());
        userRepository.save(stored);
        User blockedPat = userRepository.findById(pat.getId()).orElseThrow();
        blockedPat.blockCashGames(Instant.now().plusSeconds(3600), "Under review", admin.username());
        userRepository.save(blockedPat);

        assertThatThrownBy(() -> sit(reload(table.getId()), pat, 400))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("until")
                .as("the administrator's reason is not shown to the player").hasMessageNotContaining("Under review");
        assertThatThrownBy(() -> games.topUp(table.getId(), seatOf(reload(table.getId()), sam).getId(), 100, "t"))
                .isInstanceOf(IllegalStateException.class);
        // Already seated, Sam still leaves with the stack.
        games.leaveTable(table.getId(), seatOf(reload(table.getId()), sam).getId());
        assertThat(available(sam)).isEqualTo(100000);
    }

    @Test
    @DisplayName("reconciliation reports a table whose escrow does not hold the money behind its chips")
    void escrowTampering() {
        User pat = funded("1000");
        Game table = sit(realTable(), pat, 400);
        UUID escrow = jdbc.queryForObject("SELECT id FROM ledger_accounts WHERE account_key = ?", UUID.class,
                "TABLE_ESCROW:" + table.getId());
        UUID house = jdbc.queryForObject("SELECT id FROM ledger_accounts WHERE account_key = 'HOUSE_ADJUSTMENTS'", UUID.class);
        UUID tx = UUID.randomUUID();
        jdbc.update("INSERT INTO ledger_transactions (id, kind, idempotency_key, created_at, business_date) "
                + "VALUES (?, 'ADMIN_DEBIT', ?, CURRENT_TIMESTAMP, CURRENT_DATE)", tx, "tamper:" + tx);
        jdbc.update("INSERT INTO ledger_entries (id, transaction_id, account_id, amount, entry_order) VALUES (?, ?, ?, -100, 0)",
                UUID.randomUUID(), tx, escrow);
        jdbc.update("INSERT INTO ledger_entries (id, transaction_id, account_id, amount, entry_order) VALUES (?, ?, ?, 100, 1)",
                UUID.randomUUID(), tx, house);
        try {
            AdminWalletDto.ReconciliationRun run = reconciliation.run(ReconciliationRun.Trigger.MANUAL, "test");
            assertThat(run.issues()).extracting(AdminWalletDto.Issue::check).contains("TABLE_ESCROW_MISMATCH");
            // And the table itself refuses to move money while its escrow is wrong.
            assertThatThrownBy(() -> games.topUp(table.getId(), seatOf(reload(table.getId()), pat).getId(), 100, "x"))
                    .isInstanceOf(com.truholdem.exception.ChipAccountingException.class);
        } finally {
            jdbc.update("DELETE FROM ledger_entries WHERE transaction_id = ?", tx);
            jdbc.update("DELETE FROM ledger_transactions WHERE id = ?", tx);
        }
        assertBooksClean();
    }

    // -------------------------------------------------------------------------------------

    private static List<Object> race(List<Callable<?>> calls) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(calls.size());
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Object>> futures = new ArrayList<>();
        for (Callable<?> call : calls) {
            futures.add(pool.submit(() -> {
                go.await();
                try {
                    return call.call();
                } catch (Throwable t) {
                    return t;
                }
            }));
        }
        go.countDown();
        List<Object> outcomes = new ArrayList<>();
        for (Future<Object> f : futures) {
            outcomes.add(f.get(60, TimeUnit.SECONDS));
        }
        pool.shutdown();
        return outcomes;
    }
}
