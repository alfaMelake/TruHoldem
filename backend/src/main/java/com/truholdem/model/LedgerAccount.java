package com.truholdem.model;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;

/**
 * One account in the ledger (see {@link LedgerAccountType}).
 *
 * <p>Found by its key -- {@code PLAYER_AVAILABLE:<user>}, {@code TABLE_ESCROW:<table>},
 * {@code HOUSE_RAKE} -- which is unique, so there is never a second account for the same thing.
 *
 * <p>{@link #getBalance() balance} is kept only by accounts whose type
 * {@link LedgerAccountType#keepsBalance() keeps it}: a player's. It is changed only by the ledger,
 * only while the row is locked, and always together with the entry that explains it;
 * reconciliation checks it against the sum of the entries.
 */
@Entity
@Table(name = "ledger_accounts",
        uniqueConstraints = @UniqueConstraint(name = "uk_ledger_accounts_key", columnNames = "account_key"),
        indexes = {
            @Index(name = "idx_ledger_accounts_user", columnList = "user_id"),
            @Index(name = "idx_ledger_accounts_table", columnList = "table_id")
        })
public class LedgerAccount {

    @Id
    private UUID id;

    @Column(name = "account_key", nullable = false, length = 120)
    private String accountKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "account_type", nullable = false, length = 32)
    private LedgerAccountType type;

    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "table_id")
    private UUID tableId;

    @Column(name = "balance", nullable = false)
    private long balance;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected LedgerAccount() {
    }

    private LedgerAccount(LedgerAccountType type, UUID userId, UUID tableId) {
        this.id = UUID.randomUUID();
        this.type = type;
        this.userId = userId;
        this.tableId = tableId;
        this.accountKey = keyOf(type, userId, tableId);
        this.createdAt = Instant.now();
    }

    /** A new account of this type: a player's needs the user, a table's escrow the table. */
    public static LedgerAccount open(LedgerAccountType type, UUID userId, UUID tableId) {
        return new LedgerAccount(type, userId, tableId);
    }

    /** The unique key of the account of this type for this user or table. */
    public static String keyOf(LedgerAccountType type, UUID userId, UUID tableId) {
        if (type.isPlayer()) {
            if (userId == null) {
                throw new IllegalArgumentException(type + " belongs to a player");
            }
            return type.name() + ":" + userId;
        }
        if (type == LedgerAccountType.TABLE_ESCROW) {
            if (tableId == null) {
                throw new IllegalArgumentException(type + " belongs to a table");
            }
            return type.name() + ":" + tableId;
        }
        return type.name();
    }

    /**
     * Moves the kept balance by an amount the ledger is posting to this account. For the ledger
     * only, with the row locked: nothing else may change a balance.
     *
     * @return the balance after
     */
    public long applyToBalance(long amount) {
        this.balance = Math.addExact(this.balance, amount);
        return this.balance;
    }

    public UUID getId() { return id; }
    public String getAccountKey() { return accountKey; }
    public LedgerAccountType getType() { return type; }
    public UUID getUserId() { return userId; }
    public UUID getTableId() { return tableId; }
    public long getBalance() { return balance; }
    public Long getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
}
