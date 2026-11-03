package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.truholdem.config.LobbyProperties;
import com.truholdem.model.Game;
import com.truholdem.model.Player;
import com.truholdem.model.TableStatus;
import com.truholdem.repository.GameRepository;

/**
 * The room's own tables, as the lobby lists them: made once, kept in step with the
 * configuration, and never duplicated however often the server starts.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Lobby tables")
class LobbyTableServiceTest {

    @Mock
    private GameRepository gameRepository;

    /** What the repository holds, in the order it was saved. */
    private final Map<UUID, Game> saved = new LinkedHashMap<>();

    private final LobbyProperties properties = new LobbyProperties();
    private PokerGameService pokerGameService;
    private LobbyTableService lobby;

    @BeforeEach
    void setUp() {
        pokerGameService = new PokerGameService(gameRepository, null, null, null, null, null,
                new TablePresenceService(), 30);
        lobby = new LobbyTableService(gameRepository, pokerGameService, properties);

        lenient().when(gameRepository.save(any(Game.class))).thenAnswer(invocation -> {
            Game game = invocation.getArgument(0);
            if (game.getId() == null) {
                game.setId(UUID.randomUUID());
            }
            saved.put(game.getId(), game);
            return game;
        });
        lenient().when(gameRepository.findById(any(UUID.class)))
                .thenAnswer(invocation -> Optional.ofNullable(saved.get(invocation.<UUID>getArgument(0))));
        lenient().when(gameRepository.findByLobbyKey(anyString())).thenAnswer(invocation -> saved.values().stream()
                .filter(g -> invocation.getArgument(0).equals(g.getLobbyKey()))
                .findFirst());
        lenient().when(gameRepository.findByLobbyKeyIsNotNull())
                .thenAnswer(invocation -> saved.values().stream().filter(g -> g.getLobbyKey() != null).toList());
        lenient().when(gameRepository.findLobbyTables(anyCollection())).thenAnswer(invocation -> saved.values().stream()
                .filter(g -> g.getLobbyKey() != null)
                .sorted(Comparator.comparingInt(Game::getBigBlind).thenComparing(Game::getName))
                .toList());

        configure(
                new LobbyProperties.Table("nlhe-10-20-1", "Addis", 10, 20, 6),
                new LobbyProperties.Table("nlhe-10-20-2", "Bahir Dar", 10, 20, 6),
                new LobbyProperties.Table("nlhe-10-20-3", "Gondar", 10, 20, 6),
                new LobbyProperties.Table("nlhe-20-40-1", "Hawassa", 20, 40, 6),
                new LobbyProperties.Table("nlhe-20-40-2", "Lalibela", 20, 40, 6),
                new LobbyProperties.Table("nlhe-20-40-3", "Axum", 20, 40, 6));
    }

    private void configure(LobbyProperties.Table... tables) {
        properties.setTables(new ArrayList<>(List.of(tables)));
    }

    private List<String> lobbyNames() {
        return pokerGameService.listTables().stream().map(Game::getName).toList();
    }

    private Game lobbyTable(String name) {
        return pokerGameService.listTables().stream().filter(g -> g.getName().equals(name)).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("makes the six configured tables: three at 10/20 and three at 20/40")
    void makesTheConfiguredTables() {
        assertThat(lobby.syncLobbyTables()).isEqualTo(6);

        List<Game> tables = pokerGameService.listTables();
        assertThat(tables).hasSize(6);
        assertThat(tables).filteredOn(g -> g.getSmallBlind() == 10 && g.getBigBlind() == 20).hasSize(3);
        assertThat(tables).filteredOn(g -> g.getSmallBlind() == 20 && g.getBigBlind() == 40).hasSize(3);
        assertThat(tables).extracting(Game::getName).doesNotHaveDuplicates();
        assertThat(tables).extracting(Game::getId).doesNotHaveDuplicates();
        assertThat(tables).allSatisfy(g -> {
            assertThat(g.getMaxSeats()).isEqualTo(6);
            assertThat(g.getTableStatus()).isEqualTo(TableStatus.WAITING);
            assertThat(g.getTournamentId()).isNull();
        });
    }

    @Test
    @DisplayName("finds its tables again on the next start, rather than making more")
    void reusesItsTablesOnTheNextStart() {
        lobby.syncLobbyTables();
        List<UUID> first = pokerGameService.listTables().stream().map(Game::getId).toList();

        lobby.syncLobbyTables();
        lobby.syncLobbyTables();

        assertThat(saved).hasSize(6);
        assertThat(pokerGameService.listTables()).extracting(Game::getId).containsExactlyElementsOf(first);
    }

    @Test
    @DisplayName("writes nothing on a restart when nothing about the tables has changed")
    void writesNothingWhenNothingChanged() {
        lobby.syncLobbyTables();
        clearInvocations(gameRepository);

        lobby.syncLobbyTables();

        // A table mid-hand at the restart is left to the table clock, not raced for.
        verify(gameRepository, never()).save(any(Game.class));
    }

    @Test
    @DisplayName("renames a table and changes its stakes in place, while it is empty")
    void updatesAnEmptyTableInPlace() {
        lobby.syncLobbyTables();
        UUID id = lobbyTable("Addis").getId();

        configure(new LobbyProperties.Table("nlhe-10-20-1", "Addis Ababa", 25, 50, 6));
        lobby.syncLobbyTables();

        Game renamed = saved.get(id);
        assertThat(renamed.getName()).isEqualTo("Addis Ababa");
        assertThat(renamed.getSmallBlind()).isEqualTo(25);
        assertThat(renamed.getBigBlind()).isEqualTo(50);
        assertThat(renamed.getMinRaiseAmount()).isEqualTo(50);
    }

    @Test
    @DisplayName("never changes the stakes under players who bought in for the old ones")
    void keepsTheStakesOfATableWithPlayers() {
        lobby.syncLobbyTables();
        Game addis = lobbyTable("Addis");
        Player seated = new Player("alice", 800);
        seated.setUserId(UUID.randomUUID());
        addis.addPlayer(seated);

        configure(new LobbyProperties.Table("nlhe-10-20-1", "Addis", 25, 50, 6));
        lobby.syncLobbyTables();

        assertThat(saved.get(addis.getId()).getBigBlind()).isEqualTo(20);
    }

    @Test
    @DisplayName("takes a table dropped from the configuration out of the lobby, without deleting it")
    void retiresADroppedTable() {
        lobby.syncLobbyTables();
        Game axum = lobbyTable("Axum");

        configure(new LobbyProperties.Table("nlhe-10-20-1", "Addis", 10, 20, 6));
        lobby.syncLobbyTables();

        assertThat(lobbyNames()).containsExactly("Addis");
        assertThat(saved).containsKey(axum.getId());
        assertThat(saved.get(axum.getId()).getLobbyKey()).isNull();
    }

    @Test
    @DisplayName("skips an entry it cannot make, and a second entry for the same key")
    void skipsUnusableEntries() {
        configure(
                new LobbyProperties.Table("good", "Good", 10, 20, 6),
                new LobbyProperties.Table("good", "Same key", 10, 20, 6),
                new LobbyProperties.Table("bad-blinds", "Bad", 20, 10, 6),
                new LobbyProperties.Table("too-big", "Big", 10, 20, 9),
                new LobbyProperties.Table(" ", "No key", 10, 20, 6));

        assertThat(lobby.syncLobbyTables()).isEqualTo(1);
        assertThat(lobbyNames()).containsExactly("Good");
    }

    @Test
    @DisplayName("lists no other table in the lobby, and will not let one of its own be removed")
    void listsOnlyItsOwnTablesAndKeepsThem() {
        lobby.syncLobbyTables();
        Game other = pokerGameService.createTable("Made through the API", 6, 10, 20);

        assertThat(lobbyNames()).hasSize(6).doesNotContain("Made through the API");
        assertThat(saved).containsKey(other.getId());

        Game addis = lobbyTable("Addis");
        assertThatThrownBy(() -> pokerGameService.deleteTable(addis.getId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("lobby");
    }
}
