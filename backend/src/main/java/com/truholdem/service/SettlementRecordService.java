package com.truholdem.service;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.truholdem.dto.HandSettlementDto;
import com.truholdem.dto.HandSettlementSummaryDto;
import com.truholdem.model.HandSettlement;
import com.truholdem.model.HandViewer;
import com.truholdem.repository.GameRepository;
import com.truholdem.repository.HandHistoryRepository;
import com.truholdem.repository.HandSettlementRepository;

/**
 * Reading the permanent settlement records: how each hand's pots were paid, run by run, and
 * every seat's part in it. Written only by the settlement itself (PokerGameService); read here,
 * by the players who were in a hand and by administrators.
 */
@Service
public class SettlementRecordService {

    /** The most records one listing returns. */
    public static final int MAX_LISTED = 200;

    private final HandSettlementRepository settlements;
    private final HandHistoryRepository histories;
    private final GameRepository games;

    public SettlementRecordService(HandSettlementRepository settlements, HandHistoryRepository histories,
                                   GameRepository games) {
        this.settlements = settlements;
        this.histories = histories;
        this.games = games;
    }

    /**
     * The settlement of a hand in the viewer's history, as they may see it: their own cards and
     * those the table was shown. Empty when the hand is not theirs, or was played before
     * settlements were recorded.
     */
    @Transactional(readOnly = true)
    public Optional<HandSettlementDto> forHistory(UUID historyId, HandViewer viewer) {
        return histories.findById(historyId)
                .filter(hand -> hand.getPlayers().stream().anyMatch(viewer::played))
                .flatMap(hand -> settlements.findByGameIdAndHandNumber(hand.getGameId(), hand.getHandNumber()))
                .map(record -> HandSettlementDto.forPlayer(record, tableNames(Set.of(record.getGameId()))
                        .get(record.getGameId()), viewer));
    }

    /**
     * Settlement records, newest first: one table's (its latest hand first) when {@code gameId}
     * is given, narrowed to one hand when {@code handNumber} is too; otherwise the latest
     * across every table. At most {@link #MAX_LISTED}.
     */
    @Transactional(readOnly = true)
    public List<HandSettlementSummaryDto> list(UUID gameId, Integer handNumber, int limit) {
        int size = Math.max(1, Math.min(MAX_LISTED, limit));
        List<HandSettlement> found;
        if (gameId != null && handNumber != null) {
            found = settlements.findByGameIdAndHandNumber(gameId, handNumber).map(List::of).orElse(List.of());
        } else if (gameId != null) {
            found = settlements.findByGameIdOrderByHandNumberDesc(gameId, PageRequest.of(0, size));
        } else {
            found = settlements.findAllByOrderBySettledAtDesc(PageRequest.of(0, size));
        }
        Map<UUID, String> names = tableNames(found.stream().map(HandSettlement::getGameId).collect(Collectors.toSet()));
        return found.stream().map(record -> HandSettlementSummaryDto.of(record, names.get(record.getGameId()))).toList();
    }

    /** One settlement record in full, every seat's cards included: for administrators. */
    @Transactional(readOnly = true)
    public Optional<HandSettlementDto> detail(UUID id) {
        return settlements.findById(id)
                .map(record -> HandSettlementDto.forAdmin(record, tableNames(Set.of(record.getGameId()))
                        .get(record.getGameId())));
    }

    /** The names of those of these tables that still exist. */
    private Map<UUID, String> tableNames(Collection<UUID> ids) {
        Map<UUID, String> names = new HashMap<>();
        if (!ids.isEmpty()) {
            games.findNamesByIdIn(ids).forEach(row -> names.put((UUID) row[0], (String) row[1]));
        }
        return names;
    }
}
