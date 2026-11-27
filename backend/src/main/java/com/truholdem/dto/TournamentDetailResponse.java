package com.truholdem.dto;

import com.truholdem.model.*;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

/**
 * Everything a tournament lobby or a player's table needs to show about a tournament, in
 * one payload: its rules, where the clock is, the prizes, the tables and the standings.
 *
 * <p>Clock figures are sent as seconds remaining rather than as timestamps, for the same
 * reason the table's turn clock is: a client's clock is not the server's.
 *
 * <p>{@code stateVersion} is the number of the tournament's latest event: a client holding a
 * state with a higher number has newer data and keeps it.
 */
public record TournamentDetailResponse(
    UUID id,
    String name,
    String description,
    TournamentType type,
    TournamentStatus status,
    long stateVersion,
    UUID createdByUserId,
    String createdByName,
    /** Entries so far (each re-entry is one). */
    int registeredPlayers,
    int uniquePlayers,
    int playersRemaining,
    int minPlayers,
    int maxPlayers,
    int seatsPerTable,
    int currentLevel,
    BlindLevelInfo currentBlinds,
    BlindLevelInfo nextBlinds,
    long secondsToNextLevel,
    int levelDurationMinutes,
    List<BlindLevelInfo> blindLevels,
    /** Breaks: every N levels (0 for none), how long, and time left in the current one. */
    int breakEveryLevels,
    int breakDurationMinutes,
    long secondsLeftInBreak,
    boolean onBreak,
    boolean handForHand,
    boolean finalTablePending,
    Instant scheduledStartTime,
    Instant registrationOpensAt,
    /** Whether a new player could register right now. */
    boolean registrationOpen,
    int lateRegistrationLevels,
    boolean lateRegistrationOpen,
    int startingChips,
    int averageStack,
    int chipLeaderStack,
    String chipLeaderName,
    int buyIn,
    int prizePool,
    /** True once the field is final: the pool and the payouts below no longer change. */
    boolean payoutsFinal,
    List<Integer> payoutStructure,
    List<PayoutInfo> payouts,
    int paidPositions,
    int rebuyAmount,
    int rebuyDeadlineLevel,
    int maxRebuys,
    boolean rebuyPeriodOpen,
    int addOnAmount,
    int addOnChips,
    boolean addOnWindowOpen,
    int maxReentries,
    int totalRebuys,
    int totalAddOns,
    boolean waitlistEnabled,
    int waitlistCount,
    int timeBankSeconds,
    int tableCount,
    List<TableSummaryDto> tables,
    List<LeaderboardEntryDto> players,
    Instant createdAt,
    Instant startTime,
    Instant endTime,
    String duration
) {
    public static TournamentDetailResponse from(Tournament tournament) {
        Instant now = Instant.now();
        BlindLevel current = tournament.getCurrentBlindLevel();
        BlindLevel next = tournament.getBlindStructure().getLevelAt(tournament.getCurrentLevel() + 1);
        String chipLeaderName = null;
        int chipLeaderStack = 0;
        var chipLeader = tournament.getChipLeader();
        if (chipLeader.isPresent()) {
            chipLeaderName = chipLeader.get().getPlayerName();
            chipLeaderStack = chipLeader.get().getCurrentChips() + chipLeader.get().getPendingChips();
        }
        String durationStr = null;
        if (tournament.getStartTime() != null) {
            Instant until = tournament.getEndTime() != null ? tournament.getEndTime() : now;
            Duration d = Duration.between(tournament.getStartTime(), until);
            durationStr = String.format("%d:%02d:%02d", d.toHours(), d.toMinutesPart(), d.toSecondsPart());
        }
        List<TournamentTable> activeTables = tournament.getActiveTables();
        Map<UUID, Integer> tableNumberByPlayer = new HashMap<>();
        Map<UUID, UUID> tableIdByPlayer = new HashMap<>();
        activeTables.forEach(t -> t.getPlayerIds().forEach(p -> {
            tableNumberByPlayer.put(p, t.getTableNumber());
            tableIdByPlayer.put(p, t.getId());
        }));
        List<TournamentRegistration> standings = tournament.getRegistrations().stream()
                .sorted(TournamentRegistration.standingsOrder())
                .toList();
        List<LeaderboardEntryDto> players = IntStream.range(0, standings.size())
                .mapToObj(i -> {
                    TournamentRegistration reg = standings.get(i);
                    boolean active = reg.isActive();
                    return LeaderboardEntryDto.from(reg, i + 1,
                            active ? tableIdByPlayer.get(reg.getPlayerId()) : null,
                            active ? tableNumberByPlayer.get(reg.getPlayerId()) : null);
                })
                .toList();
        List<Integer> payoutPercentages = tournament.getPayoutStructure();
        List<PayoutInfo> payouts = IntStream.range(0, payoutPercentages.size())
                .mapToObj(i -> new PayoutInfo(i + 1, payoutPercentages.get(i),
                        tournament.calculatePrizeForPosition(i + 1)))
                .toList();
        List<BlindLevelInfo> levels = tournament.getBlindStructure().getLevels().stream()
                .map(l -> BlindLevelInfo.from(l, l.getLevel()))
                .toList();
        return new TournamentDetailResponse(
            tournament.getId(),
            tournament.getName(),
            tournament.getDescription(),
            tournament.getTournamentType(),
            tournament.getStatus(),
            tournament.getEventSequence(),
            tournament.getCreatedByUserId(),
            tournament.getCreatedByName(),
            tournament.getEntryCount(),
            tournament.getUniquePlayerCount(),
            tournament.getPlayersRemaining(),
            tournament.getMinPlayers(),
            tournament.getMaxPlayers(),
            tournament.getSeatsPerTable(),
            tournament.getCurrentLevel(),
            BlindLevelInfo.from(current, tournament.getCurrentLevel()),
            BlindLevelInfo.from(next, tournament.getCurrentLevel() + 1),
            tournament.getSecondsLeftInLevel(now),
            tournament.getBlindStructure().getLevelDurationMinutes(),
            levels,
            tournament.getBreakEveryLevels(),
            tournament.getBreakDurationMinutes(),
            tournament.getSecondsLeftInBreak(now),
            tournament.getStatus() == TournamentStatus.ON_BREAK
                    || (tournament.getStatus() == TournamentStatus.PAUSED && tournament.isPausedOnBreak()),
            tournament.isHandForHand(),
            tournament.isFinalTablePending(),
            tournament.getScheduledStartTime(),
            tournament.getRegistrationOpensAt(),
            tournament.registrationProblem(now).isEmpty(),
            tournament.getLateRegistrationLevels(),
            tournament.getStatus().isInProgress() && tournament.isLateRegistrationOpen(),
            tournament.getStartingChips(),
            tournament.getAverageStack(),
            chipLeaderStack,
            chipLeaderName,
            tournament.getBuyIn(),
            tournament.getPrizePool(),
            tournament.isFieldFinalized(),
            payoutPercentages,
            payouts,
            tournament.getPaidPositions(),
            tournament.getRebuyAmount(),
            tournament.getRebuyDeadlineLevel(),
            tournament.getMaxRebuys(),
            tournament.isRebuyPeriodOpen(),
            tournament.getAddOnAmount(),
            tournament.offersAddOn() ? tournament.getAddOnChips() : 0,
            tournament.isAddOnWindowOpen(),
            tournament.getMaxReentries(),
            tournament.getTotalRebuys(),
            tournament.getTotalAddOns(),
            tournament.isWaitlistEnabled(),
            tournament.getWaitlist().size(),
            tournament.getTimeBankSeconds(),
            activeTables.size(),
            activeTables.stream().map(TableSummaryDto::from).toList(),
            players,
            tournament.getCreatedAt(),
            tournament.getStartTime(),
            tournament.getEndTime(),
            durationStr
        );
    }

    public record BlindLevelInfo(
        int level,
        int smallBlind,
        int bigBlind,
        /** The big-blind ante: paid once, by the big blind, for the table (0 for none). */
        int ante
    ) {
        public static BlindLevelInfo from(BlindLevel level, int levelNumber) {
            return new BlindLevelInfo(
                levelNumber,
                level.getSmallBlind(),
                level.getBigBlind(),
                level.getAnte()
            );
        }
    }

    /** One paid place: its percentage of the pool and what that is worth (final once the field is). */
    public record PayoutInfo(int position, int percentage, int amount) {
    }

    /**
     * A table of the tournament. {@code gameId} is the poker table it is dealt at -- the id
     * a client opens to watch or play it.
     */
    public record TableSummaryDto(
        UUID id,
        UUID gameId,
        int tableNumber,
        int playerCount,
        boolean isFinalTable,
        List<UUID> playerIds
    ) {
        public static TableSummaryDto from(TournamentTable table) {
            return new TableSummaryDto(
                table.getId(),
                table.getGameId(),
                table.getTableNumber(),
                table.getPlayerCount(),
                table.isFinalTable(),
                List.copyOf(table.getPlayerIds())
            );
        }
    }
}
