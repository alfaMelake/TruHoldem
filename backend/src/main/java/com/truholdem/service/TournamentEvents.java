package com.truholdem.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.truholdem.domain.event.TournamentCompleted;
import com.truholdem.domain.event.TournamentCreated;
import com.truholdem.domain.event.TournamentEvent;
import com.truholdem.domain.event.TournamentLevelAdvanced;
import com.truholdem.domain.event.TournamentNotice;
import com.truholdem.domain.event.TournamentPlayerEliminated;
import com.truholdem.domain.event.TournamentPlayerRegistered;
import com.truholdem.domain.event.TournamentStarted;
import com.truholdem.domain.event.TournamentTableCreated;
import com.truholdem.domain.event.TournamentTablesRebalanced;
import com.truholdem.domain.event.TournamentUserNotice;
import com.truholdem.model.Tournament;
import com.truholdem.model.TournamentEventRecord;
import com.truholdem.repository.TournamentEventRecordRepository;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Publishes a tournament's events: numbers each one within its tournament, writes it to the
 * tournament's event log, and hands it to the WebSocket broadcaster -- which sends it only
 * once the transaction it was published in has committed. An update a client receives is
 * therefore always one the database already holds, and its number tells the client whether
 * it is newer than what it has.
 */
@Component
public class TournamentEvents {

    private final ApplicationEventPublisher publisher;
    private final TournamentEventRecordRepository records;
    private final ObjectMapper json = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    public TournamentEvents(ApplicationEventPublisher publisher, TournamentEventRecordRepository records) {
        this.publisher = publisher;
        this.records = records;
    }

    /** An event about the tournament as a whole: numbered, logged and broadcast after commit. */
    public void publish(Tournament tournament, TournamentEvent event) {
        long sequence = tournament.nextEventSequence();
        event.setSequence(sequence);
        Message message = message(event);
        records.save(new TournamentEventRecord(tournament.getId(), sequence, message.type(),
                toJson(message.data()), Instant.now()));
        publisher.publishEvent(event);
    }

    public void notice(Tournament tournament, String type, Map<String, Object> data) {
        publish(tournament, new TournamentNotice(tournament.getId(), type, data));
    }

    /** A message for one player only, sent to their private queue after commit. */
    public void notifyPlayer(Tournament tournament, String username, String type, Map<String, Object> data) {
        Map<String, Object> withName = new HashMap<>(data);
        withName.putIfAbsent("tournamentName", tournament.getName());
        publisher.publishEvent(new TournamentUserNotice(tournament.getId(), username, type, withName));
    }

    /** What a client receives for an event: its type and its data. */
    public record Message(String type, Map<String, Object> data) {
    }

    public static Message message(TournamentEvent event) {
        Map<String, Object> data = new LinkedHashMap<>();
        return switch (event) {
            case TournamentCreated e -> {
                data.put("name", e.getTournamentName());
                data.put("type", e.getTournamentType().name());
                data.put("buyIn", e.getBuyIn());
                data.put("startingChips", e.getStartingChips());
                data.put("maxPlayers", e.getMaxPlayers());
                yield new Message("TOURNAMENT_CREATED", data);
            }
            case TournamentPlayerRegistered e -> {
                data.put("playerId", e.getPlayerId());
                data.put("playerName", e.getPlayerName());
                data.put("currentCount", e.getCurrentRegistrations());
                data.put("maxPlayers", e.getMaxPlayers());
                yield new Message("PLAYER_REGISTERED", data);
            }
            case TournamentStarted e -> {
                data.put("playerCount", e.getPlayerCount());
                data.put("tableCount", e.getTableCount());
                data.put("prizePool", e.getPrizePool());
                yield new Message("TOURNAMENT_STARTED", data);
            }
            case TournamentTableCreated e -> {
                data.put("tableId", e.getTableId());
                data.put("tableNumber", e.getTableNumber());
                data.put("playerIds", e.getSeatedPlayerIds());
                data.put("isFinalTable", e.isFinalTable());
                yield new Message("TABLE_CREATED", data);
            }
            case TournamentLevelAdvanced e -> {
                data.put("newLevel", e.getNewLevel());
                data.put("smallBlind", e.getSmallBlind());
                data.put("bigBlind", e.getBigBlind());
                data.put("ante", e.getAnte());
                data.put("playersRemaining", e.getPlayersRemaining());
                yield new Message("BLIND_LEVEL_INCREASED", data);
            }
            case TournamentPlayerEliminated e -> {
                data.put("playerId", e.getPlayerId());
                data.put("playerName", e.getPlayerName());
                data.put("finishPosition", e.getFinishPosition());
                data.put("prize", e.getPrizeWon());
                data.put("playersRemaining", e.getPlayersRemaining());
                if (e.getEliminatedBy() != null) {
                    data.put("eliminatedBy", e.getEliminatedBy());
                }
                yield new Message("PLAYER_ELIMINATED", data);
            }
            case TournamentTablesRebalanced e -> {
                data.put("activeTableCount", e.getActiveTableCount());
                data.put("playerMoves", e.getPlayerMoves().stream().map(m -> {
                    Map<String, Object> move = new LinkedHashMap<>();
                    move.put("playerId", m.playerId());
                    move.put("playerName", m.playerName());
                    move.put("fromTableId", m.fromTableId());
                    move.put("fromTableNumber", m.fromTableNumber());
                    move.put("toTableId", m.toTableId());
                    move.put("toTableNumber", m.toTableNumber());
                    return move;
                }).toList());
                data.put("closedTableIds", e.getClosedTableIds());
                data.put("finalTableFormed", e.isFinalTableFormed());
                yield new Message("TABLE_REBALANCED", data);
            }
            case TournamentCompleted e -> {
                data.put("winnerId", e.getWinnerId());
                data.put("winnerName", e.getWinnerName());
                data.put("totalPrizePool", e.getTotalPrizePool());
                data.put("totalPlayers", e.getTotalPlayers());
                data.put("finalLevel", e.getFinalLevel());
                data.put("durationMinutes", e.getDuration().toMinutes());
                data.put("topFinishers", e.getTopFinishers().stream().map(f -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("position", f.position());
                    row.put("playerId", f.playerId());
                    row.put("playerName", f.playerName());
                    row.put("prizeWon", f.prizeWon());
                    return row;
                }).toList());
                yield new Message("TOURNAMENT_COMPLETED", data);
            }
            case TournamentNotice e -> new Message(e.getType(), new LinkedHashMap<>(e.getData()));
            case TournamentUserNotice e -> new Message(e.getType(), new LinkedHashMap<>(e.getData()));
        };
    }

    private String toJson(Map<String, Object> data) {
        try {
            return json.writeValueAsString(data);
        } catch (JsonProcessingException e) {
            return "{}";
        }
    }
}
