package com.truholdem.model;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * A player's share of one hand's rake, for "rake by player" reports only: it moves no money, and
 * the rake itself is one ledger transaction per hand. Shared out in proportion to what each seat
 * put into the pots played for (the "contributed" method), rounded so the shares add up to the
 * hand's rake exactly.
 */
@Entity
@Table(name = "rake_attributions",
        uniqueConstraints = @UniqueConstraint(name = "uk_rake_attribution_hand_player",
                columnNames = {"game_id", "hand_number", "player_id"}),
        indexes = {
            @Index(name = "idx_rake_attributions_user", columnList = "user_id"),
            @Index(name = "idx_rake_attributions_date", columnList = "business_date")
        })
public class RakeAttribution {

    @Id
    private UUID id;

    @Column(name = "settlement_id", nullable = false)
    private UUID settlementId;

    @Column(name = "game_id", nullable = false)
    private UUID gameId;

    @Column(name = "hand_number", nullable = false)
    private int handNumber;

    @Column(name = "player_id", nullable = false)
    private UUID playerId;

    @Column(name = "user_id")
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "game_type", nullable = false, length = 16)
    private GameType gameType;

    /** Chips. */
    @Column(name = "amount", nullable = false)
    private int amount;

    @Column(name = "business_date", nullable = false)
    private LocalDate businessDate;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected RakeAttribution() {
    }

    public RakeAttribution(UUID settlementId, UUID gameId, int handNumber, UUID playerId, UUID userId,
                           GameType gameType, int amount, LocalDate businessDate) {
        this.id = UUID.randomUUID();
        this.settlementId = settlementId;
        this.gameId = gameId;
        this.handNumber = handNumber;
        this.playerId = playerId;
        this.userId = userId;
        this.gameType = gameType;
        this.amount = amount;
        this.businessDate = businessDate;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getSettlementId() { return settlementId; }
    public UUID getGameId() { return gameId; }
    public int getHandNumber() { return handNumber; }
    public UUID getPlayerId() { return playerId; }
    public UUID getUserId() { return userId; }
    public GameType getGameType() { return gameType; }
    public int getAmount() { return amount; }
    public LocalDate getBusinessDate() { return businessDate; }
    public Instant getCreatedAt() { return createdAt; }
}
