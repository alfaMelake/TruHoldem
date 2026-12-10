package com.truholdem.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;

import com.truholdem.model.User;
import com.truholdem.repository.UserRepository;

@DisplayName("Table connections after a sign-out everywhere")
class WebSocketAuthInterceptorTest {

    private final UserRepository users = mock(UserRepository.class);
    private final WebSocketAuthInterceptor interceptor =
            new WebSocketAuthInterceptor(mock(JwtUtil.class), mock(UserDetailsService.class), users);
    private final MessageChannel channel = mock(MessageChannel.class);

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static User account() {
        User user = new User("abebe", "+251911234567", "hash");
        user.setId(UUID.randomUUID());
        return user;
    }

    private static Message<byte[]> frame(StompCommand command, User user, Instant signedInAt) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setSessionId("session-1");
        accessor.setDestination(command == StompCommand.SEND ? "/app/game/table/action" : "/topic/game/table");
        Map<String, Object> attributes = new HashMap<>();
        if (signedInAt != null) {
            attributes.put(WebSocketAuthInterceptor.SIGNED_IN_AT, signedInAt);
        }
        accessor.setSessionAttributes(attributes);
        accessor.setUser(new UsernamePasswordAuthenticationToken(user, null, List.of()));
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    @Test
    @DisplayName("a move sent on a connection opened before the sign-out is refused")
    void refusedAfterSignOut() {
        User abebe = account();
        when(users.findSignedOutAtById(abebe.getId())).thenReturn(Optional.of(Instant.now()));

        Message<byte[]> move = frame(StompCommand.SEND, abebe, Instant.now().minusSeconds(60));

        assertThatThrownBy(() -> interceptor.preSend(move, channel)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("moves go through for an account never signed out, or signed in again since")
    void goesThroughOtherwise() {
        User abebe = account();
        when(users.findSignedOutAtById(abebe.getId())).thenReturn(Optional.empty());
        Message<byte[]> move = frame(StompCommand.SEND, abebe, Instant.now().minusSeconds(60));
        assertThat(interceptor.preSend(move, channel)).isSameAs(move);

        when(users.findSignedOutAtById(abebe.getId())).thenReturn(Optional.of(Instant.now().minusSeconds(3600)));
        Message<byte[]> later = frame(StompCommand.SEND, abebe, Instant.now().minusSeconds(60));
        assertThat(interceptor.preSend(later, channel)).isSameAs(later);
    }

    @Test
    @DisplayName("only moves are checked: subscribing reads nothing from the database")
    void onlySendIsChecked() {
        User abebe = account();
        Message<byte[]> subscribe = frame(StompCommand.SUBSCRIBE, abebe, Instant.now().minusSeconds(60));

        assertThat(interceptor.preSend(subscribe, channel)).isSameAs(subscribe);
        verify(users, never()).findSignedOutAtById(any());
    }
}
