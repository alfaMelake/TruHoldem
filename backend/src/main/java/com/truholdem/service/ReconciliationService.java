package com.truholdem.service;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.truholdem.dto.AdminWalletDto;
import com.truholdem.model.DepositRequest;
import com.truholdem.model.DepositStatus;
import com.truholdem.model.LedgerAccountType;
import com.truholdem.model.LedgerTransactionKind;
import com.truholdem.model.ReconciliationRun;
import com.truholdem.model.ReconciliationRun.Issue;
import com.truholdem.model.WithdrawalRequest;
import com.truholdem.model.WithdrawalStatus;
import com.truholdem.repository.DepositRequestRepository;
import com.truholdem.repository.LedgerAccountRepository;
import com.truholdem.repository.LedgerTransactionRepository;
import com.truholdem.repository.ReconciliationRunRepository;
import com.truholdem.repository.WithdrawalRequestRepository;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * Checks the books: every rule the money must obey, tested against what is stored.
 *
 * <p>It <b>never repairs anything</b>. Each rule that does not hold becomes an issue on the run --
 * what was expected, what was found, and where -- an ERROR on the {@code ACCOUNTING_ALERT} log, and
 * a count on {@code wallet.reconciliation.issues}; a person looks into it, and puts it right with a
 * new ledger transaction if money is wrong.
 *
 * <p>All checks read one consistent snapshot of the database (repeatable read), so a payment made
 * while the run is going cannot show up half-done as a false issue. The run is stored afterwards
 * in a transaction of its own.
 *
 * <p>Further checks for the cash tables -- escrow against the chips at each table, rake against
 * the hands' settlement records, sessions -- plug in as {@link Check}s.
 */
