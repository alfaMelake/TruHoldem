package com.truholdem.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;


@Entity
@Table(name = "hand_histories", indexes = {
    @Index(name = "idx_hand_history_game", columnList = "gameId"),
    @Index(name = "idx_hand_history_played_at", columnList = "playedAt")
})
public class HandHistory {

    /** A blind posted: the chips count towards the poster's bet. */
    public static final String BLIND = "BLIND";

    /** An ante or a missed blind: the chips go into the pot and are nobody's bet. */
    public static final String DEAD_MONEY = "ANTE";

    /** The part of a bet nobody could call, given back. */
    public static final String UNCALLED = "UNCALLED";

    /**
     * A straddle: a blind raise to twice the bet, before the first action. The chips count
     * towards the straddler's bet, as a blind's do, and like a blind it is not chosen with
     * the cards in view.
     */
    public static final String STRADDLE = "STRADDLE";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private UUID gameId;

    /** The tournament the hand was played in, or null for a cash table. */
    @Column(name = "tournament_id")
    private UUID tournamentId;

    @Column(nullable = false)
    private int handNumber;

    @Column(nullable = false)
    private LocalDateTime playedAt;

    
    private int smallBlind;
    private int bigBlind;
    private int dealerPosition;

    
    private String winnerName;
    private String winningHandDescription;
    private int finalPot;

    /**
     * How the hand was settled, in words: chips given back because nobody matched them, then
     * each pot with who could win it and who was paid what. Enough to check, or replay, the
     * arithmetic of any hand.
     */
    @Column(name = "settlement", length = 4000)
    private String settlement;

    /**
     * How many boards the hand's pots were played on: one, or two when the players all in
     * agreed to run it twice. Run 1's board is {@link #board}, run 2's {@link #secondBoard};
     * {@link #results} says who won what on each.
     */
    @Column(name = "runout_count", nullable = false, columnDefinition = "integer not null default 1")
    private int runoutCount = 1;

    
    @ElementCollection
    @CollectionTable(name = "hand_history_players", joinColumns = @JoinColumn(name = "hand_history_id"))
    private List<HandHistoryPlayer> players = new ArrayList<>();

    
    @ElementCollection
    @CollectionTable(name = "hand_history_actions", joinColumns = @JoinColumn(name = "hand_history_id"))
    @OrderColumn(name = "action_order")
    private List<ActionRecord> actions = new ArrayList<>();

    
    /** The board: run 1's when the board was run twice. */
    @ElementCollection
    @CollectionTable(name = "hand_history_board", joinColumns = @JoinColumn(name = "hand_history_id"))
    @OrderColumn(name = "card_order")
    private List<CardRecord> board = new ArrayList<>();

    /**
     * Run 2's whole board, the cards both runs shared first, when the board was run twice;
     * empty otherwise (and for hands from before it was kept).
     */
    @ElementCollection
    @CollectionTable(name = "hand_history_second_board", joinColumns = @JoinColumn(name = "hand_history_id"))
    @OrderColumn(name = "card_order")
    private List<CardRecord> secondBoard = new ArrayList<>();

    /**
     * Who won what: every share of every pot, by run and pot, with the hand that took it. A
     * hand split between runs, pots or tied hands has a row for each winner of each. Empty for
     * hands from before it was kept.
     */
    @ElementCollection
    @CollectionTable(name = "hand_history_results", joinColumns = @JoinColumn(name = "hand_history_id"))
    @OrderColumn(name = "result_order")
    private List<ResultRecord> results = new ArrayList<>();


    public HandHistory() {}

    public HandHistory(Game game) {
        this.gameId = game.getId();
        this.tournamentId = game.getTournamentId();
        this.handNumber = game.getHandNumber();
        this.playedAt = LocalDateTime.now();
        this.smallBlind = game.getSmallBlind();
        this.bigBlind = game.getBigBlind();
        this.dealerPosition = game.getDealerPosition();

        
        for (Player player : game.getPlayers()) {
            this.players.add(new HandHistoryPlayer(player));
        }
    }

    
    public void recordAction(Player player, PlayerAction action, int amount, GamePhase phase) {
        record(player, action.name(), amount, phase);
    }

    /** What went into the pot before anybody acted. */
    public void recordPosts(Game game) {
        for (Player player : game.getPlayers()) {
            if (player.getHand().isEmpty()) {
                continue;
            }
            int dead = player.getHandStartChips() - player.getChips() - player.getBetAmount();
            if (player.getHandStartChips() > 0 && dead > 0) {
                record(player, DEAD_MONEY, dead, GamePhase.PRE_FLOP);
            }
            if (player.getBetAmount() > 0) {
                record(player, BLIND, player.getBetAmount(), GamePhase.PRE_FLOP);
            }
        }
    }

    public void recordUncalledBet(Player player, int amount, GamePhase phase) {
        record(player, UNCALLED, amount, phase);
    }

    /** A straddle of {@code amount} more chips, before the flop. */
    public void recordStraddle(Player player, int amount) {
        record(player, STRADDLE, amount, GamePhase.PRE_FLOP);
    }

