package com.truholdem.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import com.truholdem.config.TestConfig;
import com.truholdem.dto.AdminWalletDto;
import com.truholdem.dto.AdminWalletRequest;
import com.truholdem.dto.UserRegistrationDto;
import com.truholdem.dto.WalletDto;
import com.truholdem.dto.WalletRequest;
import com.truholdem.exception.InsufficientFundsException;
import com.truholdem.model.LedgerAccountType;
import com.truholdem.model.LedgerTransaction;
import com.truholdem.model.LedgerTransactionKind;
import com.truholdem.model.PaymentMethod;
import com.truholdem.model.ReconciliationRun;
import com.truholdem.model.SettingKey;
import com.truholdem.model.User;
import com.truholdem.repository.AdminAuditRepository;
import com.truholdem.repository.LedgerTransactionRepository;
import com.truholdem.service.AdminActor;
import com.truholdem.service.DepositService;
import com.truholdem.service.LedgerService;
import com.truholdem.service.PlatformSettingsService;
import com.truholdem.service.ReconciliationService;
import com.truholdem.service.UserService;
import com.truholdem.service.WalletAdjustmentService;
import com.truholdem.service.WalletService;
import com.truholdem.service.WithdrawalService;

/**
 * The wallet against a real database: deposits credited only on approval and only once,
 * withdrawals held at once and then paid or given back, adjustments, reversals, simultaneous
 * requests on one player's money, and reconciliation finding what does not add up.
 *
 * <p>Amounts in these tests are birr as a player writes them; balances come back in santim.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestConfig.class)
@DisplayName("Wallet against the database")
class WalletIntegrationTest {

    @Autowired private DepositService deposits;
    @Autowired private WithdrawalService withdrawals;
    @Autowired private WalletAdjustmentService adjustments;
    @Autowired private WalletService wallets;
    @Autowired private ReconciliationService reconciliation;
    @Autowired private PlatformSettingsService settings;
    @Autowired private LedgerService ledger;
    @Autowired private LedgerTransactionRepository ledgerTransactions;
    @Autowired private AdminAuditRepository audit;
    @Autowired private UserService users;
    @Autowired private TransactionTemplate transactions;
    @Autowired private JdbcTemplate jdbc;

    private AdminActor admin;

    @BeforeEach
    void setUp() {
        User boss = account("boss");
        users.addRoleToUser(boss.getId(), "ADMIN");
        admin = new AdminActor(boss.getId(), boss.getUsername());
        settings.change(SettingKey.DEPOSIT_TELEBIRR_ACCOUNT, "0911 000 000", "test set-up", admin);
        settings.change(SettingKey.DEPOSIT_CBE_ACCOUNT, "1000123456789", "test set-up", admin);
        settings.change(SettingKey.DEPOSIT_PENDING_LIMIT, "3", "test set-up", admin);
        settings.change(SettingKey.WITHDRAWAL_PENDING_LIMIT, "1", "test set-up", admin);
    }

    private User account(String prefix) {
        String name = prefix + UUID.randomUUID().toString().substring(0, 6);
        String phone = "+2519" + String.format("%08d", (int) (Math.random() * 1e8));
        return users.createUser(new UserRegistrationDto(phone, name, "Passw0rd!long"));
    }

    private UUID player() {
        return account("pat").getId();
    }

    private static String ref() {
        return "TB" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();
    }

    private WalletDto.Deposit ask(UUID player, String birr, String reference) {
        return deposits.create(player, new WalletRequest.Deposit(PaymentMethod.TELEBIRR, birr, reference, "Pat",
                "0912 345 678", null), null);
    }

    /** A player with this much approved and available. */
    private UUID funded(String birr) {
        UUID player = player();
        deposits.approve(ask(player, birr, ref()).id(), checked(), admin);
        return player;
    }

    private WalletDto.Withdrawal withdraw(UUID player, String birr) {
        return withdrawals.create(player, new WalletRequest.Withdrawal(PaymentMethod.TELEBIRR, birr, "Pat Player",
                "0912 345 678", null), null);
    }

    private WalletDto.Summary summary(UUID player) {
        return wallets.summary(player);
    }

    private static AdminWalletRequest.Decision note(String note) {
        return new AdminWalletRequest.Decision(note, null, null);
    }

    /** An approval saying what the administrator checked, as approvals must. */
    private static AdminWalletRequest.Decision checked() {
        return new AdminWalletRequest.Decision(null, "Seen on the provider's statement", null);
    }

    private List<LedgerTransaction> ledgerFor(UUID depositId) {
        return ledgerTransactions.findByDepositIdOrderByCreatedAtAsc(depositId);
    }

    private void assertBooksClean() {
        AdminWalletDto.ReconciliationRun run = reconciliation.run(ReconciliationRun.Trigger.MANUAL, "test");
        assertThat(run.issues()).as("reconciliation issues").isEmpty();
        assertThat(run.status()).isEqualTo("CLEAN");
    }

    // ------------------------------------------------------------------------ deposits --

    @Nested
    @DisplayName("Deposits")
    class Deposits {

        @Test
        @DisplayName("1. asking changes no balance; approval credits it once, with one ledger transaction")
        void creditedOnlyWhenApproved() {
            UUID player = player();
            WalletDto.Deposit asked = ask(player, "250.50", ref());
            assertThat(asked.status()).isEqualTo("PENDING");
            assertThat(summary(player).available()).isZero();
            assertThat(summary(player).pendingDeposits()).isEqualTo(25050);
            assertThat(ledgerFor(asked.id())).isEmpty();

            assertThatThrownBy(() -> deposits.approve(asked.id(), note("Thanks!"), admin))
                    .as("an approval says what was checked").isInstanceOf(IllegalArgumentException.class);
            assertThat(summary(player).available()).isZero();
            AdminWalletDto.DepositDetail approved = deposits.approve(asked.id(),
                    new AdminWalletRequest.Decision("Checked on statement", "Seen on the Telebirr statement", null), admin);

            assertThat(approved.deposit().status()).isEqualTo("APPROVED");
            assertThat(approved.deposit().decidedBy()).isEqualTo(admin.username());
            assertThat(summary(player).available()).isEqualTo(25050);
            assertThat(summary(player).pendingDeposits()).isZero();
            assertThat(ledgerFor(asked.id())).singleElement()
                    .satisfies(t -> assertThat(t.getKind()).isEqualTo(LedgerTransactionKind.DEPOSIT));
            assertThat(approved.events()).extracting(AdminWalletDto.Event::to).containsExactly("PENDING", "APPROVED");
            assertThat(audit.findByTargetIdOrderByCreatedAtDesc(asked.id(), PageRequest.of(0, 5)))
                    .singleElement().satisfies(a -> {
                        assertThat(a.getAction()).isEqualTo("DEPOSIT_APPROVED");
                        assertThat(a.getReason()).isEqualTo("Seen on the Telebirr statement");
                    });

            assertThatThrownBy(() -> deposits.approve(asked.id(), checked(), admin))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining(admin.username());
            assertThat(summary(player).available()).isEqualTo(25050);
            assertThat(ledgerFor(asked.id())).hasSize(1);
        }

        @Test
        @DisplayName("2. a rejected deposit needs a reason and never touches the wallet")
        void rejectedMovesNothing() {
            UUID player = player();
            WalletDto.Deposit asked = ask(player, "100", ref());

            assertThatThrownBy(() -> deposits.reject(asked.id(), note(" "), admin))
                    .isInstanceOf(IllegalArgumentException.class);
            AdminWalletDto.DepositDetail rejected = deposits.reject(asked.id(), note("No such payment received"), admin);

            assertThat(rejected.deposit().status()).isEqualTo("REJECTED");
            assertThat(summary(player).available()).isZero();
            assertThat(summary(player).pendingDeposits()).isZero();
            assertThat(ledgerFor(asked.id())).isEmpty();
            assertThatThrownBy(() -> deposits.approve(asked.id(), checked(), admin))
                    .isInstanceOf(IllegalStateException.class);
        }

        @Test
        @DisplayName("3. eight approvals of one deposit at the same moment credit it once")
        void simultaneousApprovalsCreditOnce() throws Exception {
            UUID player = player();
            WalletDto.Deposit asked = ask(player, "500", ref());

            List<Object> outcomes = race(8, () -> deposits.approve(asked.id(), checked(), admin));

            assertThat(outcomes).filteredOn(o -> o instanceof AdminWalletDto.DepositDetail).hasSize(1);
            assertThat(outcomes).filteredOn(o -> o instanceof Throwable)
                    .allSatisfy(o -> assertThat(o).isInstanceOf(IllegalStateException.class));
            assertThat(summary(player).available()).isEqualTo(50000);
            assertThat(ledgerFor(asked.id())).hasSize(1);
            assertBooksClean();
        }

        @Test
        @DisplayName("one payment is credited once: a second request naming it cannot be approved or sent")
        void onePaymentCreditedOnce() {
            String reference = ref();
            UUID first = player();
            UUID second = player();
            WalletDto.Deposit a = ask(first, "300", reference);
            WalletDto.Deposit b = ask(second, "300", reference.toLowerCase());

            AdminWalletDto.DepositDetail detail = deposits.detail(a.id());
            assertThat(detail.sameReference()).extracting(AdminWalletDto.DepositRow::reference).containsExactly(b.reference());
            assertThat(detail.deposit().referenceSeenElsewhere()).isTrue();

            deposits.approve(a.id(), checked(), admin);
            assertThatThrownBy(() -> deposits.approve(b.id(), checked(), admin))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining(a.reference());
            assertThatThrownBy(() -> ask(player(), "300", reference))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("already been credited");
            assertThat(summary(second).available()).isZero();
        }

        @Test
        @DisplayName("the same submission sent twice makes one request; a player has at most three waiting")
        void oneRequestPerSubmissionAndALimit() {
            UUID player = player();
            WalletRequest.Deposit request = new WalletRequest.Deposit(PaymentMethod.CBE, "100", ref(), null,
                    "1000 1111 2222", null);
            WalletDto.Deposit first = deposits.create(player, request, "key-1");
            WalletDto.Deposit again = deposits.create(player, request, "key-1");
            assertThat(again.id()).isEqualTo(first.id());

            ask(player, "10", ref());
            ask(player, "10", ref());
            assertThatThrownBy(() -> ask(player, "10", ref()))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("3 deposit requests");
            assertThat(deposits.mine(player, 10)).hasSize(3);
        }

        @Test
        @DisplayName("amounts and accounts are checked: santim at most, a real mobile number, a method that is set up")
        void validation() {
            UUID player = player();
            assertThatThrownBy(() -> ask(player, "10.005", ref())).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> ask(player, "-5", ref())).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> ask(player, "0.50", ref())).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("smallest deposit");
            assertThatThrownBy(() -> deposits.create(player, new WalletRequest.Deposit(PaymentMethod.TELEBIRR, "100",
                    ref(), null, "12345", null), null)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> deposits.create(player, new WalletRequest.Deposit(PaymentMethod.TELEBIRR, "100",
                    "x", null, "0912345678", null), null)).isInstanceOf(IllegalArgumentException.class);

            settings.change(SettingKey.DEPOSIT_CBE_ACCOUNT, "", "test: CBE not offered", admin);
            try {
                assertThat(deposits.methods()).extracting(WalletDto.DepositMethod::method).containsExactly("TELEBIRR");
                assertThatThrownBy(() -> deposits.create(player, new WalletRequest.Deposit(PaymentMethod.CBE, "100",
                        ref(), null, "1000123456", null), null))
                        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("not available");
            } finally {
                settings.change(SettingKey.DEPOSIT_CBE_ACCOUNT, "1000123456789", "test: restore", admin);
            }
        }

        @Test
        @DisplayName("receipts: pictures and PDFs only, recognised by content, at most three, never another player's request")
        void evidence() {
            UUID player = player();
            WalletDto.Deposit asked = ask(player, "100", ref());
            byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};
            byte[] pdf = "%PDF-1.4 receipt".getBytes();
            byte[] text = "<html>not a receipt</html>".getBytes();

            assertThat(deposits.attach(player, asked.id(), "receipt.png", png).evidenceCount()).isEqualTo(1);
            assertThatThrownBy(() -> deposits.attach(player, asked.id(), "again.png", png))
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> deposits.attach(player, asked.id(), "receipt.png", text))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> deposits.attach(player, asked.id(), "big.pdf", new byte[3 * 1024 * 1024]))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> deposits.attach(player(), asked.id(), "mine.pdf", pdf))
                    .isInstanceOf(java.util.NoSuchElementException.class);
            deposits.attach(player, asked.id(), "receipt.pdf", pdf);
            deposits.attach(player, asked.id(), "receipt2.pdf", "%PDF-1.7 other".getBytes());
            assertThatThrownBy(() -> deposits.attach(player, asked.id(), "fourth.pdf", "%PDF-1.7 four".getBytes()))
                    .isInstanceOf(IllegalStateException.class);

            AdminWalletDto.DepositDetail detail = deposits.detail(asked.id());
            assertThat(detail.evidence()).extracting(AdminWalletDto.Evidence::contentType)
                    .containsExactlyInAnyOrder("image/png", "application/pdf", "application/pdf");
            AdminWalletDto.Evidence picture = detail.evidence().stream()
                    .filter(e -> e.contentType().equals("image/png")).findFirst().orElseThrow();
            assertThat(deposits.evidenceFile(asked.id(), picture.id()).getData()).isEqualTo(png);
        }

        @Test
        @DisplayName("reversing an approved deposit takes it back only if the player still has it available")
        void reversal() {
            UUID player = funded("100");
            UUID depositId = deposits.mine(player, 1).get(0).id();
            WalletDto.Withdrawal held = withdraw(player, "80");

            assertThatThrownBy(() -> deposits.reverse(depositId, new AdminWalletRequest.Reverse("Chargeback", null), admin))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("20.00 birr available");
            assertThat(summary(player).available()).isEqualTo(2000);

            withdrawals.cancel(player, held.id());
            AdminWalletDto.DepositDetail reversed = deposits.reverse(depositId,
                    new AdminWalletRequest.Reverse("Chargeback from Telebirr", null), admin);

            assertThat(reversed.deposit().status()).isEqualTo("REVERSED");
            assertThat(summary(player).available()).isZero();
            assertThat(ledgerFor(depositId)).extracting(LedgerTransaction::getKind)
                    .containsExactly(LedgerTransactionKind.DEPOSIT, LedgerTransactionKind.DEPOSIT_REVERSAL);
            assertBooksClean();
        }

        @Test
        @DisplayName("a decision on a request that changed since the administrator looked is refused")
        void staleDecisionRefused() {
            WalletDto.Deposit asked = ask(player(), "100", ref());
            long seen = deposits.detail(asked.id()).version();
            deposits.note(asked.id(), "Called the player", admin);
            assertThatThrownBy(() -> deposits.approve(asked.id(), new AdminWalletRequest.Decision(null, "Seen on the statement", seen), admin))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("changed since you opened it");
            long now = deposits.detail(asked.id()).version();
            assertThat(deposits.approve(asked.id(), new AdminWalletRequest.Decision(null, "Seen on the statement", now), admin)
                    .deposit().status()).isEqualTo("APPROVED");
        }
    }

    // --------------------------------------------------------------------- withdrawals --

    @Nested
    @DisplayName("Withdrawals")
    class Withdrawals {

        @Test
        @DisplayName("4. held at once; approval pays nothing; completed only after processing, with the payment's reference")
        void heldThenPaid() {
            UUID player = funded("500");
            WalletDto.Withdrawal asked = withdraw(player, "200");
            assertThat(summary(player).available()).isEqualTo(30000);
            assertThat(summary(player).held()).isEqualTo(20000);

            withdrawals.approve(asked.id(), checked(), admin);
            assertThat(summary(player).held()).isEqualTo(20000);
            assertThatThrownBy(() -> withdrawals.complete(asked.id(),
                    new AdminWalletRequest.Complete("TT123456", null, null, null), admin))
                    .isInstanceOf(IllegalStateException.class);

            withdrawals.markProcessing(asked.id(), note(null), admin);
            AdminWalletDto.WithdrawalDetail done = withdrawals.complete(asked.id(),
                    new AdminWalletRequest.Complete("tt 123456", null, null, null), admin);

            assertThat(done.withdrawal().status()).isEqualTo("COMPLETED");
            assertThat(done.withdrawal().paymentReference()).isEqualTo("TT123456");
            assertThat(done.completedBy()).isEqualTo(admin.username());
            assertThat(summary(player).available()).isEqualTo(30000);
            assertThat(summary(player).held()).isZero();
            assertThat(done.events()).extracting(AdminWalletDto.Event::to)
                    .containsExactly("PENDING", "APPROVED", "PROCESSING", "COMPLETED");
            assertBooksClean();
        }

        @Test
        @DisplayName("5. rejected, or failed while being paid: the held amount comes back")
        void givenBack() {
            UUID player = funded("500");
            WalletDto.Withdrawal first = withdraw(player, "200");
            withdrawals.reject(first.id(), note("Name does not match the account"), admin);
            assertThat(summary(player).available()).isEqualTo(50000);
            assertThat(summary(player).held()).isZero();

            WalletDto.Withdrawal second = withdraw(player, "100");
            withdrawals.approve(second.id(), checked(), admin);
            withdrawals.markProcessing(second.id(), note(null), admin);
            assertThatThrownBy(() -> withdrawals.fail(second.id(), note(null), admin))
                    .isInstanceOf(IllegalArgumentException.class);
            AdminWalletDto.WithdrawalDetail failed = withdrawals.fail(second.id(), note("Telebirr refused the transfer"), admin);

            assertThat(failed.withdrawal().status()).isEqualTo("FAILED");
            assertThat(summary(player).available()).isEqualTo(50000);
            assertThat(summary(player).held()).isZero();
            assertThatThrownBy(() -> withdrawals.complete(second.id(),
                    new AdminWalletRequest.Complete("TT999", null, null, null), admin))
                    .isInstanceOf(IllegalStateException.class);
            assertBooksClean();
        }

        @Test
        @DisplayName("a player can take back a request only while it waits for approval")
        void playerCancels() {
            UUID player = funded("300");
            WalletDto.Withdrawal asked = withdraw(player, "100");
            assertThat(withdrawals.cancel(player, asked.id()).status()).isEqualTo("CANCELLED");
            assertThat(summary(player).available()).isEqualTo(30000);

            WalletDto.Withdrawal again = withdraw(player, "100");
            withdrawals.approve(again.id(), checked(), admin);
            assertThatThrownBy(() -> withdrawals.cancel(player, again.id())).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> withdrawals.cancel(player(), again.id()))
                    .isInstanceOf(java.util.NoSuchElementException.class);
        }

        @Test
        @DisplayName("no more than is available can be asked for, and nothing changes when it is refused")
        void notMoreThanAvailable() {
            UUID player = funded("100");
            assertThatThrownBy(() -> withdraw(player, "150"))
                    .isInstanceOf(InsufficientFundsException.class).hasMessageContaining("100.00 birr");
            assertThat(summary(player).available()).isEqualTo(10000);
            assertThat(summary(player).held()).isZero();
            assertThat(withdrawals.mine(player, 10)).isEmpty();
        }

        @Test
        @DisplayName("21. ten simultaneous withdrawals can never spend the same money twice")
        void simultaneousWithdrawals() throws Exception {
            settings.change(SettingKey.WITHDRAWAL_PENDING_LIMIT, "20", "test: many at once", admin);
            UUID player = funded("100");

            List<Object> outcomes = race(10, () -> withdraw(player, "30"));

            long accepted = outcomes.stream().filter(o -> o instanceof WalletDto.Withdrawal).count();
            assertThat(accepted).isEqualTo(3);
            assertThat(outcomes).filteredOn(o -> o instanceof Throwable)
                    .allSatisfy(o -> assertThat(o).isInstanceOf(InsufficientFundsException.class));
            assertThat(summary(player).held()).isEqualTo(9000);
            assertThat(summary(player).available()).isEqualTo(1000);
            assertBooksClean();
        }

        @Test
        @DisplayName("a payment reference is recorded against one withdrawal only")
        void onePaymentPerWithdrawal() {
            UUID a = funded("100");
            UUID b = funded("100");
            for (UUID player : List.of(a, b)) {
                WalletDto.Withdrawal w = withdraw(player, "50");
                withdrawals.approve(w.id(), checked(), admin);
                withdrawals.markProcessing(w.id(), note(null), admin);
            }
            UUID first = withdrawals.mine(a, 1).get(0).id();
            UUID second = withdrawals.mine(b, 1).get(0).id();
            withdrawals.complete(first, new AdminWalletRequest.Complete("FT-777", null, null, null), admin);
            assertThatThrownBy(() -> withdrawals.complete(second,
                    new AdminWalletRequest.Complete("ft-777", null, null, null), admin))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("already recorded");
            assertThat(summary(b).held()).isEqualTo(5000);
        }
    }

    // ---------------------------------------------------------------------- adjustments --

    @Nested
    @DisplayName("Adjustments, the ledger, and reconciliation")
    class LedgerAndAdjustments {

        @Test
        @DisplayName("23. an adjustment needs a reason, happens once per key, and can never take a balance below zero")
        void adjustments() {
            UUID player = player();
            AdminWalletRequest.Adjustment credit = new AdminWalletRequest.Adjustment(player, "CREDIT", "50",
                    "Goodwill for a disconnection", "adj-" + UUID.randomUUID());
            adjustments.adjust(credit, admin);
            adjustments.adjust(credit, admin);
            assertThat(summary(player).available()).isEqualTo(5000);

            assertThatThrownBy(() -> adjustments.adjust(new AdminWalletRequest.Adjustment(player, "DEBIT", "80",
                    "Correction", "adj-" + UUID.randomUUID()), admin))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("below zero");
            AdminWalletDto.PlayerWallet after = adjustments.adjust(new AdminWalletRequest.Adjustment(player, "DEBIT",
                    "20", "Correction of a duplicate credit", "adj-" + UUID.randomUUID()), admin);

            assertThat(after.available()).isEqualTo(3000);
            assertThat(audit.findByTargetIdOrderByCreatedAtDesc(player, PageRequest.of(0, 10)))
                    .extracting(a -> a.getAction() + ":" + a.getReason())
                    .containsExactly("WALLET_DEBITED:Correction of a duplicate credit", "WALLET_CREDITED:Goodwill for a disconnection");
            assertThat(wallets.history(player, 0, 10).items()).extracting(WalletDto.Transaction::availableChange)
                    .containsExactlyInAnyOrder(5000L, -2000L);
            assertBooksClean();
        }

        @Test
        @DisplayName("a ledger key posted again moves nothing; reused for a different movement it is refused; legs must balance")
        void ledgerRules() {
            UUID player = player();
            String key = "test:" + UUID.randomUUID();
            UUID firstId = transactions.execute(s -> {
                LedgerService.PlayerAccounts accounts = ledger.lockPlayer(player);
                LedgerService.Posted first = ledger.post(ledger.posting(LedgerTransactionKind.ADMIN_CREDIT, key)
                        .move(ledger.platform(LedgerAccountType.HOUSE_ADJUSTMENTS), accounts.available(), 1000)
                        .memo("test"));
                assertThat(first.replay()).isFalse();
                return first.transaction().getId();
            });
            // The same key again, in a later request: the first transaction, and nothing moved.
            transactions.executeWithoutResult(s -> {
                LedgerService.PlayerAccounts accounts = ledger.lockPlayer(player);
                LedgerService.Posted again = ledger.post(ledger.posting(LedgerTransactionKind.ADMIN_CREDIT, key)
                        .move(ledger.platform(LedgerAccountType.HOUSE_ADJUSTMENTS), accounts.available(), 1000));
                assertThat(again.replay()).isTrue();
                assertThat(again.transaction().getId()).isEqualTo(firstId);
            });
            // The same key for a different movement is refused, and the whole request rolls back.
            assertThatThrownBy(() -> transactions.executeWithoutResult(s -> {
                LedgerService.PlayerAccounts accounts = ledger.lockPlayer(player);
                ledger.post(ledger.posting(LedgerTransactionKind.ADMIN_CREDIT, key)
                        .move(ledger.platform(LedgerAccountType.HOUSE_ADJUSTMENTS), accounts.available(), 999));
            })).isInstanceOf(IllegalStateException.class).hasMessageContaining("already used");
            assertThat(wallets.balance(LedgerAccountType.PLAYER_AVAILABLE, player)).isEqualTo(1000);
            // A posting is built only from movements, each from one account to another, so its legs
            // balance by construction; a movement of nothing, or of less than nothing, is refused.
            assertThatThrownBy(() -> ledger.posting(LedgerTransactionKind.ADMIN_CREDIT, "x").move(null, null, 0))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> ledger.posting(LedgerTransactionKind.ADMIN_CREDIT, "x").move(null, null, -5))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> ledger.posting(LedgerTransactionKind.ADMIN_CREDIT, " "))
                    .isInstanceOf(IllegalArgumentException.class);
            // Outside a transaction the ledger refuses to post at all.
            assertThatThrownBy(() -> ledger.lockPlayer(player)).isInstanceOf(Exception.class);
        }

        @Test
        @DisplayName("reconciliation reports a balance changed behind the ledger's back, and an unbalanced transaction")
        void reconciliationFindsTampering() {
            UUID player = funded("10");
            UUID account = jdbc.queryForObject("SELECT id FROM ledger_accounts WHERE account_key = ?", UUID.class,
                    "PLAYER_AVAILABLE:" + player);
            UUID stray = UUID.randomUUID();
            UUID strayEntry = UUID.randomUUID();
            jdbc.update("UPDATE ledger_accounts SET balance = balance + 7 WHERE id = ?", account);
            jdbc.update("INSERT INTO ledger_transactions (id, kind, idempotency_key, created_at, business_date) "
                    + "VALUES (?, 'ADMIN_CREDIT', ?, CURRENT_TIMESTAMP, CURRENT_DATE)", stray, "stray:" + stray);
            jdbc.update("INSERT INTO ledger_entries (id, transaction_id, account_id, amount, entry_order) VALUES (?, ?, ?, 5, 0)",
                    strayEntry, stray, account);
            try {
                AdminWalletDto.ReconciliationRun run = reconciliation.run(ReconciliationRun.Trigger.MANUAL, "test");

                assertThat(run.status()).isEqualTo("ISSUES");
                assertThat(run.issues()).extracting(AdminWalletDto.Issue::check)
                        .contains("KEPT_BALANCE_MISMATCH", "LEDGER_UNBALANCED", "LEDGER_TOO_FEW_LEGS");
                assertThat(run.issues()).filteredOn(i -> i.check().equals("KEPT_BALANCE_MISMATCH"))
                        .singleElement().satisfies(i -> {
                            assertThat(i.subjectId()).isEqualTo(account);
                            assertThat(i.actual()).isEqualTo(1007L);
                            assertThat(i.expected()).isEqualTo(1005L);
                        });
                // Reported, never repaired.
                assertThat(jdbc.queryForObject("SELECT balance FROM ledger_accounts WHERE id = ?", Long.class, account))
                        .isEqualTo(1007L);
                assertThat(reconciliation.get(run.id()).issues()).hasSameSizeAs(run.issues());
            } finally {
                jdbc.update("DELETE FROM ledger_entries WHERE id = ?", strayEntry);
                jdbc.update("DELETE FROM ledger_transactions WHERE id = ?", stray);
                jdbc.update("UPDATE ledger_accounts SET balance = balance - 7 WHERE id = ?", account);
            }
            assertBooksClean();
        }

        @Test
        @DisplayName("a setting is checked before it is stored, and every change is audited with before and after")
        void settings() {
            assertThatThrownBy(() -> settings.change(SettingKey.DEPOSIT_MIN, "abc", "test", admin))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> settings.change(SettingKey.DEPOSIT_MIN, "5", " ", admin))
                    .isInstanceOf(IllegalArgumentException.class);
            settings.change(SettingKey.DEPOSIT_MIN, "5", "test: lower minimum", admin);
            try {
                assertThat(settings.getLong(SettingKey.DEPOSIT_MIN)).isEqualTo(500);
                assertThat(audit.findAllByOrderByCreatedAtDesc(PageRequest.of(0, 1))).singleElement()
                        .satisfies(a -> {
                            assertThat(a.getAction()).isEqualTo("SETTING_CHANGED");
                            assertThat(a.getDetails()).contains("\"before\":\"100\"").contains("\"after\":\"500\"");
                        });
            } finally {
                settings.change(SettingKey.DEPOSIT_MIN, "1", "test: restore", admin);
            }
        }
    }

    // --------------------------------------------------------------------------- helpers --

    /** Runs the same call on several threads released together; each outcome is a result or what it threw. */
    private static List<Object> race(int threads, Callable<?> call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Object>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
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
