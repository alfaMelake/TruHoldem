package com.truholdem.integration;

import com.truholdem.config.TestConfig;
import com.truholdem.dto.UserRegistrationDto;
import com.truholdem.model.User;
import com.truholdem.repository.UserRepository;
import com.truholdem.security.JwtUtil;
import com.truholdem.service.UserService;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The administration API's refusals over real HTTP, on a running server.
 *
 * <p>MockMvc never performs the servlet's error dispatch, so a refusal sent as a servlet
 * error looks right there and arrives as something else in a browser: a player refused the
 * admin API was getting 401 (signed out) instead of 403 (not allowed), which tells a page to
 * renew a sign-in that is fine.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(TestConfig.class)
@DisplayName("Tournament administration over HTTP: the right refusal")
class AdminAuthorizationHttpTest {

    @LocalServerPort private int port;
    @Value("${server.servlet.context-path:}") private String contextPath;
    @Autowired private UserService users;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtUtil jwt;

    private final HttpClient http = HttpClient.newHttpClient();

    private String token(String prefix, boolean admin) {
        String name = prefix + UUID.randomUUID().toString().substring(0, 6);
        String phone = "+2519" + String.format("%08d", (int) (Math.random() * 1e8));
        User user = users.createUser(new UserRegistrationDto(phone, name, "Passw0rd!long"));
        if (admin) {
            users.addRoleToUser(user.getId(), "ADMIN");
        }
        return jwt.generateToken(userRepository.findByUsername(name).orElseThrow());
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + contextPath + path)).GET();
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    @DisplayName("a signed-in player is forbidden (403), not signed out (401); nobody signed in is 401")
    void refusals() throws Exception {
        String player = token("pat", false);
        String admin = token("boss", true);

        HttpResponse<String> asPlayer = get("/v1/admin/tournaments", player);
        assertThat(asPlayer.statusCode()).isEqualTo(403);
        assertThat(asPlayer.body()).contains("\"status\":403");

        assertThat(get("/v1/admin/tournaments/audit", player).statusCode()).isEqualTo(403);
        assertThat(get("/v1/admin/tournaments", null).statusCode()).isEqualTo(401);
        assertThat(get("/v1/admin/tournaments", admin).statusCode()).isEqualTo(200);
        // The player's own API is open to them.
        assertThat(get("/v1/tournaments", player).statusCode()).isEqualTo(200);
    }

    @Test
    @DisplayName("settlement records, every seat's cards in them, are for administrators only")
    void settlementRecords() throws Exception {
        String player = token("pat", false);
        String admin = token("boss", true);

        assertThat(get("/v1/admin/settlements", player).statusCode()).isEqualTo(403);
        assertThat(get("/v1/admin/settlements/" + java.util.UUID.randomUUID(), player).statusCode()).isEqualTo(403);
        assertThat(get("/v1/admin/settlements", null).statusCode()).isEqualTo(401);
        assertThat(get("/v1/admin/settlements", admin).statusCode()).isEqualTo(200);
        assertThat(get("/v1/admin/settlements/" + java.util.UUID.randomUUID(), admin).statusCode()).isEqualTo(404);
        // A player's own view of a hand is theirs only: one they were not in is not found.
        assertThat(get("/v1/history/" + java.util.UUID.randomUUID() + "/settlement", player).statusCode()).isEqualTo(404);
    }

    @Test
    @DisplayName("the wallet's administration is for administrators only; a player's own wallet is theirs")
    void walletAdministration() throws Exception {
        String player = token("pat", false);
        String admin = token("boss", true);

        for (String path : new String[] {"/v1/admin/wallet/queues", "/v1/admin/wallet/deposits",
                "/v1/admin/wallet/withdrawals", "/v1/admin/wallet/ledger", "/v1/admin/wallet/settings"}) {
            HttpResponse<String> asPlayer = get(path, player);
            assertThat(asPlayer.statusCode()).as(path).isEqualTo(403);
            assertThat(get(path, null).statusCode()).as(path).isEqualTo(401);
            assertThat(get(path, admin).statusCode()).as(path).isEqualTo(200);
        }
        assertThat(get("/v1/wallet", null).statusCode()).isEqualTo(401);
        assertThat(get("/v1/wallet", player).statusCode()).isEqualTo(200);
    }

    @Test
    @DisplayName("cash-game administration, reports and exports are for administrators only")
    void cashAdministration() throws Exception {
        String player = token("pat", false);
        String admin = token("boss", true);

        for (String path : new String[] {"/v1/admin/cash/overview", "/v1/admin/cash/tables", "/v1/admin/cash/live",
                "/v1/admin/cash/players", "/v1/admin/cash/revenue", "/v1/admin/cash/revenue/csv",
                "/v1/admin/cash/reports", "/v1/admin/cash/reports/csv", "/v1/admin/cash/rake"}) {
            assertThat(get(path, player).statusCode()).as(path).isEqualTo(403);
            assertThat(get(path, null).statusCode()).as(path).isEqualTo(401);
            assertThat(get(path, admin).statusCode()).as(path).isEqualTo(200);
        }
        String table = "{\"name\":\"Theirs\",\"smallBlind\":5,\"bigBlind\":10,\"maxSeats\":6}";
        assertThat(post("/v1/admin/cash/tables", table, player).statusCode()).isEqualTo(403);
        assertThat(post("/v1/admin/cash/players/" + java.util.UUID.randomUUID() + "/sign-out",
                "{\"reason\":\"test\"}", player).statusCode()).isEqualTo(403);

        HttpResponse<String> csv = get("/v1/admin/cash/revenue/csv", admin);
        assertThat(csv.headers().firstValue("Content-Type").orElse("")).startsWith("text/csv");
        assertThat(csv.headers().firstValue("Content-Disposition").orElse("")).startsWith("attachment");
        assertThat(csv.body()).startsWith("group,key,label,rake_birr,raked_hands");
        assertThat(get("/v1/admin/cash/reports?period=year", admin).statusCode()).isEqualTo(400);
        assertThat(post("/v1/admin/cash/players/" + java.util.UUID.randomUUID() + "/sign-out", "{\"reason\":\"\"}", admin)
                .statusCode()).as("a reason is required").isEqualTo(400);
    }

    @Test
    @DisplayName("a player signed out everywhere is refused at once, the token they hold with them")
    void signedOutEverywhere() throws Exception {
        String admin = token("boss", true);
        String player = token("pat", false);
        UUID playerId = userRepository.findByUsername(jwt.getUsernameFromToken(player)).orElseThrow().getId();
        assertThat(get("/v1/wallet", player).statusCode()).isEqualTo(200);

        HttpResponse<String> out = post("/v1/admin/cash/players/" + playerId + "/sign-out",
                "{\"reason\":\"Account reported stolen\"}", admin);
        assertThat(out.statusCode()).isEqualTo(204);

        assertThat(get("/v1/wallet", player).statusCode()).as("the token from before").isEqualTo(401);
        assertThat(get("/v1/wallet", admin).statusCode()).as("nobody else is touched").isEqualTo(200);
    }

    @Test
    @DisplayName("only administrators create tables")
    void tableCreation() throws Exception {
        String player = token("pat", false);
        String admin = token("boss", true);
        String body = "{\"name\":\"Mine\",\"maxSeats\":6,\"smallBlind\":5,\"bigBlind\":10}";

        HttpResponse<String> asPlayer = post("/v1/poker/tables", body, player);
        assertThat(asPlayer.statusCode()).isEqualTo(403);
        HttpResponse<String> asAdmin = post("/v1/poker/tables", body, admin);
        assertThat(asAdmin.statusCode()).isEqualTo(201);
        assertThat(asAdmin.body()).contains("\"moneyMode\":\"PLAY\"");
    }

    private HttpResponse<String> post(String path, String json, String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + contextPath + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
