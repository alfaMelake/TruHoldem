package com.truholdem.model;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/**
 * One step in the life of a deposit or withdrawal request: from which status to which, who took
 * it (the player, an administrator, or the system), and what they said. Only ever added to; the
 * steps of a request, in order, are its whole history.
 */
@Entity
@Table(name = "payment_request_events", indexes = @Index(name = "idx_payment_events_request", columnList = "request_id"))
public class PaymentRequestEvent {

    /** Which kind of request. */
    public enum RequestType { DEPOSIT, WITHDRAWAL }

    /** Who took the step. */
    public enum ActorRole { PLAYER, ADMIN, SYSTEM }

    @Id
    private UUID id;

    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    @Column(name = "request_type", nullable = false, length = 16)
    private RequestType requestType;

    @Column(name = "request_id", nullable = false)
    private UUID requestId;

    @Column(name = "from_status", length = 16)
    private String fromStatus;

    @Column(name = "to_status", nullable = false, length = 16)
    private String toStatus;

    @Column(name = "actor_id")
    private UUID actorId;

    @Column(name = "actor_name", length = 100)
    private String actorName;

    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    @Column(name = "actor_role", nullable = false, length = 16)
    private ActorRole actorRole;

    @Column(name = "note", length = 1000)
    private String note;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected PaymentRequestEvent() {
    }

    public PaymentRequestEvent(RequestType requestType, UUID requestId, String fromStatus, String toStatus,
                               UUID actorId, String actorName, ActorRole actorRole, String note) {
        this.id = UUID.randomUUID();
        this.requestType = requestType;
        this.requestId = requestId;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.actorId = actorId;
        this.actorName = actorName;
        this.actorRole = actorRole;
        this.note = note == null ? null : note.length() > 1000 ? note.substring(0, 1000) : note;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public RequestType getRequestType() { return requestType; }
    public UUID getRequestId() { return requestId; }
    public String getFromStatus() { return fromStatus; }
    public String getToStatus() { return toStatus; }
    public UUID getActorId() { return actorId; }
    public String getActorName() { return actorName; }
    public ActorRole getActorRole() { return actorRole; }
    public String getNote() { return note; }
    public Instant getCreatedAt() { return createdAt; }
}
