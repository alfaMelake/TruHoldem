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
    private Instant createdAt;
    private List<String> playerNames;

    public static TableSummaryDto from(Game game) {
        TableSummaryDto summary = new TableSummaryDto();
        summary.id = game.getId();
        summary.name = game.getName();
        summary.status = game.getTableStatus();
        summary.seatedPlayers = game.getPlayers().size();
        summary.maxSeats = game.getMaxSeats();
        summary.openSeats = game.getOpenSeats();
        summary.joinable = game.isJoinable();
        summary.smallBlind = game.getSmallBlind();
        summary.bigBlind = game.getBigBlind();
        summary.handNumber = game.getHandNumber();
        summary.currentPot = game.getCurrentPot();
        summary.createdAt = game.getCreatedAt();
        summary.playerNames = game.getPlayers().stream().map(Player::getName).toList();
        return summary;
    }

    public UUID getId() {
        return id;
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

    public Instant getCreatedAt() {
        return createdAt;
    }

    public List<String> getPlayerNames() {
        return playerNames;
    }
}
