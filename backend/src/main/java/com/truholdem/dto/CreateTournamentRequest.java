package com.truholdem.dto;

import com.truholdem.model.TournamentType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;


public record CreateTournamentRequest(

    @NotBlank(message = "Tournament name is required")
    @Size(min = 3, max = 100, message = "Name must be between 3 and 100 characters")
    String name,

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

    /** TURBO, STANDARD or DEEP. */
    String blindStructureType,

    /** Overrides the structure's level length. */
    @Min(value = 1, message = "Levels must last at least a minute")
    @Max(value = 120, message = "Levels cannot last more than two hours")
    Integer levelDurationMinutes,


    Integer rebuyAmount,
    Integer rebuyDeadlineLevel,
    Integer maxRebuys,

    /** Price of the add-on; zero or absent for none. */
    Integer addOnAmount,


    Integer bountyAmount,

    /** Percentages for 1st, 2nd, ...; absent to size the payout to the field. */
    List<Integer> payoutStructure,

    /** Seats at each table: 2 (heads-up) to 9. Defaults to 9, or fewer for a small field. */
    @Min(value = 2, message = "A table needs at least 2 seats")
    @Max(value = 9, message = "A tournament table has at most 9 seats")
    Integer seatsPerTable,

    /** When the tournament starts by itself. Ignored for a Sit & Go. */
    Instant scheduledStartTime,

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

    /** Chips the add-on buys; defaults to a starting stack. */
    Integer addOnChips
) {


    public static CreateTournamentRequest sitAndGo(String name, int buyIn) {
        return new CreateTournamentRequest(
            name,
            TournamentType.SIT_AND_GO,
            1500,
            6,
            9,
            buyIn,
            "TURBO",
            null, null, null, null, null, null, null,
            null, null, null, null, null, null
        );
    }


    public static CreateTournamentRequest freezeout(String name, int buyIn, int maxPlayers) {
        return new CreateTournamentRequest(
            name,
            TournamentType.FREEZEOUT,
            1500,
            Math.min(10, maxPlayers),
            maxPlayers,
            buyIn,
            "STANDARD",
            null, null, null, null, null, null, null,
            null, null, null, null, null, null
        );
    }


    public static CreateTournamentRequest rebuy(String name, int buyIn, int maxPlayers) {
        return new CreateTournamentRequest(
            name,
            TournamentType.REBUY,
            1500,
            Math.min(10, maxPlayers),
            maxPlayers,
            buyIn,
            "STANDARD",
            null,
            buyIn,
            6,
            3,
            buyIn,
            null,
            null,
            null, null, null, null, null, null
        );
    }


    public static CreateTournamentRequest bounty(String name, int buyIn, int bountyAmount, int maxPlayers) {
        return new CreateTournamentRequest(
            name,
            TournamentType.BOUNTY,
            1500,
            Math.min(10, maxPlayers),
            maxPlayers,
            buyIn,
            "STANDARD",
            null, null, null, null, null,
            bountyAmount,
            null,
            null, null, null, null, null, null
        );
    }
}
