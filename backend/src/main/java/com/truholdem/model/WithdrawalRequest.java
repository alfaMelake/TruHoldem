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
 * A player asking to be paid out: this much, this way, to this account.
 *
 * <p>The amount is held from the moment it is asked for (a {@code WITHDRAWAL_HOLD} transaction),
 * so it cannot be spent or asked for again meanwhile, but it stays the player's until it is paid.
 * It is either paid ({@code WITHDRAWAL_PAYOUT}, once an administrator confirms the payment with its
 * reference) or given back ({@code WITHDRAWAL_RELEASE}: rejected, cancelled or failed). Each of
 * those is posted in the same transaction as the status change it belongs to.
 *
 * <p>Each step records who took it and when; {@code payout_payment_key} (method and payment
 * reference) is unique, so one payment cannot be recorded against two withdrawals.
 */
@Entity
@Table(name = "withdrawal_requests",
        uniqueConstraints = {
            @UniqueConstraint(name = "uk_wallet_withdrawal_reference", columnNames = "reference"),
            @UniqueConstraint(name = "uk_wallet_withdrawal_client_key", columnNames = {"user_id", "client_key"}),
            @UniqueConstraint(name = "uk_wallet_withdrawal_payment", columnNames = "payout_payment_key")
        },
        indexes = {
            @Index(name = "idx_withdrawal_requests_user", columnList = "user_id"),
            @Index(name = "idx_withdrawal_requests_status", columnList = "status"),
            @Index(name = "idx_withdrawal_requests_created", columnList = "created_at")
        })
public class WithdrawalRequest {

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

    @Column(name = "payee_name", nullable = false, length = 100)
    private String payeeName;

    @Column(name = "payee_account", nullable = false, length = 40)
    private String payeeAccount;

    @Column(name = "player_note", length = 500)
    private String playerNote;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private WithdrawalStatus status = WithdrawalStatus.PENDING;

    @Column(name = "client_key", length = 64)
    private String clientKey;

    @Column(name = "hold_transaction_id")
    private UUID holdTransactionId;

    @Column(name = "release_transaction_id")
    private UUID releaseTransactionId;

    @Column(name = "payout_transaction_id")
    private UUID payoutTransactionId;

    /** The payment's own reference, given by the administrator who completed it. */
    @Column(name = "payment_reference", length = 80)
    private String paymentReference;

    @Column(name = "payout_payment_key", length = 120)
    private String payoutPaymentKey;

    @Column(name = "approved_by_id")
    private UUID approvedById;
    @Column(name = "approved_by_name", length = 100)
    private String approvedByName;
    @Column(name = "approved_at")
    private Instant approvedAt;

    @Column(name = "processing_by_id")
    private UUID processingById;
    @Column(name = "processing_by_name", length = 100)
    private String processingByName;
    @Column(name = "processing_at")
    private Instant processingAt;

    @Column(name = "completed_by_id")
    private UUID completedById;
    @Column(name = "completed_by_name", length = 100)
    private String completedByName;
    @Column(name = "completed_at")
    private Instant completedAt;

    /** Who rejected, cancelled or failed it. */
    @Column(name = "closed_by_id")
    private UUID closedById;
    @Column(name = "closed_by_name", length = 100)
    private String closedByName;
    @Column(name = "closed_at")
    private Instant closedAt;

    /** What the player is told about the last decision. */
    @Column(name = "decision_note", length = 500)
    private String decisionNote;

    @Column(name = "internal_note", length = 1000)
    private String internalNote;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected WithdrawalRequest() {
    }

    public WithdrawalRequest(UUID userId, String username, PaymentMethod method, long amount,
                             String payeeName, String payeeAccount) {
        this.id = UUID.randomUUID();
        this.reference = PaymentReference.withdrawal();
        this.userId = userId;
        this.username = username;
        this.method = method;
        this.amount = amount;
        this.payeeName = payeeName;
        this.payeeAccount = payeeAccount;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    /**
     * Moves the request on, records who did it, and refuses a move its status does not allow.
     *
     * @return the status it had
     */
    public WithdrawalStatus moveTo(WithdrawalStatus next, UUID actorId, String actorName) {
        WithdrawalStatus was = this.status;
        if (!was.canBecome(next)) {
            throw new IllegalStateException("Withdrawal " + reference + " is " + was.name().toLowerCase()
                    + lastActor() + " and cannot become " + next.name().toLowerCase());
        }
        Instant now = Instant.now();
        switch (next) {
            case APPROVED -> { approvedById = actorId; approvedByName = actorName; approvedAt = now; }
            case PROCESSING -> { processingById = actorId; processingByName = actorName; processingAt = now; }
            case COMPLETED -> { completedById = actorId; completedByName = actorName; completedAt = now; }
            default -> { closedById = actorId; closedByName = actorName; closedAt = now; }
        }
        this.status = next;
        this.updatedAt = now;
        return was;
    }

    private String lastActor() {
        String name = switch (status) {
            case APPROVED -> approvedByName;
            case PROCESSING -> processingByName;
            case COMPLETED -> completedByName;
            case REJECTED, CANCELLED, FAILED -> closedByName;
            default -> null;
        };
        return name == null ? "" : " (by " + name + ")";
    }

    public UUID getId() { return id; }
    public String getReference() { return reference; }
    public UUID getUserId() { return userId; }
    public String getUsername() { return username; }
    public PaymentMethod getMethod() { return method; }
    public long getAmount() { return amount; }
    public String getPayeeName() { return payeeName; }
    public String getPayeeAccount() { return payeeAccount; }
    public String getPlayerNote() { return playerNote; }
    public WithdrawalStatus getStatus() { return status; }
    public String getClientKey() { return clientKey; }
    public UUID getHoldTransactionId() { return holdTransactionId; }
    public UUID getReleaseTransactionId() { return releaseTransactionId; }
    public UUID getPayoutTransactionId() { return payoutTransactionId; }
    public String getPaymentReference() { return paymentReference; }
    public String getPayoutPaymentKey() { return payoutPaymentKey; }
    public UUID getApprovedById() { return approvedById; }
    public String getApprovedByName() { return approvedByName; }
    public Instant getApprovedAt() { return approvedAt; }
    public UUID getProcessingById() { return processingById; }
    public String getProcessingByName() { return processingByName; }
    public Instant getProcessingAt() { return processingAt; }
    public UUID getCompletedById() { return completedById; }
    public String getCompletedByName() { return completedByName; }
    public Instant getCompletedAt() { return completedAt; }
    public UUID getClosedById() { return closedById; }
    public String getClosedByName() { return closedByName; }
    public Instant getClosedAt() { return closedAt; }
    public String getDecisionNote() { return decisionNote; }
    public String getInternalNote() { return internalNote; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Long getVersion() { return version; }

    public void setPlayerNote(String playerNote) { this.playerNote = playerNote; }
    public void setClientKey(String clientKey) { this.clientKey = clientKey; }
    public void setHoldTransactionId(UUID id) { this.holdTransactionId = id; }
    public void setReleaseTransactionId(UUID id) { this.releaseTransactionId = id; }
    public void setPayoutTransactionId(UUID id) { this.payoutTransactionId = id; }
    public void setPaymentReference(String paymentReference) { this.paymentReference = paymentReference; }
    public void setPayoutPaymentKey(String payoutPaymentKey) { this.payoutPaymentKey = payoutPaymentKey; }
    public void setDecisionNote(String decisionNote) { this.decisionNote = decisionNote; this.updatedAt = Instant.now(); }
    public void setInternalNote(String internalNote) { this.internalNote = internalNote; this.updatedAt = Instant.now(); }
}
