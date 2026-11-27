package com.truholdem.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.Comparator;
import java.util.Objects;
import java.util.UUID;

/**
 * One entry in a tournament.
 *
 * <p>A player has one entry, or several in a re-entry tournament: each re-entry is a new row
 * with the next {@link #getEntryNumber() entry number}, its own stack and its own finishing
 * place. The database allows a player only one <em>active</em> entry at a time
 * ({@code active_entry} is 1 while the entry is in play and null after, and the pair
 * (player, active_entry) is unique), and one row per entry number.
 *
 * <p>When an entry goes out, how it went out is recorded -- when the hand ended, the stack it
 * started that hand with, the table and hand, and the hand-for-hand round if any. Its finishing
 * place and prize are assigned from those records once the field is final (see
 * {@link TournamentStandings}), never from the order tables happen to be processed in.
 */
@Entity
@Table(name = "tournament_registrations",
    indexes = {
        @Index(name = "idx_reg_tournament", columnList = "tournament_id"),
        @Index(name = "idx_reg_player", columnList = "playerId"),
        @Index(name = "idx_reg_status", columnList = "status"),
        @Index(name = "idx_reg_position", columnList = "finishPosition")
    },
    uniqueConstraints = {
        @UniqueConstraint(name = "uk_registration_entry", columnNames = { "tournament_id", "player_id", "entry_number" }),
        @UniqueConstraint(name = "uk_registration_active", columnNames = { "tournament_id", "player_id", "active_entry" })
    })
