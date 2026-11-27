package com.truholdem.dto;

import com.truholdem.model.TournamentType;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

/**
 * A tournament's settings, as sent to create one -- and, before it starts, to edit it (the
 * edit replaces every setting).
 */
public record CreateTournamentRequest(

    @NotBlank(message = "Tournament name is required")
    @Size(min = 3, max = 100, message = "Name must be between 3 and 100 characters")
    String name,

    @Size(max = 500, message = "The description is at most 500 characters")
    String description,

    @NotNull(message = "Tournament type is required")
    TournamentType type,

    @Min(value = 100, message = "Starting chips must be at least 100")
    @Max(value = 100000, message = "Starting chips cannot exceed 100,000")
    int startingChips,

    @Min(value = 2, message = "Minimum players must be at least 2")
    int minPlayers,

    @Min(value = 2, message = "Maximum players must be at least 2")
    @Max(value = 1000, message = "Maximum players cannot exceed 1,000")
    int maxPlayers,

    @Min(value = 0, message = "Buy-in cannot be negative")
    int buyIn,

    /** TURBO, STANDARD or DEEP; ignored when {@code blindLevels} is given. */
    String blindStructureType,

    @Min(value = 1, message = "Levels must last at least a minute")
    @Max(value = 120, message = "Levels cannot last more than two hours")
    Integer levelDurationMinutes,

    /** A custom structure, level 1 first; absent for the chosen preset. */
    @Valid
    @Size(max = 60, message = "At most 60 levels")
    List<BlindLevelRequest> blindLevels,

    /** Rebuy price (rebuy tournaments); defaults to the buy-in. */
    @Min(value = 0, message = "The rebuy price cannot be negative")
    Integer rebuyAmount,

    /** Rebuys are sold through the end of this level. */
    @Min(value = 1, message = "The rebuy period lasts at least one level")
    @Max(value = 30, message = "The rebuy period cannot run past level 30")
    Integer rebuyDeadlineLevel,

    @Min(value = 1, message = "At least one rebuy")
    @Max(value = 20, message = "At most 20 rebuys")
    Integer maxRebuys,

    /** Price of the add-on; zero or absent for none. */
    @Min(value = 0, message = "The add-on price cannot be negative")
    Integer addOnAmount,

    /** Chips the add-on buys; defaults to a starting stack. */
    @Min(value = 0, message = "Add-on chips cannot be negative")
    Integer addOnChips,

    /** Re-entries per player (re-entry tournaments). */
    @Min(value = 1, message = "At least one re-entry")
    @Max(value = 10, message = "At most 10 re-entries")
    Integer maxReentries,

    /** Percentages for 1st, 2nd, ...; absent to size the payout to the field. */
    List<Integer> payoutStructure,

    /** Seats at each table: 2 (heads-up) to 9. Defaults to 9, or fewer for a small field. */
    @Min(value = 2, message = "A table needs at least 2 seats")
    @Max(value = 9, message = "A tournament table has at most 9 seats")
    Integer seatsPerTable,

    /** When the tournament starts by itself. Ignored for a Sit & Go. */
    Instant scheduledStartTime,

    /** When registration opens; absent to open it now. */
    Instant registrationOpensAt,

    /** Registration stays open through the end of this level. */
    @Min(value = 0, message = "Late registration levels cannot be negative")
    @Max(value = 20, message = "Late registration cannot run past level 20")
    Integer lateRegistrationLevels,

    /** A break after every this many levels. */
    @Min(value = 0, message = "Break interval cannot be negative")
    Integer breakEveryLevels,

    @Min(value = 1, message = "A break lasts at least a minute")
    @Max(value = 60, message = "A break lasts at most an hour")
    Integer breakDurationMinutes,

    /** Whether players can queue for a place once the tournament is full. */
    Boolean waitlistEnabled,

    /** Each entry's time bank, in seconds. */
    @Min(value = 0, message = "The time bank cannot be negative")
    @Max(value = 600, message = "The time bank is at most 10 minutes")
    Integer timeBankSeconds
) {

    /** One level of a custom blind structure. */
    public record BlindLevelRequest(
        @Min(value = 1, message = "A small blind is at least 1") int smallBlind,
        @Min(value = 1, message = "A big blind is at least 1") int bigBlind,
        /** 0 for none, or the big blind: antes are big-blind antes. */
        @Min(value = 0, message = "An ante cannot be negative") int ante) {
    }

    public static Builder builder(String name, TournamentType type) {
        return new Builder(name, type);
    }

    public static CreateTournamentRequest sitAndGo(String name, int buyIn) {
        return builder(name, TournamentType.SIT_AND_GO).players(6, 6).buyIn(buyIn).blinds("TURBO").build();
    }

    public static CreateTournamentRequest freezeout(String name, int buyIn, int maxPlayers) {
        return builder(name, TournamentType.FREEZEOUT).players(2, maxPlayers).buyIn(buyIn).build();
    }

    public static CreateTournamentRequest rebuy(String name, int buyIn, int maxPlayers) {
        return builder(name, TournamentType.REBUY).players(2, maxPlayers).buyIn(buyIn)
                .rebuys(buyIn, 6, 3).addOn(buyIn, null).build();
    }

    public static CreateTournamentRequest reentry(String name, int buyIn, int maxPlayers, int maxReentries) {
        return builder(name, TournamentType.REENTRY).players(2, maxPlayers).buyIn(buyIn)
                .lateRegistration(3).reentries(maxReentries).build();
    }

    /** Settings with sensible defaults, for code and tests that set only a few. */
    public static final class Builder {
        private final String name;
        private final TournamentType type;
        private String description;
        private int startingChips = 1500;
        private int minPlayers = 2;
        private int maxPlayers = 9;
        private int buyIn = 100;
        private String blindStructureType;
        private Integer levelDurationMinutes;
        private List<BlindLevelRequest> blindLevels;
        private Integer rebuyAmount;
        private Integer rebuyDeadlineLevel;
        private Integer maxRebuys;
        private Integer addOnAmount;
        private Integer addOnChips;
        private Integer maxReentries;
        private List<Integer> payoutStructure;
        private Integer seatsPerTable;
        private Instant scheduledStartTime;
        private Instant registrationOpensAt;
        private Integer lateRegistrationLevels;
        private Integer breakEveryLevels;
        private Integer breakDurationMinutes;
        private Boolean waitlistEnabled;
        private Integer timeBankSeconds;

        private Builder(String name, TournamentType type) {
            this.name = name;
            this.type = type;
        }

        public Builder description(String value) { this.description = value; return this; }
        public Builder startingChips(int value) { this.startingChips = value; return this; }
        public Builder players(int min, int max) { this.minPlayers = min; this.maxPlayers = max; return this; }
        public Builder buyIn(int value) { this.buyIn = value; return this; }
        public Builder blinds(String structure) { this.blindStructureType = structure; return this; }
        public Builder levelMinutes(Integer value) { this.levelDurationMinutes = value; return this; }
        public Builder blindLevels(List<BlindLevelRequest> value) { this.blindLevels = value; return this; }
        public Builder rebuys(Integer price, Integer deadlineLevel, Integer max) {
            this.rebuyAmount = price; this.rebuyDeadlineLevel = deadlineLevel; this.maxRebuys = max; return this;
        }
        public Builder addOn(Integer price, Integer chips) { this.addOnAmount = price; this.addOnChips = chips; return this; }
        public Builder reentries(Integer value) { this.maxReentries = value; return this; }
        public Builder payouts(List<Integer> value) { this.payoutStructure = value; return this; }
        public Builder seats(Integer value) { this.seatsPerTable = value; return this; }
        public Builder scheduledStart(Instant value) { this.scheduledStartTime = value; return this; }
        public Builder registrationOpens(Instant value) { this.registrationOpensAt = value; return this; }
        public Builder lateRegistration(Integer levels) { this.lateRegistrationLevels = levels; return this; }
        public Builder breaks(Integer every, Integer minutes) {
            this.breakEveryLevels = every; this.breakDurationMinutes = minutes; return this;
        }
        public Builder waitlist(boolean enabled) { this.waitlistEnabled = enabled; return this; }
        public Builder timeBank(Integer seconds) { this.timeBankSeconds = seconds; return this; }

        public CreateTournamentRequest build() {
            return new CreateTournamentRequest(name, description, type, startingChips, minPlayers, maxPlayers, buyIn,
                    blindStructureType, levelDurationMinutes, blindLevels, rebuyAmount, rebuyDeadlineLevel, maxRebuys,
                    addOnAmount, addOnChips, maxReentries, payoutStructure, seatsPerTable, scheduledStartTime,
                    registrationOpensAt, lateRegistrationLevels, breakEveryLevels, breakDurationMinutes,
                    waitlistEnabled, timeBankSeconds);
        }
    }
}
