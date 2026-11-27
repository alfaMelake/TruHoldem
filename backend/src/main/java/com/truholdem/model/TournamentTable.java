package com.truholdem.model;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;


/**
 * One table of a tournament.
 *
 * <p>The cards are dealt at an ordinary poker table ({@link Game}), referenced by
 * {@link #getGameId()}. This row is the tournament's own record of that table: which
 * number it is, which registered players it seats, and which of its hands the
 * tournament has already settled.
 */
@Entity
@Table(name = "tournament_tables", indexes = {
    @Index(name = "idx_tournament_table_tournament", columnList = "tournament_id"),
    @Index(name = "idx_tournament_table_number", columnList = "tableNumber")
})
public class TournamentTable {

    private static final int MIN_PLAYERS_TO_PLAY = 2;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Version
    private Long version;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "tournament_id", nullable = false)
    private Tournament tournament;

    /**
     * The poker table this tournament table is dealt at. A plain id rather than an
     * association: the game outlives this row's interest in it (a broken table's game is
     * closed, not deleted), and cascading from here would delete hands still on screen.
     */
    @Column(name = "current_game_id")
    private UUID gameId;

    @Column(nullable = false)
    private int tableNumber;

    /** Registered player ids (account ids) seated here. */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(
        name = "tournament_table_players",
        joinColumns = @JoinColumn(name = "table_id")
    )
    @OrderColumn(name = "seat_position")
    @Column(name = "player_id")
    private List<UUID> playerIds = new ArrayList<>();

    @Column(nullable = false)
    private boolean isFinalTable = false;

    @Column(nullable = false)
    private boolean isActive = true;

    /** The last hand number at this table whose result the tournament has recorded. */
    @Column(name = "last_settled_hand", columnDefinition = "integer not null default 0")
    private int lastSettledHand;

    /**
     * The hand-for-hand round the hand being played here was dealt in; 0 when it was dealt
     * outside hand-for-hand. Players busted in a hand-for-hand round are ranked together.
     */
    @Column(name = "dealt_round", nullable = false, columnDefinition = "integer not null default 0")
    private int dealtRound;

    public int getDealtRound() {
        return dealtRound;
    }

    public void setDealtRound(int dealtRound) {
        this.dealtRound = dealtRound;
    }

    private Instant createdAt;

    private Instant closedAt;


    protected TournamentTable() {
        this.createdAt = Instant.now();
    }

    public TournamentTable(Tournament tournament, int tableNumber) {
        this();
        this.tournament = Objects.requireNonNull(tournament, "Tournament cannot be null");
        this.tableNumber = tableNumber;
    }


    public void seatPlayer(UUID playerId) {
        Objects.requireNonNull(playerId, "Player ID cannot be null");

        if (!isActive) {
            throw new IllegalStateException("Cannot seat player at closed table");
        }
        if (isFull()) {
            throw new IllegalStateException("Table is full");
        }
        if (playerIds.contains(playerId)) {
            throw new IllegalStateException("Player already seated at this table");
        }

        playerIds.add(playerId);
    }


    public boolean removePlayer(UUID playerId) {
        return playerIds.remove(playerId);
    }


    public boolean hasPlayer(UUID playerId) {
        return playerIds.contains(playerId);
    }


    public int getSeatPosition(UUID playerId) {
        return playerIds.indexOf(playerId);
    }


    public int getCapacity() {
        return tournament.getSeatsPerTable();
    }

    public boolean isFull() {
        return playerIds.size() >= getCapacity();
    }


    public boolean canStartHand() {
        return isActive && playerIds.size() >= MIN_PLAYERS_TO_PLAY;
    }


    public int getEmptySeats() {
        return Math.max(0, getCapacity() - playerIds.size());
    }


    public int getPlayerCount() {
        return playerIds.size();
    }


    public void close() {
        this.isActive = false;
        this.closedAt = Instant.now();
    }

    public void markFinalTable() {
        this.isFinalTable = true;
    }

    /** Records that the hand with this number has been settled by the tournament. */
    public void settledHand(int handNumber) {
        this.lastSettledHand = Math.max(lastSettledHand, handNumber);
    }



    public UUID getId() {
        return id;
    }

    public Tournament getTournament() {
        return tournament;
    }

    public UUID getGameId() {
        return gameId;
    }

    public void setGameId(UUID gameId) {
        this.gameId = gameId;
    }

    public int getTableNumber() {
        return tableNumber;
    }

    public List<UUID> getPlayerIds() {
        return Collections.unmodifiableList(playerIds);
    }

    public boolean isFinalTable() {
        return isFinalTable;
    }

    public boolean isActive() {
        return isActive;
    }

    public int getLastSettledHand() {
        return lastSettledHand;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getClosedAt() {
        return closedAt;
    }

    public Long getVersion() {
        return version;
    }



    protected void setTournament(Tournament tournament) {
        this.tournament = tournament;
    }

    protected void setFinalTable(boolean finalTable) {
        isFinalTable = finalTable;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        TournamentTable that = (TournamentTable) o;
        return id != null && Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return String.format("TournamentTable{id=%s, number=%d, players=%d, final=%s, active=%s}",
                             id, tableNumber, playerIds.size(), isFinalTable, isActive);
    }
}
