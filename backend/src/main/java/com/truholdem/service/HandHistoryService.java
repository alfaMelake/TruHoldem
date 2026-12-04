package com.truholdem.service;

import com.truholdem.dto.HandHistoryDto;
import com.truholdem.dto.HandSummaryDto;
import com.truholdem.model.*;
import com.truholdem.model.HandHistory.HandHistoryPlayer;
import com.truholdem.repository.HandHistoryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;


@Service
@Transactional
public class HandHistoryService {

    private static final Logger logger = LoggerFactory.getLogger(HandHistoryService.class);

    /**
     * How far back a table's average pot looks. It is there to tell a player how big a
     * table is playing now, so a table nobody has played at lately has none.
     */
    static final Duration AVERAGE_POT_WINDOW = Duration.ofHours(1);

    /** How many of a player's own hands their history lists. */
    static final int OWN_HANDS = 50;

    private final HandHistoryRepository handHistoryRepository;


    private final Map<UUID, HandHistory> activeHandHistories = new ConcurrentHashMap<>();

    public HandHistoryService(HandHistoryRepository handHistoryRepository) {
        this.handHistoryRepository = handHistoryRepository;
    }

    

    
    public HandHistory startRecording(Game game) {
        HandHistory history = new HandHistory(game);
        history.recordPosts(game);
        return startRecording(history);
    }

    /** Starts recording a hand that has been dealt. */
    @Transactional(propagation = Propagation.SUPPORTS)
    public HandHistory startRecording(HandHistory history) {
        activeHandHistories.put(history.getGameId(), history);
        logger.debug("Started recording hand #{} for game {}", history.getHandNumber(), history.getGameId());
        return history;
    }


    @Transactional(propagation = Propagation.SUPPORTS)
    public void recordAction(UUID gameId, Player player, PlayerAction action, int amount, GamePhase phase) {
        HandHistory history = activeHandHistories.get(gameId);
        if (history != null) {
            history.recordAction(player, action, amount, phase);
            logger.debug("Recorded action: {} {} {} in phase {}", 
                player.getName(), action, amount, phase);
        }
    }

    
    /** See {@link HandHistory#recordUncalledBet}. */
    @Transactional(propagation = Propagation.SUPPORTS)
    public void recordUncalledBet(UUID gameId, Player player, int amount, GamePhase phase) {
        HandHistory history = activeHandHistories.get(gameId);
        if (history != null) {
            history.recordUncalledBet(player, amount, phase);
        }
    }

    /** How many times the hand being recorded runs its board: once, or twice. */
    @Transactional(propagation = Propagation.SUPPORTS)
    public void recordRunCount(UUID gameId, int runs) {
        HandHistory history = activeHandHistories.get(gameId);
        if (history != null) {
            history.setRunoutCount(runs);
        }
    }

    /** See {@link HandHistory#recordRunResults}: run 2's board, and who won what on each run. */
    @Transactional(propagation = Propagation.SUPPORTS)
    public void recordRunResults(UUID gameId, List<Card> secondBoard, List<HandHistory.ResultRecord> results) {
        HandHistory history = activeHandHistories.get(gameId);
        if (history != null) {
            history.recordRunResults(secondBoard, results);
        }
    }

    /** Keeps the account of how the hand being recorded was settled. */
    @Transactional(propagation = Propagation.SUPPORTS)
    public void recordSettlement(UUID gameId, String settlement) {
        HandHistory history = activeHandHistories.get(gameId);
        if (history != null) {
            history.setSettlement(settlement);
        }
    }

    /** See {@link HandHistory#recordStraddle}. */
    @Transactional(propagation = Propagation.SUPPORTS)
    public void recordStraddle(UUID gameId, Player player, int amount) {
        HandHistory history = activeHandHistories.get(gameId);
        if (history != null) {
            history.recordStraddle(player, amount);
        }
    }

    /** See {@link HandHistory#recordPlayerResult}. */
    @Transactional(propagation = Propagation.SUPPORTS)
    public void recordPlayerResult(UUID gameId, Player player, int chipsBet, int chipsWon, boolean shown) {
        HandHistory history = activeHandHistories.get(gameId);
        if (history != null) {
            history.recordPlayerResult(player, chipsBet, chipsWon, shown);
        }
    }

