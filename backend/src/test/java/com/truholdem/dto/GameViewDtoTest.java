package com.truholdem.dto;

import com.truholdem.model.Card;
import com.truholdem.model.Game;
import com.truholdem.model.GamePhase;
import com.truholdem.model.Player;
import com.truholdem.model.PotShare;
import com.truholdem.model.Suit;
import com.truholdem.model.Value;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What each viewer is allowed to see.
 *
 * <p>These are the rules that stop the client being handed the whole table's hole cards,
 * and that tell a browser which seat it is actually driving, so they are worth pinning
 * down rather than leaving to an end-to-end check.
 */
class GameViewDtoTest {

    private static final UUID ALICE_USER = UUID.randomUUID();
    private static final UUID BOB_USER = UUID.randomUUID();

    private Player seat(String name, UUID userId, int seatPosition) {
        Player player = new Player(name, 1000);
        player.setUserId(userId);
        player.setSeatPosition(seatPosition);
        player.addCardToHand(new Card(Suit.HEARTS, Value.ACE));
        player.addCardToHand(new Card(Suit.SPADES, Value.KING));
        return player;
    }

    private Game table() {
        Game game = new Game();
        game.setId(UUID.randomUUID());
        game.setPhase(GamePhase.PRE_FLOP);
        game.addPlayer(seat("alice", ALICE_USER, 0));
        game.addPlayer(seat("bob", BOB_USER, 1));
        return game;
    }

    private PlayerViewDto seatNamed(GameViewDto view, String name) {
        return view.players().stream()
                .filter(p -> p.name().equals(name))
                .findFirst()
                .orElseThrow();
    }

    @Nested
    @DisplayName("hole cards")
    class HoleCards {

        @Test
        @DisplayName("a viewer sees their own hand and nobody else's")
        void ownHandOnly() {
            GameViewDto view = GameViewDto.forViewer(table(), ALICE_USER);

            assertThat(seatNamed(view, "alice").hand()).hasSize(2);
            assertThat(seatNamed(view, "bob").hand()).isEmpty();
        }

        @Test
        @DisplayName("a hidden hand still reports how many cards it holds")
        void hiddenHandKeepsItsCount() {
            GameViewDto view = GameViewDto.forViewer(table(), ALICE_USER);

            // The table needs this to draw the right number of face-down backs.
            assertThat(seatNamed(view, "bob").cardCount()).isEqualTo(2);
        }

        @Test
        @DisplayName("a broadcast carries nobody's hand")
        void broadcastCarriesNoHands() {
            GameViewDto view = GameViewDto.forBroadcast(table());

            assertThat(view.players()).allSatisfy(p -> assertThat(p.hand()).isEmpty());
            assertThat(view.viewerPlayerId()).isNull();
        }

        @Test
        @DisplayName("an unclaimed seat belongs to nobody, so its cards stay hidden")
        void unownedSeatRevealsNothing() {
            Game game = new Game();
            game.setId(UUID.randomUUID());
            game.addPlayer(seat("alice", ALICE_USER, 0));
            game.addPlayer(seat("orphan", null, 1));

            GameViewDto view = GameViewDto.forViewer(game, ALICE_USER);

            assertThat(seatNamed(view, "alice").hand()).hasSize(2);
            assertThat(seatNamed(view, "orphan").hand()).isEmpty();
        }

        @Test
        @DisplayName("a viewer with no account sees nobody's cards")
        void anonymousViewerSeesNoCards() {
            GameViewDto view = GameViewDto.forViewer(table(), null);

            assertThat(seatNamed(view, "alice").hand()).isEmpty();
            assertThat(seatNamed(view, "bob").hand()).isEmpty();
            assertThat(view.viewerPlayerId()).isNull();
        }
    }

    @Nested
    @DisplayName("seat identity")
    class SeatIdentity {

