package com.truholdem.service;

import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.truholdem.config.LobbyProperties;
import com.truholdem.model.Game;
import com.truholdem.repository.GameRepository;

/**
 * Keeps the room's own tables -- the ones the lobby lists -- the way the configuration
 * says they should be.
 *
 * <p>Run at start-up. A configured table that does not exist is made; one that does is
 * found again by its key and reused, so however many times the server restarts there is
 * one of each. A table taken out of the configuration leaves the lobby but is never
 * deleted: people may be sitting at it.
 */
@Service
public class LobbyTableService {

    private static final Logger logger = LoggerFactory.getLogger(LobbyTableService.class);

    private final GameRepository gameRepository;
    private final PokerGameService pokerGameService;
    private final LobbyProperties properties;

    public LobbyTableService(GameRepository gameRepository, PokerGameService pokerGameService,
                             LobbyProperties properties) {
        this.gameRepository = gameRepository;
        this.pokerGameService = pokerGameService;
        this.properties = properties;
    }

    /**
     * Brings the room's tables into line with the configuration.
     *
     * @return how many tables the lobby has once it is done
     */
    @Transactional
    public int syncLobbyTables() {
        // By key, first entry wins: two entries claiming one key would be two tables
        // fighting over a single row.
        Map<String, LobbyProperties.Table> configured = new LinkedHashMap<>();
        for (LobbyProperties.Table table : properties.getTables()) {
            if (isUsable(table)) {
                configured.putIfAbsent(table.getKey(), table);
            }
        }

        for (Game table : gameRepository.findByLobbyKeyIsNotNull()) {
            if (!configured.containsKey(table.getLobbyKey())) {
                logger.info("Table {} ({}) is no longer configured for the lobby; it leaves the lobby",
                        table.getName(), table.getId());
                pokerGameService.retireLobbyTable(table.getId());
            }
        }

        for (LobbyProperties.Table spec : configured.values()) {
            Game table = gameRepository.findByLobbyKey(spec.getKey()).orElse(null);
            if (table == null) {
                table = pokerGameService.createTable(spec.getName(), spec.getMaxSeats(),
                        spec.getSmallBlind(), spec.getBigBlind());
                logger.info("Made lobby table {} ({}) at {}/{}", spec.getName(), table.getId(),
                        spec.getSmallBlind(), spec.getBigBlind());
            }
            pokerGameService.configureLobbyTable(table.getId(), spec.getKey(), spec.getName(),
                    spec.getSmallBlind(), spec.getBigBlind(), spec.getMaxSeats());
        }

        logger.info("Lobby has {} tables", configured.size());
        return configured.size();
    }

    private boolean isUsable(LobbyProperties.Table table) {
        boolean usable = table.getKey() != null && !table.getKey().isBlank()
                && table.getName() != null && !table.getName().isBlank()
                && table.getSmallBlind() > 0 && table.getBigBlind() > table.getSmallBlind()
                && table.getMaxSeats() >= 2 && table.getMaxSeats() <= PokerGameService.MAX_CASH_SEATS;
        if (!usable) {
            logger.warn("Lobby table '{}' is not set up: it needs a key, a name, a big blind larger than a "
                    + "positive small blind, and 2 to {} seats", table.getKey(), PokerGameService.MAX_CASH_SEATS);
        }
        return usable;
    }
}
