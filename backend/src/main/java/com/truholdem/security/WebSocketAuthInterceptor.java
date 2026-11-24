package com.truholdem.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.lang.NonNull;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * WebSocket channel interceptor that authenticates STOMP connections using JWT tokens.
 *
 * <p>The token is validated once, on CONNECT, and the resulting authentication is pinned
 * to the STOMP session. Every later frame on that session -- SUBSCRIBE, SEND -- is then
 * re-populated into the {@link SecurityContextHolder} before it reaches a handler.
 *
 * <p>That second step matters: {@code SecurityContextHolder} is thread-bound, and frames
 * after CONNECT are handled on different threads from the one that authenticated. Without
 * it, a player's own seat could not be identified when they subscribe or act, so they
 * would be served a view containing nobody's hole cards -- including their own.
 */
@Component
public class WebSocketAuthInterceptor implements ChannelInterceptor {

    private static final Logger logger = LoggerFactory.getLogger(WebSocketAuthInterceptor.class);
    private static final String AUTHORIZATION_HEADER = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtUtil jwtUtil;
    private final UserDetailsService userDetailsService;

    public WebSocketAuthInterceptor(JwtUtil jwtUtil, @Lazy UserDetailsService userDetailsService) {
        this.jwtUtil = jwtUtil;
        this.userDetailsService = userDetailsService;
    }

    @Override
    public Message<?> preSend(@NonNull Message<?> message, @NonNull MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);

        if (accessor == null) {
            return message;
        }

        if (!StompCommand.CONNECT.equals(accessor.getCommand())) {
            // Frames after CONNECT carry the session's user but land on a fresh thread, so
            // the context has to be restored from it rather than assumed to still be set.
            if (accessor.getUser() instanceof Authentication authentication) {
                SecurityContextHolder.getContext().setAuthentication(authentication);
            }
            return message;
        }

        {
            String authHeader = accessor.getFirstNativeHeader(AUTHORIZATION_HEADER);

            if (StringUtils.hasText(authHeader) && authHeader.startsWith(BEARER_PREFIX)) {
                String token = authHeader.substring(BEARER_PREFIX.length());

                try {
                    if (jwtUtil.validateToken(token)) {
                        String username = jwtUtil.getUsernameFromToken(token);
                        UserDetails userDetails = userDetailsService.loadUserByUsername(username);

                        if (userDetails.isEnabled() && jwtUtil.validateToken(token, userDetails)) {
                            UsernamePasswordAuthenticationToken authentication =
                                    new UsernamePasswordAuthenticationToken(
                                            userDetails,
                                            null,
                                            userDetails.getAuthorities()
                                    );
                            SecurityContextHolder.getContext().setAuthentication(authentication);
                            accessor.setUser(authentication);
                            logger.debug("WebSocket authenticated for user: {}", username);
                        }
                    } else {
                        logger.warn("Invalid JWT token in WebSocket connection");
                    }
                } catch (UsernameNotFoundException e) {
                    logger.debug("WebSocket token for an account that is gone: {}", e.getMessage());
                } catch (Exception e) {
                    logger.error("WebSocket authentication failed: {}", e.getMessage());
                }
            } else {
                // Allow anonymous connections for public game viewing (read-only)
                logger.debug("WebSocket connection without authentication - limited access");
            }
        }

        return message;
    }

    /**
     * Clears the thread's security context once the frame has been dispatched, so a
     * pooled thread never carries one player's identity into the next player's message.
     */
    @Override
    public void afterSendCompletion(@NonNull Message<?> message, @NonNull MessageChannel channel,
                                    boolean sent, Exception ex) {
        SecurityContextHolder.clearContext();
    }
}
