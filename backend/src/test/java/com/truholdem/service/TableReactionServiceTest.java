package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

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

import com.truholdem.dto.TableReactionDto;
import com.truholdem.exception.ReactionRateLimitedException;
import com.truholdem.model.Game;
import com.truholdem.model.Player;

@ExtendWith(MockitoExtension.class)
@DisplayName("Table reactions")
class TableReactionServiceTest {

    @Mock
    private PokerGameService pokerGameService;

    @Mock
    private GameNotificationService notificationService;

    private TableReactionService reactions;

    private final UUID tableId = UUID.randomUUID();
    private final UUID aliceUser = UUID.randomUUID();
    private final UUID bobUser = UUID.randomUUID();
    private final UUID outsiderUser = UUID.randomUUID();

    private Game table;
    private Player alice;
    private Player bob;

    @BeforeEach
    void setUp() {
        reactions = new TableReactionService(pokerGameService, notificationService);

        table = new Game();
        alice = seat("alice", aliceUser);
        bob = seat("bob", bobUser);
        table.setPlayers(new ArrayList<>(List.of(alice, bob)));

        lenient().when(pokerGameService.findSeatForUser(eq(tableId), any())).thenAnswer(invocation -> {
            UUID user = invocation.getArgument(1);
            return table.getPlayers().stream().filter(p -> user.equals(p.getUserId())).findFirst();
        });
        lenient().when(pokerGameService.getGame(tableId)).thenReturn(Optional.of(table));
    }

    private static Player seat(String name, UUID userId) {
        Player player = new Player(name, 1000);
        player.setUserId(userId);
        return player;
    }

    @Test
    @DisplayName("plays an emote on the sender's own seat, for everyone watching")
    void broadcastsAnEmote() {
        TableReactionDto sent = reactions.send(tableId, aliceUser, "emote", " Laugh ", null, "r1");

        assertThat(sent.kind()).isEqualTo("EMOTE");
        assertThat(sent.item()).isEqualTo("laugh");
        assertThat(sent.fromPlayerId()).isEqualTo(alice.getId());
        assertThat(sent.targetPlayerId()).isNull();
        assertThat(sent.clientId()).isEqualTo("r1");
        verify(notificationService).broadcastReaction(tableId, sent);
    }

    @Test
    @DisplayName("throws from one seat to another")
    void broadcastsAThrow() {
        TableReactionDto sent = reactions.send(tableId, aliceUser, "THROW", "poop", bob.getId(), null);

        assertThat(sent.kind()).isEqualTo("THROW");
        assertThat(sent.fromName()).isEqualTo("alice");
        assertThat(sent.targetPlayerId()).isEqualTo(bob.getId());
        verify(notificationService).broadcastReaction(tableId, sent);
    }

    @Test
    @DisplayName("only lets seated players send")
    void refusesOutsiders() {
        assertThatThrownBy(() -> reactions.send(tableId, outsiderUser, "EMOTE", "laugh", null, null))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> reactions.send(tableId, null, "EMOTE", "laugh", null, null))
                .isInstanceOf(AccessDeniedException.class);

        bob.setLeaving(true);
        assertThatThrownBy(() -> reactions.send(tableId, bobUser, "EMOTE", "laugh", null, null))
                .isInstanceOf(AccessDeniedException.class);
        verify(notificationService, never()).broadcastReaction(any(), any());
    }

    @Test
    @DisplayName("refuses unknown items, a missing target, and throwing at yourself or nobody")
    void validates() {
        assertThatThrownBy(() -> reactions.send(tableId, aliceUser, "EMOTE", "poop", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> reactions.send(tableId, aliceUser, "THROW", "laugh", bob.getId(), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> reactions.send(tableId, aliceUser, "WAVE", "laugh", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> reactions.send(tableId, aliceUser, "THROW", "egg", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> reactions.send(tableId, aliceUser, "THROW", "egg", alice.getId(), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> reactions.send(tableId, aliceUser, "THROW", "egg", UUID.randomUUID(), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> reactions.send(tableId, aliceUser, "EMOTE", "laugh", null, "no spaces"))
                .isInstanceOf(IllegalArgumentException.class);
        verify(notificationService, never()).broadcastReaction(any(), any());
    }

    @Test
    @DisplayName("limits how fast one player can send them")
    void limitsTheRate() {
        for (int i = 0; i < TableReactionService.RATE_LIMIT; i++) {
            reactions.send(tableId, aliceUser, "THROW", "tomato", bob.getId(), null);
        }
        assertThatThrownBy(() -> reactions.send(tableId, aliceUser, "THROW", "tomato", bob.getId(), null))
                .isInstanceOf(ReactionRateLimitedException.class);

        // Somebody else at the table is not held up by it.
        reactions.send(tableId, bobUser, "EMOTE", "cool", null, null);
    }
}
