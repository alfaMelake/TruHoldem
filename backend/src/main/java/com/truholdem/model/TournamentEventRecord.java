package com.truholdem.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.util.UUID;

/**
 * One tournament event as it was sent to clients, numbered per tournament. The log an
 * administrator reads, and the numbers clients order updates by.
 */
@Entity
@Table(name = "tournament_events",
    uniqueConstraints = @UniqueConstraint(name = "uk_tournament_event_sequence", columnNames = { "tournament_id", "sequence" }),
    indexes = @Index(name = "idx_tournament_events_tournament", columnList = "tournament_id"))
public class TournamentEventRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tournament_id", nullable = false)
    private UUID tournamentId;

    @Column(name = "sequence", nullable = false)
    private long sequence;

    @Column(name = "type", nullable = false, length = 64)
    private String type;

    /** The event's data as JSON. */
    @Column(name = "data", length = 4000)
    private String data;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected TournamentEventRecord() {
    }

    public TournamentEventRecord(UUID tournamentId, long sequence, String type, String data, Instant createdAt) {
        this.tournamentId = tournamentId;
        this.sequence = sequence;
        this.type = type;
        this.data = data != null && data.length() > 4000 ? data.substring(0, 4000) : data;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getTournamentId() { return tournamentId; }
    public long getSequence() { return sequence; }
    public String getType() { return type; }
    public String getData() { return data; }
    public Instant getCreatedAt() { return createdAt; }
}
