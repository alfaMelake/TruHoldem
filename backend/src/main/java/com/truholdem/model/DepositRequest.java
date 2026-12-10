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
 * A player saying "I have paid the platform this much, this way; here is the payment's reference".
 *
 * <p>Submitting it puts no money anywhere. Only an administrator's approval does, after checking
 * the payment on the platform's own statement: approval posts the deposit to the ledger, in the
 * same transaction that marks the request approved, so a request is approved and credited
 * together or not at all, and only once.
 *
 * <p>One payment can only be approved once: {@code approved_payment_key} (method and the
 * provider's reference) is unique, and set only when a request is approved.
 */
@Entity
@Table(name = "deposit_requests",
        uniqueConstraints = {
            @UniqueConstraint(name = "uk_wallet_deposit_reference", columnNames = "reference"),
            @UniqueConstraint(name = "uk_wallet_deposit_client_key", columnNames = {"user_id", "client_key"}),
            @UniqueConstraint(name = "uk_wallet_deposit_payment", columnNames = "approved_payment_key")
        },
        indexes = {
            @Index(name = "idx_deposit_requests_user", columnList = "user_id"),
            @Index(name = "idx_deposit_requests_status", columnList = "status"),
            @Index(name = "idx_deposit_requests_created", columnList = "created_at"),
            @Index(name = "idx_deposit_requests_provider_ref", columnList = "provider_reference")
        })
public class DepositRequest {

    @Id
    private UUID id;

    @Column(name = "reference", nullable = false, length = 16)
    private String reference;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "username", nullable = false, length = 50)
    private String username;

    @Enumerated(EnumType.STRING)
    @Column(name = "method", nullable = false, length = 16)
    private PaymentMethod method;

    /** Santim. */
    @Column(name = "amount", nullable = false)
    private long amount;

    @Column(name = "payer_name", length = 100)
    private String payerName;

    @Column(name = "payer_account", length = 40)
    private String payerAccount;

    /** The payment's own reference, as the player gave it (normalized). */
    @Column(name = "provider_reference", nullable = false, length = 80)
    private String providerReference;

    @Column(name = "player_note", length = 500)
    private String playerNote;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private DepositStatus status = DepositStatus.PENDING;

    @Column(name = "client_key", length = 64)
    private String clientKey;

    @Column(name = "approved_payment_key", length = 120)
    private String approvedPaymentKey;

    @Column(name = "decided_by_id")
    private UUID decidedById;

    @Column(name = "decided_by_name", length = 100)
    private String decidedByName;

    @Column(name = "decided_at")
    private Instant decidedAt;

    /** What the player is told about the decision. */
    @Column(name = "decision_note", length = 500)
    private String decisionNote;

    /** For administrators only. */
    @Column(name = "internal_note", length = 1000)
    private String internalNote;

    @Column(name = "ledger_transaction_id")
    private UUID ledgerTransactionId;

    @Column(name = "reversal_transaction_id")
    private UUID reversalTransactionId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected DepositRequest() {
    }

    public DepositRequest(UUID userId, String username, PaymentMethod method, long amount, String providerReference) {
        this.id = UUID.randomUUID();
        this.reference = PaymentReference.deposit();
        this.userId = userId;
        this.username = username;
        this.method = method;
        this.amount = amount;
        this.providerReference = providerReference;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    /**
     * Moves the request on, refusing a move its status does not allow.
     *
     * @return the status it had
     */
    public DepositStatus moveTo(DepositStatus next) {
        DepositStatus was = this.status;
        if (!was.canBecome(next)) {
            throw new IllegalStateException("Deposit " + reference + " is " + was.name().toLowerCase()
                    + (decidedByName != null ? " (by " + decidedByName + ")" : "") + " and cannot become "
                    + next.name().toLowerCase());
        }
        this.status = next;
        this.updatedAt = Instant.now();
        return was;
    }

    /** Records who decided the request, and when. */
    public void decidedBy(UUID adminId, String adminName) {
        this.decidedById = adminId;
        this.decidedByName = adminName;
        this.decidedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getReference() { return reference; }
    public UUID getUserId() { return userId; }
    public String getUsername() { return username; }
    public PaymentMethod getMethod() { return method; }
    public long getAmount() { return amount; }
    public String getPayerName() { return payerName; }
    public String getPayerAccount() { return payerAccount; }
    public String getProviderReference() { return providerReference; }
    public String getPlayerNote() { return playerNote; }
    public DepositStatus getStatus() { return status; }
    public String getClientKey() { return clientKey; }
    public String getApprovedPaymentKey() { return approvedPaymentKey; }
    public UUID getDecidedById() { return decidedById; }
    public String getDecidedByName() { return decidedByName; }
    public Instant getDecidedAt() { return decidedAt; }
    public String getDecisionNote() { return decisionNote; }
    public String getInternalNote() { return internalNote; }
    public UUID getLedgerTransactionId() { return ledgerTransactionId; }
    public UUID getReversalTransactionId() { return reversalTransactionId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Long getVersion() { return version; }

    public void setPayerName(String payerName) { this.payerName = payerName; }
    public void setPayerAccount(String payerAccount) { this.payerAccount = payerAccount; }
    public void setPlayerNote(String playerNote) { this.playerNote = playerNote; }
    public void setClientKey(String clientKey) { this.clientKey = clientKey; }
    public void setApprovedPaymentKey(String approvedPaymentKey) { this.approvedPaymentKey = approvedPaymentKey; }
    public void setDecisionNote(String decisionNote) { this.decisionNote = decisionNote; this.updatedAt = Instant.now(); }
    public void setInternalNote(String internalNote) { this.internalNote = internalNote; this.updatedAt = Instant.now(); }
    public void setLedgerTransactionId(UUID id) { this.ledgerTransactionId = id; }
    public void setReversalTransactionId(UUID id) { this.reversalTransactionId = id; }
}
