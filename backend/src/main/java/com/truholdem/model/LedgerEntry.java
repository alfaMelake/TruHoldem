package com.truholdem.model;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * One leg of a {@link LedgerTransaction}: an amount into (positive) or out of (negative) one
 * account, in santim. Never changed once written.
 */
@Entity
@Table(name = "ledger_entries",
        uniqueConstraints = @UniqueConstraint(name = "uk_ledger_entries_order", columnNames = {"transaction_id", "entry_order"}),
        indexes = {
            @Index(name = "idx_ledger_entries_tx", columnList = "transaction_id"),
            @Index(name = "idx_ledger_entries_account", columnList = "account_id")
        })
public class LedgerEntry {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transaction_id", nullable = false)
    private LedgerTransaction transaction;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false)
    private LedgerAccount account;

    @Column(name = "amount", nullable = false)
    private long amount;

    @Column(name = "entry_order", nullable = false)
    private int entryOrder;

    protected LedgerEntry() {
    }

    LedgerEntry(LedgerTransaction transaction, LedgerAccount account, long amount, int entryOrder) {
        this.id = UUID.randomUUID();
        this.transaction = transaction;
        this.account = account;
        this.amount = amount;
        this.entryOrder = entryOrder;
    }

    public UUID getId() { return id; }
    public LedgerTransaction getTransaction() { return transaction; }
    public LedgerAccount getAccount() { return account; }
    public long getAmount() { return amount; }
    public int getEntryOrder() { return entryOrder; }
}
