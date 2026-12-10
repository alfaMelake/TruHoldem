package com.truholdem.repository;

import com.truholdem.model.Game;
import com.truholdem.model.TableStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface GameRepository extends JpaRepository<Game, UUID> {

    /**
     * Tables in the given lifecycle states, newest first. Used by the lobby to list
     * tables a player can sit down at.
     */
    List<Game> findByTableStatusInOrderByCreatedAtDesc(Collection<TableStatus> statuses);

    /**
     * Whether the table's stored row says this hand is over, whatever this transaction loaded
     * and has changed since: read without writing this transaction's changes first. Settling a
     * hand that is already recorded asks it, to tell a race it lost -- another request settled
     * the hand and committed meanwhile -- from a table whose records disagree with it.
     */
    @Query("select count(g) > 0 from Game g where g.id = :id and g.handNumber = :hand and g.isFinished = true")
    @org.springframework.data.jpa.repository.QueryHints(
            @jakarta.persistence.QueryHint(name = "org.hibernate.flushMode", value = "COMMIT"))
    boolean isHandFinishedInStore(@Param("id") UUID id, @Param("hand") int handNumber);

    /**
     * These tables' names without loading the tables, for listing their hands: each row is the
     * table's id, then its name.
     */
    @Query("select g.id, g.name from Game g where g.id in :ids")
    List<Object[]> findNamesByIdIn(@Param("ids") Collection<UUID> ids);

    /**
     * The lobby: the room's own cash tables, lowest stakes first. Tournament tables are
     * seated by their tournament, and never listed here.
     */
    @Query("select g from Game g where g.lobbyKey is not null and g.tournamentId is null and g.active = true "
            + "and g.tableStatus in :statuses order by g.bigBlind asc, g.smallBlind asc, g.name asc")
    List<Game> findLobbyTables(@Param("statuses") Collection<TableStatus> statuses);

    /** The lobby table configured under this key, if it has been made. */
    Optional<Game> findByLobbyKey(String lobbyKey);

    /** Every table that is, or was last configured as, one of the lobby's. */
    List<Game> findByLobbyKeyIsNotNull();

    /** An account's stacks and waiting top-ups at real-money cash tables, in chips. */
    @Query("select coalesce(sum(p.chips + p.pendingTopUp), 0) from Player p join p.game g "
            + "where p.userId = :userId and g.moneyMode = com.truholdem.model.TableMoneyMode.REAL and g.tournamentId is null")
    long sumRealChipsForUser(@Param("userId") UUID userId);

    /** Every cash table: not a tournament's. */
    @Query("select g from Game g where g.tournamentId is null")
    List<Game> findCashTables();

    /**
     * Tables where an account holds a seat it has not given up. A seat left mid-hand is
     * still a row until the next deal sweeps it, so {@code leaving} is what tells a
     * player who has left from one who is there.
     */
    @Query("select distinct g from Game g join g.players p "
            + "where p.userId = :userId and p.leaving = false and g.tableStatus in :statuses "
            + "order by g.createdAt desc")
    List<Game> findTablesSeatingUser(@Param("userId") UUID userId,
                                     @Param("statuses") Collection<TableStatus> statuses);
}
