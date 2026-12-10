package com.truholdem.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.truholdem.model.Game;
import com.truholdem.model.LedgerAccountType;
import com.truholdem.model.Money;
import com.truholdem.model.Player;
import com.truholdem.model.ReconciliationRun.Issue;
import com.truholdem.model.TableMoneyMode;
import com.truholdem.model.TableSession;
import com.truholdem.repository.GameRepository;
import com.truholdem.repository.HandSettlementRepository;
import com.truholdem.repository.LedgerAccountRepository;
import com.truholdem.repository.LedgerTransactionRepository;
import com.truholdem.repository.TableSessionRepository;

/**
 * The cash tables' part of checking the books, run inside reconciliation's snapshot
 * ({@link ReconciliationService.Check}). Reports, never repairs:
 * <ul>
 *   <li><b>Escrow.</b> Each real-money table's escrow holds exactly the money behind its chips:
 *       stacks, waiting top-ups and pot. A table that is gone, or plays for free chips, holds
 *       none.</li>
 *   <li><b>Open sessions.</b> Every real-money session still open has its seat at its table.</li>
 *   <li><b>Closed sessions.</b> At a real-money table, what came in, plus what each hand did to
 *       the seat's stack (from the hands' settlement records), is what went out. Checked for
 *       sessions that ended within the look-back window.</li>
 *   <li><b>Rake.</b> Every real-money hand's recorded rake was taken by the ledger, once.</li>
 * </ul>
 *
 * <p>Free-chip sessions are kept as a record of play but hold no money, so they are not
 * checked here.
 */
@Service
public class CashReconciliationService implements ReconciliationService.Check {

    private final GameRepository tables;
    private final LedgerAccountRepository accounts;
    private final LedgerTransactionRepository transactions;
    private final TableSessionRepository sessions;
    private final HandSettlementRepository settlements;
    private final Duration lookBack;

    public CashReconciliationService(GameRepository tables, LedgerAccountRepository accounts,
                                     LedgerTransactionRepository transactions,
                                     TableSessionRepository sessions, HandSettlementRepository settlements,
                                     @Value("${app.wallet.reconciliation.session-days:7}") int sessionDays) {
        this.tables = tables;
        this.accounts = accounts;
        this.transactions = transactions;
        this.sessions = sessions;
        this.settlements = settlements;
        this.lookBack = Duration.ofDays(Math.max(1, sessionDays));
    }

    @Override
    public List<Issue> run() {
        List<Issue> issues = new ArrayList<>();
        Map<UUID, Game> cash = new HashMap<>();
        for (Game table : tables.findCashTables()) {
            cash.put(table.getId(), table);
        }
        escrow(cash, issues);
        openSessions(cash, issues);
        closedSessions(issues);
        rake(issues);
        return issues;
    }

    /**
     * Every real-money hand's rake, as its settlement record has it, was taken to the house exactly
     * once by the ledger -- and the house took no rake for a hand that has no such record.
     */
    private void rake(List<Issue> issues) {
        Instant since = Instant.now().minus(lookBack);
        Map<String, Long> posted = new HashMap<>();
        for (Object[] row : transactions.rakeByHandSince(since)) {
            posted.put(row[0] + ":" + row[1], ((Number) row[2]).longValue());
        }
        // A day's margin on the records' side, so a hand settled just before the window still
        // answers for rake posted just inside it.
        Map<String, Object[]> recorded = new HashMap<>();
        for (Object[] row : settlements.realHandsSince(since.minus(Duration.ofDays(1)))) {
            recorded.put(row[1] + ":" + row[2], row);
        }
        for (Map.Entry<String, Object[]> e : recorded.entrySet()) {
            Object[] row = e.getValue();
            if (((Instant) row[4]).isBefore(since)) {
                continue; // only there to be found by rake posted inside the window
            }
            long expected = Money.ofChips(((Number) row[3]).longValue());
            Long actual = posted.get(e.getKey());
            if ((actual == null ? 0 : actual) != expected) {
                issues.add(new Issue("RAKE_MISMATCH", "HAND_SETTLEMENT", (UUID) row[0], expected, actual == null ? 0 : actual,
                        "Hand " + row[2] + " at table " + row[1] + ": the rake recorded is not what the ledger took"));
            }
        }
        for (Map.Entry<String, Long> e : posted.entrySet()) {
            if (!recorded.containsKey(e.getKey())) {
                issues.add(new Issue("RAKE_WITHOUT_HAND", "LEDGER", null, 0L, e.getValue(),
                        "Rake was taken for table:hand " + e.getKey() + " with no real-money settlement record"));
            }
        }
    }

