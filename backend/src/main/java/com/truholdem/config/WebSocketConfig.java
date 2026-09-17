package com.truholdem.config;

import com.truholdem.security.WebSocketAuthInterceptor;
import com.truholdem.websocket.WebSocketPresenceInterceptor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

/**
 * WebSocket configuration with security.
 *
 * Security features:
 * - JWT authentication via STOMP headers on CONNECT
 * - Restricted allowed origins (configured via properties)
 * - User destination prefix for private messages
 *
 * <p>Also where the STOMP heartbeat is turned on, which is what makes a socket's silence
 * mean anything. See {@link #configureMessageBroker}.
 */
@Configuration
@EnableWebSocketMessageBroker
@ConditionalOnProperty(name = "app.websocket.enabled", havingValue = "true", matchIfMissing = true)
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    /**
     * How often each side of an open socket must say something.
     *
     * <p>Matches the interval the browser client asks for. STOMP negotiates the pair
     * down to whatever both ends will do, so a value here that disagreed with the
     * client's would simply mean fewer heartbeats than either side expects.
     */
    private static final long HEARTBEAT_MS = 10_000;

    private final AppProperties appProperties;
    private final WebSocketAuthInterceptor webSocketAuthInterceptor;
    private final WebSocketPresenceInterceptor presenceInterceptor;

    public WebSocketConfig(AppProperties appProperties,
                           WebSocketAuthInterceptor webSocketAuthInterceptor,
                           WebSocketPresenceInterceptor presenceInterceptor) {
        this.appProperties = appProperties;
        this.webSocketAuthInterceptor = webSocketAuthInterceptor;
        this.presenceInterceptor = presenceInterceptor;
    }

    /**
     * Enables the simple broker, with heartbeats.
     *
     * <p>The heartbeat is not a nicety. Without a task scheduler the broker advertises
     * {@code heart-beat: 0,0}, and a STOMP client that is told the server will not
     * heartbeat does not heartbeat either -- so an idle socket carries no traffic at all
     * in either direction. A browser that vanishes without closing its connection, which
     * is the ordinary way a phone browser goes away, then leaves a socket the server
     * still believes in until TCP eventually gives up on it, which can take hours.
     *
     * <p>That silence is what the table reads as "somebody is still sitting there", so
     * it kept dealing hand after hand to a seat whose player had gone. Heartbeats are
     * what put a bound on it: a socket that stops speaking stops counting within a
     * handful of seconds.
     */
    @Override
    public void configureMessageBroker(MessageBrokerRegistry config) {
        config.enableSimpleBroker("/topic", "/queue")
                .setHeartbeatValue(new long[] { HEARTBEAT_MS, HEARTBEAT_MS })
                .setTaskScheduler(webSocketHeartbeatScheduler());
        config.setApplicationDestinationPrefixes("/app");
        config.setUserDestinationPrefix("/user");
    }

    /**
     * Drives the broker's heartbeats. Its own scheduler rather than the shared one:
     * a heartbeat that is late because some unrelated scheduled job is running reads as
     * a connection that has died.
     */
    @Bean
    public TaskScheduler webSocketHeartbeatScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("ws-heartbeat-");
        scheduler.initialize();
        return scheduler;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // Get allowed origins from configuration, with secure defaults
        String[] allowedOrigins = getAllowedOrigins();

        registry.addEndpoint("/ws")
                .setAllowedOrigins(allowedOrigins)
                .withSockJS();

        // Also register without SockJS for native WebSocket clients
        registry.addEndpoint("/ws")
                .setAllowedOrigins(allowedOrigins);
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        // Authentication first: nothing should count as a sign of life from a session
        // until it is established whose session it is.
        registration.interceptors(webSocketAuthInterceptor, presenceInterceptor);
    }

    /**
     * Gets allowed origins from configuration.
     * Falls back to localhost origins if not configured.
     */
    private String[] getAllowedOrigins() {
        var origins = appProperties.getWebsocket().getAllowedOrigins();
        if (origins == null || origins.isEmpty()) {
            // Secure defaults - only localhost for development
            return new String[]{"http://localhost:4200", "http://localhost:3000"};
        }

        // Filter out wildcard "*" for security
        return origins.stream()
                .filter(origin -> !"*".equals(origin))
                .toArray(String[]::new);
    }
}
