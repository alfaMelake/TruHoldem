package com.truholdem.model;

import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;


/**
 * A poker tournament: who is in it, what it costs, how the blinds go up, and where it is.
 *
 * <p>This entity owns the tournament's rules and its clock. It deliberately does not move
 * players between tables or deal hands -- that needs the poker tables themselves and is
 * done by the tournament director service, which calls in here to record what happened.
 *
 * <p>The level clock is kept as data ({@link #levelStartTime}, the time left when paused,
 * when the break ends) rather than as a timer in server memory, so a restart picks a
 * running tournament up exactly where it was.
 */
@Entity
@Table(name = "tournaments", indexes = {
    @Index(name = "idx_tournament_status", columnList = "status"),
    @Index(name = "idx_tournament_type", columnList = "tournamentType"),
    @Index(name = "idx_tournament_start", columnList = "startTime")
})
public class Tournament {

    public static final int DEFAULT_SEATS_PER_TABLE = 9;
    public static final int MIN_SEATS_PER_TABLE = 2;
    public static final int MAX_SEATS_PER_TABLE = 10;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Version
    private Long version;

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TournamentType tournamentType = TournamentType.FREEZEOUT;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TournamentStatus status = TournamentStatus.REGISTERING;

    @Embedded
    private BlindStructure blindStructure;