    private void record(Player player, String action, int amount, GamePhase phase) {
        this.actions.add(new ActionRecord(
            player.getId(),
            player.getName(),
            action,
            amount,
            phase.name(),
            LocalDateTime.now()
        ));
    }

    /** How the hand came out for one player. */
    public void recordPlayerResult(Player player, int chipsBet, int chipsWon, boolean shown) {
        players.stream()
            .filter(p -> player.getId().equals(p.getPlayerId()))
            .findFirst()
            .ifPresent(p -> {
                p.setChipsBet(chipsBet);
                p.setChipsWon(chipsWon);
                p.setShown(shown);
            });
    }

    /** Whether a player was dealt cards in this hand, whatever has become of their seat since. */
    public boolean wasDealtIn(UUID playerId) {
        return players.stream()
            .anyMatch(p -> playerId.equals(p.getPlayerId()) && p.getHoleCard1Value() != null);
    }

    /** Chips a player put in that were nobody's bet: antes and missed blinds. */
    public int deadMoney(UUID playerId) {
        return actions.stream()
            .filter(a -> a.playerId().equals(playerId) && a.action().equals(DEAD_MONEY))
            .mapToInt(ActionRecord::amount)
            .sum();
    }

    /** Whether a player put chips in before the flop by choice: a blind is not one. */
    public boolean putInVoluntarily(UUID playerId) {
        return preFlop().stream().anyMatch(a -> a.playerId().equals(playerId) && switch (a.action()) {
            case "CALL" -> a.amount() > 0;
            case "BET", "RAISE", "ALL_IN" -> true;
            default -> false;
        });
    }

    /** Whether a player raised before the flop -- an all-in only where it was one. */
    public boolean raisedPreFlop(UUID playerId) {
        Map<UUID, Integer> bets = new HashMap<>();
        int highest = bigBlind;
        for (ActionRecord a : preFlop()) {
            if (a.action().equals(DEAD_MONEY) || a.action().equals(UNCALLED)) {
                continue;
            }
            int bet = bets.merge(a.playerId(), a.amount(), Integer::sum);
            boolean raise = switch (a.action()) {
                case "BET", "RAISE", "ALL_IN" -> bet > highest;
                default -> false;
            };
            if (raise && a.playerId().equals(playerId)) {
                return true;
            }
            highest = Math.max(highest, bet);
        }
        return false;
    }

    private List<ActionRecord> preFlop() {
        return actions.stream().filter(a -> GamePhase.PRE_FLOP.name().equals(a.phase())).toList();
    }

    public void recordCommunityCards(List<Card> cards) {
        for (Card card : cards) {
            if (this.board.stream().noneMatch(c -> 
                c.suit().equals(card.getSuit().name()) && 
                c.value().equals(card.getValue().name()))) {
                this.board.add(new CardRecord(card.getSuit().name(), card.getValue().name()));
            }
        }
    }

    /**
     * How the hand's pots were won: run 2's board when the board was run twice (empty when it
     * was not), and every share of every pot by run.
     */
    public void recordRunResults(List<Card> secondRun, List<ResultRecord> shares) {
        this.secondBoard.clear();
        for (Card card : secondRun) {
            this.secondBoard.add(new CardRecord(card.getSuit().name(), card.getValue().name()));
        }
        this.results.clear();
        this.results.addAll(shares);
    }

