package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.truholdem.dto.GameViewDto;
import com.truholdem.dto.PlayerViewDto;
import com.truholdem.model.Game;
import com.truholdem.model.PlayerAction;
import com.truholdem.repository.GameRepository;

/**
 * Who may see which cards at a table of real players.
 *
 * <p>This is the rule the whole multiplayer design rests on, so it is pinned down against
 * a real dealt hand rather than a hand-assembled fixture: the cards here came out of an
 * actual shuffle, through the same path a live table uses.
 *
 * <p>The browser-level counterpart lives in
 * {@code frontend/e2e/multiplayer-table.spec.ts}, which checks the same rule with three
 * signed-in browsers at one table.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Table card visibility")
class TableCardVisibilityTest {

    @Mock
    private GameRepository gameRepository;

    @Mock
    private HandEvaluator handEvaluator;

    @Mock
    private HandHistoryService handHistoryService;

    @Mock
    private PlayerStatisticsService playerStatisticsService;

    @Mock
    private GameNotificationService notificationService;

    @Mock
    private GameMetricsService metricsService;

    /** The turn limit the service stamps onto each turn's deadline. */
    private static final int TURN_SECONDS = 30;

    private PokerGameService pokerGameService;

    private final UUID aliceUser = UUID.randomUUID();
    private final UUID bobUser = UUID.randomUUID();
    private final UUID carolUser = UUID.randomUUID();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        lenient().when(metricsService.timeGameCreation(any(Supplier.class)))
                .thenAnswer(invocation -> ((Supplier<?>) invocation.getArgument(0)).get());
        lenient().when(metricsService.timeActionProcessing(any(Supplier.class)))
                .thenAnswer(invocation -> ((Supplier<?>) invocation.getArgument(0)).get());

        pokerGameService = new PokerGameService(
                gameRepository,
                handEvaluator,
                handHistoryService,
                playerStatisticsService,
                notificationService,
                metricsService,
                new TablePresenceService(),
                TURN_SECONDS);

        when(gameRepository.save(any(Game.class))).thenAnswer(invocation -> {
            Game game = invocation.getArgument(0);
            if (game.getId() == null) {
                game.setId(UUID.randomUUID());
            }
            return game;
        });
    }

    /** Three accounts seated at one table, with the first hand dealt. */
    private Game dealtTable() {
        Game table = pokerGameService.createTable("Visibility Table", 3, 10, 20);
        lenient().when(gameRepository.findById(table.getId())).thenReturn(Optional.of(table));

        pokerGameService.joinTable(table.getId(), "alice", 1000, aliceUser);
        pokerGameService.joinTable(table.getId(), "bob", 1000, bobUser);
        pokerGameService.joinTable(table.getId(), "carol", 1000, carolUser);

        return pokerGameService.startTableHand(table.getId());
    }

    /** Ends the hand being played the way a hand ends: the seat on the clock folds until one is left. */
    private void foldToTheLastSeat(Game table) {
        while (table.isHandInProgress()) {
            pokerGameService.playerAct(table.getId(), table.getCurrentPlayer().getId(), PlayerAction.FOLD, 0);
        }
    }

    private PlayerViewDto seat(GameViewDto view, String name) {
        return view.players().stream()
                .filter(p -> p.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No seat named " + name));
    }

    @Test
    @DisplayName("each player is shown their own two cards")
    void ownCardsAreVisible() {
        Game game = dealtTable();

        assertThat(seat(GameViewDto.forViewer(game, aliceUser), "alice").hand()).hasSize(2);
        assertThat(seat(GameViewDto.forViewer(game, bobUser), "bob").hand()).hasSize(2);
        assertThat(seat(GameViewDto.forViewer(game, carolUser), "carol").hand()).hasSize(2);
    }

    @Test
    @DisplayName("no player is shown anybody else's cards")
    void opponentCardsAreHidden() {
        Game game = dealtTable();
        GameViewDto aliceView = GameViewDto.forViewer(game, aliceUser);

        assertThat(seat(aliceView, "bob").hand()).isEmpty();
        assertThat(seat(aliceView, "carol").hand()).isEmpty();
    }

    @Test
    @DisplayName("opponents are still known to hold two cards")
    void opponentCardCountIsVisible() {
        Game game = dealtTable();
        GameViewDto aliceView = GameViewDto.forViewer(game, aliceUser);

        // The table has to draw the right number of face-down backs without being told
        // what they are.
        assertThat(seat(aliceView, "bob").cardCount()).isEqualTo(2);
        assertThat(seat(aliceView, "carol").cardCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("each player is told which seat is theirs, and they are all different")
    void everyViewerGetsTheirOwnSeat() {
        Game game = dealtTable();

        UUID aliceSeat = GameViewDto.forViewer(game, aliceUser).viewerPlayerId();
        UUID bobSeat = GameViewDto.forViewer(game, bobUser).viewerPlayerId();
        UUID carolSeat = GameViewDto.forViewer(game, carolUser).viewerPlayerId();

        assertThat(aliceSeat).isNotNull();
        assertThat(bobSeat).isNotNull();
        assertThat(carolSeat).isNotNull();
        assertThat(Set.of(aliceSeat, bobSeat, carolSeat)).hasSize(3);
    }

    @Test
    @DisplayName("the shared broadcast carries no hole cards for anyone")
    void broadcastCarriesNoCards() {
        Game game = dealtTable();
        GameViewDto broadcast = GameViewDto.forBroadcast(game);

        assertThat(broadcast.players()).allSatisfy(seat -> {
            assertThat(seat.hand()).isEmpty();
            assertThat(seat.cardCount()).isEqualTo(2);
        });
        assertThat(broadcast.viewerPlayerId()).isNull();
    }

    @Test
    @DisplayName("the undealt deck never leaves the server")
    void deckIsNeverExposed() {
        Game game = dealtTable();

        // The entity holds the rest of the deck, which would give away every future
        // board card. The view has no field for it at all -- this asserts that stays true.
        assertThat(game.getDeck()).isNotEmpty();
        assertThat(GameViewDto.class.getRecordComponents())
                .noneSatisfy(component -> assertThat(component.getName()).isEqualTo("deck"));
    }

    @Test
    @DisplayName("a spectator with no seat sees nobody's cards")
    void spectatorSeesNothing() {
        Game game = dealtTable();
        GameViewDto view = GameViewDto.forViewer(game, UUID.randomUUID());

        assertThat(view.viewerPlayerId()).isNull();
        assertThat(view.players()).allSatisfy(seat -> assertThat(seat.hand()).isEmpty());
    }

    @Test
    @DisplayName("a new hand replaces every player's cards")
    void newHandDealsFreshCards() {
        Game game = dealtTable();
        var aliceFirstHand = seat(GameViewDto.forViewer(game, aliceUser), "alice").hand();

        // The end of a hand settles its pot and hands the table back to WAITING, which is
        // what lets the next hand be dealt.
        foldToTheLastSeat(game);
        Game next = pokerGameService.startTableHand(game.getId());

        var aliceSecondHand = seat(GameViewDto.forViewer(next, aliceUser), "alice").hand();
        assertThat(aliceSecondHand).hasSize(2);
        assertThat(next.getHandNumber()).isGreaterThan(1);
        // Two hands from two shuffles; identical cards would mean the deal never happened.
        assertThat(aliceSecondHand).isNotEqualTo(aliceFirstHand);
    }
}
