package com.truholdem.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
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
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.truholdem.config.TestConfig;
import com.truholdem.dto.AdminCashDto;
import com.truholdem.dto.AdminCashRequest;
import com.truholdem.dto.AdminWalletDto;
import com.truholdem.dto.AdminWalletRequest;
import com.truholdem.dto.UserRegistrationDto;
import com.truholdem.model.AdminAuditRecord;
import com.truholdem.model.Game;
import com.truholdem.model.GamePhase;
import com.truholdem.model.HandHistory;
import com.truholdem.model.Money;
import com.truholdem.model.Player;
import com.truholdem.model.PlayerAction;
import com.truholdem.model.ReconciliationRun;
import com.truholdem.model.SettingKey;
import com.truholdem.model.TableMoneyMode;
import com.truholdem.model.TableSession;
import com.truholdem.model.User;
import com.truholdem.repository.HandHistoryRepository;
import com.truholdem.repository.TableSessionRepository;
import com.truholdem.service.AdminActor;
import com.truholdem.service.AdminAuditService;
import com.truholdem.service.CashAdminService;
import com.truholdem.service.LedgerService;
import com.truholdem.service.PlatformSettingsService;
import com.truholdem.service.PokerGameService;
import com.truholdem.service.RakeService;
import com.truholdem.service.ReconciliationService;
import com.truholdem.service.RefreshTokenService;
import com.truholdem.service.TableSeatingService;
import com.truholdem.service.UserService;
import com.truholdem.service.WalletAdjustmentService;
import com.truholdem.service.WalletService;

/**
 * Cash-game administration against a real database: tables, players and their restrictions, the
 * live monitor, and revenue and reports checked against the ledger itself (test 25).
 */
@SpringBootTest(properties = {
        "app.table.tick-ms=3600000",
        "app.table.runout-step-millis=1",
        "app.table.straddles=false",
        "app.table.run-it-twice=false"
})
@ActiveProfiles("test")
@Import(TestConfig.class)
@DisplayName("Cash-game administration against the database")
class CashAdminIntegrationTest {

    @Autowired private CashAdminService cash;
    @Autowired private PokerGameService games;
    @Autowired private TableSeatingService seating;
    @Autowired private RakeService rake;
    @Autowired private WalletAdjustmentService adjustments;
    @Autowired private WalletService wallets;
    @Autowired private LedgerService ledger;
    @Autowired private ReconciliationService reconciliation;
    @Autowired private PlatformSettingsService settings;
    @Autowired private AdminAuditService audit;
    @Autowired private RefreshTokenService refreshTokens;
    @Autowired private TableSessionRepository sessions;
    @Autowired private HandHistoryRepository histories;
    @Autowired private com.truholdem.repository.UserRepository userRepository;
    @Autowired private UserService users;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;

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

    // ------------------------------------------------------------------------ helpers --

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

