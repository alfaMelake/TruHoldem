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
 * <p>This entity owns the tournament's rules and its clock. It does not move players between
 * tables or deal hands -- that needs the poker tables themselves and is done by the
 * tournament director service, which calls in here to record what happened.
 *
 * <p><b>The field and the prizes.</b> While players can still join (late registration,
 * re-entries) or buy chips (the rebuy period, the add-on), the number of entries and the
 * prize pool keep changing. Entries that go out meanwhile are recorded with how they went out
 * but given no place yet. When both periods are over the field is <em>final</em>: the entry
 * count, the prize pool and the payout percentages are frozen ({@link #finalizeField}), and
 * every entry out so far is placed and paid from those frozen figures, in the order they went
 * out ({@link #assignPlaces}). Entries out after that are placed as they go. So no place is
 * ever given twice or skipped, and the prizes paid add up to the pool exactly.
 *
 * <p><b>The clock</b> is kept as data (level start, break end, time left when paused) rather
 * than as a timer, and moves on exact level boundaries ({@link #advanceClock}), so it neither
 * drifts nor loses time: when the server has been down, the time it was down is added back.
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
    /** A tournament table seats nine at most... */
    public static final int MAX_SEATS_PER_TABLE = 9;
    /** ...and a Sit & Go, which is one table, six. */
    public static final int MAX_SIT_AND_GO_SEATS = 6;
    public static final int DEFAULT_TIME_BANK_SECONDS = 30;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Version
    private Long version;

    @Column(nullable = false)
    private String name;

    @Column(name = "description", length = 500)
    private String description;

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

    @OneToMany(mappedBy = "tournament", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @OrderBy("joinedAt ASC")
    private List<TournamentWaitlistEntry> waitlist = new ArrayList<>();

    private int startingChips = 1500;
    private int minPlayers = 2;
    private int maxPlayers = 9;
    private int currentLevel = 1;

    private int buyIn = 100;
    private int rebuyAmount = 0;
    private int rebuyDeadlineLevel = 0;
    private int maxRebuys = 0;
    private int addOnAmount = 0;

    /** Chips the add-on buys. Defaults to a starting stack. */
    @Column(name = "add_on_chips", columnDefinition = "integer not null default 0")
    private int addOnChips = 0;

    /** How many times a player may re-enter (re-entry tournaments only). */
    @Column(name = "max_reentries", nullable = false, columnDefinition = "integer not null default 0")
    private int maxReentries;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(
        name = "tournament_payout_structure",
        joinColumns = @JoinColumn(name = "tournament_id")
    )
    @OrderColumn(name = "position_order")
    @Column(name = "percentage")
    private List<Integer> payoutStructure = new ArrayList<>();

    /** Whether {@link #payoutStructure} was set by the creator rather than sized to the field. */
    @Column(name = "custom_payout", columnDefinition = "boolean not null default false")
    private boolean customPayout;

    @Column(name = "seats_per_table", columnDefinition = "integer not null default 9")
    private int seatsPerTable = DEFAULT_SEATS_PER_TABLE;

    @Column(name = "created_by_user_id")
    private UUID createdByUserId;

    @Column(name = "created_by_name")
    private String createdByName;

    /** When the tournament starts on its own. Null for one started by hand (or a Sit & Go). */
    @Column(name = "scheduled_start_time")
    private Instant scheduledStartTime;

    /** When registration opens. Null: open from creation. */
    @Column(name = "registration_opens_at")
    private Instant registrationOpensAt;

    /** Registration stays open through the end of this level. Zero closes it at the start. */
    @Column(name = "late_registration_levels", columnDefinition = "integer not null default 0")
    private int lateRegistrationLevels;

    /** Late registration closed early: final table, heads-up, or an administrator. */
    @Column(name = "late_registration_closed", nullable = false, columnDefinition = "boolean not null default false")
    private boolean lateRegistrationClosed;

    /** The rebuy period ended early by an administrator. */
    @Column(name = "rebuy_period_closed", nullable = false, columnDefinition = "boolean not null default false")
    private boolean rebuyPeriodClosed;

    @Column(name = "waitlist_enabled", nullable = false, columnDefinition = "boolean not null default false")
    private boolean waitlistEnabled;

    /** Each entry's time bank, in seconds. */
    @Column(name = "time_bank_seconds", nullable = false, columnDefinition = "integer not null default 30")
    private int timeBankSeconds = DEFAULT_TIME_BANK_SECONDS;

    /** A break after every this many levels. Zero means no scheduled breaks. */
    @Column(name = "break_every_levels", columnDefinition = "integer not null default 0")
    private int breakEveryLevels;

    @Column(name = "break_duration_minutes", columnDefinition = "integer not null default 5")
    private int breakDurationMinutes = 5;

    @Column(name = "break_ends_at")
    private Instant breakEndsAt;

    /** Time left in the level (or, when {@link #pausedOnBreak}, in the break) when paused. */
    @Column(name = "paused_level_seconds_remaining")
    private Long pausedLevelSecondsRemaining;

    @Column(name = "paused_on_break", nullable = false, columnDefinition = "boolean not null default false")
    private boolean pausedOnBreak;

    /** On the bubble of a multi-table tournament every table plays one hand at a time together. */
    @Column(name = "hand_for_hand", columnDefinition = "boolean not null default false")
    private boolean handForHand;

    /** The number of the current hand-for-hand round. */
    @Column(name = "hand_for_hand_round", nullable = false, columnDefinition = "integer not null default 0")
    private int handForHandRound;

    /** The field fits one table: the final table is formed as soon as every table is between hands. */
    @Column(name = "final_table_pending", nullable = false, columnDefinition = "boolean not null default false")
    private boolean finalTablePending;

    /** When the field became final; null while entries or chips can still be added. */
    @Column(name = "field_finalized_at")
    private Instant fieldFinalizedAt;

    @Column(name = "final_entries")
    private Integer finalEntries;

    @Column(name = "final_prize_pool")
    private Integer finalPrizePool;

    /** When the director last ran the clock: a long gap means the server was down. */
    @Column(name = "clock_checked_at")
    private Instant clockCheckedAt;

    /** Numbers every event, so clients can tell a newer update from an older one. */
    @Column(name = "event_sequence", nullable = false, columnDefinition = "bigint not null default 0")
    private long eventSequence;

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
                this.maxReentries = 0;
            }
            case REENTRY -> {
                this.maxReentries = Math.max(1, maxReentries);
                this.rebuyAmount = 0;
                this.maxRebuys = 0;
                this.addOnAmount = 0;
            }
            case SIT_AND_GO -> {
                this.maxPlayers = MAX_SIT_AND_GO_SEATS;
                this.seatsPerTable = MAX_SIT_AND_GO_SEATS;
                this.blindStructure = BlindStructure.turbo();
                this.maxReentries = 0;
            }
            default -> this.maxReentries = 0;
        }
    }

    /** Replaces every setting: at creation, or an edit before the start. */
    public void applySettings(TournamentSettings s) {
        if (status != TournamentStatus.REGISTERING) {
            throw new IllegalStateException("Settings can only be changed before the tournament starts");
        }
        if (s.maxPlayers() < registrations.size()) {
            throw new IllegalArgumentException("Already " + registrations.size()
                    + " registered: the maximum cannot go below that");
        }
        if (s.type() == TournamentType.SIT_AND_GO && s.maxPlayers() > MAX_SIT_AND_GO_SEATS) {
            throw new IllegalArgumentException("A Sit & Go is one table of at most " + MAX_SIT_AND_GO_SEATS + " players");
        }
        this.name = Objects.requireNonNull(s.name());
        this.description = s.description();
        this.tournamentType = s.type();
        this.startingChips = s.startingChips();
        this.minPlayers = s.minPlayers();
        this.maxPlayers = s.maxPlayers();
        this.seatsPerTable = clampSeats(s.type(), s.seatsPerTable());
        this.buyIn = s.buyIn();
        this.blindStructure = s.blindStructure();
        this.scheduledStartTime = s.scheduledStartTime();
        this.registrationOpensAt = s.registrationOpensAt();
        this.lateRegistrationLevels = Math.max(0, s.lateRegistrationLevels());
        this.breakEveryLevels = Math.max(0, s.breakEveryLevels());
        this.breakDurationMinutes = Math.max(1, s.breakDurationMinutes());
        this.rebuyAmount = s.rebuyAmount();
        this.rebuyDeadlineLevel = s.rebuyDeadlineLevel();
        this.maxRebuys = s.maxRebuys();
        this.addOnAmount = s.addOnAmount();
        this.addOnChips = s.addOnChips();
        this.maxReentries = s.maxReentries();
        setPayoutStructure(s.payoutStructure() == null ? List.of() : s.payoutStructure());
        this.waitlistEnabled = s.waitlistEnabled();
        this.timeBankSeconds = Math.max(0, s.timeBankSeconds());
        // Existing entries take the new stack and time bank: nobody has played yet.
        for (TournamentRegistration r : registrations) {
            r.setChips(startingChips);
            r.setTimeBankSeconds(timeBankSeconds);
        }
    }

    /** The most seats a table of this format may have: six for a Sit & Go, nine otherwise. */
    public static int maxSeatsFor(TournamentType type) {
        return type == TournamentType.SIT_AND_GO ? MAX_SIT_AND_GO_SEATS : MAX_SEATS_PER_TABLE;
    }

    private static int clampSeats(TournamentType type, int seats) {
        return Math.max(MIN_SEATS_PER_TABLE, Math.min(maxSeatsFor(type), seats));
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
        this.clockCheckedAt = now;
        this.currentLevel = 1;
        this.status = lateRegistrationLevels > 0 ? TournamentStatus.LATE_REGISTRATION : TournamentStatus.RUNNING;

        registrations.forEach(reg -> {
            reg.startPlaying(startingChips);
            reg.setTimeBankSeconds(timeBankSeconds);
        });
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
        this.handForHand = false;
        this.finalTablePending = false;
    }

    /** Over: the last player standing has been paid. */
    public void complete() {
        this.status = TournamentStatus.COMPLETED;
        this.endTime = Instant.now();
        this.breakEndsAt = null;
        this.handForHand = false;
        this.finalTablePending = false;
    }

    // ================================================================= level clock ==

    /** What a run of the clock did. */
    public record ClockChange(Kind kind, int level, Duration downtime) {
        public enum Kind { LEVEL_UP, BREAK_STARTED, BREAK_ENDED, DOWNTIME_RECOVERED }
    }

    public long getLevelDurationSeconds() {
        return blindStructure.getLevelDurationMinutes() * 60L;
    }

    /**
     * Seconds left in the current level. Frozen while paused, full during a break (the
     * clock is stopped and the next level has not begun), zero before the start.
     */
    public long getSecondsLeftInLevel(Instant now) {
        if (status == TournamentStatus.PAUSED) {
            if (pausedOnBreak || pausedLevelSecondsRemaining == null) {
                return getLevelDurationSeconds();
            }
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
        if (status == TournamentStatus.PAUSED && pausedOnBreak && pausedLevelSecondsRemaining != null) {
            return pausedLevelSecondsRemaining;
        }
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
        return offersAddOn() && !rebuyPeriodClosed && level == rebuyDeadlineLevel;
    }

    /**
     * Runs the clock up to {@code now}: every level boundary passed is applied at its exact
     * time, so levels never drift. A gap since the last run longer than {@code stallAfter}
     * means the server was not running: the clock (and any rebuy deadlines) is moved on by the
     * gap, so a level keeps the time it had left when the server stopped.
     */
    public List<ClockChange> advanceClock(Instant now, Duration stallAfter) {
        List<ClockChange> changes = new ArrayList<>();
        if (!status.isInProgress() || status == TournamentStatus.PAUSED) {
            clockCheckedAt = now;
            return changes;
        }
        if (clockCheckedAt != null) {
            Duration gap = Duration.between(clockCheckedAt, now);
            if (gap.compareTo(stallAfter) > 0) {
                shiftClock(gap);
                changes.add(new ClockChange(ClockChange.Kind.DOWNTIME_RECOVERED, currentLevel, gap));
            }
        }
        clockCheckedAt = now;

        for (int guard = 0; guard < 500; guard++) {
            if (status == TournamentStatus.ON_BREAK) {
                if (breakEndsAt == null || now.isBefore(breakEndsAt)) {
                    break;
                }
                Instant end = breakEndsAt;
                breakEndsAt = null;
                status = TournamentStatus.RUNNING;
                currentLevel++;
                levelStartTime = end;
                changes.add(new ClockChange(ClockChange.Kind.BREAK_ENDED, currentLevel, null));
                continue;
            }
            if (!status.isPlayable() || levelStartTime == null) {
                break;
            }
            Instant end = levelStartTime.plusSeconds(getLevelDurationSeconds());
            if (now.isBefore(end)) {
                break;
            }
            int finished = currentLevel;
            if (isBreakAfterLevel(finished)) {
                status = TournamentStatus.ON_BREAK;
                breakEndsAt = end.plus(Duration.ofMinutes(Math.max(1, breakDurationMinutes)));
                changes.add(new ClockChange(ClockChange.Kind.BREAK_STARTED, finished, null));
                continue;
            }
            currentLevel++;
            levelStartTime = end;
            changes.add(new ClockChange(ClockChange.Kind.LEVEL_UP, currentLevel, null));
        }
        return changes;
    }

    /** Moves every running clock on by {@code by}: the level, a break, rebuy offers. */
    private void shiftClock(Duration by) {
        if (levelStartTime != null) {
            levelStartTime = levelStartTime.plus(by);
        }
        if (breakEndsAt != null) {
            breakEndsAt = breakEndsAt.plus(by);
        }
        registrations.forEach(r -> r.shiftRebuyDeadline(by));
    }

    /** Moves to the next level now. */
    public void advanceLevel() {
        if (!status.isPlayable() && status != TournamentStatus.ON_BREAK) {
            throw new IllegalStateException("Tournament not in playable state");
        }
        this.currentLevel++;
        this.levelStartTime = Instant.now();
    }

    public boolean isBreakOver(Instant now) {
        return status == TournamentStatus.ON_BREAK && breakEndsAt != null && !now.isBefore(breakEndsAt);
    }

    /** Freezes the clock. A break that is paused keeps the break time it had left. */
    public void pause() {
        if (!status.isPlayable() && status != TournamentStatus.ON_BREAK) {
            throw new IllegalStateException("Only a tournament in play can be paused");
        }
        Instant now = Instant.now();
        if (status == TournamentStatus.ON_BREAK) {
            this.pausedOnBreak = true;
            this.pausedLevelSecondsRemaining = getSecondsLeftInBreak(now);
            this.breakEndsAt = null;
        } else {
            this.pausedOnBreak = false;
            this.pausedLevelSecondsRemaining = getSecondsLeftInLevel(now);
        }
        this.status = TournamentStatus.PAUSED;
    }

    public void resume(int activeTables) {
        if (status != TournamentStatus.PAUSED) {
            throw new IllegalStateException("Tournament is not paused");
        }
        Instant now = Instant.now();
        long remaining = pausedLevelSecondsRemaining != null ? pausedLevelSecondsRemaining : getLevelDurationSeconds();
        this.pausedLevelSecondsRemaining = null;
        this.clockCheckedAt = now;
        if (pausedOnBreak) {
            this.pausedOnBreak = false;
            this.breakEndsAt = now.plusSeconds(remaining);
            this.status = TournamentStatus.ON_BREAK;
            return;
        }
        this.levelStartTime = now.minusSeconds(getLevelDurationSeconds() - remaining);
        this.status = TournamentStatus.RUNNING;
        refreshPlayingStatus(activeTables);
    }

    /**
     * Sets the in-play status from where the tournament stands: two players left, its last
     * table of a multi-table event, still taking late registrations, or simply running.
     * Has no effect while paused, on a break, or before or after play.
     */
    public void refreshPlayingStatus(int activeTables) {
        if (!status.isPlayable()) {
            return;
        }
        if (getPlayersRemaining() == 2) {
            this.status = TournamentStatus.HEADS_UP;
        } else if (activeTables == 1 && tables.size() > 1) {
            this.status = TournamentStatus.FINAL_TABLE;
        } else if (isLateRegistrationOpen()) {
            this.status = TournamentStatus.LATE_REGISTRATION;
        } else {
            this.status = TournamentStatus.RUNNING;
        }
    }

    public boolean isLateRegistrationOpen() {
        return startTime != null && !lateRegistrationClosed && currentLevel <= lateRegistrationLevels
                && !status.isTerminal();
    }

    /** Closes late registration now (final table, heads-up, or an administrator). */
    public void closeLateRegistration() {
        this.lateRegistrationClosed = true;
    }

    /** Keeps late registration open through the end of {@code level}. Only before the field is final. */
    public void extendLateRegistration(int level) {
        if (fieldFinalizedAt != null) {
            throw new IllegalStateException("The field is final: late registration cannot be reopened");
        }
        if (level < currentLevel) {
            throw new IllegalArgumentException("Late registration can only run to the current level or later");
        }
        this.lateRegistrationLevels = level;
        this.lateRegistrationClosed = false;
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
        return offersAddOn() && !rebuyPeriodClosed && status == TournamentStatus.ON_BREAK
                && currentLevel == rebuyDeadlineLevel;
    }

    public boolean isRebuyPeriodOpen() {
        return tournamentType == TournamentType.REBUY && rebuyAmount > 0 && !rebuyPeriodClosed
               && status.isInProgress() && currentLevel <= rebuyDeadlineLevel;
    }

    /** Ends the rebuy period (and the add-on with it) now. */
    public void closeRebuyPeriod() {
        this.rebuyPeriodClosed = true;
    }

    public int getAddOnChips() {
        return addOnChips > 0 ? addOnChips : startingChips;
    }

    // ================================================================ registration ==

    /** Why a registration would be refused now, or empty when it would be accepted. */
    public Optional<String> registrationProblem(Instant now) {
        if (status == TournamentStatus.REGISTERING) {
            if (registrationOpensAt != null && now.isBefore(registrationOpensAt)) {
                return Optional.of("Registration has not opened yet");
            }
        } else if (status.isInProgress()) {
            if (!isLateRegistrationOpen()) {
                return Optional.of("Late registration has closed");
            }
        } else {
            return Optional.of("Tournament is not accepting registrations");
        }
        if (registrations.size() >= maxPlayers) {
            return Optional.of("Tournament is full");
        }
        return Optional.empty();
    }

    public boolean canRegister() {
        return registrationProblem(Instant.now()).isEmpty();
    }

    public TournamentRegistration registerPlayer(UUID playerId, String playerName) {
        Optional<TournamentRegistration> existing = findRegistration(playerId);
        if (existing.isPresent()) {
            throw new IllegalStateException(existing.get().isActive()
                    ? "Player already registered"
                    : "Player already entered this tournament");
        }
        registrationProblem(Instant.now()).ifPresent(problem -> {
            throw new IllegalStateException(problem);
        });
        TournamentRegistration registration = new TournamentRegistration(this, playerId, playerName, 1);
        registrations.add(registration);
        waitlist.removeIf(w -> w.getPlayerId().equals(playerId));

        // Late registration buys a full starting stack and plays straight away.
        if (status.isInProgress()) {
            registration.startPlaying(startingChips);
        }
        return registration;
    }

    /** Re-entries this player has made (entries beyond the first). */
    public int reentriesUsed(UUID playerId) {
        return (int) Math.max(0, entriesOf(playerId).size() - 1);
    }

    /** Why a re-entry would be refused now, or empty when it would be accepted. */
    public Optional<String> reentryProblem(UUID playerId, Instant now) {
        if (tournamentType != TournamentType.REENTRY || maxReentries <= 0) {
            return Optional.of("This tournament does not allow re-entries");
        }
        List<TournamentRegistration> entries = entriesOf(playerId);
        if (entries.isEmpty()) {
            return Optional.of("You have not entered this tournament");
        }
        TournamentRegistration latest = entries.get(entries.size() - 1);
        if (latest.isActive()) {
            return Optional.of("Your entry is still in play");
        }
        if (latest.getStatus() != RegistrationStatus.ELIMINATED) {
            return Optional.of("This entry cannot re-enter");
        }
        if (reentriesUsed(playerId) >= maxReentries) {
            return Optional.of("No re-entries left");
        }
        if (!status.isInProgress() || !isLateRegistrationOpen()) {
            return Optional.of("Re-entry closed with late registration");
        }
        if (registrations.size() >= maxPlayers) {
            return Optional.of("Tournament is full");
        }
        return Optional.empty();
    }

    /** A new entry for a player whose last one is out, while late registration is open. */
    public TournamentRegistration reenter(UUID playerId, String playerName) {
        reentryProblem(playerId, Instant.now()).ifPresent(problem -> {
            throw new IllegalStateException(problem);
        });
        int next = entriesOf(playerId).stream().mapToInt(TournamentRegistration::getEntryNumber).max().orElse(0) + 1;
        TournamentRegistration entry = new TournamentRegistration(this, playerId, playerName, next);
        registrations.add(entry);
        entry.startPlaying(startingChips);
        return entry;
    }

    public boolean unregisterPlayer(UUID playerId) {
        if (status != TournamentStatus.REGISTERING) {
            throw new IllegalStateException("Can only unregister before the tournament starts");
        }
        return registrations.removeIf(r -> r.getPlayerId().equals(playerId));
    }

    /** Removes an entry before the start (an administrator's action). */
    public boolean removeEntry(UUID entryId) {
        if (status != TournamentStatus.REGISTERING) {
            throw new IllegalStateException("Entries can only be removed before the tournament starts");
        }
        return registrations.removeIf(r -> entryId.equals(r.getId()));
    }

    // ================================================================== waiting list ==

    public TournamentWaitlistEntry joinWaitlist(UUID playerId, String playerName) {
        if (!waitlistEnabled) {
            throw new IllegalStateException("This tournament has no waiting list");
        }
        if (status != TournamentStatus.REGISTERING) {
            throw new IllegalStateException("The waiting list is only open before the start");
        }
        if (findRegistration(playerId).isPresent()) {
            throw new IllegalStateException("You are already registered");
        }
        if (isWaiting(playerId)) {
            throw new IllegalStateException("You are already on the waiting list");
        }
        if (registrations.size() < maxPlayers) {
            throw new IllegalStateException("There are places free: register instead");
        }
        TournamentWaitlistEntry entry = new TournamentWaitlistEntry(this, playerId, playerName);
        waitlist.add(entry);
        return entry;
    }

    public boolean leaveWaitlist(UUID playerId) {
        return waitlist.removeIf(w -> w.getPlayerId().equals(playerId));
    }

    public boolean removeFromWaitlist(UUID waitlistEntryId) {
        return waitlist.removeIf(w -> waitlistEntryId.equals(w.getId()));
    }

    public boolean isWaiting(UUID playerId) {
        return waitlist.stream().anyMatch(w -> w.getPlayerId().equals(playerId));
    }

    /** The 1-based place in the waiting list, or 0 when not on it. */
    public int waitlistPosition(UUID playerId) {
        for (int i = 0; i < waitlist.size(); i++) {
            if (waitlist.get(i).getPlayerId().equals(playerId)) {
                return i + 1;
            }
        }
        return 0;
    }

    /** Registers players from the front of the waiting list while there are places. */
    public List<TournamentRegistration> promoteFromWaitlist() {
        List<TournamentRegistration> promoted = new ArrayList<>();
        while (!waitlist.isEmpty() && status == TournamentStatus.REGISTERING
                && registrations.size() < maxPlayers) {
            TournamentWaitlistEntry next = waitlist.get(0);
            promoted.add(registerPlayer(next.getPlayerId(), next.getPlayerName()));
        }
        return promoted;
    }

    /** Promotes one waiting player now, ahead of the queue (an administrator's action). */
    public TournamentRegistration promoteWaitlisted(UUID waitlistEntryId) {
        TournamentWaitlistEntry entry = waitlist.stream().filter(w -> waitlistEntryId.equals(w.getId())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Not on the waiting list"));
        if (registrations.size() >= maxPlayers) {
            throw new IllegalStateException("Tournament is full: raise the maximum first");
        }
        return registerPlayer(entry.getPlayerId(), entry.getPlayerName());
    }

    /** Empties the waiting list (at the start): returns who was waiting. */
    public List<TournamentWaitlistEntry> clearWaitlist() {
        List<TournamentWaitlistEntry> left = new ArrayList<>(waitlist);
        waitlist.clear();
        return left;
    }

    // ===================================================================== prizes ==

    /** The prize pool: frozen once the field is final, otherwise from the entries and buys so far. */
    public int getPrizePool() {
        return finalPrizePool != null ? finalPrizePool : livePrizePool();
    }

    private int livePrizePool() {
        long pool = (long) buyIn * registrations.size()
                + (long) rebuyAmount * getTotalRebuys()
                + (long) addOnAmount * getTotalAddOns();
        return (int) Math.min(Integer.MAX_VALUE, pool);
    }

    public int getTotalRebuys() {
        return registrations.stream().mapToInt(TournamentRegistration::getRebuysUsed).sum();
    }

    public int getTotalAddOns() {
        return registrations.stream().mapToInt(TournamentRegistration::getAddOnsUsed).sum();
    }

    /** Entries so far: each registration and each re-entry is one. */
    public int getEntryCount() {
        return registrations.size();
    }

    /** Players who have entered (a re-entering player counts once). */
    public int getUniquePlayerCount() {
        return (int) registrations.stream().map(TournamentRegistration::getPlayerId).distinct().count();
    }

    /** Percentages paid to 1st, 2nd, ...: frozen with the field, else the creator's, else sized to the entries. */
    public List<Integer> getPayoutStructure() {
        if ((customPayout || fieldFinalizedAt != null) && !payoutStructure.isEmpty()) {
            return Collections.unmodifiableList(payoutStructure);
        }
        int entries = finalEntries != null ? finalEntries : registrations.size();
        return PayoutCalculator.percentagesFor(Math.max(entries, 2));
    }

    /**
     * The prize for a finishing place: its percentage of the prize pool, rounded down. What
     * the rounding takes off every place goes to first, so that the whole prize pool is paid
     * out (a pool of 250 at 65/35 pays 163 and 87, not 162 and 87).
     */
    public int calculatePrizeForPosition(int position) {
        List<Integer> payouts = getPayoutStructure();
        if (position < 1 || position > payouts.size()) {
            return 0;
        }
        int pool = getPrizePool();
        int prize = (int) ((long) pool * payouts.get(position - 1) / 100);
        if (position == 1 && payouts.stream().mapToInt(Integer::intValue).sum() == 100) {
            int paid = payouts.stream().mapToInt(p -> (int) ((long) pool * p / 100)).sum();
            prize += pool - paid;
        }
        return prize;
    }

    public int getPaidPositions() {
        return getPayoutStructure().size();
    }

    /** No more entries, re-entries, rebuys or add-ons can come: the field and the pool are settled. */
    public boolean isFieldFinal() {
        return startTime != null && !isLateRegistrationOpen() && !isRebuyPeriodOpen();
    }

    public boolean isFieldFinalized() {
        return fieldFinalizedAt != null;
    }

    /**
     * Freezes the entry count, the prize pool and the payout percentages. Called once, when
     * the field becomes final (or when the tournament ends first).
     *
     * @return whether the field was finalised now
     */
    public boolean finalizeField(Instant now) {
        if (fieldFinalizedAt != null) {
            return false;
        }
        this.lateRegistrationClosed = true;
        this.finalEntries = registrations.size();
        this.finalPrizePool = livePrizePool();
        if (!customPayout || payoutStructure.isEmpty()) {
            this.payoutStructure = new ArrayList<>(PayoutCalculator.percentagesFor(Math.max(finalEntries, 2)));
        }
        this.fieldFinalizedAt = now;
        return true;
    }

    /**
     * Places and pays every entry that is out and has no place yet, once the field is final.
     *
     * @return the entries placed now, in the order they went out
     */
    public List<TournamentStandings.Placement> assignPlaces() {
        if (fieldFinalizedAt == null) {
            return List.of();
        }
        int entries = finalEntries != null ? finalEntries : registrations.size();
        List<TournamentStandings.Placement> placed = new ArrayList<>();
        for (TournamentStandings.Placement p : TournamentStandings.place(registrations, entries,
                this::calculatePrizeForPosition)) {
            if (p.entry().place(p.position(), p.prize())) {
                placed.add(p);
            }
        }
        return placed;
    }

    /** Pays the last player standing and ends the tournament. */
    public TournamentRegistration completeWithWinner() {
        finalizeField(Instant.now());
        assignPlaces();
        TournamentRegistration winner = getActiveRegistrations().stream()
            .findFirst()
            .orElseThrow(() -> new IllegalStateException("No winner found"));
        winner.finish(1, calculatePrizeForPosition(1));
        complete();
        return winner;
    }

    /** Prizes recorded (paid plus withheld): equal to the pool once a tournament is complete. */
    public long getPrizesAwarded() {
        return registrations.stream().mapToLong(r -> (long) r.getPrizeWon() + r.getPrizeWithheld()).sum();
    }

    // ================================================================== eliminations ==

    /** Takes an entry out of play; it is placed once the field is final. */
    public void eliminate(TournamentRegistration reg) {
        reg.eliminate();
        tables.stream().filter(t -> t.hasPlayer(reg.getPlayerId())).forEach(t -> t.removePlayer(reg.getPlayerId()));
    }

    /** Disqualifies an entry: out now, chips out of play, prize withheld. */
    public void disqualify(TournamentRegistration reg, String reason, Instant at) {
        reg.disqualify(reason, at);
        tables.stream().filter(t -> t.hasPlayer(reg.getPlayerId())).forEach(t -> t.removePlayer(reg.getPlayerId()));
    }

    // ===================================================================== queries ==

    public int getPlayersRemaining() {
        return (int) registrations.stream().filter(TournamentRegistration::isActive).count();
    }

    public List<TournamentRegistration> getActiveRegistrations() {
        return registrations.stream().filter(TournamentRegistration::isActive).collect(Collectors.toList());
    }

    public List<TournamentTable> getActiveTables() {
        return tables.stream().filter(TournamentTable::isActive).collect(Collectors.toList());
    }

    public Optional<TournamentTable> findTableOf(UUID playerId) {
        return tables.stream().filter(t -> t.isActive() && t.hasPlayer(playerId)).findFirst();
    }

    /** The player's entry still in play, if any; otherwise their latest entry. */
    public Optional<TournamentRegistration> findRegistration(UUID playerId) {
        List<TournamentRegistration> entries = entriesOf(playerId);
        if (entries.isEmpty()) {
            return Optional.empty();
        }
        return entries.stream().filter(TournamentRegistration::isActive).findFirst()
                .or(() -> Optional.of(entries.get(entries.size() - 1)));
    }

    public Optional<TournamentRegistration> findEntry(UUID entryId) {
        return registrations.stream().filter(r -> entryId.equals(r.getId())).findFirst();
    }

    /** Every entry a player has made, first to last. */
    public List<TournamentRegistration> entriesOf(UUID playerId) {
        return registrations.stream()
                .filter(r -> r.getPlayerId().equals(playerId))
                .sorted(Comparator.comparingInt(TournamentRegistration::getEntryNumber))
                .toList();
    }

    public boolean isPlayerRegistered(UUID playerId) {
        return registrations.stream().anyMatch(r -> r.getPlayerId().equals(playerId));
    }

    public boolean canStart() {
        return status == TournamentStatus.REGISTERING && registrations.size() >= minPlayers;
    }

    public boolean isCreatedBy(UUID userId) {
        return createdByUserId != null && createdByUserId.equals(userId);
    }

    /**
     * Whether this account may edit, start or cancel the tournament now: an administrator at
     * any time, its organiser only before the start. A tournament with no recorded organiser
     * is an administrator's alone.
     */
    public boolean isControllableBy(UUID userId, boolean admin) {
        if (userId == null) {
            return false;
        }
        if (admin) {
            return true;
        }
        return isCreatedBy(userId) && status == TournamentStatus.REGISTERING;
    }

    public Optional<TournamentRegistration> getChipLeader() {
        return getActiveRegistrations().stream()
                .max(Comparator.comparingInt(TournamentRegistration::getCurrentChips));
    }

    public int getAverageStack() {
        List<TournamentRegistration> active = getActiveRegistrations();
        if (active.isEmpty()) return 0;
        long totalChips = active.stream()
                .mapToLong(r -> (long) r.getCurrentChips() + r.getPendingChips())
                .sum();
        return (int) (totalChips / active.size());
    }

    /**
     * Every chip that should be in play: each entry's starting stack, the chips every rebuy
     * and add-on bought, less chips taken out by disqualifications.
     */
    public long getExpectedChipsInPlay() {
        long chips = (long) startingChips * registrations.size()
                + (long) startingChips * getTotalRebuys()
                + (long) getAddOnChips() * getTotalAddOns();
        return chips - registrations.stream().mapToLong(TournamentRegistration::getChipsRemoved).sum();
    }

    public int nextTableNumber() {
        return tables.stream().mapToInt(TournamentTable::getTableNumber).max().orElse(0) + 1;
    }

    public TournamentTable openTable() {
        TournamentTable table = new TournamentTable(this, nextTableNumber());
        tables.add(table);
        return table;
    }

    public long nextEventSequence() {
        return ++eventSequence;
    }

    public int nextHandForHandRound() {
        return ++handForHandRound;
    }

    // ============================================================ getters/setters ==

    public UUID getId() { return id; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public TournamentType getTournamentType() { return tournamentType; }
    public TournamentStatus getStatus() { return status; }
    public BlindStructure getBlindStructure() { return blindStructure; }
    public List<TournamentTable> getTables() { return Collections.unmodifiableList(tables); }
    public List<TournamentRegistration> getRegistrations() { return Collections.unmodifiableList(registrations); }
    public List<TournamentWaitlistEntry> getWaitlist() { return Collections.unmodifiableList(waitlist); }
    public int getStartingChips() { return startingChips; }
    public int getMinPlayers() { return minPlayers; }
    public int getMaxPlayers() { return maxPlayers; }
    public int getCurrentLevel() { return currentLevel; }
    public int getBuyIn() { return buyIn; }
    public int getRebuyAmount() { return rebuyAmount; }
    public int getRebuyDeadlineLevel() { return rebuyDeadlineLevel; }
    public int getMaxRebuys() { return maxRebuys; }
    public int getAddOnAmount() { return addOnAmount; }
    public int getMaxReentries() { return maxReentries; }
    public boolean isCustomPayout() { return customPayout; }
    public int getSeatsPerTable() { return seatsPerTable; }
    public UUID getCreatedByUserId() { return createdByUserId; }
    public String getCreatedByName() { return createdByName; }
    public Instant getScheduledStartTime() { return scheduledStartTime; }
    public Instant getRegistrationOpensAt() { return registrationOpensAt; }
    public int getLateRegistrationLevels() { return lateRegistrationLevels; }
    public boolean isLateRegistrationClosed() { return lateRegistrationClosed; }
    public boolean isRebuyPeriodClosed() { return rebuyPeriodClosed; }
    public boolean isWaitlistEnabled() { return waitlistEnabled; }
    public int getTimeBankSeconds() { return timeBankSeconds; }
    public int getBreakEveryLevels() { return breakEveryLevels; }
    public int getBreakDurationMinutes() { return breakDurationMinutes; }
    public Instant getBreakEndsAt() { return breakEndsAt; }
    public boolean isPausedOnBreak() { return pausedOnBreak; }
    public boolean isHandForHand() { return handForHand; }
    public int getHandForHandRound() { return handForHandRound; }
    public boolean isFinalTablePending() { return finalTablePending; }
    public Instant getFieldFinalizedAt() { return fieldFinalizedAt; }
    public Integer getFinalEntries() { return finalEntries; }
    public Integer getFinalPrizePool() { return finalPrizePool; }
    public Instant getClockCheckedAt() { return clockCheckedAt; }
    public long getEventSequence() { return eventSequence; }
    public Instant getLevelStartTime() { return levelStartTime; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getStartTime() { return startTime; }
    public Instant getEndTime() { return endTime; }
    public Long getVersion() { return version; }

    public void setHandForHand(boolean handForHand) { this.handForHand = handForHand; }
    public void setFinalTablePending(boolean pending) { this.finalTablePending = pending; }
    public void setClockCheckedAt(Instant at) { this.clockCheckedAt = at; }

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
        return String.format("Tournament{id=%s, name='%s', type=%s, status=%s, entries=%d/%d}",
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

        public TournamentBuilder reentries(int max) {
            tournament.maxReentries = Math.max(0, max);
            return this;
        }

        public TournamentBuilder payoutStructure(List<Integer> percentages) {
            tournament.setPayoutStructure(percentages);
            return this;
        }

        public TournamentBuilder seatsPerTable(int seats) {
            tournament.seatsPerTable = clampSeats(tournament.tournamentType, seats);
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

        public TournamentBuilder registrationOpens(Instant at) {
            tournament.registrationOpensAt = at;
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

        public TournamentBuilder waitlist(boolean enabled) {
            tournament.waitlistEnabled = enabled;
            return this;
        }

        public TournamentBuilder timeBank(int seconds) {
            tournament.timeBankSeconds = Math.max(0, seconds);
            return this;
        }

        public TournamentBuilder description(String description) {
            tournament.description = description;
            return this;
        }

        public Tournament build() {
            Objects.requireNonNull(tournament.name, "Tournament name is required");
            tournament.seatsPerTable = clampSeats(tournament.tournamentType, tournament.seatsPerTable);
            if (tournament.tournamentType == TournamentType.SIT_AND_GO && tournament.maxPlayers > MAX_SIT_AND_GO_SEATS) {
                throw new IllegalArgumentException("A Sit & Go is one table of at most " + MAX_SIT_AND_GO_SEATS + " players");
            }
            return tournament;
        }
    }
}
