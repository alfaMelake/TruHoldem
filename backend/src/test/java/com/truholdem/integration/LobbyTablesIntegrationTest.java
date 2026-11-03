package com.truholdem.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import com.truholdem.config.TestConfig;
import com.truholdem.config.TestSecurityConfig;
import com.truholdem.model.Game;
import com.truholdem.repository.GameRepository;
import com.truholdem.service.LobbyTableService;
import com.truholdem.service.PokerGameService;

/**
 * The lobby's tables as the server really starts them: from the shipped configuration,
 * against a real database. Its own database, so the tables it makes are nobody else's.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import({ TestConfig.class, TestSecurityConfig.class })
@TestPropertySource(properties = {
        "app.lobby.seed=true",
        "spring.datasource.url=jdbc:h2:mem:truholdem_lobby;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;"
                + "DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH",
})
@DisplayName("Lobby tables, from start-up")
class LobbyTablesIntegrationTest {

    @Autowired
    private PokerGameService pokerGameService;

    @Autowired
    private LobbyTableService lobbyTableService;

    @Autowired
    private GameRepository gameRepository;

    @Test
    @DisplayName("start-up opens exactly six: three at 10/20 and three at 20/40, and no more on restart")
    void opensSixTablesOnce() {
        List<Game> lobby = pokerGameService.listTables();

        assertThat(lobby).hasSize(6);
        assertThat(lobby).filteredOn(g -> g.getSmallBlind() == 10 && g.getBigBlind() == 20).hasSize(3);
        assertThat(lobby).filteredOn(g -> g.getSmallBlind() == 20 && g.getBigBlind() == 40).hasSize(3);
        assertThat(lobby).extracting(Game::getName).doesNotHaveDuplicates();
        // Lowest stakes first.
        assertThat(lobby.get(0).getBigBlind()).isEqualTo(20);
        assertThat(lobby.get(5).getBigBlind()).isEqualTo(40);

        // As though the server had started again, twice.
        List<UUID> ids = lobby.stream().map(Game::getId).toList();
        lobbyTableService.syncLobbyTables();
        lobbyTableService.syncLobbyTables();

        assertThat(pokerGameService.listTables()).extracting(Game::getId).containsExactlyElementsOf(ids);
        assertThat(gameRepository.findByLobbyKeyIsNotNull()).hasSize(6);
    }

    @Test
    @DisplayName("lists no table but its own, and keeps its own from being removed")
    void listsOnlyItsOwnTables() {
        Game other = pokerGameService.createTable("Made through the API", 6, 10, 20);
        try {
            assertThat(pokerGameService.listTables()).extracting(Game::getId).doesNotContain(other.getId());

            Game first = pokerGameService.listTables().get(0);
            assertThatThrownBy(() -> pokerGameService.deleteTable(first.getId()))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(gameRepository.findById(first.getId())).isPresent();
        } finally {
            gameRepository.deleteById(other.getId());
        }
    }
}