        @Test
        @DisplayName("each viewer is told their own seat")
        void eachViewerGetsTheirOwnSeat() {
            Game game = table();

            GameViewDto aliceView = GameViewDto.forViewer(game, ALICE_USER);
            GameViewDto bobView = GameViewDto.forViewer(game, BOB_USER);

            assertThat(seatNamed(aliceView, "alice").id()).isEqualTo(aliceView.viewerPlayerId());
            assertThat(seatNamed(bobView, "bob").id()).isEqualTo(bobView.viewerPlayerId());
            assertThat(aliceView.viewerPlayerId()).isNotEqualTo(bobView.viewerPlayerId());
        }

        @Test
        @DisplayName("someone with no seat at the table is named no seat")
        void spectatorHasNoSeat() {
            GameViewDto view = GameViewDto.forViewer(table(), UUID.randomUUID());

            assertThat(view.viewerPlayerId()).isNull();
            assertThat(view.players()).allSatisfy(p -> assertThat(p.hand()).isEmpty());
        }
    }

    @Nested
    @DisplayName("showdown")
    class Showdown {

        @Test
        @DisplayName("a contested hand reveals the winner to everyone")
        void contestedHandRevealsTheWinner() {
            Game game = table();
            Player alice = game.getPlayers().get(0);
            Player bob = game.getPlayers().get(1);
            game.setPhase(GamePhase.SHOWDOWN);
            game.setFinished(true);
            game.getWinnerIds().add(bob.getId());
            // As the settlement records it: one pot both could win, and bob took it.
            game.getPotShares().add(new PotShare(0, 200, alice.getId(), 0));
            game.getPotShares().add(new PotShare(0, 200, bob.getId(), 200));

            GameViewDto view = GameViewDto.forViewer(game, ALICE_USER);

            assertThat(seatNamed(view, "bob").hand()).hasSize(2);
            assertThat(seatNamed(view, "bob").revealed()).isTrue();
        }

        @Test
        @DisplayName("a seat that only took a pot nobody else could win is not turned face up")
        void uncontestedSidePotRevealsNothing() {
            Game game = table();
            Player alice = game.getPlayers().get(0);
            Player bob = game.getPlayers().get(1);
            game.setPhase(GamePhase.SHOWDOWN);
            game.setFinished(true);
            game.getWinnerIds().add(alice.getId());
            game.getWinnerIds().add(bob.getId());
            // Alice won the main pot both could win; bob took back a side pot only he could win.
            game.getPotShares().add(new PotShare(0, 200, alice.getId(), 200));
            game.getPotShares().add(new PotShare(0, 200, bob.getId(), 0));
            game.getPotShares().add(new PotShare(1, 150, bob.getId(), 150));

            GameViewDto view = GameViewDto.forViewer(game, ALICE_USER);

            assertThat(seatNamed(view, "bob").hand()).isEmpty();
            assertThat(seatNamed(view, "bob").revealed()).isFalse();
        }

        @Test
        @DisplayName("winning with everyone else folded shows nothing")
        void uncontestedPotShowsNothing() {
            Game game = table();
            Player alice = game.getPlayers().get(0);
            Player bob = game.getPlayers().get(1);
            alice.fold();
            game.setPhase(GamePhase.SHOWDOWN);
            game.setFinished(true);
            game.getWinnerIds().add(bob.getId());

            // Only one player was still in the hand, so there was no showdown and the
            // winner takes the pot without showing, exactly as at a real table.
            GameViewDto view = GameViewDto.forViewer(game, ALICE_USER);

            assertThat(seatNamed(view, "bob").hand()).isEmpty();
            assertThat(seatNamed(view, "bob").revealed()).isFalse();
        }
    }

    @Nested
    @DisplayName("sitting out")
    class SittingOut {

        @Test
        @DisplayName("a player waiting for the next hand is reported as sitting out")
        void sittingOutIsCarriedThrough() {
            Game game = table();
            Player latecomer = new Player("carol", 1000);
            latecomer.setSeatPosition(2);
            latecomer.setFolded(true);
            latecomer.setSittingOut(true);
            game.addPlayer(latecomer);

            GameViewDto view = GameViewDto.forViewer(game, ALICE_USER);
            PlayerViewDto carol = seatNamed(view, "carol");

            assertThat(carol.sittingOut()).isTrue();
            assertThat(carol.cardCount()).isZero();
            assertThat(carol.hand()).isEmpty();
        }
    }
}
