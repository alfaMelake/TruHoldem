package com.truholdem.dto;

import com.truholdem.model.Game;
import com.truholdem.model.Player;
import com.truholdem.model.TableStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Lobby-sized view of a table.
 *
 * <p>Deliberately excludes the deck and hole cards: the lobby is visible to players who
 * have not sat down, and serialising the full {@link Game} there would leak every hand.
 */
public class TableSummaryDto {

    private UUID id;
    private String name;
    private TableStatus status;
    private int seatedPlayers;
    private int maxSeats;
    private int openSeats;
    private boolean joinable;
    private int smallBlind;
    private int bigBlind;
    private int handNumber;
    private int currentPot;
    private int averagePot;
    private Instant createdAt;
    private List<String> playerNames;

    /** The account that made the table, which may remove it; null for the lobby's own tables. */
    private UUID createdByUserId;

    /** PLAY (free chips) or REAL (wallet money), and the buy-in range in chips. */
    private String moneyMode;
    private String pendingMoneyMode;
    private String gameType;
    private int minBuyIn;
    private int maxBuyIn;

    public String getMoneyMode() { return moneyMode; }
    public String getPendingMoneyMode() { return pendingMoneyMode; }
    public String getGameType() { return gameType; }
    public int getMinBuyIn() { return minBuyIn; }
    public int getMaxBuyIn() { return maxBuyIn; }

    /**
     * @param averagePot the average pot lately at the table; 0 when nothing has been played
     */
    public static TableSummaryDto from(Game game, int averagePot) {
        // Somebody who has left mid-hand still holds a row until the table is compacted
        // between hands. The lobby should not advertise them as sitting there.
        List<Player> seated = game.getPlayers().stream().filter(p -> !p.isLeaving()).toList();

        TableSummaryDto summary = new TableSummaryDto();
        summary.id = game.getId();
        summary.name = game.getName();
        summary.status = game.getTableStatus();
        summary.seatedPlayers = seated.size();
        summary.maxSeats = game.getMaxSeats();
        summary.openSeats = game.getOpenSeats();
        summary.joinable = game.isJoinable();
        summary.smallBlind = game.getSmallBlind();
        summary.bigBlind = game.getBigBlind();
        summary.handNumber = game.getHandNumber();
        summary.currentPot = game.getCurrentPot();
        summary.averagePot = averagePot;
        summary.createdAt = game.getCreatedAt();
        summary.playerNames = seated.stream().map(Player::getName).toList();
        summary.createdByUserId = game.getCreatedByUserId();
        summary.moneyMode = game.getMoneyMode().name();
        summary.pendingMoneyMode = game.getPendingMoneyMode() == null ? null : game.getPendingMoneyMode().name();
        summary.gameType = game.getGameType().name();
        summary.minBuyIn = game.getMinBuyIn();
        summary.maxBuyIn = game.getMaxBuyIn();
        return summary;
    }

    public UUID getId() {
        return id;
    }

    public UUID getCreatedByUserId() {
        return createdByUserId;
    }

    public String getName() {
        return name;
    }

    public TableStatus getStatus() {
        return status;
    }

    public int getSeatedPlayers() {
        return seatedPlayers;
    }

    public int getMaxSeats() {
        return maxSeats;
    }

    public int getOpenSeats() {
        return openSeats;
    }

    public boolean isJoinable() {
        return joinable;
    }

    public int getSmallBlind() {
        return smallBlind;
    }

    public int getBigBlind() {
        return bigBlind;
    }

    public int getHandNumber() {
        return handNumber;
    }

    public int getCurrentPot() {
        return currentPot;
    }

    public int getAveragePot() {
        return averagePot;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public List<String> getPlayerNames() {
        return playerNames;
    }
}