    /** A real-money 50/100 table: buy-ins of 4,000 to 10,000 chips. */
    private Game realTable() {
        Game table = games.createTable("Admin " + UUID.randomUUID().toString().substring(0, 4), 6, 50, 100);
        tables.add(table.getId());
        return games.applyMoneyMode(table.getId(), TableMoneyMode.REAL);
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

    private List<String> auditActions(UUID target) {
        return audit.forTarget(target, 50).stream().map(AdminAuditRecord::getAction).toList();
    }

    private TableSession latestSession(User player) {
        return sessions.findByUserIdOrderByStartedAtDesc(player.getId(), PageRequest.of(0, 1)).get(0);
    }

    private void assertBooksClean() {
        AdminWalletDto.ReconciliationRun run = reconciliation.run(ReconciliationRun.Trigger.MANUAL, "test");
        assertThat(run.issues()).as("reconciliation issues").isEmpty();
    }

    private long sql(String query, Object... args) {
        Long value = jdbc.queryForObject(query, Long.class, args);
        return value == null ? 0 : value;
    }

    /** One day's figures as the ledger and the settlement records hold them, read straight from the tables. */
    private record Figures(long houseRake, long rakeTransactions, long broughtToTables, long takenFromTables,
                           long cashHands) {
    }

    private Figures figures(LocalDate day) {
        Instant start = day.atStartOfDay(ledger.zone()).toInstant();
        Instant end = day.plusDays(1).atStartOfDay(ledger.zone()).toInstant();
        String escrowLegs = """
                select coalesce(sum(e.amount), 0) from ledger_entries e
                join ledger_transactions t on t.id = e.transaction_id
                join ledger_accounts a on a.id = e.account_id
                where a.account_type = 'TABLE_ESCROW' and t.business_date = ? and t.kind in
                """;
        return new Figures(
                sql("""
                        select coalesce(sum(e.amount), 0) from ledger_entries e
                        join ledger_transactions t on t.id = e.transaction_id
                        join ledger_accounts a on a.id = e.account_id
                        where t.kind = 'RAKE' and a.account_type = 'HOUSE_RAKE' and t.business_date = ?
                        """, day),
                sql("select count(*) from ledger_transactions where kind = 'RAKE' and business_date = ?", day),
                sql(escrowLegs + " ('BUY_IN', 'REBUY', 'TOP_UP')", day),
                -sql(escrowLegs + " ('CASH_OUT')", day),
                sql("select count(*) from hand_settlements where tournament_id is null and settled_at >= ? and settled_at < ?",
                        start.atOffset(ZoneOffset.UTC), end.atOffset(ZoneOffset.UTC)));
    }

    // -------------------------------------------------------------------------- tables --

    @Test
    @DisplayName("a table made in the dashboard is in the lobby with the platform's defaults; changes are checked and audited")
    void tableManagement() {
        AdminCashDto.TableRow made = cash.createTable(
                new AdminCashRequest.Table("Dashboard table", 50, 100, 6, null, null, null, null), admin);
        UUID id = made.id();
        tables.add(id);

        assertThat(made.lobby()).isTrue();
        assertThat(made.active()).isTrue();
        assertThat(made.acceptingPlayers()).isTrue();
        assertThat(made.minBuyIn()).isEqualTo(100 * settings.getInt(SettingKey.CASH_NEW_TABLE_MIN_BB));
        assertThat(made.maxBuyIn()).isEqualTo(100 * settings.getInt(SettingKey.CASH_NEW_TABLE_MAX_BB));
        assertThat(made.turnSeconds()).isEqualTo(settings.getInt(SettingKey.CASH_NEW_TABLE_TURN_SECONDS));
        assertThat(made.moneyMode()).isEqualTo(settings.getBoolean(SettingKey.CASH_REAL_MONEY) ? "REAL" : "PLAY");
        assertThat(games.listTables()).extracting(Game::getId).contains(id);
        assertThat(cash.tables()).extracting(AdminCashDto.TableRow::id).contains(id);
        assertThat(auditActions(id)).contains("TABLE_CREATED");

        // With a player seated, the stakes stay as they are; the name and the clock may change.
        User pat = funded("20000");
        sit(reload(id), pat, made.minBuyIn());
        assertThatThrownBy(() -> cash.updateTable(id,
                new AdminCashRequest.Table("Dashboard table", 100, 200, 6, null, null, null, "higher stakes"), admin))
                .isInstanceOf(IllegalStateException.class);
        AdminCashDto.TableRow renamed = cash.updateTable(id,
                new AdminCashRequest.Table("Renamed table", 50, 100, 6, null, null, 30, null), admin);
        assertThat(renamed.name()).isEqualTo("Renamed table");
        assertThat(renamed.turnSeconds()).isEqualTo(30);
        assertThat(renamed.minBuyIn()).as("kept").isEqualTo(made.minBuyIn());
        AdminAuditRecord changed = audit.forTarget(id, 50).stream()
                .filter(r -> r.getAction().equals("TABLE_CHANGED")).findFirst().orElseThrow();
        assertThat(changed.getDetails()).contains("Dashboard table").contains("Renamed table");

        // Out of service: gone from the lobby and closed to newcomers; the seated player stays.
        assertThatThrownBy(() -> cash.setAvailability(id, false, null, " ", admin))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> cash.setAvailability(id, null, null, "nothing", admin))
                .isInstanceOf(IllegalArgumentException.class);
        AdminCashDto.TableRow closed = cash.setAvailability(id, false, null, "maintenance", admin);
        assertThat(closed.active()).isFalse();
        assertThat(closed.seated()).isEqualTo(1);
        assertThat(games.listTables()).extracting(Game::getId).doesNotContain(id);
        User sam = funded("20000");
        assertThatThrownBy(() -> sit(reload(id), sam, made.minBuyIn()))
                .isInstanceOf(IllegalStateException.class);
        AdminAuditRecord deactivated = audit.forTarget(id, 50).stream()
                .filter(r -> r.getAction().equals("TABLE_DEACTIVATED")).findFirst().orElseThrow();
        assertThat(deactivated.getReason()).isEqualTo("maintenance");
        assertThat(deactivated.getDetails()).as("the state before the change")
                .contains("\"activeBefore\":true").contains("\"active\":false");

        AdminCashDto.TableRow reopened = cash.setAvailability(id, true, null, "maintenance done", admin);
        assertThat(reopened.active()).isTrue();
        sit(reload(id), sam, made.minBuyIn());
        assertThat(reload(id).getPlayers()).hasSize(2);
    }

