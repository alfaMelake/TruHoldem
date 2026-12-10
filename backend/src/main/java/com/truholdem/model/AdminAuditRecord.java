package com.truholdem.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * One administrative action: who did it, what it was, what it was done to, why, what
 * changed, and when. Written in the same transaction as the change itself, so a change is
 * never recorded without happening, nor made without being recorded.
 */
@Entity
@Table(name = "admin_audit_log", indexes = {
    @Index(name = "idx_audit_tournament", columnList = "tournament_id"),
    @Index(name = "idx_audit_created", columnList = "created_at"),
    @Index(name = "idx_audit_target", columnList = "target_id")
})
public class AdminAuditRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "actor_user_id")
    private UUID actorUserId;

    @Column(name = "actor_name", nullable = false, length = 100)
    private String actorName;

    @Column(name = "action", nullable = false, length = 64)
    private String action;

    /** TOURNAMENT, ENTRY, TABLE, WAITLIST... */
    @Column(name = "target_type", nullable = false, length = 32)
    private String targetType;

    @Column(name = "target_id")
    private UUID targetId;

    @Column(name = "tournament_id")
    private UUID tournamentId;

    @Column(name = "reason", length = 500)
    private String reason;

    /** What changed: before and after, as JSON. */
    @Column(name = "details", length = 4000)
    private String details;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected AdminAuditRecord() {
    }

    public AdminAuditRecord(UUID actorUserId, String actorName, String action, String targetType, UUID targetId,
                            UUID tournamentId, String reason, String details) {
        this.actorUserId = actorUserId;
        this.actorName = actorName;
        this.action = action;
        this.targetType = targetType;
        this.targetId = targetId;
        this.tournamentId = tournamentId;
        this.reason = reason;
        this.details = details != null && details.length() > 4000 ? details.substring(0, 4000) : details;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getActorUserId() { return actorUserId; }
    public String getActorName() { return actorName; }
    public String getAction() { return action; }
    public String getTargetType() { return targetType; }
    public UUID getTargetId() { return targetId; }
    public UUID getTournamentId() { return tournamentId; }
    public String getReason() { return reason; }
    public String getDetails() { return details; }
    public Instant getCreatedAt() { return createdAt; }
}
