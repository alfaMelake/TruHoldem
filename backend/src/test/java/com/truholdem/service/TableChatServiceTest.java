package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;

import com.truholdem.dto.ChatMessageDto;
import com.truholdem.exception.ChatRateLimitedException;
import com.truholdem.model.Game;
import com.truholdem.model.Player;
import com.truholdem.model.TableChatMessage;
import com.truholdem.repository.TableChatMessageRepository;

@ExtendWith(MockitoExtension.class)
@DisplayName("Table chat")
class TableChatServiceTest {

    @Mock
    private TableChatMessageRepository repository;

    @Mock
    private PokerGameService pokerGameService;

    @Mock
    private GameNotificationService notificationService;

    private TableChatService chat;

    private final UUID tableId = UUID.randomUUID();
    private final UUID aliceUser = UUID.randomUUID();
    private final UUID bobUser = UUID.randomUUID();
    private final UUID outsiderUser = UUID.randomUUID();

    private Game table;
    private Player alice;
    private Player bob;

    @BeforeEach
    void setUp() {
        chat = new TableChatService(repository, pokerGameService, notificationService);

        table = new Game();
        alice = seat("alice", aliceUser);
        bob = seat("bob", bobUser);
        table.setPlayers(new ArrayList<>(List.of(alice, bob)));

        lenient().when(pokerGameService.findSeatForUser(eq(tableId), any())).thenAnswer(invocation -> {
            UUID user = invocation.getArgument(1);
            return table.getPlayers().stream().filter(p -> user.equals(p.getUserId())).findFirst();
        });
        lenient().when(pokerGameService.getGame(tableId)).thenReturn(Optional.of(table));
        lenient().when(repository.save(any(TableChatMessage.class))).thenAnswer(invocation -> {
            TableChatMessage message = invocation.getArgument(0);
            ReflectionTestUtils.setField(message, "id", UUID.randomUUID());
            return message;
        });
    }

    private static Player seat(String name, UUID userId) {
        Player player = new Player(name, 1000);
        player.setUserId(userId);
        return player;
    }

    @Test
    @DisplayName("stores a message under the sender's seat and delivers it to everyone seated")
    void deliversToEverySeat() {
        ChatMessageDto sent = chat.post(tableId, aliceUser, "  nice hand  ", "m1");

        assertThat(sent.content()).isEqualTo("nice hand");
        assertThat(sent.senderName()).isEqualTo("alice");
        assertThat(sent.senderPlayerId()).isEqualTo(alice.getId());
        assertThat(sent.tableId()).isEqualTo(tableId);
        verify(notificationService).sendToUser(eq("alice"), eq("/queue/chat/" + tableId), any());
        verify(notificationService).sendToUser(eq("bob"), eq("/queue/chat/" + tableId), any());
    }

    @Test
    @DisplayName("refuses anyone not seated at the table, to send or to read")
    void refusesOutsiders() {
        assertThatThrownBy(() -> chat.post(tableId, outsiderUser, "hi", null))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> chat.history(tableId, outsiderUser, null, 50))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> chat.post(tableId, null, "hi", null))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("stops a player who has left from sending, and from receiving")
    void dropsAPlayerWhoLeft() {
        bob.setLeaving(true);

        assertThatThrownBy(() -> chat.post(tableId, bobUser, "bye", null))
                .isInstanceOf(AccessDeniedException.class);

        chat.post(tableId, aliceUser, "gg", null);
        verify(notificationService, never()).sendToUser(eq("bob"), any(), any());
    }

    @Test
    @DisplayName("refuses empty and overlong messages, and flattens line breaks")
    void cleansContent() {
        assertThatThrownBy(() -> chat.post(tableId, aliceUser, "   ", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> chat.post(tableId, aliceUser, "x".repeat(301), null))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(TableChatService.clean("one\ntwo\u0007")).isEqualTo("one two");
        assertThat(TableChatService.clean("<b>hi</b>")).isEqualTo("<b>hi</b>");
        assertThat(TableChatService.clean("x".repeat(300))).hasSize(300);
    }

    @Test
    @DisplayName("stores a retried send once, returning the stored message")
    void storesARetryOnce() {
        TableChatMessage stored = new TableChatMessage(tableId, aliceUser, alice.getId(), "alice", "hi", "m7");
        when(repository.findByTableIdAndSenderUserIdAndClientId(tableId, aliceUser, "m7"))
                .thenReturn(Optional.of(stored));

        ChatMessageDto again = chat.post(tableId, aliceUser, "hi", "m7");

        assertThat(again.clientId()).isEqualTo("m7");
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("limits how fast one player can send")
    void limitsTheRate() {
        for (int i = 0; i < TableChatService.RATE_LIMIT; i++) {
            chat.post(tableId, aliceUser, "msg " + i, null);
        }
        assertThatThrownBy(() -> chat.post(tableId, aliceUser, "one too many", null))
                .isInstanceOf(ChatRateLimitedException.class);

        // Another player's allowance is their own.
        chat.post(tableId, bobUser, "still fine", null);
    }

    @Test
    @DisplayName("returns history oldest first")
    void returnsHistoryOldestFirst() {
        TableChatMessage first = new TableChatMessage(tableId, aliceUser, alice.getId(), "alice", "first", null);
        TableChatMessage second = new TableChatMessage(tableId, bobUser, bob.getId(), "bob", "second", null);
        when(repository.findByTableIdOrderByCreatedAtDesc(eq(tableId), any())).thenReturn(List.of(second, first));

        List<ChatMessageDto> history = chat.history(tableId, aliceUser, null, 50);

        assertThat(history).extracting(ChatMessageDto::content).containsExactly("first", "second");
    }
}
