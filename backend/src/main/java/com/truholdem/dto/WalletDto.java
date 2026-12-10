package com.truholdem.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A player's own wallet, as the player sees it. Every amount is in <b>santim</b> (100 to the birr;
 * one chip is one birr); the client formats them.
 */
public final class WalletDto {

    private WalletDto() {
    }

    /**
     * The player's money in its three states.
     *
     * @param available       what can be spent at a table or withdrawn now
     * @param held            set aside for withdrawals asked for and not yet paid or given back
     * @param pendingDeposits deposits waiting for approval: not money yet, and never spendable
     * @param atTables        the player's stacks (and waiting top-ups) at real-money tables
     */
    public record Summary(String currency, long available, long held, long pendingDeposits, long atTables,
                          int pendingDepositCount, int openWithdrawalCount) {
    }

    /**
     * One movement of the player's money: what it was, and what it did to the available and held
     * balances (positive in, negative out).
     */
    public record Transaction(UUID id, String kind, Instant at, long availableChange, long heldChange,
                              String reference, UUID tableId, Integer handNumber, String memo) {
    }

    /** One page of a list. */
    public record Page<T>(List<T> items, int page, int size, long total) {
    }

    /** A way to deposit, with where to pay. Offered only once the platform's account is set. */
    public record DepositMethod(String method, String label, String account, String accountName,
                                long min, long max) {
    }

    /** A way to be paid. */
    public record WithdrawalMethod(String method, String label, long min, long max) {
    }

    public record Methods(List<DepositMethod> deposit, List<WithdrawalMethod> withdrawal,
                          int depositPendingLimit, int withdrawalPendingLimit) {
    }

    /** One step in a request's life, without administrators' names. */
    public record Event(String from, String to, String by, String note, Instant at) {
    }

    public record Deposit(UUID id, String reference, String method, long amount, String providerReference,
                          String payerName, String payerAccount, String note, String status, String decisionNote,
                          Instant createdAt, Instant decidedAt, int evidenceCount, List<Event> events) {
    }

    public record Withdrawal(UUID id, String reference, String method, long amount, String payeeName,
                             String payeeAccount, String note, String status, String decisionNote,
                             String paymentReference, Instant createdAt, Instant updatedAt, List<Event> events) {
    }
}
