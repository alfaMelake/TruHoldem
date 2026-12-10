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

/**
 * One stay at a cash table: from taking a seat (or coming back to one) until the seat's stack has
 * gone back to the player -- however the seat ended: leaving, losing the connection, an away
 * countdown, a busted stack not refilled, the table being removed, an administrator.
 *
 * <p>What came in ({@link #getBoughtIn()}: the buy-in, refills and top-ups) and what went out
 * ({@link #getCashedOut()}) are kept in whole chips. Between them, every hand the seat played is in
 * the hands' settlement records. Reconciliation requires them to agree when the session ends:
 * bought in, plus what each hand did to the stack, is what was cashed out. On a real-money table
 * the same amounts are in the ledger, and the cash-out is posted once per session.
 */
@Entity
@Table(name = "table_sessions", indexes = {
    @Index(name = "idx_table_sessions_user", columnList = "user_id"),
    @Index(name = "idx_table_sessions_table", columnList = "table_id"),
    @Index(name = "idx_table_sessions_started", columnList = "started_at"),
    @Index(name = "idx_table_sessions_status", columnList = "status")
})
public class TableSession {

    public enum Status { OPEN, CLOSED }

    /** How a session ended. */
    public enum EndReason {
        /** The player left. */
        LEFT,
        /** No page open and no check-in for the grace period. */
        ABSENT,
        /** Sat out, or busted, and did not come back before the countdown ran out. */
        AWAY_EXPIRED,
        /** Left during a hand; the seat went at the next deal. */
        SWEPT,
        /** Busted, and the seat went at the next deal. */
        BUSTED,
        /** Came back to the seat they had left, with a new buy-in: a new session. */
        REJOINED,
        /** The table was removed. */
        TABLE_REMOVED,
        /** An administrator removed the player. */
        ADMIN_REMOVED
    }

    @Id
    private UUID id;

    @Column(name = "table_id", nullable = false)
    private UUID tableId;

    @Column(name = "table_name", length = 100)
    private String tableName;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "username", nullable = false, length = 100)
    private String username;

    /** The seat row: the id the hands' settlement records name the seat by. */
    @Column(name = "player_id", nullable = false)
    private UUID playerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "money_mode", nullable = false, length = 8)
    private TableMoneyMode moneyMode;

    @Enumerated(EnumType.STRING)
    @Column(name = "game_type", nullable = false, length = 16)
    private GameType gameType;

    @Column(name = "small_blind", nullable = false)
    private int smallBlind;

    @Column(name = "big_blind", nullable = false)
    private int bigBlind;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 8)
    private Status status = Status.OPEN;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    /** The table's hand number when the session started: hands after it are the session's. */
    @Column(name = "start_hand", nullable = false)
    private int startHand;

    @Column(name = "end_hand")
    private Integer endHand;

    /** Chips brought to the table: the buy-in, refills and top-ups. */
    @Column(name = "bought_in", nullable = false)
    private long boughtIn;

    @Column(name = "buy_ins", nullable = false)
    private int buyIns;

    /** Chips taken away when the session ended. */
    @Column(name = "cashed_out", nullable = false)
    private long cashedOut;

    @Enumerated(EnumType.STRING)
    @Column(name = "end_reason", length = 16)
    private EndReason endReason;

    protected TableSession() {
    }

    public TableSession(Game table, Player seat, String username) {
        this.id = UUID.randomUUID();
        this.tableId = table.getId();
        this.tableName = table.getName();
        this.userId = seat.getUserId();
        this.username = username;
        this.playerId = seat.getId();
        this.moneyMode = table.getMoneyMode();
        this.gameType = table.getGameType();
        this.smallBlind = table.getSmallBlind();
        this.bigBlind = table.getBigBlind();
        this.startHand = table.getHandNumber();
        this.startedAt = Instant.now();
    }

    /** Chips brought in: the buy-in, a refill or a top-up. */
    public void broughtIn(long chips) {
        this.boughtIn = Math.addExact(this.boughtIn, chips);
        this.buyIns++;
    }

    /** Ends the session with what the seat took away. */
    public void close(long chips, EndReason reason, int handNumber) {
        if (status == Status.CLOSED) {
            throw new IllegalStateException("Session " + id + " has already ended");
        }
        this.cashedOut = chips;
        this.endReason = reason;
        this.endHand = handNumber;
        this.endedAt = Instant.now();
        this.status = Status.CLOSED;
    }

    public UUID getId() { return id; }
    public UUID getTableId() { return tableId; }
    public String getTableName() { return tableName; }
    public UUID getUserId() { return userId; }
    public String getUsername() { return username; }
    public UUID getPlayerId() { return playerId; }
    public TableMoneyMode getMoneyMode() { return moneyMode; }
    public GameType getGameType() { return gameType; }
    public int getSmallBlind() { return smallBlind; }
    public int getBigBlind() { return bigBlind; }
    public Status getStatus() { return status; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getEndedAt() { return endedAt; }
    public int getStartHand() { return startHand; }
    public Integer getEndHand() { return endHand; }
    public long getBoughtIn() { return boughtIn; }
    public int getBuyIns() { return buyIns; }
    public long getCashedOut() { return cashedOut; }
    public EndReason getEndReason() { return endReason; }
}