    /** See {@link HandHistory#wasDealtIn}; false when the hand is not being recorded. */
    @Transactional(propagation = Propagation.SUPPORTS)
    public boolean wasDealtIn(UUID gameId, UUID playerId) {
        HandHistory history = activeHandHistories.get(gameId);
        return history != null && history.wasDealtIn(playerId);
    }

    /** See {@link HandHistory#deadMoney}; none when the hand is not being recorded. */
    @Transactional(propagation = Propagation.SUPPORTS)
    public int deadMoney(UUID gameId, UUID playerId) {
        HandHistory history = activeHandHistories.get(gameId);
        return history == null ? 0 : history.deadMoney(playerId);
    }

    /** See {@link HandHistory#putInVoluntarily}; false when the hand is not being recorded. */
    @Transactional(propagation = Propagation.SUPPORTS)
    public boolean putInVoluntarily(UUID gameId, UUID playerId) {
        HandHistory history = activeHandHistories.get(gameId);
        return history != null && history.putInVoluntarily(playerId);
    }

    /** See {@link HandHistory#raisedPreFlop}; false when the hand is not being recorded. */
    @Transactional(propagation = Propagation.SUPPORTS)
    public boolean raisedPreFlop(UUID gameId, UUID playerId) {
        HandHistory history = activeHandHistories.get(gameId);
        return history != null && history.raisedPreFlop(playerId);
    }


    @Transactional(propagation = Propagation.SUPPORTS)
    public void recordCommunityCards(UUID gameId, List<Card> cards) {
        HandHistory history = activeHandHistories.get(gameId);
        if (history != null) {
            history.recordCommunityCards(cards);
            logger.debug("Recorded {} community cards", cards.size());
        }
    }

    
    public HandHistory finishRecording(UUID gameId, String winnerName, String handDescription, int finalPot) {
        HandHistory history = activeHandHistories.remove(gameId);
        if (history != null) {
            history.recordResult(winnerName, handDescription, finalPot);
            history = handHistoryRepository.save(history);
            logger.info("Saved hand history #{} for game {}. Winner: {}, Pot: {}", 
                history.getHandNumber(), gameId, winnerName, finalPot);
            return history;
        }
        return null;
    }

    
    public void cancelRecording(UUID gameId) {
        activeHandHistories.remove(gameId);
        logger.debug("Cancelled hand history recording for game {}", gameId);
    }

    

    
    @Transactional(readOnly = true)
    public Optional<HandHistory> getHandHistory(UUID historyId) {
        return handHistoryRepository.findById(historyId);
    }

    /** A hand the viewer was in, as they may see it; empty for any other. */
    @Transactional(readOnly = true)
    public Optional<HandHistoryDto> viewHand(UUID historyId, HandViewer viewer) {
        return handHistoryRepository.findById(historyId)
                .filter(hand -> hand.getPlayers().stream().anyMatch(viewer::played))
                .map(hand -> HandHistoryDto.of(hand, viewer));
    }

    /** These hands, each as the viewer may see it. */
    @Transactional(readOnly = true)
    public List<HandHistoryDto> viewHands(Collection<HandHistory> hands, HandViewer viewer) {
        return hands.stream().map(hand -> HandHistoryDto.of(hand, viewer)).toList();
    }

    /** The hands a player was dealt lately, newest first. */
    @Transactional(readOnly = true)
    public List<HandSummaryDto> getOwnHands(HandViewer viewer) {
        return getOwnHands(viewer, "cash", null);
    }

