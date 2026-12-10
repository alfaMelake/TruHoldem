package com.truholdem.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * The permanent, structured record of how one hand was settled: written once, in the same
 * transaction as the payout itself, and never changed or overwritten afterwards.
 *
 * <p>One row per (table, hand number) -- the unique key is what makes a second settlement of
 * the same hand impossible even if two got as far as the database. Alongside it:
 * <ul>
 *   <li><b>seats</b> -- every seat dealt in: what it put in (bets and dead money), what came
 *       back to it, what it won, its cards, whether they were shown, and its answer to running
 *       the board twice;</li>
 *   <li><b>refunds</b> -- every chip given back, and why (uncalled, unwinnable);</li>
 *   <li><b>pots</b> -- the main pot and each side pot: amount, rake, and who could win it;</li>
 *   <li><b>payouts</b> -- every share of every pot, by run, with the hand that took it;</li>
 *   <li><b>runs</b> -- the board of each run: one, or two when the board was run twice (and
 *       then {@code runItOutcome} says why the question closed).</li>
 * </ul>
 *
 * <p>The readable account of the same hand stays in the hand history; this is the record an
 * audit or a dispute is settled from. Nothing ever deletes it with its table.
 */
@Entity
@Table(name = "hand_settlements",
        uniqueConstraints = @UniqueConstraint(name = "uk_hand_settlements_game_hand",
                columnNames = {"game_id", "hand_number"}),
        indexes = @Index(name = "idx_hand_settlements_settled_at", columnList = "settled_at"))
public class HandSettlement {

    /** How the hand came to be settled. */
    public enum Outcome {
        /** Two or more seats reached the end, and cards decided at least one pot. */
        SHOWDOWN,
        /** Everybody else folded: one seat took what could be won without a card being shown. */
        UNCONTESTED,
        /** Nobody was left in the hand: every chip went back to whoever put it in. */
        ABANDONED
    }

    @Id
    private UUID id;

    @Column(name = "game_id", nullable = false)
    private UUID gameId;

    @Column(name = "hand_number", nullable = false)
    private int handNumber;

    @Column(name = "tournament_id")
    private UUID tournamentId;

    @Column(name = "settled_at", nullable = false)
    private Instant settledAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", nullable = false, length = 20)
    private Outcome outcome;

    @Column(name = "small_blind", nullable = false)
    private int smallBlind;

    @Column(name = "big_blind", nullable = false)
    private int bigBlind;

    @Column(name = "ante", nullable = false)
    private int ante;

    @Column(name = "button_seat", nullable = false)
    private int buttonSeat;

    /** How many boards the pots were played on: 1, or 2 when the players all in ran it twice. */
    @Column(name = "run_count", nullable = false)
    private int runCount;

    /**
     * Why the question "run it once, or twice?" closed as it did; null when nobody was asked.
     * Each seat's own part in it is on the seat.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "run_it_outcome", length = 16)
    private RunItOutcome runItOutcome;

    /** Everything the seats put in, bets and dead money, including what later came back. */
    @Column(name = "total_in_pot", nullable = false)
    private int totalInPot;

    @Column(name = "total_refunded", nullable = false)
    private int totalRefunded;

    @Column(name = "total_rake", nullable = false)
    private int totalRake;

    @Column(name = "total_paid", nullable = false)
    private int totalPaid;

    /** Whether the hand was played for free chips or for money. */
    @Enumerated(EnumType.STRING)
    @Column(name = "money_mode", length = 8, columnDefinition = "varchar(8) not null default 'PLAY'")
    private TableMoneyMode moneyMode = TableMoneyMode.PLAY;

    @Enumerated(EnumType.STRING)
    @Column(name = "game_type", length = 16, columnDefinition = "varchar(16) not null default 'NLHE'")
    private GameType gameType = GameType.NLHE;

    /** The rake rule the hand was raked by (the one in force when it was dealt); null for none. */
    @Column(name = "rake_rule_id")
    private UUID rakeRuleId;

    /** That rule's percentage, in basis points, and cap, in chips, as they were. */
    @Column(name = "rake_bp")
    private Integer rakeBp;

    @Column(name = "rake_cap")
    private Integer rakeCap;