    private void escrow(Map<UUID, Game> cash, List<Issue> issues) {
        Map<UUID, Long> held = new HashMap<>();
        for (Object[] row : accounts.sumsByAccount(LedgerAccountType.TABLE_ESCROW)) {
            held.put((UUID) row[2], ((Number) row[3]).longValue());
        }
        for (Game table : cash.values()) {
            long expected = table.getMoneyMode() == TableMoneyMode.REAL
                    ? Money.ofChips(ChipAccountingService.tableChips(table)) : 0;
            long actual = held.getOrDefault(table.getId(), 0L);
            if (expected != actual) {
                issues.add(new Issue("TABLE_ESCROW_MISMATCH", "TABLE", table.getId(), expected, actual,
                        "Table " + table.getName() + " (" + table.getMoneyMode() + "): its escrow does not equal the money behind its chips"));
            }
        }
        for (Map.Entry<UUID, Long> e : held.entrySet()) {
            if (!cash.containsKey(e.getKey()) && e.getValue() != 0) {
                issues.add(new Issue("TABLE_ESCROW_LEFT_BEHIND", "TABLE", e.getKey(), 0L, e.getValue(),
                        "A table that no longer exists still holds money in its escrow"));
            }
        }
    }

    private void openSessions(Map<UUID, Game> cash, List<Issue> issues) {
        for (TableSession session : sessions.findByStatus(TableSession.Status.OPEN)) {
            if (session.getMoneyMode() != TableMoneyMode.REAL) {
                continue; // free chips: no money is held for them anywhere
            }
            Game table = cash.get(session.getTableId());
            boolean seated = table != null && table.getPlayers().stream()
                    .map(Player::getSessionId).anyMatch(session.getId()::equals);
            if (!seated) {
                issues.add(new Issue("SESSION_WITHOUT_SEAT", "TABLE_SESSION", session.getId(), null, null,
                        session.getUsername() + "'s session at " + session.getTableName()
                                + " is open but no seat at the table belongs to it"));
            }
        }
    }

    private void closedSessions(List<Issue> issues) {
        Instant since = Instant.now().minus(lookBack);
        for (TableSession s : sessions.findByStatusAndEndedAtGreaterThanEqual(TableSession.Status.CLOSED, since)) {
            if (s.getMoneyMode() != TableMoneyMode.REAL) {
                continue; // free chips: kept as they always were, with no money to answer for
            }
            int toHand = s.getEndHand() == null ? s.getStartHand() : s.getEndHand();
            long net = settlements.netForSeat(s.getTableId(), s.getPlayerId(), s.getStartHand(), toHand);
            long expected = s.getBoughtIn() + net;
            if (expected != s.getCashedOut()) {
                issues.add(new Issue("SESSION_MISMATCH", "TABLE_SESSION", s.getId(), expected, s.getCashedOut(),
                        s.getUsername() + " at " + s.getTableName() + " (" + s.getMoneyMode() + "): bought in "
                                + s.getBoughtIn() + " chips, hands " + (s.getStartHand() + 1) + "-" + toHand + " net "
                                + net + ", cashed out " + s.getCashedOut()));
            }
        }
    }
}