    /**
     * The hand's overall result, as one line: the player who won the most and with what, and
     * everything paid out. Every winner, by run and pot, is in {@link #results}.
     */
    public void recordResult(String winner, String handDesc, int pot) {
        this.winnerName = winner;
        this.winningHandDescription = handDesc;
        this.finalPot = pot;
    }

    
    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }

    public UUID getGameId() { return gameId; }
    public UUID getTournamentId() { return tournamentId; }
    public void setTournamentId(UUID tournamentId) { this.tournamentId = tournamentId; }
    public void setGameId(UUID gameId) { this.gameId = gameId; }

    public int getHandNumber() { return handNumber; }
    public void setHandNumber(int handNumber) { this.handNumber = handNumber; }

    public LocalDateTime getPlayedAt() { return playedAt; }
    public void setPlayedAt(LocalDateTime playedAt) { this.playedAt = playedAt; }

    public int getSmallBlind() { return smallBlind; }
    public void setSmallBlind(int smallBlind) { this.smallBlind = smallBlind; }

    public int getBigBlind() { return bigBlind; }
    public void setBigBlind(int bigBlind) { this.bigBlind = bigBlind; }

    public int getDealerPosition() { return dealerPosition; }
    public void setDealerPosition(int dealerPosition) { this.dealerPosition = dealerPosition; }

    public String getWinnerName() { return winnerName; }
    public void setWinnerName(String winnerName) { this.winnerName = winnerName; }

    public String getWinningHandDescription() { return winningHandDescription; }
    public void setWinningHandDescription(String winningHandDescription) { this.winningHandDescription = winningHandDescription; }

    public int getFinalPot() { return finalPot; }
    public String getSettlement() { return settlement; }
    public void setSettlement(String settlement) { this.settlement = settlement == null || settlement.length() <= 4000 ? settlement : settlement.substring(0, 4000); }
    public void setFinalPot(int finalPot) { this.finalPot = finalPot; }

    public int getRunoutCount() { return runoutCount; }
    public void setRunoutCount(int runoutCount) { this.runoutCount = runoutCount; }

    public List<HandHistoryPlayer> getPlayers() { return players; }
    public void setPlayers(List<HandHistoryPlayer> players) { this.players = players; }

    public List<ActionRecord> getActions() { return actions; }
    public void setActions(List<ActionRecord> actions) { this.actions = actions; }

    public List<CardRecord> getBoard() { return board; }
    public void setBoard(List<CardRecord> board) { this.board = board; }

    public List<CardRecord> getSecondBoard() { return secondBoard; }
    public void setSecondBoard(List<CardRecord> secondBoard) { this.secondBoard = secondBoard; }

    public List<ResultRecord> getResults() { return results; }
    public void setResults(List<ResultRecord> results) { this.results = results; }

    

    @Embeddable
    public static class HandHistoryPlayer {
        private UUID playerId;
        private String playerName;
        private int startingChips;
        private int seatPosition;
        private String holeCard1Suit;
        private String holeCard1Value;
        private String holeCard2Suit;
        private String holeCard2Value;

        /** The account that played the seat; null for hands from before it was kept. */
        private UUID userId;

        /** Whether the table was shown these cards as the hand ended. */
        @Column(name = "shown", columnDefinition = "boolean not null default false")
        private boolean shown;

        /** What the player put into the pot, and what they took out of it. */
        @Column(name = "chips_bet", columnDefinition = "integer not null default 0")
        private int chipsBet;

        @Column(name = "chips_won", columnDefinition = "integer not null default 0")
        private int chipsWon;

        public HandHistoryPlayer() {}

        public HandHistoryPlayer(Player player) {
            this.playerId = player.getId();
            this.playerName = player.getName();
            // What they sat down to the hand with, before the blinds and any ante came out.
            this.startingChips = player.getHandStartChips() > 0
                    ? player.getHandStartChips()
                    : player.getChips() + player.getBetAmount();
            this.seatPosition = player.getSeatPosition();
            this.userId = player.getUserId();
            
            if (player.getHand() != null && player.getHand().size() >= 2) {
                Card c1 = player.getHand().get(0);
                Card c2 = player.getHand().get(1);
                this.holeCard1Suit = c1.getSuit().name();
                this.holeCard1Value = c1.getValue().name();
                this.holeCard2Suit = c2.getSuit().name();
                this.holeCard2Value = c2.getValue().name();
            }
        }

        
        public UUID getPlayerId() { return playerId; }
        public String getPlayerName() { return playerName; }
        public int getStartingChips() { return startingChips; }
        public int getSeatPosition() { return seatPosition; }
        public String getHoleCard1Suit() { return holeCard1Suit; }
        public String getHoleCard1Value() { return holeCard1Value; }
        public String getHoleCard2Suit() { return holeCard2Suit; }
        public String getHoleCard2Value() { return holeCard2Value; }

        
        public void setPlayerId(UUID playerId) { this.playerId = playerId; }
        public void setPlayerName(String playerName) { this.playerName = playerName; }
        public void setStartingChips(int startingChips) { this.startingChips = startingChips; }
        public void setSeatPosition(int seatPosition) { this.seatPosition = seatPosition; }
        public void setHoleCard1Suit(String holeCard1Suit) { this.holeCard1Suit = holeCard1Suit; }
        public void setHoleCard1Value(String holeCard1Value) { this.holeCard1Value = holeCard1Value; }
        public void setHoleCard2Suit(String holeCard2Suit) { this.holeCard2Suit = holeCard2Suit; }
        public void setHoleCard2Value(String holeCard2Value) { this.holeCard2Value = holeCard2Value; }

        @JsonIgnore
        public UUID getUserId() { return userId; }
        public void setUserId(UUID userId) { this.userId = userId; }
        public boolean isShown() { return shown; }
        public void setShown(boolean shown) { this.shown = shown; }
        public int getChipsBet() { return chipsBet; }
        public void setChipsBet(int chipsBet) { this.chipsBet = chipsBet; }
        public int getChipsWon() { return chipsWon; }
        public void setChipsWon(int chipsWon) { this.chipsWon = chipsWon; }
    }

    @Embeddable
    public record ActionRecord(
        UUID playerId,
        String playerName,
        String action,
        int amount,
        String phase,
        LocalDateTime timestamp
    ) {
        public ActionRecord() {
            this(null, null, null, 0, null, null);
        }
    }

    @Embeddable
    public record CardRecord(String suit, String value) {
        public CardRecord() {
            this(null, null);
        }
    }

    /**
     * One winner's share of one pot on one run: run 1 or 2, pot 0 the main pot, and the hand
     * that took it (null for a pot nobody else could win, which no card decided).
     */
    @Embeddable
    public record ResultRecord(
        int runNumber,
        int potIndex,
        UUID playerId,
        String playerName,
        int amount,
        String handDescription
    ) {
        public ResultRecord() {
            this(1, 0, null, null, 0, null);
        }
    }
}