    // ------------------------------------------------------------------------- players --

    @Test
    @DisplayName("a player removed between hands leaves exactly as leaving does: seat gone, stack back in the wallet")
    void removedBetweenHands() {
        User pat = funded("20000");
        User sam = funded("20000");
        Game table = realTable();
        UUID id = table.getId();
        sit(table, pat, 5000);
        sit(reload(id), sam, 5000);
        long before = wallets.summary(pat.getId()).available();

        assertThatThrownBy(() -> cash.removeFromTable(pat.getId(), id, "", admin))
                .isInstanceOf(IllegalArgumentException.class);
        cash.removeFromTable(pat.getId(), id, "abusive chat", admin);

        assertThat(reload(id).getPlayers()).noneMatch(p -> pat.getId().equals(p.getUserId()));
        assertThat(wallets.summary(pat.getId()).available() - before).isEqualTo(Money.ofChips(5000));
        TableSession stay = latestSession(pat);
        assertThat(stay.getStatus()).isEqualTo(TableSession.Status.CLOSED);
        assertThat(stay.getEndReason()).isEqualTo(TableSession.EndReason.ADMIN_REMOVED);
        assertThat(stay.getCashedOut()).isEqualTo(5000);
        assertThat(auditActions(pat.getId())).contains("PLAYER_REMOVED_FROM_TABLE");
        assertBooksClean();
    }

    @Test
    @DisplayName("a player removed during a hand is folded out of it; the stack they kept goes back to their wallet")
    void removedDuringAHand() {
        User pat = funded("20000");
        User sam = funded("20000");
        Game table = realTable();
        UUID id = table.getId();
        sit(table, pat, 5000);
        sit(reload(id), sam, 5000);
        long before = wallets.summary(pat.getId()).available();
        games.startTableHand(id);

        cash.removeFromTable(pat.getId(), id, "collusion review", admin);

        Game after = reload(id);
        assertThat(after.isHandInProgress()).as("heads-up: folding one ends the hand").isFalse();
        assertThat(after.getPlayers()).noneMatch(p -> pat.getId().equals(p.getUserId()));
        TableSession stay = latestSession(pat);
        assertThat(stay.getEndReason()).isEqualTo(TableSession.EndReason.ADMIN_REMOVED);
        assertThat(stay.getCashedOut()).as("less the blind they had posted").isBetween(4900L, 4950L);
        assertThat(wallets.summary(pat.getId()).available() - before).isEqualTo(Money.ofChips(stay.getCashedOut()));
        assertBooksClean();
    }

