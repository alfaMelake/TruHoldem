package com.truholdem.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Cash games as administrators see them. Chip amounts are chips (one chip is one birr); money is santim. */
public final class AdminCashDto {

    private AdminCashDto() {
    }

    /** One version of a rake rule. */
    public record RakeRule(UUID id, String scope, String gameType, UUID tableId, String tableName, int percentBp,
                           Integer capChips, int minPotChips, boolean noFlopNoDrop, boolean enabled,
                           Instant effectiveFrom, Instant supersededAt, String createdBy, String reason) {
    }

    /** The rules in force, and every version that ever was. */
    public record RakeRules(List<RakeRule> global, List<RakeRule> tables, List<RakeRule> history,
                            boolean realMoneyEnabled) {
    }

    // ------------------------------------------------------------------- overview --

    /**
     * The cash-game business at a glance. Live figures are now; hand and money figures are over
     * the range asked for (days in the reporting time zone). Rake and money come from the ledger.
     *
     * @param realMoneyInPlay santim behind every chip at real-money tables now
     * @param playChipsInPlay free chips on the free-chip tables now
     * @param utilization     occupied seats over seats at tables in service, now (0 to 1)
     */
    public record Overview(boolean realMoneyEnabled, int tables, int activeTables, int runningTables,
                           int occupiedSeats, int totalSeats, int playersSeated, long realMoneyInPlay,
                           long playChipsInPlay, double utilization, long handsInRange, long realHandsInRange,
                           double avgPlayersPerTable, double avgHandsPerTable, long rakeToday, long rakeThisWeek,
                           long rakeThisMonth, long rakeInRange, long rakeAllTime, LocalDate from, LocalDate to,
                           List<DayPoint> days) {
    }

    /** One day: hands, rake (santim), money brought to and taken from real-money tables, players. */
    public record DayPoint(LocalDate date, long hands, long realHands, long rake, long rakedHands, long buyIns,
                           long cashOuts, int activePlayers) {
    }

    // --------------------------------------------------------------------- tables --

    public record TableRow(UUID id, String name, String gameType, String moneyMode, String pendingMoneyMode,
                           boolean active, boolean acceptingPlayers, boolean lobby, String status, int smallBlind,
                           int bigBlind, int minBuyIn, int maxBuyIn, int maxSeats, int seated, long chipsInPlay,
                           int handNumber, long handsPlayed, long rakeCollected, int turnSeconds, Instant lastHandAt,
                           Instant createdAt, RakeRule ownRakeRule) {
    }

    // ----------------------------------------------------------------------- live --

    /** One seat as the monitor shows it: never its cards during a hand. */
    public record LiveSeat(int seat, UUID playerId, UUID userId, String name, int stack, int pendingTopUp, int bet,
                           boolean folded, boolean allIn, boolean sittingOut, boolean away, boolean leaving,
                           boolean toAct) {
    }

    public record LiveTable(UUID id, String name, String moneyMode, String status, String phase, int handNumber,
                            int pot, int currentBet, String toAct, Instant turnEndsAt, Instant handStartedAt,
                            Long handSeconds, int runCount, int smallBlind, int bigBlind, List<LiveSeat> seats) {
    }

    // -------------------------------------------------------------------- players --

    /**
     * A player's cash-game record. Money figures are real-money sessions only, in chips (birr).
     *
     * @param net cashed out less bought in, over finished real-money sessions
     */
    public record PlayerRow(UUID userId, String username, boolean active, Instant cashBlockedUntil,
                            String cashBlockReason, int tablesNow, long atTables, long sessions, long realBoughtIn,
                            long realCashedOut, long net, long hands, long rakeAttributed, Instant lastPlayedAt) {
    }

    public record SessionRow(UUID id, UUID tableId, String tableName, String moneyMode, String status,
                             Instant startedAt, Instant endedAt, int smallBlind, int bigBlind, long boughtIn,
                             int buyIns, long cashedOut, long net, String endReason) {
    }

    /** A seat the player holds now. */
    public record CurrentSeat(UUID tableId, String tableName, String moneyMode, int seat, int stack, int pendingTopUp,
                              boolean inHand, boolean away, boolean leaving) {
    }

    public record HandRow(UUID settlementId, UUID tableId, int handNumber, Instant settledAt, String moneyMode,
                          int totalInPot, int totalRake, int net) {
    }

    public record PlayerDetail(PlayerRow player, AdminWalletDto.PlayerWallet wallet, List<CurrentSeat> seats,
                               List<SessionRow> sessions, List<HandRow> recentHands) {
    }

    // -------------------------------------------------------------------- revenue --

    /** Rake taken, grouped one way: by a day, a table, a game type, or a player (attributed). */
    public record RevenueRow(String key, String label, long rake, long rakedHands) {
    }

    /**
     * The house's rake over a range, every figure from the ledger's rake transactions (by player:
     * from the per-hand attribution of those same transactions).
     */
    public record Revenue(LocalDate from, LocalDate to, long totalRake, long rakedHands, long handsPlayed,
                          long averageRakePerRakedHand, List<RevenueRow> byDay, List<RevenueRow> byTable,
                          List<RevenueRow> byGameType, List<RevenueRow> byPlayer) {
    }

    // -------------------------------------------------------------------- reports --

    /** One period: gameplay figures, then money figures (santim), kept apart. */
    public record ReportRow(String label, LocalDate from, LocalDate to, long hands, long realHands, int activePlayers,
                            int newPlayers, int returningPlayers, double seatUtilization, long buyIns, long cashOuts,
                            long rake, long rakedHands) {
    }

    public record Ranked(String key, String label, long value) {
    }

    public record Report(String period, LocalDate from, LocalDate to, List<ReportRow> rows, ReportRow total,
                         ReportRow previousTotal, long realMoneyInPlayNow, List<Ranked> mostActiveTables,
                         List<Ranked> mostActivePlayers) {
    }

    // ------------------------------------------------------------- hand timeline --

    public record HandAction(String player, String action, int amount, String street, java.time.LocalDateTime at) {
    }
}
