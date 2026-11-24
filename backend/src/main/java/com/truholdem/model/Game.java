package com.truholdem.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonManagedReference;
import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

@Entity
@Table(name = "poker_games", indexes = {
        @Index(name = "idx_game_phase", columnList = "phase"),
        @Index(name = "idx_game_finished", columnList = "isFinished"),
        @Index(name = "idx_game_created_at", columnList = "createdAt")
})
public class Game {

    public static final int DEFAULT_MAX_SEATS = 6;

    /** Seconds to act, when a table is created without being told otherwise. */
    public static final int DEFAULT_TURN_SECONDS = 30;

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;

    @Version
    @JsonIgnore
    private Long version;

    /**
     * Table identity and lifecycle.
     *
     * <p>A Game used to exist only from the moment cards were dealt, which left no window
     * for a second player to sit down. These fields let a table exist in {@link TableStatus#WAITING}
     * while players join, before the first hand is dealt.
     */
    private String name;

    // A DB-level default is required so this column can be added to a table that
    // already holds rows: a primitive int maps to NOT NULL, and Postgres rejects
    // adding a NOT NULL column to existing rows without one.
    @Column(columnDefinition = "integer not null default " + DEFAULT_MAX_SEATS)
    private int maxSeats = DEFAULT_MAX_SEATS;

    @Enumerated(EnumType.STRING)
    private TableStatus tableStatus = TableStatus.WAITING;

    @Column(updatable = false)
    private Instant createdAt;