    @Test
    @DisplayName("a restricted player cannot sit at a cash table until it is lifted, and is not shown the reason")
    void restriction() {
        User pat = funded("20000");
        Game table = realTable();

        assertThatThrownBy(() -> cash.restrict(pat.getId(), Instant.now().minusSeconds(5), "already over", admin))
                .isInstanceOf(IllegalArgumentException.class);
        AdminCashDto.PlayerRow restricted = cash.restrict(pat.getId(), Instant.now().plusSeconds(3600), "cooling off", admin);
        assertThat(restricted.cashBlockedUntil()).isNotNull();
        assertThat(restricted.cashBlockReason()).isEqualTo("cooling off");
        assertThatThrownBy(() -> sit(reload(table.getId()), pat, 5000))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("until")
                .hasMessageNotContaining("cooling off");

        AdminCashDto.PlayerRow lifted = cash.restrict(pat.getId(), null, "appeal upheld", admin);
        assertThat(lifted.cashBlockedUntil()).isNull();
        sit(reload(table.getId()), pat, 5000);
        assertThat(reload(table.getId()).getPlayers()).hasSize(1);
        assertThat(auditActions(pat.getId())).contains("CASH_RESTRICTED", "CASH_RESTRICTION_LIFTED");
    }

    @Test
    @DisplayName("signing a player out everywhere ends every sign-in they could renew")
    void signOutEverywhere() {
        User pat = account("pat");
        refreshTokens.createRefreshToken(pat);
        assertThat(refreshTokens.findTokensByUser(pat)).isNotEmpty();

        assertThatThrownBy(() -> cash.signOutEverywhere(pat.getId(), null, admin))
                .isInstanceOf(IllegalArgumentException.class);
        Instant before = Instant.now();
        cash.signOutEverywhere(pat.getId(), "account reported stolen", admin);

        assertThat(refreshTokens.findTokensByUser(pat)).isEmpty();
        assertThat(userRepository.findSignedOutAtById(pat.getId())).hasValueSatisfying(at ->
                assertThat(at).isAfterOrEqualTo(before.truncatedTo(java.time.temporal.ChronoUnit.MILLIS)));
        assertThat(auditActions(pat.getId())).contains("PLAYER_SIGNED_OUT");
    }

    // ---------------------------------------------------------------------------- live --

    @Test
    @DisplayName("the live monitor shows a hand as it stands -- stacks, bets, whose turn -- and nobody's cards")
    void liveMonitor() throws Exception {
        User pat = funded("20000");
        User sam = funded("20000");
        Game table = realTable();
        UUID id = table.getId();
        sit(table, pat, 5000);
        sit(reload(id), sam, 5000);
        Game dealt = games.startTableHand(id);

        AdminCashDto.LiveTable mine = cash.live().stream().filter(t -> t.id().equals(id)).findFirst().orElseThrow();
        assertThat(mine.moneyMode()).isEqualTo("REAL");
        assertThat(mine.seats()).hasSize(2);
        assertThat(mine.seats()).filteredOn(AdminCashDto.LiveSeat::toAct).singleElement()
                .satisfies(s -> assertThat(s.playerId()).isEqualTo(dealt.getCurrentPlayer().getId()));
        assertThat(mine.seats()).extracting(AdminCashDto.LiveSeat::bet).containsExactlyInAnyOrder(50, 100);
        assertThat(mine.handSeconds()).isNotNull();
        assertThat(mine.toAct()).isEqualTo(dealt.getCurrentPlayer().getName());

        String json = mapper.writeValueAsString(mine).toLowerCase(java.util.Locale.ROOT);
        assertThat(json).doesNotContain("card").doesNotContain("suit").doesNotContain("hole");
        checkDown(id);
    }

    // ------------------------------------------------------- revenue and reports (25) --

