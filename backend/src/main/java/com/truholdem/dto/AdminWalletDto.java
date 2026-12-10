package com.truholdem.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The wallet as administrators see it: requests with everything needed to decide them, players'
 * balances, the ledger itself, reconciliation and settings. Amounts are in <b>santim</b>.
 */
public final class AdminWalletDto {

    private AdminWalletDto() {
    }

    /** One step in a request's life, with who took it. */
    public record Event(String from, String to, String actorName, String actorRole, String note, Instant at) {
    }

    public record Evidence(UUID id, String fileName, String contentType, int sizeBytes, Instant at) {
    }

    /** A player's money, for the reviewer's side panel and the player wallets page. */
    public record PlayerWallet(UUID userId, String username, boolean active, long available, long held,
                               long pendingDeposits, long atTables, long approvedDeposits, long paidWithdrawals) {
    }

    public record DepositRow(UUID id, String reference, UUID userId, String username, String method, long amount,
                             String providerReference, String status, Instant createdAt, String decidedBy,
                             Instant decidedAt, int evidenceCount, boolean referenceSeenElsewhere) {
    }

    public record DepositDetail(DepositRow deposit, String payerName, String payerAccount, String playerNote,
                                String decisionNote, String internalNote, UUID ledgerTransactionId,
                                UUID reversalTransactionId, long version, List<Evidence> evidence,
                                List<DepositRow> sameReference, List<Event> events, PlayerWallet wallet) {
    }

    public record WithdrawalRow(UUID id, String reference, UUID userId, String username, String method, long amount,
                                String payeeName, String payeeAccount, String status, Instant createdAt,
                                Instant updatedAt, String lastActor, String paymentReference) {
    }

    public record WithdrawalDetail(WithdrawalRow withdrawal, String playerNote, String decisionNote,
                                   String internalNote, String approvedBy, Instant approvedAt,
                                   String processingBy, Instant processingAt, String completedBy,
                                   Instant completedAt, String closedBy, Instant closedAt,
                                   UUID holdTransactionId, UUID releaseTransactionId, UUID payoutTransactionId,
                                   long version, List<Event> events, PlayerWallet wallet) {
    }

    /** How many requests are in each status, and for how much. */
    public record Count(long count, long amount) {
    }

    public record Queues(Map<String, Count> deposits, Map<String, Count> withdrawals) {
    }

    /** One leg of a ledger transaction. */
    public record Leg(String account, String accountType, UUID userId, UUID tableId, long amount) {
    }

    public record LedgerRow(UUID id, String kind, Instant at, LocalDate businessDate, UUID userId, String username, UUID tableId,
                            Integer handNumber, UUID depositId, UUID withdrawalId, UUID reversesId,
                            String adminName, String providerReference, String gameType, String memo,
                            List<Leg> legs) {
    }

    public record Page<T>(List<T> items, int page, int size, long total) {
    }

    public record Issue(String check, String subjectType, UUID subjectId, Long expected, Long actual, String detail) {
    }

    public record ReconciliationRun(UUID id, String trigger, String triggeredBy, String status, Instant startedAt,
                                    Instant finishedAt, int checksRun, int issuesFound, String error,
                                    List<Issue> issues) {
    }

    /** A setting with its current value, its default, and who changed it last. */
    /**
     * One setting.
     *
     * @param serverValue for a setting that may be left empty: what the server uses meanwhile
     */
    public record Setting(String key, String kind, String value, String defaultValue, String description,
                          String serverValue, Instant updatedAt, String updatedBy) {
    }

    /** The platform's own accounts: what it has earned, corrected, received and paid out. */
    public record PlatformTotals(long rake, long adjustments, long depositsReceived, long withdrawalsPaid,
                                 long playersAvailable, long playersHeld, long tablesEscrow) {
    }
}
