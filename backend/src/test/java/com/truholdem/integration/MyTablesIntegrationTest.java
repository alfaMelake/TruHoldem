package com.truholdem.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import com.truholdem.config.TestConfig;
import com.truholdem.config.TestSecurityConfig;
import com.truholdem.model.Game;
import com.truholdem.model.Player;
import com.truholdem.repository.GameRepository;
import com.truholdem.service.PokerGameService;
import com.truholdem.service.TableSeatingService;

/**
 * "My Tables" against a real database: the tables an account is seated at, read from the
 * seats themselves.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import({ TestConfig.class, TestSecurityConfig.class })
@DisplayName("My tables")
class MyTablesIntegrationTest {

    @Autowired
    private PokerGameService pokerGameService;

    @Autowired
    private TableSeatingService seatingService;

    @Autowired
    private GameRepository gameRepository;

    private final List<UUID> tables = new ArrayList<>();

    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();
    private final UUID carol = UUID.randomUUID();

    @AfterEach
    void removeTables() {
        tables.forEach(gameRepository::deleteById);
    }

    private Game newTable(String name) {
        Game table = pokerGameService.createTable(name, 6, 10, 20);
        tables.add(table.getId());
        return table;
    }

    private Player sit(Game table, String name, UUID userId) {
        Game seated = seatingService.takeSeat(table.getId(), name, 1000, userId, null);
        return seated.getPlayers().stream().filter(p -> userId.equals(p.getUserId())).findFirst().orElseThrow();
    }

    private List<UUID> tablesOf(UUID userId) {
        return pokerGameService.listTablesForUser(userId).stream().map(Game::getId).toList();
    }

    @Test
    @DisplayName("lists every table the account holds a seat at, and no other")
    void listsEveryTableWithASeat() {
        Game first = newTable("First");
        Game second = newTable("Second");
        Game watched = newTable("Watched");
        sit(first, "alice", alice);
        sit(second, "alice", alice);
        sit(watched, "bob", bob);

        assertThat(tablesOf(alice)).containsExactlyInAnyOrder(first.getId(), second.getId());
        assertThat(tablesOf(bob)).containsExactly(watched.getId());
        assertThat(tablesOf(carol)).isEmpty();
    }

    @Test
    @DisplayName("drops a table the moment the seat is given up, mid-hand included")
    void dropsATableOnceTheSeatIsGivenUp() {
        Game table = newTable("Live");
        Player aliceSeat = sit(table, "alice", alice);
        sit(table, "bob", bob);
        sit(table, "carol", carol);
        pokerGameService.startTableHand(table.getId());

        pokerGameService.leaveTable(table.getId(), aliceSeat.getId());

        // Mid-hand the seat is still a row, marked as leaving until the next deal -- and it
        // is no longer alice's table all the same.
        Game after = pokerGameService.getGame(table.getId()).orElseThrow();
        assertThat(after.getPlayers()).anySatisfy(p -> {
            assertThat(p.getUserId()).isEqualTo(alice);
            assertThat(p.isLeaving()).isTrue();
        });
        assertThat(tablesOf(alice)).isEmpty();
        assertThat(tablesOf(bob)).containsExactly(table.getId());
    }
}
