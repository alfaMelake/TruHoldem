package com.truholdem.config;

import com.truholdem.security.JwtAuthenticationFilter;
import com.truholdem.security.RestAccessDeniedHandler;
import com.truholdem.security.RestAuthenticationEntryPoint;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import java.util.Arrays;
import java.util.List;

/**
 * Security configuration for the TruHoldem application.
 *
 * This configuration implements JWT-based stateless authentication with the following security measures:
 * - JWT token validation for protected endpoints
 * - Stateless session management (no server-side session)
 * - CSRF disabled for REST API (stateless authentication mitigates CSRF risks)
 * - Role-based access control via method security
 * - Secured actuator endpoints (only health/info public)
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity(prePostEnabled = true)
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final RestAuthenticationEntryPoint authenticationEntryPoint;
    private final RestAccessDeniedHandler accessDeniedHandler;
    private final AppProperties appProperties;

    /**
     * When true, /actuator/prometheus is readable without authentication so that a
     * metrics scraper can reach it. Defaults to false; enable only on trusted
     * networks (set in application-local.properties for local development).
     */
    @Value("${app.actuator.prometheus-public:false}")
    private boolean prometheusPublic;

    public SecurityConfig(JwtAuthenticationFilter jwtAuthenticationFilter,
                         RestAuthenticationEntryPoint authenticationEntryPoint,
                         RestAccessDeniedHandler accessDeniedHandler,
                         AppProperties appProperties) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.authenticationEntryPoint = authenticationEntryPoint;
        this.accessDeniedHandler = accessDeniedHandler;
        this.appProperties = appProperties;
    }

    @Bean
    @Order(1)
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            // Disable CSRF for stateless REST API (JWT tokens provide CSRF protection)
            .csrf(csrf -> csrf.disable())
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            // Stateless session - no session cookies, each request authenticated via JWT
            .sessionManagement(session -> session
                .sessionCreationPolicy(SessionCreationPolicy.STATELESS)
            )
            // Nobody signed in is 401, so a page knows to renew its sign-in; 403 is for
            // somebody who is signed in and may not.
            .exceptionHandling(handling -> handling
                .authenticationEntryPoint(authenticationEntryPoint)
                .accessDeniedHandler(accessDeniedHandler))
            .authorizeHttpRequests(authz -> authz
                // Allow preflight OPTIONS requests
                .requestMatchers(org.springframework.http.HttpMethod.OPTIONS, "/**").permitAll()
                // Public authentication endpoints
                .requestMatchers("/auth/**").permitAll()

                // API Documentation - public for development
                .requestMatchers("/swagger-ui/**", "/swagger-ui.html").permitAll()
                .requestMatchers("/v3/api-docs/**", "/v3/api-docs.yaml").permitAll()

                // Actuator - only health and info public, rest require authentication
                .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                .requestMatchers("/actuator/info").permitAll()
                // Metrics scraping: open only when explicitly enabled (see prometheusPublic)
                .requestMatchers("/actuator/prometheus")
                    .access((authentication, context) -> new AuthorizationDecision(prometheusPublic))
                .requestMatchers("/actuator/**").hasRole("ADMIN")

                // WebSocket handshake - allow, actual messages secured via token
                .requestMatchers("/ws/**").permitAll()

                // Poker game endpoints - allow guest play
                .requestMatchers("/poker/**").permitAll()

                // Lobby for quick play - allow guests
                .requestMatchers("/lobby/**").permitAll()

                // Statistics and leaderboard - public for demo
                .requestMatchers("/stats/**").permitAll()

                // Game endpoints that require auth for user-specific features
                .requestMatchers("/game/**").authenticated()
                // Administration: the ADMIN role, checked again on every admin endpoint.
                .requestMatchers("/v1/admin/**").hasRole("ADMIN")
                .requestMatchers("/v1/**").authenticated()
                .requestMatchers("/v2/**").authenticated()
                .requestMatchers("/users/**").authenticated()
                .requestMatchers("/tournaments/**").authenticated()

                // Everything else requires authentication
                .anyRequest().authenticated()
            )
            // Add JWT filter before UsernamePasswordAuthenticationFilter
            .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public AuthenticationManager authenticationManager(UserDetailsService userDetailsService, PasswordEncoder passwordEncoder) {
        DaoAuthenticationProvider authenticationProvider = new DaoAuthenticationProvider();
        authenticationProvider.setUserDetailsService(userDetailsService);
        authenticationProvider.setPasswordEncoder(passwordEncoder);
        return new ProviderManager(authenticationProvider);
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12); // Increased strength for better security
    }

    /**
     * Cross-origin rules for the API, including the WebSocket handshake.
     *
     * <p>Driven by {@code app.cors.allowed-origins}. This list used to be hardcoded here,
     * which made that property -- and the {@code CORS_ORIGINS} environment variable that
     * feeds it -- dead configuration: setting either changed nothing, and the only way to
     * allow a new origin was to edit and rebuild. The failure is silent and looks like a
     * broken frontend rather than a configuration problem.
     */
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        org.springframework.web.cors.CorsConfiguration configuration = new org.springframework.web.cors.CorsConfiguration();

        configuration.setAllowedOrigins(valueOrDefault(
                appProperties.getCors().getAllowedOrigins(),
                List.of("http://localhost:4200")));
        configuration.setAllowedMethods(valueOrDefault(
                appProperties.getCors().getAllowedMethods(),
                Arrays.asList("GET", "POST", "PUT", "DELETE", "OPTIONS")));
        configuration.setAllowedHeaders(valueOrDefault(
                appProperties.getCors().getAllowedHeaders(),
                List.of("*")));
        configuration.setAllowCredentials(appProperties.getCors().isAllowCredentials());
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }

    /** Falls back when a property is absent, so a missing value cannot lock everyone out. */
    private static List<String> valueOrDefault(List<String> configured, List<String> fallback) {
        return configured == null || configured.isEmpty() ? fallback : configured;
    }
}
