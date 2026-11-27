package com.truholdem.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.truholdem.config.TestConfig;
import com.truholdem.dto.CreateTournamentRequest;
import com.truholdem.dto.UserRegistrationDto;
import com.truholdem.model.TournamentType;
import com.truholdem.model.User;
import com.truholdem.repository.AdminAuditRepository;
import com.truholdem.repository.UserRepository;
import com.truholdem.security.JwtUtil;
import com.truholdem.service.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Administration through the real security chain: signed-in with a real token, roles from
 * the database. The dashboard's protection is the server's, not the client's.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestConfig.class)
@DisplayName("Tournament administration: who may")
class AdminAuthorizationIntegrationTest {

    @Autowired private MockMvc mvc;
    @Autowired private UserService users;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtUtil jwt;
    @Autowired private ObjectMapper json;
    @Autowired private AdminAuditRepository audit;

    private String adminToken;
    private String playerToken;
    private String otherToken;
    private String adminName;

    private String account(String prefix, boolean admin) {
        String name = prefix + UUID.randomUUID().toString().substring(0, 6);
        String phone = "+2519" + String.format("%08d", (int) (Math.random() * 1e8));
        User user = users.createUser(new UserRegistrationDto(phone, name, "Passw0rd!long"));
        if (admin) {
            users.addRoleToUser(user.getId(), "ADMIN");
        }
        return jwt.generateToken(userRepository.findByUsername(name).orElseThrow());
    }

    @BeforeEach
    void setUp() {
        adminName = null;
        adminToken = account("boss", true);
        playerToken = account("pat", false);
        otherToken = account("sam", false);
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }

    private UUID createAsAdmin() throws Exception {
        MvcResult result = mvc.perform(post("/v1/admin/tournaments").header("Authorization", bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(CreateTournamentRequest.freezeout("Admin Cup", 100, 9))))
                .andExpect(status().isCreated()).andReturn();
        JsonNode body = json.readTree(result.getResponse().getContentAsString());
        return UUID.fromString(body.get("id").asText());
    }

    @Test
    @DisplayName("no token: refused; a player's token: forbidden; an administrator's: allowed")
    void onlyAdministrators() throws Exception {
        mvc.perform(get("/v1/admin/tournaments")).andExpect(status().isUnauthorized());
        mvc.perform(get("/v1/admin/tournaments").header("Authorization", bearer(playerToken)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/v1/admin/tournaments").header("Authorization", bearer(adminToken)))
                .andExpect(status().isOk());
        mvc.perform(get("/v1/admin/tournaments/audit").header("Authorization", bearer(playerToken)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("a player cannot use any administrative action, even on a tournament they organise")
    void playersCannotAdminister() throws Exception {
        UUID id = createAsAdmin();
        mvc.perform(post("/v1/admin/tournaments/{id}/cancel", id).header("Authorization", bearer(playerToken))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"mine now\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/v1/admin/tournaments/{id}/start", id).header("Authorization", bearer(playerToken)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("a destructive action needs a reason, and is recorded with who did it")
    void reasonsAndAudit() throws Exception {
        UUID id = createAsAdmin();
        mvc.perform(post("/v1/admin/tournaments/{id}/cancel", id).header("Authorization", bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/v1/admin/tournaments/{id}/cancel", id).header("Authorization", bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Venue closed\"}"))
                .andExpect(status().isNoContent());

        var trail = audit.findByTournamentIdOrderByCreatedAtDesc(id, PageRequest.of(0, 10));
        assertThat(trail).extracting(a -> a.getAction()).contains("TOURNAMENT_CREATED", "TOURNAMENT_CANCELLED");
        assertThat(trail).filteredOn(a -> a.getAction().equals("TOURNAMENT_CANCELLED"))
                .allMatch(a -> "Venue closed".equals(a.getReason()) && a.getActorName().startsWith("boss"));
    }

    @Test
    @DisplayName("an organiser runs their tournament up to the start; after it, only an administrator can pause it")
    void organiserLimits() throws Exception {
        MvcResult created = mvc.perform(post("/v1/tournaments").header("Authorization", bearer(playerToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(CreateTournamentRequest.builder("Pat's game", TournamentType.FREEZEOUT)
                                .players(2, 9).build())))
                .andExpect(status().isCreated()).andReturn();
        UUID id = UUID.fromString(json.readTree(created.getResponse().getContentAsString()).get("id").asText());

        mvc.perform(post("/v1/tournaments/{id}/register", id).header("Authorization", bearer(playerToken)))
                .andExpect(status().isOk());
        mvc.perform(post("/v1/tournaments/{id}/register", id).header("Authorization", bearer(otherToken)))
                .andExpect(status().isOk());
        mvc.perform(post("/v1/tournaments/{id}/start", id).header("Authorization", bearer(otherToken)))
                .andExpect(status().isForbidden());
        mvc.perform(post("/v1/tournaments/{id}/start", id).header("Authorization", bearer(playerToken)))
                .andExpect(status().isOk());

        mvc.perform(post("/v1/tournaments/{id}/pause", id).header("Authorization", bearer(playerToken)))
                .andExpect(status().isForbidden());
        mvc.perform(post("/v1/tournaments/{id}/cancel", id).header("Authorization", bearer(playerToken))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"losing\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/v1/tournaments/{id}/pause", id).header("Authorization", bearer(adminToken)))
                .andExpect(status().isOk());
    }
}
