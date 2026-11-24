package com.truholdem.filter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

@DisplayName("Rate limits")
class RateLimitFilterTest {

    private final RateLimitFilter filter = new RateLimitFilter(new ConcurrentHashMap<>());

    private MockHttpServletResponse call(String path) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest("POST", path), response, new MockFilterChain());
        return response;
    }

    @Test
    @DisplayName("reloading the page is not trying passwords: renewing a sign-in and signing out are not counted with them")
    void stayingSignedIn() throws Exception {
        for (int i = 0; i < 30; i++) {
            assertThat(call("/api/auth/refresh").getStatus()).isEqualTo(200);
            assertThat(call("/api/auth/logout").getStatus()).isEqualTo(200);
        }
        assertThat(call("/api/auth/login").getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("six tables waiting for players, asked after every four seconds, leave room to sit at another")
    void sixTables() throws Exception {
        for (int i = 0; i < 6 * (60 / 4 + 60 / 10); i++) {
            assertThat(call("/api/v1/poker/tables/t" + i % 6).getStatus()).isEqualTo(200);
        }
        assertThat(call("/api/v1/poker/tables/t7/join").getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("a sixth password in a minute is refused, and said to be")
    void passwords() throws Exception {
        for (int i = 0; i < 5; i++) {
            assertThat(call("/api/auth/login").getStatus()).isEqualTo(200);
        }
        MockHttpServletResponse refused = call("/api/auth/login");
        assertThat(refused.getStatus()).isEqualTo(429);
        assertThat(refused.getContentAsString()).containsPattern("Too many attempts. Try again in [0-9]+ seconds?\\.");
        // Making an account is limited too, but apart: whoever signs up then signs in.
        assertThat(call("/api/auth/register").getStatus()).isEqualTo(200);
    }
}