    @Test
    @DisplayName("25. revenue, reports and the overview agree with the ledger, figure for figure")
    void revenueAndReportsMatchTheLedger() {
        User pat = funded("20000");
        User sam = funded("20000");
        Game table = realTable();
        UUID id = table.getId();
        rake.changeForTable(id, table.getGameType(), new RakeService.RuleChange(700, 500, 0, false, true, "test rule"), admin);
        sit(table, pat, 5000);
        sit(reload(id), sam, 5000);
        for (int i = 0; i < 3; i++) {
            games.startTableHand(id);
            checkDown(id);
        }
        Game end = reload(id);
        games.leaveTable(id, seatOf(end, pat).getId());
        games.leaveTable(id, seatOf(reload(id), sam).getId());

        LocalDate today = ledger.today();

        // The dashboard's figures and the database's, read together; read again if another
        // test's table played a hand meanwhile (the database is shared, and its clocks run).
        Figures db;
        AdminCashDto.Revenue revenue;
        AdminCashDto.Report report;
        AdminCashDto.Overview overview;
        int reads = 0;
        do {
            db = figures(today);
            revenue = cash.revenue(today, today);
            report = cash.report(today, today, "day");
            overview = cash.overview(today, today);
        } while (!db.equals(figures(today)) && ++reads < 5);
        long houseRake = db.houseRake();
        long rakeTransactions = db.rakeTransactions();
        long broughtToTables = db.broughtToTables();
        long takenFromTables = db.takenFromTables();
        long cashHands = db.cashHands();
        long patAttributed = sql("select coalesce(sum(amount), 0) from rake_attributions where user_id = ?", pat.getId());

        // Revenue: every grouping adds up to the ledger's total.
        assertThat(revenue.totalRake()).isEqualTo(houseRake);
        assertThat(revenue.rakedHands()).isEqualTo(rakeTransactions);
        assertThat(revenue.averageRakePerRakedHand()).isEqualTo(houseRake / rakeTransactions);
        assertThat(revenue.byDay().stream().mapToLong(AdminCashDto.RevenueRow::rake).sum()).isEqualTo(houseRake);
        assertThat(revenue.byTable().stream().mapToLong(AdminCashDto.RevenueRow::rake).sum()).isEqualTo(houseRake);
        assertThat(revenue.byGameType().stream().mapToLong(AdminCashDto.RevenueRow::rake).sum()).isEqualTo(houseRake);
        assertThat(revenue.byPlayer().stream().mapToLong(AdminCashDto.RevenueRow::rake).sum()).isEqualTo(houseRake);
        assertThat(revenue.byTable()).filteredOn(r -> r.key().equals(id.toString())).singleElement().satisfies(r -> {
            assertThat(r.rake()).as("3 hands, 14 chips each").isEqualTo(3 * 1400L);
            assertThat(r.rakedHands()).isEqualTo(3);
            assertThat(r.label()).isEqualTo(table.getName());
        });
        String revenueCsv = cash.revenueCsv(today, today);
        assertThat(revenueCsv).startsWith("group,key,label,rake_birr,raked_hands\n")
                .contains("table," + id + "," + table.getName() + ",42.00,3\n")
                .contains("total,,," + Money.format(houseRake) + "," + rakeTransactions + "\n");

        // The report: gameplay and money, the same totals.
        assertThat(report.rows()).singleElement().satisfies(r -> assertThat(r.hands()).isEqualTo(cashHands));
        AdminCashDto.ReportRow total = report.total();
        assertThat(total.hands()).isEqualTo(cashHands);
        assertThat(total.rake()).isEqualTo(houseRake);
        assertThat(total.rakedHands()).isEqualTo(rakeTransactions);
        assertThat(total.buyIns()).isEqualTo(broughtToTables);
        assertThat(total.cashOuts()).isEqualTo(takenFromTables);
        assertThat(total.activePlayers()).isGreaterThanOrEqualTo(2);
        assertThat(total.newPlayers()).as("pat and sam sat down for the first time today").isGreaterThanOrEqualTo(2);
        assertThat(total.activePlayers()).isEqualTo(total.newPlayers() + total.returningPlayers());
        assertThat(report.previousTotal().from()).isEqualTo(today.minusDays(1));
        assertThat(report.previousTotal().to()).isEqualTo(today.minusDays(1));
        assertThat(cash.reportCsv(today, today, "day").lines()).hasSize(4).first().asString().startsWith("period,from,to");

        // The overview: the same rake and hands.
        assertThat(overview.rakeInRange()).isEqualTo(houseRake);
        assertThat(overview.rakeToday()).isEqualTo(houseRake);
        assertThat(overview.handsInRange()).isEqualTo(cashHands);
        assertThat(overview.days()).singleElement().satisfies(d -> {
            assertThat(d.rake()).isEqualTo(houseRake);
            assertThat(d.buyIns()).isEqualTo(broughtToTables);
            assertThat(d.cashOuts()).isEqualTo(takenFromTables);
        });

        // The players' own figures, from their sessions and the rake attributed to them.
        AdminCashDto.PlayerRow row = cash.players(pat.getUsername(), 10).stream().findFirst().orElseThrow();
        assertThat(row.userId()).isEqualTo(pat.getId());
        assertThat(row.realBoughtIn()).isEqualTo(5000);
        assertThat(row.realCashedOut()).isEqualTo(latestSession(pat).getCashedOut());
        assertThat(row.net()).isEqualTo(row.realCashedOut() - 5000);
        assertThat(row.hands()).isEqualTo(3);
        assertThat(row.rakeAttributed()).isEqualTo(patAttributed);
        assertThat(row.tablesNow()).isZero();
        assertThat(cash.players(pat.getId().toString(), 10)).extracting(AdminCashDto.PlayerRow::userId)
                .containsExactly(pat.getId());
        AdminCashDto.PlayerDetail detail = cash.player(pat.getId());
        assertThat(detail.sessions()).singleElement().satisfies(s -> assertThat(s.net()).isEqualTo(row.net()));
        assertThat(detail.recentHands()).hasSize(3).allSatisfy(h -> assertThat(h.tableId()).isEqualTo(id));
        assertThat(detail.wallet()).isNotNull();
        assertBooksClean();
    }

