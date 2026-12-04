package com.truholdem.dto;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import com.truholdem.model.HandSettlement;
import com.truholdem.model.HandViewer;

/**
 * A hand's permanent settlement record, to read: every seat (what it put in, got back and won,
 * and its answer to running the board twice), every chip given back and why, every pot with
 * who could win it and each share paid from it run by run, and the board of each run.
 *
 * <p>Two ways to see it. An administrator sees all of it ({@link #forAdmin}). A player who was
 * in the hand sees it as the table did ({@link #forPlayer}): their own cards and those the
 * table was shown, nobody else's.
 */
public record HandSettlementDto(
        UUID id,
        UUID gameId,
        /** The table's name, while the table exists; null once it is gone. */
        String tableName,
        int handNumber,
        UUID tournamentId,
        Instant settledAt,
        /** SHOWDOWN, UNCONTESTED or ABANDONED. */
        String outcome,
        int smallBlind,
        int bigBlind,
        int ante,
        int buttonSeat,
        /** How many boards the pots were played on: 1, or 2 when the board was run twice. */
        int runCount,
        /** Why "run it once, or twice?" closed: ALL_TWICE, ONCE, LEFT or TIME_UP; null when nobody was asked. */
        String runItOutcome,
        int totalInPot,
        int totalRefunded,
        int totalRake,
        int totalPaid,
        String summary,
        List<SeatDto> seats,
        List<RefundDto> refunds,
        List<PotDto> pots,
        List<RunDto> runs) {

    /**
     * A seat dealt into the hand.
     *
     * @param holeCards   "Ah Kd"; null when the reader may not see them
     * @param runItChoice ONCE, TWICE, NO_ANSWER or LEFT; null when the seat was not asked
     * @param mine        whether the reader played this seat
     */
    public record SeatDto(UUID playerId, String playerName, int seatPosition, int putIn, int deadMoney,
                          int refunded, int won, int net, boolean folded, boolean allIn, String holeCards,
                          boolean shown, String runItChoice, boolean mine) {
    }

    /** Chips given back to a seat, and why: UNCALLED or UNWINNABLE. */
    public record RefundDto(UUID playerId, String playerName, int amount, String reason) {
    }

    /**
     * A pot: the main pot (index 0) or a side pot.
     *
     * @param eligible  the names of the seats that could win it
     * @param runShares what each run's share of it came to, after any rake
     * @param payouts   each winner's share of it on each run
     */
    public record PotDto(int index, int amount, int rake, boolean contested, List<String> eligible,
                         List<RunShareDto> runShares, List<PayoutDto> payouts) {
    }

    /** What one run's share of a pot came to. */
    public record RunShareDto(int run, int amount) {
    }

    /** One winner's share of a pot on one run, and the hand that took it (null when no cards were needed). */
    public record PayoutDto(int run, UUID playerId, String playerName, int amount, String hand) {
    }

    /** The board one run was played on: "9h 9d 9c 9s 5h". */
    public record RunDto(int run, String board) {
    }

    /** Everything, every seat's cards included: for administrators. */
    public static HandSettlementDto forAdmin(HandSettlement record, String tableName) {
        return of(record, tableName, seat -> true, seat -> false);
    }

    /**
     * As a player who was in the hand may see it: their own cards, and those the table was
     * shown as the hand ended.
     */
    public static HandSettlementDto forPlayer(HandSettlement record, String tableName, HandViewer viewer) {
        Predicate<HandSettlement.Seat> mine = seat -> viewer.played(seat.getUserId(), seat.getPlayerName());
        return of(record, tableName, seat -> seat.isShown() || mine.test(seat), mine);
    }

    private static HandSettlementDto of(HandSettlement record, String tableName,
                                        Predicate<HandSettlement.Seat> cardsVisible,
                                        Predicate<HandSettlement.Seat> mine) {
        Map<UUID, String> names = new LinkedHashMap<>();
        record.getSeats().forEach(seat -> names.put(seat.getPlayerId(), seat.getPlayerName()));

        List<SeatDto> seats = record.getSeats().stream()
                .map(seat -> new SeatDto(seat.getPlayerId(), seat.getPlayerName(), seat.getSeatPosition(),
                        seat.getLiveContribution(), seat.getDeadContribution(), seat.getRefunded(), seat.getWon(),
                        seat.getNet(), seat.isFolded(), seat.isAllIn(),
                        cardsVisible.test(seat) && seat.getHoleCards() != null && !seat.getHoleCards().isBlank()
                                ? seat.getHoleCards() : null,
                        seat.isShown(),
                        seat.getRunItChoice() == null ? null : seat.getRunItChoice().name(),
                        mine.test(seat)))
                .toList();
        List<RefundDto> refunds = record.getRefunds().stream()
                .map(r -> new RefundDto(r.getPlayerId(), names.get(r.getPlayerId()), r.getAmount(), r.getReason().name()))
                .toList();
        List<PotDto> pots = record.getPots().stream()
                .map(pot -> {
                    List<HandSettlement.PayoutRecord> paid = record.getPayouts().stream()
                            .filter(p -> p.getPotIndex() == pot.getPotIndex())
                            .toList();
                    Map<Integer, Integer> perRun = new LinkedHashMap<>();
                    for (int run = 1; run <= Math.max(1, record.getRunCount()); run++) {
                        perRun.put(run, 0);
                    }
                    paid.forEach(p -> perRun.merge(p.getRunNumber(), p.getAmount(), Integer::sum));
                    return new PotDto(pot.getPotIndex(), pot.getAmount(), pot.getRake(), pot.isContested(),
                            pot.getEligible().stream().map(id -> names.getOrDefault(id, id.toString())).toList(),
                            perRun.entrySet().stream().map(e -> new RunShareDto(e.getKey(), e.getValue())).toList(),
                            paid.stream().map(p -> new PayoutDto(p.getRunNumber(), p.getPlayerId(),
                                    names.get(p.getPlayerId()), p.getAmount(), p.getHandDescription())).toList());
                })
                .toList();
        List<RunDto> runs = record.getRuns().stream()
                .map(r -> new RunDto(r.getRunNumber(), r.getBoard()))
                .toList();
        return new HandSettlementDto(record.getId(), record.getGameId(), tableName, record.getHandNumber(),
                record.getTournamentId(), record.getSettledAt(), record.getOutcome().name(), record.getSmallBlind(),
                record.getBigBlind(), record.getAnte(), record.getButtonSeat(), record.getRunCount(),
                record.getRunItOutcome() == null ? null : record.getRunItOutcome().name(),
                record.getTotalInPot(), record.getTotalRefunded(), record.getTotalRake(), record.getTotalPaid(),
                record.getSummary(), seats, refunds, pots, runs);
    }
}