@Service
public class ReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);
    private static final Logger alerts = LoggerFactory.getLogger("com.truholdem.ACCOUNTING_ALERT");

    private final LedgerTransactionRepository transactions;
    private final LedgerAccountRepository accounts;
    private final DepositRequestRepository deposits;
    private final WithdrawalRequestRepository withdrawals;
    private final ReconciliationRunRepository runs;
    private final ObjectProvider<Check> extraChecks;
    private final TransactionTemplate snapshot;
    private final TransactionTemplate store;
    private final MeterRegistry metrics;
    private final boolean scheduled;

    /** A further rule to check, run inside the same snapshot as the rest. */
    @FunctionalInterface
    public interface Check {
        /** @return the issues found; empty when the rule holds */
        List<Issue> run();
    }

    public ReconciliationService(LedgerTransactionRepository transactions, LedgerAccountRepository accounts,
                                 DepositRequestRepository deposits, WithdrawalRequestRepository withdrawals,
                                 ReconciliationRunRepository runs, ObjectProvider<Check> extraChecks,
                                 PlatformTransactionManager transactionManager, ObjectProvider<MeterRegistry> metrics,
                                 @Value("${app.wallet.reconciliation.enabled:true}") boolean scheduled) {
        this.transactions = transactions;
        this.accounts = accounts;
        this.deposits = deposits;
        this.withdrawals = withdrawals;
        this.runs = runs;
        this.extraChecks = extraChecks;
        this.snapshot = new TransactionTemplate(transactionManager);
        this.snapshot.setReadOnly(true);
        this.snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.snapshot.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.store = new TransactionTemplate(transactionManager);
        this.store.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.metrics = metrics.getIfAvailable();
        this.scheduled = scheduled;
    }

    @Scheduled(fixedDelayString = "${app.wallet.reconciliation.interval-ms:3600000}",
            initialDelayString = "${app.wallet.reconciliation.initial-delay-ms:300000}")
    public void scheduledRun() {
        if (scheduled) {
            run(ReconciliationRun.Trigger.SCHEDULED, "system");
        }
    }

    /** Runs every check now and stores what it found. */
    public AdminWalletDto.ReconciliationRun run(ReconciliationRun.Trigger trigger, String by) {
        ReconciliationRun run = new ReconciliationRun(trigger, by);
        List<Issue> found = new ArrayList<>();
        int[] checks = {0};
        String error = null;
        try {
            snapshot.executeWithoutResult(status -> {
                for (Check check : coreChecks()) {
                    found.addAll(check.run());
                    checks[0]++;
                }
                for (Check check : extraChecks.orderedStream().toList()) {
                    found.addAll(check.run());
                    checks[0]++;
                }
            });
        } catch (RuntimeException e) {
            error = e.getClass().getSimpleName() + ": " + e.getMessage();
            log.error("Reconciliation could not finish", e);
        }
        run.finish(checks[0], found, error);
        store.executeWithoutResult(status -> runs.save(run));
        for (Issue issue : found) {
            alerts.error("RECONCILIATION {} on {} {}: expected {}, found {} -- {}", issue.getCheckCode(),
                    issue.getSubjectType(), issue.getSubjectId(), issue.getExpected(), issue.getActual(), issue.getDetail());
            if (metrics != null) {
                Counter.builder("wallet.reconciliation.issues").tag("check", issue.getCheckCode())
                        .description("Issues found by reconciliation").register(metrics).increment();
            }
        }
        log.info("Reconciliation ({}) ran {} checks: {}", trigger, checks[0],
                error != null ? "FAILED" : found.isEmpty() ? "clean" : found.size() + " issue(s)");
        return toDto(run, true);
    }

    public List<AdminWalletDto.ReconciliationRun> latest(int limit) {
        return store.execute(status -> runs.findAllByOrderByStartedAtDesc(PageRequest.of(0, Math.max(1, Math.min(limit, 100))))
                .stream().map(r -> toDto(r, false)).toList());
    }

    public AdminWalletDto.ReconciliationRun get(UUID id) {
        return store.execute(status -> runs.findWithIssues(id).map(r -> toDto(r, true))
                .orElseThrow(() -> new NoSuchElementException("No such reconciliation run")));
    }

    private static AdminWalletDto.ReconciliationRun toDto(ReconciliationRun r, boolean withIssues) {
        return new AdminWalletDto.ReconciliationRun(r.getId(), r.getTrigger().name(), r.getTriggeredByName(),
                r.getStatus().name(), r.getStartedAt(), r.getFinishedAt(), r.getChecksRun(), r.getIssuesFound(),
                r.getError(), withIssues ? r.getIssues().stream().map(i -> new AdminWalletDto.Issue(i.getCheckCode(),
                        i.getSubjectType(), i.getSubjectId(), i.getExpected(), i.getActual(), i.getDetail())).toList()
                        : List.of());
    }

    // -------------------------------------------------------------------------- checks --

    private List<Check> coreChecks() {
        return List.of(this::balancedTransactions, this::keptBalances, this::nothingNegative,
                this::withdrawalHolds, this::depositsMatchLedger, this::withdrawalsMatchLedger);
    }

    /** Every transaction has two or more legs, and they add up to zero. */
    private List<Issue> balancedTransactions() {
        List<Issue> issues = new ArrayList<>();
        for (Object[] row : transactions.findUnbalanced()) {
            issues.add(new Issue("LEDGER_UNBALANCED", "LEDGER_TRANSACTION", (UUID) row[0], 0L,
                    ((Number) row[1]).longValue(), "The legs of this transaction do not add up to zero"));
        }
        for (Object[] row : transactions.findWithTooFewEntries()) {
            issues.add(new Issue("LEDGER_TOO_FEW_LEGS", "LEDGER_TRANSACTION", (UUID) row[0], 2L,
                    ((Number) row[1]).longValue(), "A movement needs an account it comes from and one it goes to"));
        }
        return issues;
    }

    /** Each balance kept on a row is exactly the sum of that account's entries. */
    private List<Issue> keptBalances() {
        Set<LedgerAccountType> kept = EnumSet.noneOf(LedgerAccountType.class);
        for (LedgerAccountType type : LedgerAccountType.values()) {
            if (type.keepsBalance()) {
                kept.add(type);
            }
        }
        List<Issue> issues = new ArrayList<>();
        for (Object[] row : accounts.findKeptBalancesNotMatchingEntries(kept)) {
            issues.add(new Issue("KEPT_BALANCE_MISMATCH", "LEDGER_ACCOUNT", (UUID) row[0],
                    ((Number) row[2]).longValue(), ((Number) row[1]).longValue(),
                    "The balance kept on the account is not the sum of its entries"));
        }
        return issues;
    }

    /** No account that may not go below zero has. */
    private List<Issue> nothingNegative() {
        List<Issue> issues = new ArrayList<>();
        for (LedgerAccountType type : LedgerAccountType.values()) {
            if (type.mayGoNegative()) {
                continue;
            }
            for (Object[] row : accounts.sumsByAccount(type)) {
                long sum = ((Number) row[3]).longValue();
                if (sum < 0) {
                    issues.add(new Issue("NEGATIVE_BALANCE", type.name(), (UUID) row[0], 0L, sum,
                            "An account that may not go below zero has"));
                }
            }
        }
        return issues;
    }

    /** What each player has on hold is exactly what they have asked to withdraw and not yet been paid or given back. */
    private List<Issue> withdrawalHolds() {
        Map<UUID, Long> held = new HashMap<>();
        for (Object[] row : accounts.sumsByAccount(LedgerAccountType.PLAYER_WITHDRAWAL_HOLD)) {
            held.put((UUID) row[1], ((Number) row[3]).longValue());
        }
        Map<UUID, Long> open = new HashMap<>();
        for (Object[] row : withdrawals.heldByUser(WithdrawalStatus.holding())) {
            open.put((UUID) row[0], ((Number) row[1]).longValue());
        }
        Set<UUID> players = new HashSet<>(held.keySet());
        players.addAll(open.keySet());
        List<Issue> issues = new ArrayList<>();
        for (UUID player : players) {
            long onHold = held.getOrDefault(player, 0L);
            long asked = open.getOrDefault(player, 0L);
            if (onHold != asked) {
                issues.add(new Issue("WITHDRAWAL_HOLD_MISMATCH", "PLAYER", player, asked, onHold,
                        "The withdrawal hold does not equal the player's open withdrawals"));
            }
        }
        return issues;
    }

    /**
     * Every approved deposit was credited exactly once for its amount (and taken back exactly once
     * if reversed); no other deposit moved any money.
     */
    private List<Issue> depositsMatchLedger() {
        Map<UUID, Map<LedgerTransactionKind, Long>> moved = new HashMap<>();
        for (Object[] row : transactions.depositMovements()) {
            moved.computeIfAbsent((UUID) row[0], id -> new HashMap<>())
                    .put((LedgerTransactionKind) row[1], ((Number) row[2]).longValue());
        }
        List<Issue> issues = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (DepositRequest d : deposits.findAll()) {
            seen.add(d.getId());
            Map<LedgerTransactionKind, Long> m = moved.getOrDefault(d.getId(), Map.of());
            long credited = m.getOrDefault(LedgerTransactionKind.DEPOSIT, 0L);
            long reversed = m.getOrDefault(LedgerTransactionKind.DEPOSIT_REVERSAL, 0L);
            boolean approvedOnce = d.getStatus() == DepositStatus.APPROVED || d.getStatus() == DepositStatus.REVERSED;
            long expectedCredit = approvedOnce ? d.getAmount() : 0;
            long expectedReversal = d.getStatus() == DepositStatus.REVERSED ? -d.getAmount() : 0;
            if (credited != expectedCredit) {
                issues.add(new Issue("DEPOSIT_CREDIT_MISMATCH", "DEPOSIT", d.getId(), expectedCredit, credited,
                        "Deposit " + d.getReference() + " (" + d.getStatus() + ") was credited " + credited + " santim"));
            }
            if (reversed != expectedReversal) {
                issues.add(new Issue("DEPOSIT_REVERSAL_MISMATCH", "DEPOSIT", d.getId(), expectedReversal, reversed,
                        "Deposit " + d.getReference() + " (" + d.getStatus() + ") was reversed " + reversed + " santim"));
            }
        }
        for (UUID orphan : moved.keySet()) {
            if (!seen.contains(orphan)) {
                issues.add(new Issue("DEPOSIT_WITHOUT_REQUEST", "DEPOSIT", orphan, 0L,
                        moved.get(orphan).values().stream().mapToLong(Long::longValue).sum(),
                        "Money moved for a deposit that has no request"));
            }
        }
        return issues;
    }

    /**
     * Every withdrawal was held exactly once for its amount, and then -- depending on where it
     * stands -- paid out, given back, or still held.
     */
    private List<Issue> withdrawalsMatchLedger() {
        Map<UUID, Map<LedgerTransactionKind, Long>> moved = new HashMap<>();
        for (Object[] row : transactions.withdrawalMovements()) {
            moved.computeIfAbsent((UUID) row[0], id -> new HashMap<>())
                    .put((LedgerTransactionKind) row[1], ((Number) row[2]).longValue());
        }
        List<Issue> issues = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (WithdrawalRequest w : withdrawals.findAll()) {
            seen.add(w.getId());
            Map<LedgerTransactionKind, Long> m = moved.getOrDefault(w.getId(), Map.of());
            long held = m.getOrDefault(LedgerTransactionKind.WITHDRAWAL_HOLD, 0L);
            long released = m.getOrDefault(LedgerTransactionKind.WITHDRAWAL_RELEASE, 0L);
            long paid = m.getOrDefault(LedgerTransactionKind.WITHDRAWAL_PAYOUT, 0L);
            long expectReleased = w.getStatus().releasesHold() ? -w.getAmount() : 0;
            long expectPaid = w.getStatus() == WithdrawalStatus.COMPLETED ? -w.getAmount() : 0;
            if (held != w.getAmount()) {
                issues.add(new Issue("WITHDRAWAL_HOLD_AMOUNT", "WITHDRAWAL", w.getId(), w.getAmount(), held,
                        "Withdrawal " + w.getReference() + " was held " + held + " santim"));
            }
            if (released != expectReleased) {
                issues.add(new Issue("WITHDRAWAL_RELEASE_MISMATCH", "WITHDRAWAL", w.getId(), expectReleased, released,
                        "Withdrawal " + w.getReference() + " (" + w.getStatus() + ") was given back " + (-released) + " santim"));
            }
            if (paid != expectPaid) {
                issues.add(new Issue("WITHDRAWAL_PAYOUT_MISMATCH", "WITHDRAWAL", w.getId(), expectPaid, paid,
                        "Withdrawal " + w.getReference() + " (" + w.getStatus() + ") was paid " + (-paid) + " santim"));
            }
        }
        for (UUID orphan : moved.keySet()) {
            if (!seen.contains(orphan)) {
                issues.add(new Issue("WITHDRAWAL_WITHOUT_REQUEST", "WITHDRAWAL", orphan, 0L,
                        moved.get(orphan).values().stream().mapToLong(Long::longValue).sum(),
                        "Money moved for a withdrawal that has no request"));
            }
        }
        return issues;
    }
}