    @OneToMany(mappedBy = "tournament", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @OrderBy("tableNumber ASC")
    private List<TournamentTable> tables = new ArrayList<>();

    @OneToMany(mappedBy = "tournament", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @OrderBy("registeredAt ASC")
    private List<TournamentRegistration> registrations = new ArrayList<>();


    private int startingChips = 1500;
    private int minPlayers = 2;
    private int maxPlayers = 9;
    private int currentLevel = 1;


    private int buyIn = 100;
    private int rebuyAmount = 0;
    private int rebuyDeadlineLevel = 0;
    private int maxRebuys = 0;
    private int addOnAmount = 0;
    private int bountyAmount = 0;

    /** Chips the add-on buys. Defaults to a starting stack. */
    @Column(name = "add_on_chips", columnDefinition = "integer not null default 0")
    private int addOnChips = 0;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(
        name = "tournament_payout_structure",
        joinColumns = @JoinColumn(name = "tournament_id")
    )
    @OrderColumn(name = "position_order")
    @Column(name = "percentage")
    private List<Integer> payoutStructure = new ArrayList<>();

    /**
     * Whether {@link #payoutStructure} was set by the creator. When it was not, the payout
     * follows the size of the field -- which keeps changing through late registration.
     */
    @Column(name = "custom_payout", columnDefinition = "boolean not null default false")
    private boolean customPayout;

    // ------------------------------------------------------------------ table setup --

    @Column(name = "seats_per_table", columnDefinition = "integer not null default 9")
    private int seatsPerTable = DEFAULT_SEATS_PER_TABLE;

    // ------------------------------------------------------------------- schedule --

    @Column(name = "created_by_user_id")
    private UUID createdByUserId;

    @Column(name = "created_by_name")
    private String createdByName;

    /** When the tournament starts on its own. Null for one started by hand (or a Sit & Go). */
    @Column(name = "scheduled_start_time")
    private Instant scheduledStartTime;

    /** Registration stays open through the end of this level. Zero closes it at the start. */
    @Column(name = "late_registration_levels", columnDefinition = "integer not null default 0")
    private int lateRegistrationLevels;

    /** A break after every this many levels. Zero means no scheduled breaks. */
    @Column(name = "break_every_levels", columnDefinition = "integer not null default 0")
    private int breakEveryLevels;

    @Column(name = "break_duration_minutes", columnDefinition = "integer not null default 5")
    private int breakDurationMinutes = 5;

    @Column(name = "break_ends_at")
    private Instant breakEndsAt;

    /** Time left in the level when the tournament was paused. */
    @Column(name = "paused_level_seconds_remaining")
    private Long pausedLevelSecondsRemaining;

    /**
     * On the bubble of a multi-table tournament: every table plays one hand, and the next
     * is dealt only when all of them have finished, so that nobody can creep into the
     * money by stalling while others bust (TDA RP-8).
     */
    @Column(name = "hand_for_hand", columnDefinition = "boolean not null default false")
    private boolean handForHand;


    private Instant levelStartTime;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    private Instant startTime;
    private Instant endTime;


    protected Tournament() {
        this.createdAt = Instant.now();
        this.blindStructure = BlindStructure.standard();
    }

    public Tournament(String name, TournamentType type) {
        this();
        this.name = Objects.requireNonNull(name, "Tournament name cannot be null");
        this.tournamentType = Objects.requireNonNull(type, "Tournament type cannot be null");
        configureForType(type);
    }


    public static TournamentBuilder builder(String name) {
        return new TournamentBuilder(name);
    }

    private void configureForType(TournamentType type) {
        switch (type) {
            case REBUY -> {
                this.rebuyAmount = buyIn;
                this.rebuyDeadlineLevel = 6;
                this.maxRebuys = 3;
                this.addOnAmount = buyIn;
            }
            case BOUNTY -> {
                this.bountyAmount = buyIn / 2;
            }
            case SIT_AND_GO -> {
                this.maxPlayers = 9;
                this.blindStructure = BlindStructure.turbo();
            }
            case MULTI_TABLE -> {
                this.maxPlayers = 100;
                this.blindStructure = BlindStructure.standard();
            }
            default -> {

            }
        }
    }

    // ================================================================== lifecycle ==

    /**
     * Starts play: every registrant gets the starting stack and the level clock starts.
     * Seating them is the director's job, done straight after.
     */
    public void start() {
        validateCanStart();

        Instant now = Instant.now();
        this.startTime = now;
        this.levelStartTime = now;
        this.currentLevel = 1;
        this.status = lateRegistrationLevels > 0 ? TournamentStatus.LATE_REGISTRATION : TournamentStatus.RUNNING;

        registrations.forEach(reg -> reg.startPlaying(startingChips));
    }

    private void validateCanStart() {
        if (status != TournamentStatus.REGISTERING) {
            throw new IllegalStateException("Tournament not in REGISTERING status");
        }
        if (registrations.size() < minPlayers) {
            throw new IllegalStateException(
                String.format("Not enough players: %d registered, %d required",
                              registrations.size(), minPlayers));
        }
    }

    /** Called off before or during play. Nobody is paid. */
    public void cancel() {
        if (status.isTerminal()) {
            throw new IllegalStateException("Tournament is already over");
        }
        this.status = TournamentStatus.CANCELLED;
        this.endTime = Instant.now();
        this.breakEndsAt = null;
    }

    /** Over: the last player standing has been paid. */
    public void complete() {
        this.status = TournamentStatus.COMPLETED;
        this.endTime = Instant.now();
        this.breakEndsAt = null;
        this.handForHand = false;
    }

    // ================================================================= level clock ==

    public long getLevelDurationSeconds() {
        return blindStructure.getLevelDurationMinutes() * 60L;
    }

    /**
     * Seconds left in the current level. Frozen while paused, full during a break (the
     * clock is stopped and the next level has not begun), zero before the start.
     */
    public long getSecondsLeftInLevel(Instant now) {
        if (status == TournamentStatus.PAUSED && pausedLevelSecondsRemaining != null) {
            return pausedLevelSecondsRemaining;
        }
        if (levelStartTime == null || !status.isInProgress()) {
            return 0;
        }
        if (status == TournamentStatus.ON_BREAK) {
            return getLevelDurationSeconds();
        }
        long elapsed = Duration.between(levelStartTime, now).getSeconds();
        return Math.max(0, getLevelDurationSeconds() - elapsed);
    }

    /** Seconds until the break ends, or zero when not on a break. */
    public long getSecondsLeftInBreak(Instant now) {
        if (status != TournamentStatus.ON_BREAK || breakEndsAt == null) {
            return 0;
        }
        return Math.max(0, Duration.between(now, breakEndsAt).getSeconds());
    }

    /** Whether the level clock has run out and play is in a state where it counts. */
    public boolean isLevelOver(Instant now) {
        return status.isPlayable() && levelStartTime != null && getSecondsLeftInLevel(now) <= 0;
    }

    /**
     * Whether a break follows the given level: every {@link #breakEveryLevels} levels, and
     * in a rebuy tournament with an add-on, always at the end of the rebuy period -- the
     * add-on is sold at that break.
     */
    public boolean isBreakAfterLevel(int level) {
        if (breakEveryLevels > 0 && level % breakEveryLevels == 0) {
            return true;
        }
        return offersAddOn() && level == rebuyDeadlineLevel;
    }

    /** Moves to the next level. It takes effect from the next hand dealt at each table. */
    public void advanceLevel() {
        if (!status.isPlayable() && status != TournamentStatus.ON_BREAK) {
            throw new IllegalStateException("Tournament not in playable state");
        }
        this.currentLevel++;
        this.levelStartTime = Instant.now();
    }

    /** Starts a break at the end of the current level. */
    public void startBreak() {
        this.status = TournamentStatus.ON_BREAK;
        this.breakEndsAt = Instant.now().plus(Duration.ofMinutes(Math.max(1, breakDurationMinutes)));
    }

    public boolean isBreakOver(Instant now) {
        return status == TournamentStatus.ON_BREAK && breakEndsAt != null && !now.isBefore(breakEndsAt);
    }

    /** Back from a break into the next level, with its full time. */
    public void endBreak(int activeTables) {
        this.breakEndsAt = null;
        this.status = TournamentStatus.RUNNING;
        advanceLevel();
        refreshPlayingStatus(activeTables);
    }

    public void pause() {
        if (!status.isPlayable() && status != TournamentStatus.ON_BREAK) {
            throw new IllegalStateException("Only a tournament in play can be paused");
        }
        this.pausedLevelSecondsRemaining = getSecondsLeftInLevel(Instant.now());
        if (status == TournamentStatus.ON_BREAK) {
            // A break that is paused resumes as the start of the next level.
            this.currentLevel++;
            this.breakEndsAt = null;
            this.pausedLevelSecondsRemaining = getLevelDurationSeconds();
        }
        this.status = TournamentStatus.PAUSED;
    }

    public void resume(int activeTables) {
        if (status != TournamentStatus.PAUSED) {
            throw new IllegalStateException("Tournament is not paused");
        }
        long remaining = pausedLevelSecondsRemaining != null ? pausedLevelSecondsRemaining : getLevelDurationSeconds();
        this.levelStartTime = Instant.now().minusSeconds(getLevelDurationSeconds() - remaining);
        this.pausedLevelSecondsRemaining = null;
        this.status = TournamentStatus.RUNNING;
        refreshPlayingStatus(activeTables);
    }

    /**
     * Sets the in-play status from where the tournament stands: still taking late
     * registrations, down to two players, down to its last table, or simply running.
     * Has no effect while paused, on a break, or before or after play.
     */
    public void refreshPlayingStatus(int activeTables) {
        if (!status.isPlayable()) {
            return;
        }
        if (isLateRegistrationOpen()) {
            this.status = TournamentStatus.LATE_REGISTRATION;
        } else if (getPlayersRemaining() == 2) {
            this.status = TournamentStatus.HEADS_UP;
        } else if (activeTables == 1 && tables.size() > 1) {
            this.status = TournamentStatus.FINAL_TABLE;
        } else {
            this.status = TournamentStatus.RUNNING;
        }
    }

    public boolean isLateRegistrationOpen() {
        return startTime != null && currentLevel <= lateRegistrationLevels && !status.isTerminal();
    }

    public BlindLevel getCurrentBlindLevel() {
        return blindStructure.getLevelAt(currentLevel);
    }

    public boolean shouldAdvanceLevel() {
        return isLevelOver(Instant.now());
    }

    // =========================================================== rebuys & add-ons ==

    public boolean offersAddOn() {
        return tournamentType == TournamentType.REBUY && addOnAmount > 0;
    }

    /** The add-on is sold during the break at the end of the rebuy period, and only then. */
    public boolean isAddOnWindowOpen() {
        return offersAddOn() && status == TournamentStatus.ON_BREAK && currentLevel == rebuyDeadlineLevel;
    }

    public boolean isRebuyPeriodOpen() {
        return tournamentType == TournamentType.REBUY && rebuyAmount > 0
               && status.isInProgress() && currentLevel <= rebuyDeadlineLevel;
    }

    public int getAddOnChips() {
        return addOnChips > 0 ? addOnChips : startingChips;
    }

    // ================================================================== eliminations ==

    /** Records a player's elimination in the given place, with the given prize. */
    public void eliminatePlayer(UUID playerId, int position, int prize) {
        TournamentRegistration reg = findRegistration(playerId)
            .orElseThrow(() -> new IllegalArgumentException("Player not found: " + playerId));
        reg.eliminate(position, prize);
        tables.stream()
              .filter(t -> t.hasPlayer(playerId))
              .forEach(t -> t.removePlayer(playerId));
    }

    /** Pays the last player standing and ends the tournament. */
    public TournamentRegistration completeWithWinner() {
        TournamentRegistration winner = getActiveRegistrations().stream()
            .findFirst()
            .orElseThrow(() -> new IllegalStateException("No winner found"));
        winner.finish(1, calculatePrizeForPosition(1));
        complete();
        return winner;
    }

    public void recordBounty(UUID eliminatorId, int amount) {
        if (tournamentType != TournamentType.BOUNTY || amount <= 0) {
            return;
        }
        findRegistration(eliminatorId).ifPresent(r -> r.collectBounty(amount));
    }

    // ================================================================ registration ==

    public TournamentRegistration registerPlayer(UUID playerId, String playerName) {
        validateCanRegister();

        if (isPlayerRegistered(playerId)) {
            throw new IllegalStateException("Player already registered");
        }

        TournamentRegistration registration = new TournamentRegistration(this, playerId, playerName);
        registrations.add(registration);

        // Late registration buys a full starting stack and plays straight away.
        if (status == TournamentStatus.LATE_REGISTRATION) {
            registration.startPlaying(startingChips);
        }
        return registration;
    }

    private void validateCanRegister() {
        if (!status.allowsRegistration()) {
            throw new IllegalStateException("Registration not allowed in status: " + status);
        }
        if (status == TournamentStatus.LATE_REGISTRATION && !isLateRegistrationOpen()) {
            throw new IllegalStateException("Late registration has closed");
        }
        if (registrations.size() >= maxPlayers) {
            throw new IllegalStateException("Tournament is full");
        }
    }

    public boolean unregisterPlayer(UUID playerId) {
        if (status != TournamentStatus.REGISTERING) {
            throw new IllegalStateException("Can only unregister before the tournament starts");
        }
        return registrations.removeIf(r -> r.getPlayerId().equals(playerId));
    }

    // ===================================================================== prizes ==

    public int getPrizePool() {
        int basePrizePool = buyIn * registrations.size();
        int rebuyPrizePool = rebuyAmount * getTotalRebuys();
        int addOnPrizePool = addOnAmount * getTotalAddOns();

        // In a knockout tournament part of every buy-in is the bounty on that player's
        // head, paid to whoever knocks them out rather than into the prize pool.
        if (tournamentType == TournamentType.BOUNTY) {
            return Math.max(0, basePrizePool + rebuyPrizePool + addOnPrizePool - getTotalBountyPool());
        }

        return basePrizePool + rebuyPrizePool + addOnPrizePool;
    }

    private int getTotalBountyPool() {
        return bountyAmount * registrations.size();
    }

    public int getTotalRebuys() {
        return registrations.stream()
                           .mapToInt(TournamentRegistration::getRebuysUsed)
                           .sum();
    }

    public int getTotalAddOns() {
        return registrations.stream()
                           .mapToInt(TournamentRegistration::getAddOnsUsed)
                           .sum();
    }

    /** Percentages paid to 1st, 2nd, ... -- the creator's, or one sized to the field. */
    public List<Integer> getPayoutStructure() {
        if (customPayout && !payoutStructure.isEmpty()) {
            return Collections.unmodifiableList(payoutStructure);
        }
        return PayoutCalculator.percentagesFor(Math.max(registrations.size(), 2));
    }

    public int calculatePrizeForPosition(int position) {
        List<Integer> payouts = getPayoutStructure();
        if (position < 1 || position > payouts.size()) {
            return 0;
        }
        return (int) ((long) getPrizePool() * payouts.get(position - 1) / 100);
    }

    public int getPaidPositions() {
        return getPayoutStructure().size();
    }

    // ===================================================================== queries ==

    public int getPlayersRemaining() {
        return (int) registrations.stream()
                                  .filter(TournamentRegistration::isActive)
                                  .count();
    }

    public List<TournamentRegistration> getActiveRegistrations() {
        return registrations.stream()
                           .filter(TournamentRegistration::isActive)
                           .collect(Collectors.toList());
    }

    public List<TournamentTable> getActiveTables() {
        return tables.stream()
                     .filter(TournamentTable::isActive)
                     .collect(Collectors.toList());
    }

    public Optional<TournamentTable> findTableOf(UUID playerId) {
        return tables.stream()
                     .filter(t -> t.isActive() && t.hasPlayer(playerId))
                     .findFirst();
    }

    public Optional<TournamentRegistration> findRegistration(UUID playerId) {
        return registrations.stream()
                           .filter(r -> r.getPlayerId().equals(playerId))
                           .findFirst();
    }

    public boolean isPlayerRegistered(UUID playerId) {
        return registrations.stream()
                           .anyMatch(r -> r.getPlayerId().equals(playerId));
    }

    public boolean canStart() {
        return status == TournamentStatus.REGISTERING &&
               registrations.size() >= minPlayers;
    }

    public boolean canRegister() {
        if (status == TournamentStatus.LATE_REGISTRATION && !isLateRegistrationOpen()) {
            return false;
        }
        return status.allowsRegistration() &&
               registrations.size() < maxPlayers;
    }

    public boolean isCreatedBy(UUID userId) {
        return createdByUserId != null && createdByUserId.equals(userId);
    }

    public Optional<TournamentRegistration> getChipLeader() {
        return getActiveRegistrations().stream()
                                       .max(Comparator.comparingInt(TournamentRegistration::getCurrentChips));
    }

    public int getAverageStack() {
        List<TournamentRegistration> active = getActiveRegistrations();
        if (active.isEmpty()) return 0;

        long totalChips = active.stream()
                               .mapToLong(TournamentRegistration::getCurrentChips)
                               .sum();
        return (int) (totalChips / active.size());
    }

    /** Next table number for a newly opened table. */
    public int nextTableNumber() {
        return tables.stream().mapToInt(TournamentTable::getTableNumber).max().orElse(0) + 1;
    }

    public TournamentTable openTable() {
        TournamentTable table = new TournamentTable(this, nextTableNumber());
        tables.add(table);
        return table;
    }

    // ============================================================ getters/setters ==

    public UUID getId() { return id; }
    public String getName() { return name; }
    public TournamentType getTournamentType() { return tournamentType; }
    public TournamentStatus getStatus() { return status; }
    public BlindStructure getBlindStructure() { return blindStructure; }
    public List<TournamentTable> getTables() { return Collections.unmodifiableList(tables); }
    public List<TournamentRegistration> getRegistrations() { return Collections.unmodifiableList(registrations); }
    public int getStartingChips() { return startingChips; }
    public int getMinPlayers() { return minPlayers; }
    public int getMaxPlayers() { return maxPlayers; }
    public int getCurrentLevel() { return currentLevel; }
    public int getBuyIn() { return buyIn; }
    public int getRebuyAmount() { return rebuyAmount; }
    public int getRebuyDeadlineLevel() { return rebuyDeadlineLevel; }
    public int getMaxRebuys() { return maxRebuys; }
    public int getAddOnAmount() { return addOnAmount; }
    public int getBountyAmount() { return bountyAmount; }
    public boolean isCustomPayout() { return customPayout; }
    public int getSeatsPerTable() { return seatsPerTable; }
    public UUID getCreatedByUserId() { return createdByUserId; }
    public String getCreatedByName() { return createdByName; }
    public Instant getScheduledStartTime() { return scheduledStartTime; }
    public int getLateRegistrationLevels() { return lateRegistrationLevels; }
    public int getBreakEveryLevels() { return breakEveryLevels; }
    public int getBreakDurationMinutes() { return breakDurationMinutes; }
    public Instant getBreakEndsAt() { return breakEndsAt; }
    public boolean isHandForHand() { return handForHand; }
    public Instant getLevelStartTime() { return levelStartTime; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getStartTime() { return startTime; }
    public Instant getEndTime() { return endTime; }
    public Long getVersion() { return version; }

    public void setHandForHand(boolean handForHand) { this.handForHand = handForHand; }

    protected void setName(String name) { this.name = name; }
    protected void setTournamentType(TournamentType type) { this.tournamentType = type; }
    protected void setBlindStructure(BlindStructure structure) { this.blindStructure = structure; }
    protected void setStartingChips(int chips) { this.startingChips = chips; }
    protected void setMinPlayers(int min) { this.minPlayers = min; }
    protected void setMaxPlayers(int max) { this.maxPlayers = max; }
    protected void setBuyIn(int buyIn) { this.buyIn = buyIn; }
    protected void setRebuyAmount(int amount) { this.rebuyAmount = amount; }
    protected void setRebuyDeadlineLevel(int level) { this.rebuyDeadlineLevel = level; }
    protected void setMaxRebuys(int max) { this.maxRebuys = max; }
    protected void setAddOnAmount(int amount) { this.addOnAmount = amount; }
    protected void setBountyAmount(int amount) { this.bountyAmount = amount; }
    protected void setPayoutStructure(List<Integer> structure) {
        this.payoutStructure = new ArrayList<>(structure);
        this.customPayout = !structure.isEmpty();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Tournament that = (Tournament) o;
        return id != null && Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return String.format("Tournament{id=%s, name='%s', type=%s, status=%s, players=%d/%d}",
                             id, name, tournamentType, status, registrations.size(), maxPlayers);
    }



    public static class TournamentBuilder {
        private final Tournament tournament;

        private TournamentBuilder(String name) {
            this.tournament = new Tournament();
            this.tournament.setName(name);
        }

        public TournamentBuilder type(TournamentType type) {
            tournament.setTournamentType(type);
            tournament.configureForType(type);
            return this;
        }

        public TournamentBuilder blindStructure(BlindStructure structure) {
            tournament.setBlindStructure(structure);
            return this;
        }

        public TournamentBuilder startingChips(int chips) {
            tournament.setStartingChips(chips);
            return this;
        }

        public TournamentBuilder players(int min, int max) {
            tournament.setMinPlayers(min);
            tournament.setMaxPlayers(max);
            return this;
        }

        public TournamentBuilder buyIn(int amount) {
            tournament.setBuyIn(amount);
            return this;
        }

        public TournamentBuilder rebuy(int amount, int deadlineLevel, int maxRebuys) {
            tournament.setRebuyAmount(amount);
            tournament.setRebuyDeadlineLevel(deadlineLevel);
            tournament.setMaxRebuys(maxRebuys);
            return this;
        }

        public TournamentBuilder addOn(int amount) {
            tournament.setAddOnAmount(amount);
            return this;
        }

        public TournamentBuilder addOn(int amount, int chips) {
            tournament.setAddOnAmount(amount);
            tournament.addOnChips = chips;
            return this;
        }

        public TournamentBuilder bounty(int amount) {
            tournament.setBountyAmount(amount);
            return this;
        }

        public TournamentBuilder payoutStructure(List<Integer> percentages) {
            tournament.setPayoutStructure(percentages);
            return this;
        }

        public TournamentBuilder seatsPerTable(int seats) {
            tournament.seatsPerTable = Math.max(MIN_SEATS_PER_TABLE, Math.min(MAX_SEATS_PER_TABLE, seats));
            return this;
        }

        public TournamentBuilder createdBy(UUID userId, String name) {
            tournament.createdByUserId = userId;
            tournament.createdByName = name;
            return this;
        }

        public TournamentBuilder scheduledStart(Instant at) {
            tournament.scheduledStartTime = at;
            return this;
        }

        public TournamentBuilder lateRegistration(int levels) {
            tournament.lateRegistrationLevels = Math.max(0, levels);
            return this;
        }

        public TournamentBuilder breaks(int everyLevels, int durationMinutes) {
            tournament.breakEveryLevels = Math.max(0, everyLevels);
            tournament.breakDurationMinutes = Math.max(1, durationMinutes);
            return this;
        }

        public Tournament build() {
            Objects.requireNonNull(tournament.name, "Tournament name is required");
            return tournament;
        }
    }
}