    @Test
    @DisplayName("a hand's timeline is its history's actions in the order they were made; a hand with none has none")
    void handTimeline() {
        User pat = funded("20000");
        User sam = funded("20000");
        Game table = realTable();
        UUID id = table.getId();
        sit(table, pat, 5000);
        sit(reload(id), sam, 5000);
        Game dealt = games.startTableHand(id);
        assertThat(cash.handActions(id, dealt.getHandNumber())).isEmpty();

        // The history service is a stand-in in these tests, so the record is written here as it
        // would be: the blinds, then each action.
        HandHistory history = new HandHistory(dealt);
        history.recordPosts(dealt);
        Player first = dealt.getCurrentPlayer();
        Player second = dealt.getPlayers().stream().filter(p -> !p.getId().equals(first.getId())).findFirst().orElseThrow();
        history.recordAction(first, PlayerAction.CALL, 50, GamePhase.PRE_FLOP);
        history.recordAction(second, PlayerAction.CHECK, 0, GamePhase.PRE_FLOP);
        histories.save(history);

        List<AdminCashDto.HandAction> actions = cash.handActions(id, dealt.getHandNumber());
        assertThat(actions).hasSizeGreaterThanOrEqualTo(4);
        assertThat(actions.subList(actions.size() - 2, actions.size()))
                .extracting(AdminCashDto.HandAction::player, AdminCashDto.HandAction::action,
                        AdminCashDto.HandAction::amount, AdminCashDto.HandAction::street)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(first.getName(), "CALL", 50, "PRE_FLOP"),
                        org.assertj.core.groups.Tuple.tuple(second.getName(), "CHECK", 0, "PRE_FLOP"));
        assertThat(actions).extracting(AdminCashDto.HandAction::at).isSorted();
        checkDown(id);
    }

    @Test
    @DisplayName("a report is by day, week or month over at most 400 days, the range in order")
    void rangesAreChecked() {
        LocalDate today = ledger.today();
        assertThatThrownBy(() -> cash.report(today, today, "year")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> cash.range(today, today.minusDays(1))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> cash.range(today.minusDays(401), today)).isInstanceOf(IllegalArgumentException.class);
        assertThat(cash.range(null, null).to()).isEqualTo(today);
        assertThat(cash.range(null, null).from()).isEqualTo(today.minusDays(29));

        AdminCashDto.Report weeks = cash.report(today.minusDays(20), today, "week");
        assertThat(weeks.rows()).isNotEmpty();
        assertThat(weeks.rows().get(0).from()).isEqualTo(today.minusDays(20));
        assertThat(weeks.rows().get(weeks.rows().size() - 1).to()).isEqualTo(today);
        for (int i = 1; i < weeks.rows().size(); i++) {
            assertThat(weeks.rows().get(i).from()).isEqualTo(weeks.rows().get(i - 1).to().plusDays(1));
        }
        assertThat(weeks.rows().stream().mapToLong(AdminCashDto.ReportRow::hands).sum()).isEqualTo(weeks.total().hands());
    }
}