    /**
     * The viewer's own hands, newest first: cash-table hands ({@code scope} "cash", the
     * default), tournament hands ("tournament", optionally one tournament's), or both ("all").
     * Cash and tournament hands are kept apart because tournament chips are not money.
     */
    @Transactional(readOnly = true)
    public List<HandSummaryDto> getOwnHands(HandViewer viewer, String scope, UUID tournamentId) {
        PageRequest page = PageRequest.of(0, OWN_HANDS);
        List<HandHistory> hands = switch (scope == null ? "cash" : scope.toLowerCase()) {
            case "tournament" -> handHistoryRepository.findTournamentDealtTo(viewer.userId(), viewer.username(),
                    tournamentId, page);
            case "all" -> handHistoryRepository.findDealtTo(viewer.userId(), viewer.username(), page);
            default -> handHistoryRepository.findCashDealtTo(viewer.userId(), viewer.username(), page);
        };
        return hands.stream().map(hand -> HandSummaryDto.of(hand, viewer)).toList();
    }

    
    @Transactional(readOnly = true)
    public List<HandHistory> getGameHistory(UUID gameId) {
        return handHistoryRepository.findByGameIdOrderByHandNumberDesc(gameId);
    }

    
    @Transactional(readOnly = true)
    public Page<HandHistory> getGameHistory(UUID gameId, int page, int size) {
        return handHistoryRepository.findByGameId(gameId, PageRequest.of(page, size));
    }

    
    @Transactional(readOnly = true)
    public List<HandHistory> getPlayerHistory(UUID playerId) {
        return handHistoryRepository.findByPlayerId(playerId);
    }

    
    @Transactional(readOnly = true)
    public List<HandHistory> getPlayerWins(String playerName) {
        return handHistoryRepository.findByWinnerName(playerName);
    }

    
    @Transactional(readOnly = true)
    public List<HandHistory> getRecentHands() {
        return handHistoryRepository.findTop50ByOrderByPlayedAtDesc();
    }

    
    @Transactional(readOnly = true)
    public List<HandHistory> getBiggestPots() {
        return handHistoryRepository.findTop10ByOrderByFinalPotDesc();
    }

    
    @Transactional(readOnly = true)
    public long getHandCount(UUID gameId) {
        return handHistoryRepository.countByGameId(gameId);
    }

    /**
     * The average pot lately at each of these tables, in whole chips. A table with no hands
     * in the last hour is left out.
     */
    @Transactional(readOnly = true)
    public Map<UUID, Integer> getAveragePots(Collection<UUID> gameIds) {
        if (gameIds.isEmpty()) {
            return Map.of();
        }
        LocalDateTime since = LocalDateTime.now().minus(AVERAGE_POT_WINDOW);
        return handHistoryRepository.findAveragePots(gameIds, since).stream()
                .collect(Collectors.toMap(AveragePot::gameId, average -> (int) Math.round(average.averagePot())));
    }

    

    
    @Transactional(readOnly = true)
    public ReplayData generateReplayData(UUID historyId) {
        Optional<HandHistory> optHistory = handHistoryRepository.findById(historyId);
        if (optHistory.isEmpty()) {
            return null;
        }

        HandHistory history = optHistory.get();
        return new ReplayData(history);
    }

