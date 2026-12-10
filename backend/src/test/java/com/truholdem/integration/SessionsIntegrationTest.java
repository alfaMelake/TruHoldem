package com.truholdem.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import com.truholdem.model.User;
import com.truholdem.repository.UserRepository;

/**
 * Signing in and out, and what the server says to those who may not, over real requests
 * and through the real security rules. The other tests put their own in their place.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(SessionsIntegrationTest.NoBroker.class)
@TestPropertySource(properties = {
        "app.lobby.seed=true",
        "app.security.authorization.enabled=true",
        "spring.datasource.url=jdbc:h2:mem:truholdem_sessions;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;"
                + "DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=VALUE",
})
@DisplayName("Sessions")
class SessionsIntegrationTest {

    /** Nothing listens over a socket here. */
    @TestConfiguration
    static class NoBroker {
        @Bean
        @Primary
        SimpMessagingTemplate simpMessagingTemplate() {
            return mock(SimpMessagingTemplate.class);
        }
    }

    private static final String PASSWORD = "Passw0rd!";
    private static final String TABLES = "/v1/poker/tables";

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private UserRepository users;

    @Autowired
    private com.truholdem.service.UserService userService;

    private static int nextPhone = 10_000_000;

    /**
     * A table made the only way tables are made: by an administrator. Players then sit at it as
     * at any lobby table.
     */
    private String newTable(String name, int maxSeats) {
        Session boss = signIn(register("boss_" + nextPhone));
        User account = users.findByUsername(boss.username()).orElseThrow();
        userService.addRoleToUser(account.getId(), "ADMIN");
        return (String) call(HttpMethod.POST, TABLES, boss.access(),
                Map.of("name", name, "maxSeats", maxSeats, "smallBlind", 10, "bigBlind", 20)).getBody().get("id");
    }

    private record Session(String username, String access, String refresh) {
    }

    @SuppressWarnings("rawtypes")
    private ResponseEntity<Map> call(HttpMethod method, String path, String token, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return http.exchange(path, method, new HttpEntity<>(body, headers), Map.class);
    }

    private String register(String username) {
        String phone = "+2519" + nextPhone++;
        assertThat(call(HttpMethod.POST, "/auth/register", null,
                Map.of("phoneNumber", phone, "username", username, "password", PASSWORD)).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        return phone;
    }

    private Session signIn(String phone) {
        Map<?, ?> answer = call(HttpMethod.POST, "/auth/login", null,
                Map.of("phoneNumber", phone, "password", PASSWORD)).getBody();
        return new Session((String) answer.get("username"), (String) answer.get("accessToken"),
                (String) answer.get("refreshToken"));
    }

    private HttpStatus refresh(Session session) {
        return HttpStatus.valueOf(call(HttpMethod.POST, "/auth/refresh", null,
                Map.of("refreshToken", session.refresh())).getStatusCode().value());
    }

    @Test
    @DisplayName("nobody signed in is 401, with a word about it; signed in and not allowed is 403")
    void unauthenticatedIsNotForbidden() {
        ResponseEntity<?> nobody = call(HttpMethod.GET, "/v1/poker/tables/mine", null, null);
        assertThat(nobody.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(nobody.getBody()).asString().contains("You need to be signed in");

        assertThat(call(HttpMethod.GET, "/v1/poker/tables/mine", "not-a-token", null).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        Session player = signIn(register("plain_player"));
        assertThat(call(HttpMethod.GET, "/v1/users/active", player.access(), null).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.DELETE, "/v1/history/game/" + java.util.UUID.randomUUID(), player.access(), null)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("signing out ends this device's session, and only this device's")
    void signingOut() {
        String phone = register("two_devices");
        Session laptop = signIn(phone);
        Session mobile = signIn(phone);

        ResponseEntity<?> out = call(HttpMethod.POST, "/auth/logout", laptop.access(),
                Map.of("refreshToken", laptop.refresh()));

        assertThat(out.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(refresh(laptop)).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(refresh(mobile)).isEqualTo(HttpStatus.OK);
    }

    @Test
    @DisplayName("nobody can end a session that is not theirs")
    void otherPeoplesSessions() {
        Session mine = signIn(register("session_owner"));
        Session other = signIn(register("somebody_else"));

        call(HttpMethod.POST, "/auth/logout", other.access(), Map.of("refreshToken", mine.refresh()));

        assertThat(refresh(mine)).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.POST, "/auth/logout", null, Map.of("refreshToken", mine.refresh())).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(refresh(mine)).isEqualTo(HttpStatus.OK);
    }

    @Test
    @DisplayName("a password can be changed by whoever is signed in")
    void changingAPassword() {
        Session player = signIn(register("password_changer"));

        assertThat(call(HttpMethod.POST, "/auth/change-password", null,
                Map.of("currentPassword", PASSWORD, "newPassword", "An0therOne!")).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(call(HttpMethod.POST, "/auth/change-password", player.access(),
                Map.of("currentPassword", PASSWORD, "newPassword", "An0therOne!")).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(refresh(player)).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("a deactivated account is signed out")
    void deactivated() {
        Session player = signIn(register("deactivated"));
        assertThat(call(HttpMethod.GET, "/v1/users/profile", player.access(), null).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        User account = users.findByUsername("deactivated").orElseThrow();
        account.setActive(false);
        users.save(account);

        assertThat(call(HttpMethod.GET, "/v1/users/profile", player.access(), null).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(refresh(player)).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("a request the API cannot make sense of is the caller's mistake")
    void mistakes() {
        Session player = signIn(register("mistaken"));

        assertThat(call(HttpMethod.GET, "/v1/nothing/here", player.access(), null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.PUT, TABLES, player.access(), Map.of()).getStatusCode())
                .isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        assertThat(call(HttpMethod.POST, TABLES, player.access(), "{ not json").getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.GET, "/stats/search", null, null).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("a player with no record yet has one of nothing")
    void newPlayersRecord() {
        ResponseEntity<?> summary = call(HttpMethod.GET, "/stats/player/never_played/summary", null, null);

        assertThat(summary.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(summary.getBody()).asString().contains("handsPlayed=0").contains("never_played");
    }

    @Test
    @DisplayName("only a player at a table deals at it, and only between hands")
    void dealing() {
        Session a = signIn(register("dealer_a"));
        Session b = signIn(register("dealer_b"));
        Session passerBy = signIn(register("passer_by"));
        // A player may not make a table; an administrator does.
        assertThat(call(HttpMethod.POST, TABLES, a.access(),
                Map.of("name", "Mine", "maxSeats", 6, "smallBlind", 10, "bigBlind", 20)).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        String id = newTable("Dealing", 6);
        for (Session s : List.of(a, b)) {
            assertThat(call(HttpMethod.POST, TABLES + "/" + id + "/join", s.access(), Map.of("startingChips", 2000))
                    .getStatusCode()).isEqualTo(HttpStatus.OK);
        }

        Map<?, ?> table = call(HttpMethod.GET, TABLES + "/" + id, a.access(), null).getBody();
        String seat = (String) table.get("viewerPlayerId");
        assertThat(call(HttpMethod.POST, "/v1/poker/game/" + id + "/player/" + seat + "/action", a.access(),
                Map.of("playerId", seat, "action", "BET", "amount", 100)).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);

        assertThat(call(HttpMethod.POST, TABLES + "/" + id + "/start", passerBy.access(), null).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.POST, TABLES + "/" + id + "/start", a.access(), null).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.POST, "/v1/poker/game/" + id + "/new-hand", a.access(), null).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("a hand played is in the history of those who played it, and nobody else's")
    void ownHands() throws InterruptedException {
        Session a = signIn(register("history_a"));
        Session b = signIn(register("history_b"));
        Session passerBy = signIn(register("history_c"));
        String id = newTable("History", 2);
        for (Session s : List.of(a, b)) {
            call(HttpMethod.POST, TABLES + "/" + id + "/join", s.access(), Map.of("startingChips", 2000));
        }
        call(HttpMethod.POST, TABLES + "/" + id + "/start", a.access(), null);
        Map<?, ?> table = call(HttpMethod.GET, TABLES + "/" + id, a.access(), null).getBody();
        Map<?, ?> toAct = (Map<?, ?>) ((List<?>) table.get("players")).get((Integer) table.get("currentPlayerIndex"));
        Session folder = toAct.get("name").equals("history_a") ? a : b;
        Session winner = folder == a ? b : a;
        assertThat(call(HttpMethod.POST, "/v1/poker/game/" + id + "/player/" + toAct.get("id") + "/action", folder.access(),
                Map.of("playerId", toAct.get("id"), "action", "FOLD", "amount", 0)).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        // The record is made just after the move is answered.
        for (int i = 0; i < 50 && hands(winner).isEmpty(); i++) {
            Thread.sleep(100);
        }
        List<?> won = hands(winner);
        List<?> lost = hands(folder);
        assertThat(won).hasSize(1);
        assertThat(((Map<?, ?>) won.get(0)).get("won")).isEqualTo(true);
        assertThat(((Map<?, ?>) won.get(0)).get("net")).isEqualTo(10);
        assertThat(((Map<?, ?>) lost.get(0)).get("won")).isEqualTo(false);
        assertThat(((Map<?, ?>) lost.get(0)).get("net")).isEqualTo(-10);
        assertThat(((Map<?, ?>) lost.get(0)).get("playedAt")).asString().endsWith("Z");
        assertThat(hands(passerBy)).isEmpty();

        String hand = (String) ((Map<?, ?>) won.get(0)).get("id");
        Map<?, ?> replay = call(HttpMethod.GET, "/v1/history/" + hand + "/replay", winner.access(), null).getBody();
        for (Object player : (List<?>) replay.get("players")) {
            Map<?, ?> seat = (Map<?, ?>) player;
            boolean mine = seat.get("name").equals(winner.username());
            assertThat(seat.get("holeCard1") != null).as("cards of " + seat.get("name")).isEqualTo(mine);
        }
        assertThat(call(HttpMethod.GET, "/v1/history/" + hand + "/replay", passerBy.access(), null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/v1/history/" + hand, passerBy.access(), null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);

        // And it is in both their records.
        assertThat(call(HttpMethod.GET, "/stats/player/" + winner.username() + "/summary", null, null).getBody())
                .asString().contains("handsPlayed=1").contains("handsWon=1").contains("netProfit=10");
        assertThat(call(HttpMethod.GET, "/stats/player/" + folder.username() + "/summary", null, null).getBody())
                .asString().contains("handsPlayed=1").contains("handsWon=0").contains("netProfit=-10");
    }

    @Test
    @DisplayName("sitting down mid-hand in a lower seat does not take the turn from the player it is with")
    void midHandSeat() {
        Session a = signIn(register("mid_a"));
        Session b = signIn(register("mid_b"));
        Session late = signIn(register("mid_late"));
        String id = newTable("Mid hand", 6);
        call(HttpMethod.POST, TABLES + "/" + id + "/join", a.access(), Map.of("startingChips", 2000, "seatPosition", 2));
        call(HttpMethod.POST, TABLES + "/" + id + "/join", b.access(), Map.of("startingChips", 2000, "seatPosition", 4));
        call(HttpMethod.POST, TABLES + "/" + id + "/start", a.access(), null);
        String before = currentPlayer(id, a);

        call(HttpMethod.POST, TABLES + "/" + id + "/join", late.access(), Map.of("startingChips", 2000, "seatPosition", 0));

        assertThat(currentPlayer(id, a)).isEqualTo(before).isNotEqualTo("mid_late");
    }

    private String currentPlayer(String id, Session viewer) {
        Map<?, ?> table = call(HttpMethod.GET, TABLES + "/" + id, viewer.access(), null).getBody();
        return (String) ((Map<?, ?>) ((List<?>) table.get("players")).get((Integer) table.get("currentPlayerIndex"))).get("name");
    }

    private List<?> hands(Session session) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(session.access());
        return http.exchange("/v1/history/mine", HttpMethod.GET, new HttpEntity<>(headers), List.class).getBody();
    }
}
