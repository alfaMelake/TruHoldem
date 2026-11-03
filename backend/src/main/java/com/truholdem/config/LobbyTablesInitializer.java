package com.truholdem.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import com.truholdem.service.LobbyTableService;

/**
 * Sets up the lobby's tables when the server starts, from {@code app.lobby.tables}.
 *
 * <p>A failure here is logged rather than stopping the server: a lobby that could not be
 * brought up to date still has whatever tables it had, and every other part of the room
 * works without it.
 */
@Component
public class LobbyTablesInitializer implements ApplicationRunner {

    private static final Logger logger = LoggerFactory.getLogger(LobbyTablesInitializer.class);

    private final LobbyTableService lobbyTableService;
    private final LobbyProperties properties;

    public LobbyTablesInitializer(LobbyTableService lobbyTableService, LobbyProperties properties) {
        this.lobbyTableService = lobbyTableService;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.isSeed()) {
            return;
        }
        try {
            lobbyTableService.syncLobbyTables();
        } catch (RuntimeException e) {
            logger.error("Could not set up the lobby's tables: {}", e.getMessage(), e);
        }
    }
}