public class TournamentRegistration {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Version
    private Long version;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "tournament_id", nullable = false)
    private Tournament tournament;

    @Column(name = "player_id", nullable = false)
    private UUID playerId;

    @Column(nullable = false)
    private String playerName;

    /** 1 for a first entry, 2 for the first re-entry, and so on. */
    @Column(name = "entry_number", nullable = false, columnDefinition = "integer not null default 1")
    private int entryNumber = 1;

    /** 1 while this entry is in play, null once it is over: what the database keeps unique per player. */
    @Column(name = "active_entry")
    private Integer activeEntry = 1;

    @Column(nullable = false)
    private int currentChips;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RegistrationStatus status = RegistrationStatus.REGISTERED;

    private int rebuysUsed = 0;
    private int addOnsUsed = 0;

    private Integer finishPosition;
    private int prizeWon = 0;

    /** A disqualified entry's prize for its place, kept back rather than paid. */
    @Column(name = "prize_withheld", nullable = false, columnDefinition = "integer not null default 0")
    private int prizeWithheld;

    /** Chips taken out of play when the entry was disqualified. */
    @Column(name = "chips_removed", nullable = false, columnDefinition = "integer not null default 0")
    private int chipsRemoved;

    @Column(name = "disqualified_reason", length = 500)
    private String disqualifiedReason;

    @Column(nullable = false, updatable = false)
    private Instant registeredAt;

    private Instant startedPlayingAt;
    private Instant eliminatedAt;

    /** While awaiting a rebuy after busting: when the offer runs out. */
    @Column(name = "rebuy_deadline")
    private Instant rebuyDeadline;

    /**
     * Chips bought (rebuy or add-on) while the player's table was mid-hand. Chips can only
     * be added between hands, so they wait here and go on the table before the next deal.
     */
    @Column(name = "pending_chips", columnDefinition = "integer not null default 0")
    private int pendingChips;

    /** The stack this player started the last settled hand with. */
    @Column(name = "hand_start_chips", columnDefinition = "integer not null default 0")
    private int handStartChips;

    /** Seconds of time bank left: extra thinking time used automatically when a turn runs out. */
    @Column(name = "time_bank_seconds", nullable = false, columnDefinition = "integer not null default 0")
    private int timeBankSeconds;

    // -- how the entry went out --

    /** When the hand that busted the entry ended (or when it was disqualified). */
    @Column(name = "busted_at")
    private Instant bustedAt;

    /** The stack the entry started that hand with: the bigger stack finishes higher. */
    @Column(name = "bust_stack")
    private Integer bustStack;

    @Column(name = "bust_table_id")
    private UUID bustTableId;

    @Column(name = "bust_hand_number")
    private Integer bustHandNumber;

    /** The hand-for-hand round the entry went out on, or null outside hand-for-hand. */
    @Column(name = "bust_round")
    private Integer bustRound;

    protected TournamentRegistration() {
        this.registeredAt = Instant.now();
    }

    public TournamentRegistration(Tournament tournament, UUID playerId, String playerName) {
        this(tournament, playerId, playerName, 1);
    }

    public TournamentRegistration(Tournament tournament, UUID playerId, String playerName, int entryNumber) {
        this();
        this.tournament = Objects.requireNonNull(tournament, "Tournament cannot be null");
        this.playerId = Objects.requireNonNull(playerId, "Player ID cannot be null");
        this.playerName = Objects.requireNonNull(playerName, "Player name cannot be null");
        this.entryNumber = entryNumber;
        this.currentChips = tournament.getStartingChips();
        this.timeBankSeconds = tournament.getTimeBankSeconds();
    }

    // ================================================================ chips ==

    public void updateChips(int newChips) {
        if (status.isTerminal()) {
            throw new IllegalStateException("Cannot update chips for an entry that is out");
        }
        this.currentChips = Math.max(0, newChips);
    }

    /**
     * Buys a rebuy: a fresh starting stack for the rebuy price.
     *
     * <p>A player waiting at the rail after busting is back in at once. A player still
     * seated gets the chips before their table's next hand -- chips cannot be added in the
     * middle of one.
     */
    public void rebuy(int chips) {
        if (!canRebuy()) {
            throw new IllegalStateException("Player cannot rebuy");
        }
        this.rebuysUsed++;
        if (status == RegistrationStatus.AWAITING_REBUY) {
            this.currentChips = chips;
            this.status = RegistrationStatus.PLAYING;
            this.rebuyDeadline = null;
            clearBust();
        } else {
            this.pendingChips += chips;
        }
    }

    /** Buys the add-on. The chips go on the table before the player's next hand. */
    public void addOn(int chips) {
        if (!canAddOn()) {
            throw new IllegalStateException("Add-on is not available");
        }
        this.pendingChips += chips;
        this.addOnsUsed++;
    }

    /**
     * Whether a rebuy is on offer: a rebuy tournament, inside the rebuy period, rebuys
     * left, and a stack no bigger than the starting stack.
     */
    public boolean canRebuy() {
        if (status.isTerminal() || status == RegistrationStatus.REGISTERED) {
            return false;
        }
        if (!tournament.isRebuyPeriodOpen()) {
            return false;
        }
        return rebuysUsed < tournament.getMaxRebuys()
               && currentChips + pendingChips <= tournament.getStartingChips();
    }

    /** Whether this player can still take the add-on, which is offered once, at one break. */
    public boolean canAddOn() {
        return tournament.isAddOnWindowOpen()
               && addOnsUsed == 0
               && (status == RegistrationStatus.PLAYING || status == RegistrationStatus.AWAITING_REBUY);
    }

    /** Holds a busted player out of the game while they decide whether to rebuy. */
    public void awaitRebuy(Instant deadline) {
        if (status.isTerminal()) {
            throw new IllegalStateException("Entry is already out");
        }
        this.status = RegistrationStatus.AWAITING_REBUY;
        this.currentChips = 0;
        this.rebuyDeadline = deadline;
    }

    /** Hands over the chips bought since the last hand, so they can go on the table. */
    public int takePendingChips() {
        int chips = pendingChips;
        pendingChips = 0;
        currentChips += chips;
        return chips;
    }

    public int getPendingChips() {
        return pendingChips;
    }

    public void setHandStartChips(int handStartChips) {
        this.handStartChips = handStartChips;
    }

    public int getHandStartChips() {
        return handStartChips;
    }

    public Instant getRebuyDeadline() {
        return rebuyDeadline;
    }

    /** Moves a running rebuy deadline later, as the tournament clock is moved for downtime. */
    public void shiftRebuyDeadline(java.time.Duration by) {
        if (rebuyDeadline != null) {
            rebuyDeadline = rebuyDeadline.plus(by);
        }
    }

    public boolean isAwaitingRebuy() {
        return status == RegistrationStatus.AWAITING_REBUY;
    }

    // ============================================================== lifecycle ==

    public void startPlaying() {
        if (status != RegistrationStatus.REGISTERED) {
            throw new IllegalStateException("Player not in REGISTERED status");
        }
        this.status = RegistrationStatus.PLAYING;
        this.startedPlayingAt = Instant.now();
    }

    /** Starts playing with a given stack -- at the start, or on late registration or re-entry. */
    public void startPlaying(int chips) {
        startPlaying();
        this.currentChips = chips;
    }

    /** Records how the entry went out: the hand's end, its starting stack, table, hand and round. */
    public void recordBust(Instant at, int startStack, UUID tableId, Integer handNumber, Integer round) {
        this.bustedAt = at;
        this.bustStack = startStack;
        this.bustTableId = tableId;
        this.bustHandNumber = handNumber;
        this.bustRound = round;
    }

    private void clearBust() {
        this.bustedAt = null;
        this.bustStack = null;
        this.bustTableId = null;
        this.bustHandNumber = null;
        this.bustRound = null;
    }

    /**
     * Out of the tournament. The finishing place and prize are assigned separately, once the
     * field is final.
     */
    public void eliminate() {
        if (status.isTerminal()) {
            throw new IllegalStateException("Entry is already out");
        }
        if (bustedAt == null) {
            bustedAt = Instant.now();
        }
        this.status = RegistrationStatus.ELIMINATED;
        this.currentChips = 0;
        this.pendingChips = 0;
        this.rebuyDeadline = null;
        this.activeEntry = null;
        this.eliminatedAt = Instant.now();
    }

    /**
     * Removed by an administrator: out now, every chip it held taken out of play, and any
     * prize for its place withheld.
     */
    public void disqualify(String reason, Instant at) {
        if (status.isTerminal()) {
            throw new IllegalStateException("Entry is already out");
        }
        this.chipsRemoved = currentChips + pendingChips;
        this.disqualifiedReason = reason;
        recordBust(at, chipsRemoved, null, null, null);
        this.status = RegistrationStatus.DISQUALIFIED;
        this.currentChips = 0;
        this.pendingChips = 0;
        this.rebuyDeadline = null;
        this.activeEntry = null;
        this.eliminatedAt = at;
    }

    /**
     * Gives an entry that is out its finishing place and prize. Assigned once, and never
     * changed: a later call leaves an entry that already has a place alone.
     *
     * @return whether the place was assigned now
     */
    public boolean place(int position, int prize) {
        if (finishPosition != null) {
            return false;
        }
        this.finishPosition = position;
        if (status == RegistrationStatus.DISQUALIFIED) {
            this.prizeWithheld = prize;
        } else {
            this.prizeWon += prize;
        }
        return true;
    }

    /** The winner: first place and its prize. */
    public void finish(int position, int prize) {
        if (status.isTerminal()) {
            throw new IllegalStateException("Entry is already out");
        }
        this.status = RegistrationStatus.FINISHED;
        this.finishPosition = position;
        this.prizeWon += prize;
        this.activeEntry = null;
        this.eliminatedAt = Instant.now();
    }

    // ================================================================ queries ==

    /** Standings order: players still in by chips, then everybody out by place (latest out first). */
    public static Comparator<TournamentRegistration> standingsOrder() {
        return Comparator
                .comparing((TournamentRegistration r) -> !r.isActive())
                .thenComparing(r -> r.isActive() ? -(long) (r.getCurrentChips() + r.getPendingChips()) : 0L)
                .thenComparing(r -> r.getFinishPosition() == null ? Integer.MAX_VALUE : r.getFinishPosition())
                .thenComparing(r -> r.getBustedAt() == null ? Instant.MAX : r.getBustedAt(), Comparator.reverseOrder());
    }

    public boolean canPlay() {
        return status == RegistrationStatus.PLAYING && currentChips > 0;
    }

    /** Still in the tournament: not out, not the winner. */
    public boolean isActive() {
        return !status.isTerminal();
    }

    public boolean isEliminated() {
        return status == RegistrationStatus.ELIMINATED;
    }

    public boolean isOut() {
        return status.isOut();
    }

    public double getMRatio(int smallBlind, int bigBlind, int ante, int playersAtTable) {
        int totalBlinds = smallBlind + bigBlind + ante;
        return totalBlinds > 0 ? (double) currentChips / totalBlinds : 0;
    }

    public UUID getId() { return id; }
    public Tournament getTournament() { return tournament; }
    public UUID getPlayerId() { return playerId; }
    public String getPlayerName() { return playerName; }
    public int getEntryNumber() { return entryNumber; }
    public int getCurrentChips() { return currentChips; }
    public int getChips() { return currentChips; }
    public RegistrationStatus getStatus() { return status; }
    public int getRebuysUsed() { return rebuysUsed; }
    public int getAddOnsUsed() { return addOnsUsed; }
    public Integer getFinishPosition() { return finishPosition; }
    public int getPrizeWon() { return prizeWon; }
    public int getPrizeWithheld() { return prizeWithheld; }
    public int getChipsRemoved() { return chipsRemoved; }
    public String getDisqualifiedReason() { return disqualifiedReason; }
    public Instant getRegisteredAt() { return registeredAt; }
    public Instant getStartedPlayingAt() { return startedPlayingAt; }
    public Instant getEliminatedAt() { return eliminatedAt; }
    public Instant getBustedAt() { return bustedAt; }
    public Integer getBustStack() { return bustStack; }
    public UUID getBustTableId() { return bustTableId; }
    public Integer getBustHandNumber() { return bustHandNumber; }
    public Integer getBustRound() { return bustRound; }
    public int getTimeBankSeconds() { return timeBankSeconds; }
    public Long getVersion() { return version; }

    public void setTimeBankSeconds(int timeBankSeconds) {
        this.timeBankSeconds = Math.max(0, timeBankSeconds);
    }

    protected void setTournament(Tournament tournament) {
        this.tournament = tournament;
    }

    public void setChips(int chips) {
        this.currentChips = chips;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        TournamentRegistration that = (TournamentRegistration) o;
        return id != null && Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return String.format("TournamentRegistration{id=%s, player=%s, entry=%d, chips=%d, status=%s, position=%s}",
                             id, playerName, entryNumber, currentChips, status, finishPosition);
    }
}
