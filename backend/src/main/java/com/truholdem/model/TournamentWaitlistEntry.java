package com.truholdem.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A player waiting for a place in a full tournament. Places are offered in the order players
 * joined; the first in line is registered as soon as a place comes free before the start.
 */
@Entity
@Table(name = "tournament_waitlist",
    uniqueConstraints = @UniqueConstraint(name = "uk_waitlist_player", columnNames = { "tournament_id", "player_id" }))
public class TournamentWaitlistEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "tournament_id", nullable = false)
    private Tournament tournament;

    @Column(name = "player_id", nullable = false)
    private UUID playerId;

    @Column(name = "player_name", nullable = false, length = 100)
    private String playerName;

    @Column(name = "joined_at", nullable = false)
    private Instant joinedAt;

    protected TournamentWaitlistEntry() {
    }

    TournamentWaitlistEntry(Tournament tournament, UUID playerId, String playerName) {
        this.tournament = Objects.requireNonNull(tournament);
        this.playerId = Objects.requireNonNull(playerId);
        this.playerName = Objects.requireNonNull(playerName);
        this.joinedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public Tournament getTournament() { return tournament; }
    public UUID getPlayerId() { return playerId; }
    public String getPlayerName() { return playerName; }
    public Instant getJoinedAt() { return joinedAt; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof TournamentWaitlistEntry that)) return false;
        return id != null && id.equals(that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }
}