    /** Everything in the pots played for: what the rake was worked out from. */
    @Column(name = "eligible_pot", columnDefinition = "integer not null default 0")
    private int eligiblePot;

    public TableMoneyMode getMoneyMode() { return moneyMode == null ? TableMoneyMode.PLAY : moneyMode; }
    public void setMoneyMode(TableMoneyMode moneyMode) { this.moneyMode = moneyMode; }
    public GameType getGameType() { return gameType == null ? GameType.NLHE : gameType; }
    public void setGameType(GameType gameType) { this.gameType = gameType; }
    public UUID getRakeRuleId() { return rakeRuleId; }
    public Integer getRakeBp() { return rakeBp; }
    public Integer getRakeCap() { return rakeCap; }
    public int getEligiblePot() { return eligiblePot; }

    /** Records the rule a hand was raked by, and what it was worked out from. */
    public void rakedBy(UUID ruleId, Integer bp, Integer cap, int eligible) {
        this.rakeRuleId = ruleId;
        this.rakeBp = bp;
        this.rakeCap = cap;
        this.eligiblePot = eligible;
    }

    /** The settlement in words, as the hand history has it. */
    @Column(name = "summary", length = 4000)
    private String summary;

    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "hand_settlement_seats", joinColumns = @JoinColumn(name = "settlement_id"))
    @OrderColumn(name = "entry_order")
    private List<Seat> seats = new ArrayList<>();

    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "hand_settlement_refunds", joinColumns = @JoinColumn(name = "settlement_id"))
    @OrderColumn(name = "entry_order")
    private List<Refund> refunds = new ArrayList<>();

    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "hand_settlement_pots", joinColumns = @JoinColumn(name = "settlement_id"))
    @OrderColumn(name = "entry_order")
    private List<PotRecord> pots = new ArrayList<>();

    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "hand_settlement_payouts", joinColumns = @JoinColumn(name = "settlement_id"))
    @OrderColumn(name = "entry_order")
    private List<PayoutRecord> payouts = new ArrayList<>();

    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "hand_settlement_runs", joinColumns = @JoinColumn(name = "settlement_id"))
    @OrderColumn(name = "entry_order")
    private List<Run> runs = new ArrayList<>();

    protected HandSettlement() {
    }

    public HandSettlement(Game game, Outcome outcome, Instant settledAt) {
        this.id = UUID.randomUUID();
        this.gameId = game.getId();
        this.handNumber = game.getHandNumber();
        this.tournamentId = game.getTournamentId();
        this.settledAt = settledAt;
        this.outcome = outcome;
        this.smallBlind = game.getSmallBlind();
        this.bigBlind = game.getBigBlind();
        this.ante = game.getAnte();
        this.buttonSeat = game.getButtonSeatPosition();
        this.runCount = 1;
        this.moneyMode = game.isRealMoney() ? TableMoneyMode.REAL : TableMoneyMode.PLAY;
        this.gameType = game.getGameType();
    }

    /** "Ah Kd 7c": cards as a record keeps them. */
    public static String cards(List<Card> cards) {
        if (cards == null) {
            return "";
        }
        return cards.stream().map(HandSettlement::card).collect(Collectors.joining(" "));
    }

    private static String card(Card card) {
        String value = switch (card.getValue()) {
            case ACE -> "A";
            case KING -> "K";
            case QUEEN -> "Q";
            case JACK -> "J";
            case TEN -> "T";
            default -> String.valueOf(card.getValue().getStrength());
        };
        String suit = switch (card.getSuit()) {
            case SPADES -> "s";
            case HEARTS -> "h";
            case DIAMONDS -> "d";
            case CLUBS -> "c";
        };
        return value + suit;
    }

    // ----------------------------------------------------------------- parts --

    /** A seat dealt into the hand: what it put in, got back and won. */
    @Embeddable
    public static class Seat {
        @Column(name = "player_id", nullable = false)
        private UUID playerId;
        @Column(name = "user_id")
        private UUID userId;
        @Column(name = "player_name", nullable = false, length = 100)
        private String playerName;
        @Column(name = "seat_position", nullable = false)
        private int seatPosition;
        /** Its bets in the hand, before anything came back. */
        @Column(name = "live_contribution", nullable = false)
        private int liveContribution;
        @Column(name = "dead_contribution", nullable = false)
        private int deadContribution;
        @Column(name = "refunded", nullable = false)
        private int refunded;
        @Column(name = "won", nullable = false)
        private int won;
        @Column(name = "folded", nullable = false)
        private boolean folded;
        @Column(name = "all_in", nullable = false)
        private boolean allIn;
        @Column(name = "hole_cards", length = 20)
        private String holeCards;
        /** Whether the table saw these cards as the hand ended. */
        @Column(name = "shown", nullable = false)
        private boolean shown;
        /**
         * The seat's part in "run it once, or twice?": its answer, LEFT or NO_ANSWER; null
         * when it was not asked.
         */
        @Enumerated(EnumType.STRING)
        @Column(name = "run_it_choice", length = 16)
        private RunItChoice runItChoice;

        protected Seat() {
        }

        public Seat(Player player, int liveContribution, int deadContribution, int refunded, int won, boolean shown) {
            this.playerId = player.getId();
            this.userId = player.getUserId();
            this.playerName = player.getName();
            this.seatPosition = player.getSeatPosition();
            this.liveContribution = liveContribution;
            this.deadContribution = deadContribution;
            this.refunded = refunded;
            this.won = won;
            this.folded = player.isFolded();
            this.allIn = player.isAllIn();
            this.holeCards = cards(player.getHand());
            this.shown = shown;
            this.runItChoice = player.getRunItChoice();
        }

        public UUID getPlayerId() { return playerId; }
        public UUID getUserId() { return userId; }
        public String getPlayerName() { return playerName; }
        public int getSeatPosition() { return seatPosition; }
        public int getLiveContribution() { return liveContribution; }
        public int getDeadContribution() { return deadContribution; }
        public int getRefunded() { return refunded; }
        public int getWon() { return won; }
        public boolean isFolded() { return folded; }
        public boolean isAllIn() { return allIn; }
        public String getHoleCards() { return holeCards; }
        public boolean isShown() { return shown; }
        public RunItChoice getRunItChoice() { return runItChoice; }

        /** What the hand did to this seat's stack: won and given back, less everything it put in. */
        public int getNet() {
            return won + refunded - liveContribution - deadContribution;
        }
    }

    /** Chips given back to a seat, and why. */
    @Embeddable
    public static class Refund {
        @Column(name = "player_id", nullable = false)
        private UUID playerId;
        @Column(name = "amount", nullable = false)
        private int amount;
        @Enumerated(EnumType.STRING)
        @Column(name = "reason", nullable = false, length = 20)
        private Pots.RefundReason reason;

        protected Refund() {
        }

        public Refund(UUID playerId, int amount, Pots.RefundReason reason) {
            this.playerId = playerId;
            this.amount = amount;
            this.reason = reason;
        }

        public UUID getPlayerId() { return playerId; }
        public int getAmount() { return amount; }
        public Pots.RefundReason getReason() { return reason; }
    }

    /** A main or side pot: its chips, the rake taken from it, and who could win it. */
    @Embeddable
    public static class PotRecord {
        @Column(name = "pot_index", nullable = false)
        private int potIndex;
        @Column(name = "amount", nullable = false)
        private int amount;
        @Column(name = "rake", nullable = false)
        private int rake;
        @Column(name = "contested", nullable = false)
        private boolean contested;
        /** The seats that could win it, by player id, comma separated. */
        @Column(name = "eligible", nullable = false, length = 400)
        private String eligible;

        protected PotRecord() {
        }

        public PotRecord(int potIndex, int amount, int rake, boolean contested, List<UUID> eligible) {
            this.potIndex = potIndex;
            this.amount = amount;
            this.rake = rake;
            this.contested = contested;
            this.eligible = eligible.stream().map(UUID::toString).collect(Collectors.joining(","));
        }

        public int getPotIndex() { return potIndex; }
        public int getAmount() { return amount; }
        public int getRake() { return rake; }
        public boolean isContested() { return contested; }

        public List<UUID> getEligible() {
            if (eligible == null || eligible.isBlank()) {
                return List.of();
            }
            return java.util.Arrays.stream(eligible.split(",")).map(UUID::fromString).toList();
        }
    }

    /** One seat's share of one pot on one run. */
    @Embeddable
    public static class PayoutRecord {
        @Column(name = "run_number", nullable = false)
        private int runNumber;
        @Column(name = "pot_index", nullable = false)
        private int potIndex;
        @Column(name = "player_id", nullable = false)
        private UUID playerId;
        @Column(name = "amount", nullable = false)
        private int amount;
        @Column(name = "hand_description", length = 100)
        private String handDescription;

        protected PayoutRecord() {
        }

        public PayoutRecord(int runNumber, int potIndex, UUID playerId, int amount, String handDescription) {
            this.runNumber = runNumber;
            this.potIndex = potIndex;
            this.playerId = playerId;
            this.amount = amount;
            this.handDescription = handDescription;
        }

        public int getRunNumber() { return runNumber; }
        public int getPotIndex() { return potIndex; }
        public UUID getPlayerId() { return playerId; }
        public int getAmount() { return amount; }
        public String getHandDescription() { return handDescription; }
    }

    /** The board one run was played on. */
    @Embeddable
    public static class Run {
        @Column(name = "run_number", nullable = false)
        private int runNumber;
        @Column(name = "board", nullable = false, length = 20)
        private String board;

        protected Run() {
        }

        public Run(int runNumber, List<Card> board) {
            this.runNumber = runNumber;
            this.board = cards(board);
        }

        public int getRunNumber() { return runNumber; }
        public String getBoard() { return board; }
    }

    // ------------------------------------------------------------- accessors --

    public UUID getId() { return id; }
    public UUID getGameId() { return gameId; }
    public int getHandNumber() { return handNumber; }
    public UUID getTournamentId() { return tournamentId; }
    public Instant getSettledAt() { return settledAt; }
    public Outcome getOutcome() { return outcome; }
    public int getSmallBlind() { return smallBlind; }
    public int getBigBlind() { return bigBlind; }
    public int getAnte() { return ante; }
    public int getButtonSeat() { return buttonSeat; }
    public int getRunCount() { return runCount; }
    public RunItOutcome getRunItOutcome() { return runItOutcome; }
    public int getTotalInPot() { return totalInPot; }
    public int getTotalRefunded() { return totalRefunded; }
    public int getTotalRake() { return totalRake; }
    public int getTotalPaid() { return totalPaid; }
    public String getSummary() { return summary; }
    public List<Seat> getSeats() { return seats; }
    public List<Refund> getRefunds() { return refunds; }
    public List<PotRecord> getPots() { return pots; }
    public List<PayoutRecord> getPayouts() { return payouts; }
    public List<Run> getRuns() { return runs; }

    public void setRunCount(int runCount) { this.runCount = runCount; }
    public void setRunItOutcome(RunItOutcome runItOutcome) { this.runItOutcome = runItOutcome; }
    public void setTotalInPot(int totalInPot) { this.totalInPot = totalInPot; }
    public void setTotalRefunded(int totalRefunded) { this.totalRefunded = totalRefunded; }
    public void setTotalRake(int totalRake) { this.totalRake = totalRake; }
    public void setTotalPaid(int totalPaid) { this.totalPaid = totalPaid; }

    public void setSummary(String summary) {
        this.summary = summary == null || summary.length() <= 4000 ? summary : summary.substring(0, 4000);
    }

    /**
     * Whether this record adds up: every chip put in was given back, raked or paid out --
     * exactly once -- and every pot's runs and rake make the pot.
     */
    public boolean balances() {
        int seatsIn = seats.stream().mapToInt(s -> s.getLiveContribution() + s.getDeadContribution()).sum();
        int seatsBack = seats.stream().mapToInt(Seat::getRefunded).sum();
        int seatsWon = seats.stream().mapToInt(Seat::getWon).sum();
        int refunded = refunds.stream().mapToInt(Refund::getAmount).sum();
        int paid = payouts.stream().mapToInt(PayoutRecord::getAmount).sum();
        int potted = pots.stream().mapToInt(PotRecord::getAmount).sum();
        int raked = pots.stream().mapToInt(PotRecord::getRake).sum();
        return seatsIn == totalInPot
                && seatsBack == totalRefunded && refunded == totalRefunded
                && seatsWon == totalPaid && paid == totalPaid
                && raked == totalRake
                && potted == paid + raked
                && totalInPot == totalRefunded + totalPaid + totalRake;
    }
}
