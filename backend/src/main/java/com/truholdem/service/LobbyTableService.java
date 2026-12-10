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
 * Makes the room's starting tables -- the ones the configuration lists -- the first time the
 * server starts, and never touches them again.
 *
 * <p>Run at start-up. A configured table that does not exist yet is made; one that does is found
 * again by its key and left exactly as it is, so however many times the server restarts there is
 * one of each. From then on the tables are run from the administration dashboard: their names,
 * stakes, buy-in ranges and whether they are open are the dashboard's to change, and a restart
 * never puts them back to what the file says, nor takes out of the lobby a table the file does
 * not list (a table the dashboard made, or one the file no longer names).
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
     * Makes each configured table that does not exist yet; leaves every other table alone.
     *
     * @return how many usable tables the configuration lists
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

        int made = 0;
        for (LobbyProperties.Table spec : configured.values()) {
            if (gameRepository.findByLobbyKey(spec.getKey()).isPresent()) {
                continue; // made before: the dashboard's now, as it is
            }
            Game table = pokerGameService.createTable(spec.getName(), spec.getMaxSeats(),
                    spec.getSmallBlind(), spec.getBigBlind());
            pokerGameService.configureLobbyTable(table.getId(), spec.getKey(), spec.getName(),
                    spec.getSmallBlind(), spec.getBigBlind(), spec.getMaxSeats());
            made++;
            logger.info("Made lobby table {} ({}) at {}/{}", spec.getName(), table.getId(),
                    spec.getSmallBlind(), spec.getBigBlind());
        }

        logger.info("Lobby: {} configured tables, {} made now", configured.size(), made);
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