    private Instant updatedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = Instant.now();
        updatedAt = Instant.now();
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }

    @OneToMany(mappedBy = "game", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JsonManagedReference
    @OrderBy("seatPosition ASC")
    private List<Player> players = new ArrayList<>();

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "game_community_cards", joinColumns = @JoinColumn(name = "game_id"))
    @OrderColumn
    private List<Card> communityCards = new ArrayList<>();

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "game_deck", joinColumns = @JoinColumn(name = "game_id"))
    @OrderColumn
    private List<Card> deck = new ArrayList<>();

    private int currentPot;

    @Enumerated(EnumType.STRING)
    private GamePhase phase;

    private int currentPlayerIndex;

    private int currentBet;

    private int smallBlind;

    private int bigBlind;

    private int dealerPosition;

    private String winnerName;

    private String winningHandDescription;

    /**
     * What the hand just finished was worth to its winner.
     *
     * <p>Read off the table after the fact rather than from {@link #currentPot}, which is
     * zeroed the moment the pot is pushed -- so by the time any client sees the result
     * there is nothing left there to report.
     */
    @Column(name = "winning_amount", columnDefinition = "integer not null default 0")
    private int winningAmount;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "game_winner_ids", joinColumns = @JoinColumn(name = "game_id"))
    private List<UUID> winnerIds = new ArrayList<>();

    @JsonProperty("isFinished")
    private boolean isFinished;

    /**
     * The hand being played, or last played, counted from 1. Zero until the table deals its
     * first hand, which is how a deal tells a table's first hand from a later one.
     */
    private int handNumber;

    /**
     * How long a seat here has to act.
     *
     * <p>Per table, alongside the blinds, because it is the length the timer bar on every
     * client is drawn against -- so it has to be a property of the table they are all
     * looking at rather than something each of them decides locally.
     */
    @Column(columnDefinition = "integer not null default " + DEFAULT_TURN_SECONDS)
    private int turnSeconds = DEFAULT_TURN_SECONDS;

    /**
     * When the seat that is on the clock runs out of time, or null when nobody is being
     * asked to act.
     *
     * <p>On the table rather than in the server's memory so that it is one fact everyone
     * is told. Each client used to start its own countdown from the moment it happened to
     * hear that the action had moved, so two people watching the same turn -- a phone and
     * a laptop, say -- were timing two different things and showed two different numbers.
     */
    private Instant turnEndsAt;

    /**
     * The players left in the hand have turned their cards face up, because nobody has a
     * betting decision left to make (everyone, or everyone but one, is all in). Cleared
     * with the hand.
     */
    @Column(name = "cards_exposed", columnDefinition = "boolean not null default false")
    private boolean cardsExposed;

    /**
     * When the next street of an all-in runout is dealt, or null when no runout is under
     * way. The table clock deals it, so the board comes out a street at a time with a
     * pause between rather than all at once.
     */
    @Column(name = "runout_next_at")
    private Instant runoutNextAt;

    /**
     * The tournament this table is part of, or null for a cash table.
     *
     * <p>A tournament table is dealt by the tournament director rather than by the cash
     * table clock, never appears in the cash lobby, and cannot be joined or left through
     * the cash table endpoints: in a tournament your seat is assigned, and your chips
     * stay in play until you are eliminated.
     */
    @Column(name = "tournament_id")
    private UUID tournamentId;

    /**
     * Which of the room's lobby tables this is, as configured ({@code app.lobby.tables}),
     * or null for any other table.
     *
     * <p>The lobby lists these and only these, and the key is how the next start-up finds
     * the same table again rather than making a second one.
     */
    @Column(name = "lobby_key", length = 64, unique = true)
    @JsonIgnore
    private String lobbyKey;

    /**
     * The ante for the current level, paid by the big blind for the whole table (the
     * big blind ante the TDA recommends). Zero at cash tables and in early levels.
     */
    @Column(columnDefinition = "integer not null default 0")
    private int ante;

    @OneToMany(mappedBy = "game", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    private List<SidePot> sidePots = new ArrayList<>();

    private int lastRaiseAmount;

    private int minRaiseAmount;

    // Showdown order tracking - who was the last aggressor (bet/raise)
    private UUID lastAggressorId;

    // Dead button tracking - the seat position where button should be (even if player eliminated)
    private int buttonSeatPosition;

    // Track if we're in a dead button situation
    private boolean deadButton;

    // Track missed blinds for returning players (seat position -> missed blind amount)
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "game_missed_blinds", joinColumns = @JoinColumn(name = "game_id"))
    @MapKeyColumn(name = "seat_position")
    @Column(name = "missed_amount")
    private Map<Integer, Integer> missedBlinds = new HashMap<>();

    public Game() {
        this.smallBlind = 10;
        this.bigBlind = 20;
        this.phase = GamePhase.PRE_FLOP;
        this.dealerPosition = 0;
        this.buttonSeatPosition = 0;
        this.deadButton = false;
        this.isFinished = false;
        this.handNumber = 0;
        this.minRaiseAmount = bigBlind;
    }

    /** Whether this table has dealt a hand yet. */
    @JsonIgnore
    public boolean hasDealtAHand() {
        return handNumber > 0;
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public List<Player> getPlayers() {
        return players;
    }

    public void setPlayers(List<Player> players) {
        this.players = players;
    }

    public void addPlayer(Player player) {
        players.add(player);
        player.setGame(this);
    }

    /**
     * Adds a seat in its place round the table, with the turn and the button left on the
     * players they are on.
     *
     * <p>Both are kept as positions in the list, and the list is read back from the
     * database in seat order. A seat added at the end of it moved up the next time it was
     * read, so somebody sitting down mid-hand in a lower seat than the player to act was
     * handed the turn -- in a hand they were not in. Nobody could act, and the table froze.
     */
    public void seatPlayer(Player player) {
        Player toAct = getCurrentPlayer();
        Player dealer = getDealer();
        addPlayer(player);
        players.sort(java.util.Comparator.comparingInt(Player::getSeatPosition));
        if (toAct != null) {
            currentPlayerIndex = players.indexOf(toAct);
        }
        if (dealer != null) {
            dealerPosition = players.indexOf(dealer);
        }
    }

    /** Takes a seat away, with the button left on the player it is on. Between hands only. */
    public void unseatPlayer(Player player) {
        Player dealer = getDealer();
        players.remove(player);
        player.setGame(null);
        dealerPosition = dealer != null && dealer != player
                ? players.indexOf(dealer)
                : Math.max(0, Math.min(dealerPosition, players.size() - 1));
    }

    private Player getDealer() {
        return dealerPosition >= 0 && dealerPosition < players.size() ? players.get(dealerPosition) : null;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public int getMaxSeats() {
        return maxSeats;
    }

    public void setMaxSeats(int maxSeats) {
        this.maxSeats = maxSeats;
    }

    public TableStatus getTableStatus() {
        return tableStatus;
    }

    public void setTableStatus(TableStatus tableStatus) {
        this.tableStatus = tableStatus;
    }

    /** Seats still free at this table. */
    @JsonProperty("openSeats")
    public int getOpenSeats() {
        return Math.max(0, maxSeats - players.size());
    }

    /** True when someone may still sit down here. */
    @JsonProperty("joinable")
    public boolean isJoinable() {
        return tableStatus != TableStatus.CLOSED && getOpenSeats() > 0;
    }

    /**
     * Lowest seat index not already taken, or empty when the table is full.
     * Seats are not necessarily contiguous once players leave, so this scans for a gap
     * rather than using the player count.
     */
    public Optional<Integer> findFreeSeat() {
        Set<Integer> taken = players.stream()
                .map(Player::getSeatPosition)
                .collect(Collectors.toSet());
        for (int seat = 0; seat < maxSeats; seat++) {
            if (!taken.contains(seat)) {
                return Optional.of(seat);
            }
        }
        return Optional.empty();
    }

    public List<Card> getCommunityCards() {
        return communityCards;
    }

    public void setCommunityCards(List<Card> communityCards) {
        this.communityCards = communityCards;
    }

    public void addCommunityCard(Card card) {
        this.communityCards.add(card);
    }

    public int getCurrentPot() {
        return currentPot;
    }

    public void setCurrentPot(int currentPot) {
        this.currentPot = currentPot;
    }

    public GamePhase getPhase() {
        return phase;
    }

    public void setPhase(GamePhase phase) {
        this.phase = phase;
    }

    public int getCurrentPlayerIndex() {
        return currentPlayerIndex;
    }

    public void setCurrentPlayerIndex(int currentPlayerIndex) {
        this.currentPlayerIndex = currentPlayerIndex;
    }

    public int getTurnSeconds() {
        return turnSeconds;
    }

    public void setTurnSeconds(int turnSeconds) {
        this.turnSeconds = turnSeconds;
    }

    public Instant getTurnEndsAt() {
        return turnEndsAt;
    }

    public void setTurnEndsAt(Instant turnEndsAt) {
        this.turnEndsAt = turnEndsAt;
    }

    public int getCurrentBet() {
        return currentBet;
    }

    public void setCurrentBet(int currentBet) {
        this.currentBet = currentBet;
    }

    public int getSmallBlind() {
        return smallBlind;
    }

    public void setSmallBlind(int smallBlind) {
        this.smallBlind = smallBlind;
    }

    public int getBigBlind() {
        return bigBlind;
    }

    public void setBigBlind(int bigBlind) {
        this.bigBlind = bigBlind;
    }

    public List<Card> getDeck() {
        return deck;
    }

    public void setDeck(List<Card> deck) {
        this.deck = deck;
    }

    public int getDealerPosition() {
        return dealerPosition;
    }

    public void setDealerPosition(int dealerPosition) {
        this.dealerPosition = dealerPosition;
    }

    public String getWinnerName() {
        return winnerName;
    }

    public void setWinnerName(String winnerName) {
        this.winnerName = winnerName;
    }

    public String getWinningHandDescription() {
        return winningHandDescription;
    }

    public void setWinningHandDescription(String winningHandDescription) {
        this.winningHandDescription = winningHandDescription;
    }

    public int getWinningAmount() {
        return winningAmount;
    }

    public void setWinningAmount(int winningAmount) {
        this.winningAmount = winningAmount;
    }

    public List<UUID> getWinnerIds() {
        return winnerIds;
    }

    public void setWinnerIds(List<UUID> winnerIds) {
        this.winnerIds = winnerIds;
    }

    @JsonProperty("isFinished")
    public boolean isFinished() {
        return isFinished;
    }

    public void setFinished(boolean finished) {
        isFinished = finished;
    }

    public int getHandNumber() {
        return handNumber;
    }

    public void setHandNumber(int handNumber) {
        this.handNumber = handNumber;
    }

    public List<SidePot> getSidePots() {
        return sidePots;
    }

    public void setSidePots(List<SidePot> sidePots) {
        this.sidePots = sidePots;
    }

    public void addSidePot(SidePot sidePot) {
        this.sidePots.add(sidePot);
    }

    public int getLastRaiseAmount() {
        return lastRaiseAmount;
    }

    public void setLastRaiseAmount(int lastRaiseAmount) {
        this.lastRaiseAmount = lastRaiseAmount;
    }

    public int getMinRaiseAmount() {
        return minRaiseAmount;
    }

    public void setMinRaiseAmount(int minRaiseAmount) {
        this.minRaiseAmount = minRaiseAmount;
    }

    public boolean isCardsExposed() {
        return cardsExposed;
    }

    public void setCardsExposed(boolean cardsExposed) {
        this.cardsExposed = cardsExposed;
    }

    public Instant getRunoutNextAt() {
        return runoutNextAt;
    }

    public void setRunoutNextAt(Instant runoutNextAt) {
        this.runoutNextAt = runoutNextAt;
    }

    /**
     * The board cards that would have come had a hand that ended early been played out:
     * the "rabbit hunt". Empty unless the hand is over, was won without a showdown, and
     * stopped short of the river.
     *
     * <p>Read off the undealt deck with the same burn-and-turn the real deal uses, so they
     * are exactly the cards that would have appeared. The deck is reshuffled for the next
     * hand, so showing them gives nothing away.
     */
    @JsonIgnore
    public List<Card> getRabbitCards() {
        int missing = 5 - communityCards.size();
        boolean wonUncontested = getPlayersStillInHand().size() == 1;
        if (!isFinished || !wonUncontested || missing <= 0 || deck == null) {
            return List.of();
        }

        List<Card> rabbit = new ArrayList<>();
        int next = 0;
        int dealt = communityCards.size();
        while (dealt < 5) {
            int street = dealt == 0 ? 3 : 1;
            next++; // burn
            for (int i = 0; i < street; i++) {
                if (next >= deck.size()) {
                    return rabbit;
                }
                rabbit.add(deck.get(next++));
            }
            dealt += street;
        }
        return rabbit;
    }

    public Player getCurrentPlayer() {
        if (players.isEmpty() || currentPlayerIndex < 0 || currentPlayerIndex >= players.size()) {
            return null;
        }
        return players.get(currentPlayerIndex);
    }

    public List<Player> getActivePlayers() {
        return players.stream()
                .filter(p -> !p.isFolded() && p.getChips() >= 0)
                .collect(Collectors.toCollection(ArrayList::new));

    }

    public List<Player> getPlayersStillInHand() {
        return players.stream()
                .filter(p -> !p.isFolded())
                .collect(Collectors.toCollection(ArrayList::new));
    }

    public int getTotalPot() {
        int total = currentPot;
        for (SidePot sidePot : sidePots) {
            total += sidePot.getAmount();
        }
        return total;
    }

    /**
     * Takes a finished hand off the table without dealing another.
     *
     * <p>The board and the result are left up after a hand so it can be read, and normally
     * the next deal clears them. A table that cannot deal -- one player left -- would
     * otherwise keep showing that old board to anyone who opens it, indefinitely.
     */
    public void clearFinishedHand() {
        this.communityCards.clear();
        // Back to the phase a new table starts in: clients read SHOWDOWN as a finished
        // hand and keep drawing the board for it.
        this.phase = GamePhase.PRE_FLOP;
        this.currentPot = 0;
        this.currentBet = 0;
        this.winnerName = null;
        this.winningHandDescription = null;
        this.winningAmount = 0;
        this.winnerIds.clear();
        this.isFinished = false;
        this.sidePots.clear();
        this.cardsExposed = false;
        this.runoutNextAt = null;

        for (Player player : players) {
            player.clearHand();
            player.setFolded(false);
            player.setBetAmount(0);
            player.setHasActed(false);
            player.setAllIn(false);
            player.setTotalBetInRound(0);
        }
    }

    /** Whether a finished hand is still on the table: its board, result or showdown phase. */
    @JsonIgnore
    public boolean hasLeftoverHand() {
        return isFinished || phase == GamePhase.SHOWDOWN || phase == GamePhase.FINISHED;
    }

    public void resetForNewHand() {
        this.communityCards.clear();
        this.currentPot = 0;
        this.currentBet = 0;
        this.phase = GamePhase.PRE_FLOP;
        this.winnerName = null;
        this.winningHandDescription = null;
        this.winningAmount = 0;
        this.winnerIds.clear();
        this.isFinished = false;
        this.sidePots.clear();
        this.lastRaiseAmount = bigBlind;
        this.minRaiseAmount = bigBlind;
        this.lastAggressorId = null;
        this.turnEndsAt = null;
        this.cardsExposed = false;
        this.runoutNextAt = null;
        this.handNumber++;

        // Advance button position with dead button logic
        advanceButtonPosition();

        for (Player player : players) {
            player.clearHand();
            player.setFolded(false);
            // Anyone who sat down mid-hand is dealt in from this hand onwards.
            player.setSittingOut(false);
            player.setBetAmount(0);
            player.setHasActed(false);
            player.setAllIn(false);
            player.setTotalBetInRound(0);
        }
    }

    /**
     * Moves the button to the next seat, clockwise, held by a player with chips.
     *
     * <p>{@link #buttonSeatPosition} is the seat the button is on; {@link #dealerPosition}
     * is that player's index in the seat list. The button used to step one seat
     * <em>number</em> at a time and fall back to the next player when the seat was empty --
     * which, at any table with a gap in it, handed the same player the button two hands in
     * a row and stopped the blinds going round. Moving it player to player means each
     * hand's big blind is the next player along, which is what both the blinds and
     * tournament balancing (who is big blind next) rely on.
     */
    private void advanceButtonPosition() {
        List<Player> live = players.stream()
                .filter(Player::isDealable)
                .sorted(java.util.Comparator.comparingInt(Player::getSeatPosition))
                .toList();
        if (live.isEmpty()) {
            return;
        }

        Player next = live.stream()
                .filter(p -> p.getSeatPosition() > buttonSeatPosition)
                .findFirst()
                .orElse(live.get(0));

        buttonSeatPosition = next.getSeatPosition();
        dealerPosition = players.indexOf(next);
        deadButton = false;
    }

    /**
     * Records where the button is for the very first hand at a table, which is dealt
     * without moving it: on whoever sits first in the seat list.
     */
    public void placeFirstButton() {
        if (dealerPosition >= 0 && dealerPosition < players.size()) {
            buttonSeatPosition = players.get(dealerPosition).getSeatPosition();
        }
    }

    // Getters and setters for new poker rule fields

    public UUID getLastAggressorId() {
        return lastAggressorId;
    }

    public void setLastAggressorId(UUID lastAggressorId) {
        this.lastAggressorId = lastAggressorId;
    }

    public int getButtonSeatPosition() {
        return buttonSeatPosition;
    }

    public void setButtonSeatPosition(int buttonSeatPosition) {
        this.buttonSeatPosition = buttonSeatPosition;
    }

    public boolean isDeadButton() {
        return deadButton;
    }

    public void setDeadButton(boolean deadButton) {
        this.deadButton = deadButton;
    }

    public Map<Integer, Integer> getMissedBlinds() {
        return missedBlinds;
    }

    public void setMissedBlinds(Map<Integer, Integer> missedBlinds) {
        this.missedBlinds = missedBlinds;
    }

    public void addMissedBlind(int seatPosition, int amount) {
        this.missedBlinds.merge(seatPosition, amount, Integer::sum);
    }

    public int getMissedBlindAmount(int seatPosition) {
        return this.missedBlinds.getOrDefault(seatPosition, 0);
    }

    public void clearMissedBlind(int seatPosition) {
        this.missedBlinds.remove(seatPosition);
    }

    /**
     * Get the player who was the last aggressor (bet/raise) for showdown order.
     */
    public Player getLastAggressor() {
        if (lastAggressorId == null) {
            return null;
        }
        return players.stream()
                .filter(p -> p.getId().equals(lastAggressorId))
                .findFirst()
                .orElse(null);
    }

    public UUID getTournamentId() {
        return tournamentId;
    }

    public void setTournamentId(UUID tournamentId) {
        this.tournamentId = tournamentId;
    }

    /** Whether this table is being dealt as part of a tournament. */
    @JsonIgnore
    public boolean isTournamentTable() {
        return tournamentId != null;
    }

    public String getLobbyKey() {
        return lobbyKey;
    }

    public void setLobbyKey(String lobbyKey) {
        this.lobbyKey = lobbyKey;
    }

    /** One of the room's own tables, listed in the lobby. */
    @JsonIgnore
    public boolean isLobbyTable() {
        return lobbyKey != null;
    }

    public int getAnte() {
        return ante;
    }

    public void setAnte(int ante) {
        this.ante = ante;
    }

    public Long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /**
     * Marks the table row itself as changed when only its seats did.
     *
     * <p>Seats are rows of their own, so taking or reclaiming one leaves this row -- and
     * its optimistic-lock version -- untouched, and two players could each be given the
     * same seat at the same moment. Writing this row as well puts every seating change
     * through the version check: the second of two simultaneous ones is refused.
     */
    public void markSeatingChanged() {
        this.updatedAt = Instant.now();
    }
}