    /** A hand the viewer was in, to play over again; null for any other. */
    @Transactional(readOnly = true)
    public ReplayData generateReplayData(UUID historyId, HandViewer viewer) {
        return handHistoryRepository.findById(historyId)
                .filter(hand -> hand.getPlayers().stream().anyMatch(viewer::played))
                .map(hand -> new ReplayData(hand, seat -> seat.isShown() || viewer.played(seat)))
                .orElse(null);
    }

    
    /**
     * A hand to play over again.
     *
     * @param board       the board; run 1's when it was run twice
     * @param runoutCount how many boards it was run on: 1, or 2
     * @param secondBoard run 2's whole board, shared cards first; empty when run once
     * @param results     who won what: each winner's share of each pot on each run
     */
    public record ReplayData(
        UUID id,
        int handNumber,
        int smallBlind,
        int bigBlind,
        int dealerPosition,
        List<PlayerSnapshot> players,
        List<ReplayAction> actions,
        List<String> board,
        String winnerName,
        String winningHand,
        int finalPot,
        int runoutCount,
        List<String> secondBoard,
        List<ReplayResult> results
    ) {
        public ReplayData(HandHistory history) {
            this(history, seat -> true);
        }

        /** A hand run once, with no per-run results. */
        public ReplayData(UUID id, int handNumber, int smallBlind, int bigBlind, int dealerPosition,
                          List<PlayerSnapshot> players, List<ReplayAction> actions, List<String> board,
                          String winnerName, String winningHand, int finalPot) {
            this(id, handNumber, smallBlind, bigBlind, dealerPosition, players, actions, board, winnerName,
                    winningHand, finalPot, 1, List.of(), List.of());
        }

        /** @param visible the seats whose cards may be shown; the others' are null */
        public ReplayData(HandHistory history, Predicate<HandHistoryPlayer> visible) {
            this(
                history.getId(),
                history.getHandNumber(),
                history.getSmallBlind(),
                history.getBigBlind(),
                history.getDealerPosition(),
                HandHistoryDto.seats(history).stream()
                    .map(p -> new PlayerSnapshot(
                        p.getPlayerId(),
                        p.getPlayerName(),
                        p.getStartingChips(),
                        p.getSeatPosition(),
                        visible.test(p) ? cardName(p.getHoleCard1Value(), p.getHoleCard1Suit()) : null,
                        visible.test(p) ? cardName(p.getHoleCard2Value(), p.getHoleCard2Suit()) : null,
                        p.getHoleCard1Value() != null,
                        p.getChipsWon()
                    ))
                    .toList(),
                replayActions(history),
                history.getBoard().stream()
                    .map(c -> c.value() + " of " + c.suit())
                    .toList(),
                history.getWinnerName(),
                history.getWinningHandDescription(),
                history.getFinalPot(),
                history.getRunoutCount(),
                history.getSecondBoard().stream()
                    .map(c -> c.value() + " of " + c.suit())
                    .toList(),
                history.getResults().stream()
                    .map(r -> new ReplayResult(r.runNumber(), r.potIndex(), r.playerName(), r.amount(), r.handDescription()))
                    .toList()
            );
        }
    }

    /**
     * One winner's share of one pot on one run.
     *
     * @param pot  0 for the main pot, then each side pot
     * @param hand the hand that took it; null for a pot nobody else could win
     */
    public record ReplayResult(int run, int pot, String playerName, int amount, String hand) {
    }

    private static String cardName(String value, String suit) {
        return value == null ? null : value + " of " + suit;
    }

    /** The actions, each with what it brought the player's bet on that street to. */
    private static List<ReplayAction> replayActions(HandHistory history) {
        Map<String, Integer> bets = new HashMap<>();
        String street = null;
        List<ReplayAction> actions = new ArrayList<>();
        for (HandHistory.ActionRecord a : history.getActions()) {
            if (!a.phase().equals(street)) {
                street = a.phase();
                bets.clear();
            }
            boolean bet = !a.action().equals(HandHistory.DEAD_MONEY) && !a.action().equals(HandHistory.UNCALLED);
            int total = bet
                    ? bets.merge(a.playerName(), a.amount(), Integer::sum)
                    : bets.getOrDefault(a.playerName(), 0);
            actions.add(new ReplayAction(a.playerName(), a.action(), a.amount(), a.phase(), total));
        }
        return actions;
    }

    /**
     * A seat as the hand began.
     *
     * @param holeCard1 null when the viewer may not see it
     * @param dealtIn   whether the seat was dealt cards, seen or not
     */
    public record PlayerSnapshot(
        UUID id,
        String name,
        int startingChips,
        int seatPosition,
        String holeCard1,
        String holeCard2,
        boolean dealtIn,
        int chipsWon
    ) {
        public PlayerSnapshot(UUID id, String name, int startingChips, int seatPosition,
                              String holeCard1, String holeCard2) {
            this(id, name, startingChips, seatPosition, holeCard1, holeCard2, true, 0);
        }
    }

    /**
     * One thing that happened.
     *
     * @param amount the chips it moved
     * @param total  the player's whole bet on that street after it
     */
    public record ReplayAction(
        String playerName,
        String action,
        int amount,
        String phase,
        int total
    ) {
        public ReplayAction(String playerName, String action, int amount, String phase) {
            this(playerName, action, amount, phase, amount);
        }
    }

    

    
    public void deleteGameHistory(UUID gameId) {
        handHistoryRepository.deleteByGameId(gameId);
        logger.info("Deleted all hand history for game {}", gameId);
    }
}
