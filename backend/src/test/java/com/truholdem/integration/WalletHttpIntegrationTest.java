package com.truholdem.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.truholdem.config.TestConfig;
import com.truholdem.dto.UserRegistrationDto;
import com.truholdem.model.User;
import com.truholdem.repository.UserRepository;
import com.truholdem.security.JwtUtil;
import com.truholdem.service.UserService;

/**
 * The wallet through the real security chain, with real sign-in tokens: a player reaches only
 * their own wallet, administrators decide requests, and every answer says what happened.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestConfig.class)
@DisplayName("Wallet over the API")
class WalletHttpIntegrationTest {

    @Autowired private MockMvc mvc;
    @Autowired private UserService users;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtUtil jwt;
    @Autowired private ObjectMapper json;

    private String adminToken;
    private String playerToken;
    private String otherToken;

    private String account(String prefix, boolean admin) {
        String name = prefix + UUID.randomUUID().toString().substring(0, 6);
        String phone = "+2519" + String.format("%08d", (int) (Math.random() * 1e8));
        User user = users.createUser(new UserRegistrationDto(phone, name, "Passw0rd!long"));
        if (admin) {
            users.addRoleToUser(user.getId(), "ADMIN");
        }
        return jwt.generateToken(userRepository.findByUsername(name).orElseThrow());
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    @BeforeEach
    void setUp() throws Exception {
        adminToken = account("boss", true);
        playerToken = account("pat", false);
        otherToken = account("sam", false);
        mvc.perform(put("/v1/admin/wallet/settings/wallet.deposit.telebirr.account")
                        .header("Authorization", bearer(adminToken)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":\"0911000000\",\"reason\":\"Platform Telebirr account\"}"))
                .andExpect(status().isOk());
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }

    @Test
    @DisplayName("a wallet needs a sign-in; the administration needs the ADMIN role")
    void whoMay() throws Exception {
        mvc.perform(get("/v1/wallet")).andExpect(status().isUnauthorized());
        mvc.perform(get("/v1/wallet").header("Authorization", bearer(playerToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(0))
                .andExpect(jsonPath("$.currency").value("ETB"));
        for (String path : new String[] {"/v1/admin/wallet/queues", "/v1/admin/wallet/deposits",
                "/v1/admin/wallet/withdrawals", "/v1/admin/wallet/ledger", "/v1/admin/wallet/settings",
                "/v1/admin/wallet/reconciliation", "/v1/admin/wallet/totals"}) {
            mvc.perform(get(path).header("Authorization", bearer(playerToken))).andExpect(status().isForbidden());
            mvc.perform(get(path).header("Authorization", bearer(adminToken))).andExpect(status().isOk());
        }
        mvc.perform(post("/v1/admin/wallet/adjustments").header("Authorization", bearer(playerToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + UUID.randomUUID() + "\",\"direction\":\"CREDIT\",\"amount\":\"1000\","
                                + "\"reason\":\"me\",\"clientKey\":\"k1\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("a deposit from request to credit: one request per key, a receipt, approval once, only the owner may touch it")
    void depositRoundTrip() throws Exception {
        mvc.perform(get("/v1/wallet/methods").header("Authorization", bearer(playerToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deposit[0].method").value("TELEBIRR"))
                .andExpect(jsonPath("$.deposit[0].account").value("+251911000000"));

        String reference = "TB" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String request = "{\"method\":\"TELEBIRR\",\"amount\":\"150.50\",\"providerReference\":\"" + reference
                + "\",\"payerAccount\":\"0912345678\"}";
        MvcResult created = mvc.perform(post("/v1/wallet/deposits").header("Authorization", bearer(playerToken))
                        .header("Idempotency-Key", "dep-1").contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.amount").value(15050))
                .andReturn();
        String id = body(created).get("id").asText();
        mvc.perform(post("/v1/wallet/deposits").header("Authorization", bearer(playerToken))
                        .header("Idempotency-Key", "dep-1").contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(id));

        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 9, 9};
        mvc.perform(multipart("/v1/wallet/deposits/{id}/evidence", id)
                        .file(new MockMultipartFile("file", "receipt.png", "image/png", png))
                        .header("Authorization", bearer(playerToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.evidenceCount").value(1));
        mvc.perform(post("/v1/wallet/deposits/{id}/cancel", id).header("Authorization", bearer(otherToken)))
                .andExpect(status().isNotFound());
        mvc.perform(get("/v1/wallet").header("Authorization", bearer(playerToken)))
                .andExpect(jsonPath("$.available").value(0))
                .andExpect(jsonPath("$.pendingDeposits").value(15050));

        MvcResult found = mvc.perform(get("/v1/admin/wallet/deposits").param("status", "PENDING").param("q", reference)
                        .header("Authorization", bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andReturn();
        assertThat(body(found).get("total").asLong()).isEqualTo(1);

        MvcResult detail = mvc.perform(get("/v1/admin/wallet/deposits/{id}", id).header("Authorization", bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.evidence[0].contentType").value("image/png"))
                .andReturn();
        String evidenceId = body(detail).get("evidence").get(0).get("id").asText();
        mvc.perform(get("/v1/admin/wallet/deposits/{id}/evidence/{e}", id, evidenceId).header("Authorization", bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/png"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
        mvc.perform(get("/v1/admin/wallet/deposits/{id}/evidence/{e}", id, evidenceId).header("Authorization", bearer(playerToken)))
                .andExpect(status().isForbidden());

        mvc.perform(post("/v1/admin/wallet/deposits/{id}/approve", id).header("Authorization", bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"Seen on statement\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/v1/admin/wallet/deposits/{id}/approve", id).header("Authorization", bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"Seen on statement\",\"internalNote\":\"Matched on the Telebirr statement\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deposit.status").value("APPROVED"));
        mvc.perform(post("/v1/admin/wallet/deposits/{id}/approve", id).header("Authorization", bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict());
        mvc.perform(get("/v1/wallet").header("Authorization", bearer(playerToken)))
                .andExpect(jsonPath("$.available").value(15050))
                .andExpect(jsonPath("$.pendingDeposits").value(0));
        mvc.perform(get("/v1/wallet/transactions").header("Authorization", bearer(playerToken)))
                .andExpect(jsonPath("$.items[0].kind").value("DEPOSIT"))
                .andExpect(jsonPath("$.items[0].availableChange").value(15050));
    }

    @Test
    @DisplayName("asking to withdraw more than is available is refused with 409 and the available balance")
    void withdrawalRefused() throws Exception {
        mvc.perform(post("/v1/wallet/withdrawals").header("Authorization", bearer(playerToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"method\":\"TELEBIRR\",\"amount\":\"50\",\"payeeName\":\"Pat\",\"payeeAccount\":\"0912345678\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Insufficient funds"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("0.00 birr")));
        mvc.perform(post("/v1/wallet/withdrawals").header("Authorization", bearer(playerToken))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"method\":\"TELEBIRR\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("an adjustment without a reason is refused; with one it is made and shows in the ledger")
    void adjustment() throws Exception {
        MvcResult me = mvc.perform(get("/v1/users/profile").header("Authorization", bearer(playerToken)))
                .andExpect(status().isOk()).andReturn();
        String userId = body(me).get("id").asText();

        mvc.perform(post("/v1/admin/wallet/adjustments").header("Authorization", bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + userId + "\",\"direction\":\"CREDIT\",\"amount\":\"25\",\"clientKey\":\"k1\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/v1/admin/wallet/adjustments").header("Authorization", bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + userId + "\",\"direction\":\"CREDIT\",\"amount\":\"25\","
                                + "\"reason\":\"Tournament prize paid by hand\",\"clientKey\":\"k1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(2500));
        mvc.perform(get("/v1/admin/wallet/ledger").param("userId", userId).param("kind", "ADMIN_CREDIT")
                        .header("Authorization", bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].memo").value("Tournament prize paid by hand"))
                .andExpect(jsonPath("$.items[0].legs.length()").value(2));
    }
}
