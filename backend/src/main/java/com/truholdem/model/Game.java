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
import jakarta.persistence.Transient;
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
    public static final int DEFAULT_TURN_SECONDS = 40;

    /** Seconds a seat has to decide whether to straddle. */
    public static final int STRADDLE_SECONDS = 5;

    /** Seconds the players all in have to choose to run the board once or twice. */
    public static final int RUN_IT_SECONDS = 10;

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
     * The seat on the clock is being offered a straddle rather than a betting decision: a
     * blind raise to {@link #straddleAmount() twice the bet}, made before the hand's first
     * action. Straddles are blind, so while one is being decided nobody is shown their own
     * hole cards. Cleared once the straddles are settled, and with the hand.
     */
    @Column(name = "straddle_open", columnDefinition = "boolean not null default false")
    private boolean straddleOpen;

    /**
     * Cash tables: until when the players left in an all-in hand may choose to run the board
     * once or twice, or null when nobody is being asked. Nobody's cards are turned over and
     * nothing is dealt while it is set. See {@code PokerGameService} (Run it twice).
     */
    @Column(name = "run_it_deadline")
    private Instant runItDeadline;

    /** How many times this hand's board is run: 1, or 2 when every player all in agreed. */
    @Column(name = "run_count", columnDefinition = "integer not null default 1")
    private int runCount = 1;

    /**
     * Run twice: how many board cards were out before the runs began. Those are shared by both
     * boards; each run deals its own cards after them.
     */
    @Column(name = "run_it_shared_cards", columnDefinition = "integer not null default 0")
    private int runItSharedCards;

    /**
     * Run twice: the second board -- the shared cards, then the second run's own, dealt after
     * the first run's from the same deck. Empty when the board is run once.
     */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "game_second_board_cards", joinColumns = @JoinColumn(name = "game_id"))
    @OrderColumn
    private List<Card> secondBoard = new ArrayList<>();

    /**
     * How the last hand's pots were paid: a row per seat eligible for each pot, with what it
     * took. Written once, by the settlement, and cleared with the hand.
     */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "game_pot_shares", joinColumns = @JoinColumn(name = "game_id"))
    @OrderColumn(name = "share_order")
    private List<PotShare> potShares = new ArrayList<>();

    /**
     * Counts the decisions put to the table: it moves on whenever the turn changes hands, a
     * straddle is offered, a runout starts or a hand is settled. A client sends back the number
     * it saw with each action, so an action chosen against a table that has since moved on --
     * delayed in transit, replayed, or racing the turn clock -- is refused instead of applied
     * to a decision it was never meant for.
     */
    @Column(name = "action_sequence", columnDefinition = "integer not null default 0")
    private int actionSequence;

    /**
     * The account that made this table through the API, or null for the lobby's own tables,
     * tournament tables, and tables made before owners were recorded. Only it, or an admin,
     * may remove the table.
     */
    @Column(name = "created_by_user_id")
    private UUID createdByUserId;

    /** The seat that posted the last hand's small blind, or -1. Marks who it passed. */
    @Column(name = "last_small_blind_seat", columnDefinition = "integer not null default -1")
    private int lastSmallBlindSeat = -1;

    /** The seat that posted the last hand's big blind, or -1. Marks who it passed. */
    @Column(name = "last_big_blind_seat", columnDefinition = "integer not null default -1")
    private int lastBigBlindSeat = -1;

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
     * When the last hand at this table was settled. A tournament orders players busted at
     * different tables by it, and deals the next hand a set time after it.
     */
    @Column(name = "hand_ended_at")
    private Instant handEndedAt;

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
     * Whether the table plays for money ({@link TableMoneyMode}). Changes only while nobody is
     * seated; tournament tables are always {@link TableMoneyMode#PLAY}.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "money_mode", length = 8, columnDefinition = "varchar(8) not null default 'PLAY'")
    private TableMoneyMode moneyMode = TableMoneyMode.PLAY;

    /**
     * The mode the table changes to as soon as its last player has gone: set when the
     * platform's real-money setting changed while people were playing. Until then the table
     * takes no new players.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "pending_money_mode", length = 8)
    private TableMoneyMode pendingMoneyMode;

    @Enumerated(EnumType.STRING)
    @Column(name = "game_type", length = 16, columnDefinition = "varchar(16) not null default 'NLHE'")
    private GameType gameType = GameType.NLHE;

    /** The smallest buy-in, and refill, in big blinds. */
    @Column(name = "min_buy_in_bb", columnDefinition = "integer not null default 40")
    private int minBuyInBb = 40;

    /** The largest buy-in, and the most a stack may be topped up to, in big blinds. */
    @Column(name = "max_buy_in_bb", columnDefinition = "integer not null default 100")
    private int maxBuyInBb = 100;

    /** False when administrators have closed the table to new players; those seated play on. */
    @Column(name = "accepting_players", columnDefinition = "boolean not null default true")
    private boolean acceptingPlayers = true;

    /** False when administrators have taken the table out of service: not listed, no new players. */
    @Column(name = "active", columnDefinition = "boolean not null default true")
    private boolean active = true;

    /**
     * The rake rule in force when the hand being played was dealt: the hand is raked by it, however
     * the rule changes before the hand ends. Null at a table that takes no rake.
     */
    @Column(name = "rake_rule_id")
    @JsonIgnore
    private UUID rakeRuleId;

    /** When the hand being played (or the last one) was dealt: how long it has been running. */
    @Column(name = "hand_started_at")
    private Instant handStartedAt;

    public Instant getHandStartedAt() {
        return handStartedAt;
    }

    public void setHandStartedAt(Instant handStartedAt) {
        this.handStartedAt = handStartedAt;
    }

    public UUID getRakeRuleId() {
        return rakeRuleId;
    }

    public void setRakeRuleId(UUID rakeRuleId) {
        this.rakeRuleId = rakeRuleId;
    }

    /**
     * The ante for the current level, paid by the big blind for the whole table (the
     * big blind ante the TDA recommends). Zero at cash tables and in early levels.
     */
    @Column(columnDefinition = "integer not null default 0")
    private int ante;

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

    /** True when someone may still sit down here: a free seat, and a table taking new players. */
    @JsonProperty("joinable")
    public boolean isJoinable() {
        return tableStatus != TableStatus.CLOSED && getOpenSeats() > 0 && isTakingNewPlayers();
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

    public List<PotShare> getPotShares() {
        return potShares;
    }

    public int getActionSequence() {
        return actionSequence;
    }

    public void setActionSequence(int actionSequence) {
        this.actionSequence = actionSequence;
    }

    public UUID getCreatedByUserId() {
        return createdByUserId;
    }

    public void setCreatedByUserId(UUID createdByUserId) {
        this.createdByUserId = createdByUserId;
    }

    /**
     * Contradictions in the table's state, which should never exist: checked after every
     * action (logged as errors if found) and asserted empty by the tests after every step.
     */
    @JsonIgnore
    public List<String> stateViolations() {
        List<String> violations = new ArrayList<>();
        if (currentPot < 0) {
            violations.add("negative pot");
        }
        boolean live = isHandInProgress();
        int inPot = players.stream().mapToInt(Player::getInPot).sum();
        if (live && currentPot != inPot) {
            violations.add("the pot holds " + currentPot + " but the seats put in " + inPot);
        }
        if (!live && currentPot != 0) {
            violations.add(currentPot + " chips are in the pot between hands");
        }
        for (Player p : players) {
            String who = p.getName();
            if (p.getChips() < 0) {
                violations.add(who + " has a negative stack");
            }
            if (p.getBetAmount() < 0 || p.getTotalBetInRound() < 0) {
                violations.add(who + " has a negative bet");
            }
            if (p.getBetAmount() > p.getTotalBetInRound()) {
                violations.add(who + " has more in front of them this round than in the whole hand");
            }
            if (!live) {
                continue;
            }
            if (p.isSittingOut() && !p.isFolded()) {
                violations.add(who + " is sitting out but in the hand");
            }
            if (p.isAllIn() && p.getChips() > 0) {
                violations.add(who + " is all in with chips behind");
            }
            if (!p.isFolded() && p.getHand().isEmpty()) {
                violations.add(who + " is in the hand without cards");
            }
            if (!p.isFolded() && p.isWaitingForBigBlind()) {
                violations.add(who + " is in the hand while waiting for the big blind");
            }
        }
        if (live && runoutNextAt == null && runItDeadline == null) {
            Player current = getCurrentPlayer();
            if (current == null || !current.canAct()) {
                violations.add("nobody able to act is on the clock");
            }
        }
        return violations;
    }

    /** Whether a hand is being played here: dealt, and not yet settled. */
    @JsonIgnore
    public boolean isHandInProgress() {
        return tableStatus == TableStatus.RUNNING && !isFinished;
    }

    public int getLastSmallBlindSeat() {
        return lastSmallBlindSeat;
    }

    public void setLastSmallBlindSeat(int lastSmallBlindSeat) {
        this.lastSmallBlindSeat = lastSmallBlindSeat;
    }

    /**
     * Rake taken from this table's hands since it was loaded: chips that left the table for the
     * house. Not stored -- each hand's rake is in its settlement record -- it is how a check on one
     * change to the table allows for the rake that change took, and nothing else.
     */
    @Transient
    @JsonIgnore
    private long rakeTaken;

    public long getRakeTaken() {
        return rakeTaken;
    }

    /** Records rake a settlement has just taken from this table. */
    public void addRakeTaken(int rake) {
        if (rake < 0) {
            throw new IllegalArgumentException("Rake cannot be negative: " + rake);
        }
        this.rakeTaken += rake;
    }

    public int getLastBigBlindSeat() {
        return lastBigBlindSeat;
    }

    public void setLastBigBlindSeat(int lastBigBlindSeat) {
        this.lastBigBlindSeat = lastBigBlindSeat;
    }

    /** Marks that the decision in front of the table has changed: an older action is stale. */
    public void nextActionSequence() {
        this.actionSequence++;
    }

    /**
     * Whether this seat may bet or raise now, as opposed to only call or fold.
     *
     * <p>It must be able to act and have chips beyond what it would take to call. And either it
     * has not acted yet in this betting round -- a blind or a straddle is not an action, which is
     * what gives the big blind its option -- or the bet has gone up by at least a full raise
     * since it did. An all-in for less than a full raise does not re-open the betting to a seat
     * that has already acted; several of them adding up to a full raise do (TDA "re-opening the
     * bet"). A full raise here is the last full raise made in this round, at least the big blind.
     */
    public boolean mayRaise(Player player) {
        if (player == null || !player.canAct()) {
            return false;
        }
        int toCall = Math.max(0, currentBet - player.getBetAmount());
        if (player.getChips() <= toCall) {
            return false;
        }
        int acted = player.getActedBetLevel();
        return acted < 0 || currentBet - acted >= minRaiseAmount;
    }

    /** The smallest total a raise (or, on a new street, a bet) can be made to. */
    public int minRaiseTo() {
        return currentBet + Math.max(minRaiseAmount, currentBet == 0 ? bigBlind : 0);
    }

    public void setPotShares(List<PotShare> potShares) {
        this.potShares = potShares;
    }

    public boolean isStraddleOpen() {
        return straddleOpen;
    }

    public Instant getRunItDeadline() {
        return runItDeadline;
    }

    public void setRunItDeadline(Instant runItDeadline) {
        this.runItDeadline = runItDeadline;
    }

    /** The players all in are choosing to run the board once or twice. */
    @JsonIgnore
    public boolean isRunItDecisionOpen() {
        return runItDeadline != null;
    }

    /**
     * The choice to run the board once or twice is made, with no need to wait for the time to
     * be up: somebody has said once, or left -- the board runs twice only if all say twice, so
     * nothing anybody else says can change that -- or every player still in has answered.
     */
    @JsonIgnore
    public boolean isRunItDecided() {
        List<Player> asked = getPlayersStillInHand();
        return asked.stream().anyMatch(p -> p.getRunItChoice() != null && p.getRunItChoice().rulesOutTwice())
                || asked.stream().allMatch(p -> p.getRunItChoice() != null);
    }

    public int getRunCount() {
        return runCount;
    }

    public void setRunCount(int runCount) {
        if (runCount < 1 || runCount > 2) {
            throw new IllegalArgumentException("A board is run once or twice, not " + runCount + " times");
        }
        this.runCount = runCount;
    }

    public int getRunItSharedCards() {
        return runItSharedCards;
    }

    public void setRunItSharedCards(int runItSharedCards) {
        this.runItSharedCards = runItSharedCards;
    }

    public List<Card> getSecondBoard() {
        return secondBoard;
    }

    public void setSecondBoard(List<Card> secondBoard) {
        this.secondBoard = secondBoard;
    }

    public void setStraddleOpen(boolean straddleOpen) {
        this.straddleOpen = straddleOpen;
    }

    /**
     * What a straddle comes to now, as the straddler's whole bet: twice the bet before it,
     * so the first is two big blinds and each one after it doubles the last.
     */
    public int straddleAmount() {
        return currentBet * 2;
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

    /**
     * Takes a finished hand off the table without dealing another.
     *
     * <p>The board and the result are left up after a hand so it can be read, and normally
     * the next deal clears them. A table that cannot deal -- one player left -- would
     * otherwise keep showing that old board to anyone who opens it, indefinitely.
     */
    public void clearFinishedHand() {
        requireEmptyPot("clear the finished hand");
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
        this.cardsExposed = false;
        this.runoutNextAt = null;
        this.straddleOpen = false;
        clearRunIt();
        this.potShares.clear();

        for (Player player : players) {
            player.clearHand();
            player.setFolded(false);
            player.clearHandMoney();
            player.setRunItChoice(null);
            player.setHasActed(false);
            player.setActedBetLevel(-1);
            player.setAllIn(false);
        }
    }

    /** Whether a finished hand is still on the table: its board, result or showdown phase. */
    @JsonIgnore
    public boolean hasLeftoverHand() {
        return isFinished || phase == GamePhase.SHOWDOWN || phase == GamePhase.FINISHED;
    }

    public void resetForNewHand() {
        requireEmptyPot("deal a new hand");
        this.communityCards.clear();
        this.currentBet = 0;
        this.phase = GamePhase.PRE_FLOP;
        this.winnerName = null;
        this.winningHandDescription = null;
        this.winningAmount = 0;
        this.winnerIds.clear();
        this.isFinished = false;
        this.lastRaiseAmount = bigBlind;
        this.minRaiseAmount = bigBlind;
        this.lastAggressorId = null;
        this.turnEndsAt = null;
        this.cardsExposed = false;
        this.runoutNextAt = null;
        this.straddleOpen = false;
        clearRunIt();
        this.potShares.clear();
        this.handNumber++;

        // The button and blinds are placed by the deal itself (PokerGameService.planPositions),
        // which knows who is waiting for the big blind and who is posting.

        for (Player player : players) {
            player.clearHand();
            player.setFolded(false);
            // Anyone who sat down mid-hand is dealt in from this hand onwards.
            player.setSittingOut(false);
            player.clearHandMoney();
            player.setRunItChoice(null);
            player.setHasActed(false);
            player.setActedBetLevel(-1);
            player.setAllIn(false);
        }
    }

    /** Back to running the board once, with nothing being decided and no second board. */
    private void clearRunIt() {
        this.runItDeadline = null;
        this.runCount = 1;
        this.runItSharedCards = 0;
        this.secondBoard.clear();
    }

    /**
     * A table only ever moves on from a hand whose pot has been paid out: every chip in it
     * given back or won. Starting again over chips still in the pot would wipe them out, so
     * it is refused -- the service checks first and raises an accounting alert; this is the
     * last line of defence behind it.
     */
    private void requireEmptyPot(String doing) {
        if (currentPot != 0) {
            throw new IllegalStateException("Cannot " + doing + " at table " + id + ": " + currentPot
                    + " chips are still in the pot");
        }
    }

    /**
     * The seats that won a contested pot of the hand just settled: a pot at least two seats
     * could win, so cards decided it. These are the hands a showdown turns face up. A seat that
     * only took a pot nobody else could win -- an uncontested side pot -- showed nothing to
     * win it, and is not among them.
     */
    @JsonIgnore
    public Set<UUID> getShowdownWinnerIds() {
        Map<Integer, List<PotShare>> byPot = potShares.stream()
                .collect(Collectors.groupingBy(PotShare::getPotIndex));
        return byPot.values().stream()
                .filter(shares -> shares.size() >= 2)
                .flatMap(List::stream)
                .filter(share -> share.getWon() > 0)
                .map(PotShare::getPlayerId)
                .collect(Collectors.toSet());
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

    public Instant getHandEndedAt() {
        return handEndedAt;
    }

    public void setHandEndedAt(Instant handEndedAt) {
        this.handEndedAt = handEndedAt;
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

    public TableMoneyMode getMoneyMode() {
        return moneyMode == null ? TableMoneyMode.PLAY : moneyMode;
    }

    public void setMoneyMode(TableMoneyMode moneyMode) {
        this.moneyMode = moneyMode;
    }

    /** Whether every chip here is money from a wallet. Never a tournament table. */
    @JsonIgnore
    public boolean isRealMoney() {
        return !isTournamentTable() && getMoneyMode() == TableMoneyMode.REAL;
    }

    public TableMoneyMode getPendingMoneyMode() {
        return pendingMoneyMode;
    }

    public void setPendingMoneyMode(TableMoneyMode pendingMoneyMode) {
        this.pendingMoneyMode = pendingMoneyMode;
    }

    public GameType getGameType() {
        return gameType == null ? GameType.NLHE : gameType;
    }

    public void setGameType(GameType gameType) {
        this.gameType = gameType;
    }

    public int getMinBuyInBb() {
        return minBuyInBb > 0 ? minBuyInBb : 40;
    }

    public void setMinBuyInBb(int minBuyInBb) {
        this.minBuyInBb = minBuyInBb;
    }

    public int getMaxBuyInBb() {
        return maxBuyInBb > 0 ? maxBuyInBb : 100;
    }

    public void setMaxBuyInBb(int maxBuyInBb) {
        this.maxBuyInBb = maxBuyInBb;
    }

    /** The smallest buy-in, in chips. */
    @JsonIgnore
    public int getMinBuyIn() {
        return Math.multiplyExact(getBigBlind(), getMinBuyInBb());
    }

    /** The largest buy-in, and the most a stack may be topped up to, in chips. */
    @JsonIgnore
    public int getMaxBuyIn() {
        return Math.multiplyExact(getBigBlind(), getMaxBuyInBb());
    }

    public boolean isAcceptingPlayers() {
        return acceptingPlayers;
    }

    public void setAcceptingPlayers(boolean acceptingPlayers) {
        this.acceptingPlayers = acceptingPlayers;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    /**
     * Whether a new player may sit down here: in service, open to new players, not waiting to
     * change between free chips and money, and not closed.
     */
    @JsonIgnore
    public boolean isTakingNewPlayers() {
        return active && acceptingPlayers && pendingMoneyMode == null && tableStatus != TableStatus.CLOSED;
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
