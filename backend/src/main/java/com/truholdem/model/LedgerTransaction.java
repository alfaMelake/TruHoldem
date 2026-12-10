package com.truholdem.model;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * One movement of money: two or more {@link LedgerEntry entries} whose amounts add up to zero.
 *
 * <p>Written once and never changed or deleted (on PostgreSQL a trigger refuses both). A mistake is
 * put right by a further transaction that points back at this one ({@link #getReversesId()}).
 *
 * <p>The {@link #getIdempotencyKey() idempotency key} is unique: whatever posts a transaction
 * names it after the thing it records -- {@code deposit:<id>}, {@code rake:<table>:<hand>} -- so
 * the same thing can never be posted twice, however many times it is asked for.
 *
 * <p>The references say what the transaction was about, for searching and for reports: the
 * player, the table and hand, the deposit or withdrawal, the administrator who made it, the
 * payment provider's own reference. {@link #getBusinessDate() businessDate} is the day it counts
 * towards in daily, weekly and monthly reports, in the platform's time zone.
 */
@Entity
@Table(name = "ledger_transactions",
        uniqueConstraints = @UniqueConstraint(name = "uk_ledger_tx_idempotency", columnNames = "idempotency_key"),
        indexes = {
            @Index(name = "idx_ledger_tx_user", columnList = "user_id"),
            @Index(name = "idx_ledger_tx_table", columnList = "table_id"),
            @Index(name = "idx_ledger_tx_date", columnList = "business_date"),
            @Index(name = "idx_ledger_tx_kind", columnList = "kind"),
            @Index(name = "idx_ledger_tx_created", columnList = "created_at"),
            @Index(name = "idx_ledger_tx_session", columnList = "session_id")
        })
public class LedgerTransaction {

    @Id
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 32)
    private LedgerTransactionKind kind;

    @Column(name = "idempotency_key", nullable = false, length = 160)
    private String idempotencyKey;

    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "table_id")
    private UUID tableId;

    @Column(name = "hand_number")
    private Integer handNumber;

    @Column(name = "settlement_id")
    private UUID settlementId;

    @Column(name = "deposit_id")
    private UUID depositId;

    @Column(name = "withdrawal_id")
    private UUID withdrawalId;

    @Column(name = "reverses_id")
    private UUID reversesId;

    /** The stay at a cash table a buy-in, top-up or cash-out belongs to. */
    @Column(name = "session_id")
    private UUID sessionId;

    @Column(name = "admin_user_id")
    private UUID adminUserId;

    @Column(name = "admin_name", length = 100)
    private String adminName;

    @Column(name = "game_type", length = 16)
    private String gameType;

    @Column(name = "provider_reference", length = 120)
    private String providerReference;

    @Column(name = "memo", length = 500)
    private String memo;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "business_date", nullable = false)
    private LocalDate businessDate;

    @OneToMany(mappedBy = "transaction", cascade = CascadeType.PERSIST, fetch = FetchType.LAZY)
    @OrderBy("entryOrder ASC")
    private List<LedgerEntry> entries = new ArrayList<>();

    protected LedgerTransaction() {
    }

    public LedgerTransaction(LedgerTransactionKind kind, String idempotencyKey, Instant createdAt,
                             LocalDate businessDate) {
        this.id = UUID.randomUUID();
        this.kind = kind;
        this.idempotencyKey = idempotencyKey;
        this.createdAt = createdAt;
        this.businessDate = businessDate;
    }

    /** Adds a leg: this amount to this account (positive in, negative out). */
    public LedgerEntry addEntry(LedgerAccount account, long amount) {
        LedgerEntry entry = new LedgerEntry(this, account, amount, entries.size());
        entries.add(entry);
        return entry;
    }

    /** What the legs add up to: zero for every transaction the ledger accepts. */
    public long sum() {
        return entries.stream().mapToLong(LedgerEntry::getAmount).sum();
    }

    /** The amount this transaction moved into (positive) or out of (negative) an account. */
    public long amountFor(UUID accountId) {
        return entries.stream().filter(e -> e.getAccount().getId().equals(accountId))
                .mapToLong(LedgerEntry::getAmount).sum();
    }

    public UUID getId() { return id; }
    public LedgerTransactionKind getKind() { return kind; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public UUID getUserId() { return userId; }
    public UUID getTableId() { return tableId; }
    public Integer getHandNumber() { return handNumber; }
    public UUID getSettlementId() { return settlementId; }
    public UUID getDepositId() { return depositId; }
    public UUID getWithdrawalId() { return withdrawalId; }
    public UUID getReversesId() { return reversesId; }
    public UUID getSessionId() { return sessionId; }
    public void setSessionId(UUID sessionId) { this.sessionId = sessionId; }
    public UUID getAdminUserId() { return adminUserId; }
    public String getAdminName() { return adminName; }
    public String getGameType() { return gameType; }
    public String getProviderReference() { return providerReference; }
    public String getMemo() { return memo; }
    public Instant getCreatedAt() { return createdAt; }
    public LocalDate getBusinessDate() { return businessDate; }
    public List<LedgerEntry> getEntries() { return Collections.unmodifiableList(entries); }

    public void setUserId(UUID userId) { this.userId = userId; }
    public void setTableId(UUID tableId) { this.tableId = tableId; }
    public void setHandNumber(Integer handNumber) { this.handNumber = handNumber; }
    public void setSettlementId(UUID settlementId) { this.settlementId = settlementId; }
    public void setDepositId(UUID depositId) { this.depositId = depositId; }
    public void setWithdrawalId(UUID withdrawalId) { this.withdrawalId = withdrawalId; }
    public void setReversesId(UUID reversesId) { this.reversesId = reversesId; }
    public void setAdminUserId(UUID adminUserId) { this.adminUserId = adminUserId; }
    public void setAdminName(String adminName) { this.adminName = adminName; }
    public void setGameType(String gameType) { this.gameType = gameType; }
    public void setProviderReference(String providerReference) { this.providerReference = providerReference; }
    public void setMemo(String memo) {
        this.memo = memo == null ? null : memo.length() > 500 ? memo.substring(0, 500) : memo;
    }
}
