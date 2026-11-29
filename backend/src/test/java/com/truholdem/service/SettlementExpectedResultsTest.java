package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.truholdem.model.Card;
import com.truholdem.model.Game;
import com.truholdem.model.GamePhase;
import com.truholdem.model.Player;
import com.truholdem.model.Pots;
import com.truholdem.model.Suit;
import com.truholdem.model.TableStatus;
import com.truholdem.model.Value;
import com.truholdem.repository.GameRepository;

/**
 * Settlement of finished hands, against pots and payouts worked out by hand.
 *
 * <p>Each table is built as the river left it: who put in how much, who folded, who is all
 * in, the cards, the button. The expected figures come from the rules of main and side pots
 * -- a player can win from each opponent only what they themselves put in; folded chips
 * stay in the pot but can be won only by those still in; ties split, odd chips to the first
 * winner left of the button -- not from the engine.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Settlement: expected results")
class SettlementExpectedResultsTest {

    @Mock
    private GameRepository gameRepository;
    @Mock
    private HandHistoryService handHistoryService;
    @Mock
    private PlayerStatisticsService playerStatisticsService;
    @Mock
    private GameNotificationService notificationService;
    @Mock
    private GameMetricsService metricsService;

    private PokerGameService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        lenient().when(metricsService.timeActionProcessing(any(Supplier.class)))
                .thenAnswer(invocation -> ((Supplier<?>) invocation.getArgument(0)).get());
        service = new PokerGameService(gameRepository, new HandEvaluator(), handHistoryService,
                playerStatisticsService, notificationService, metricsService, new TablePresenceService(), 40);
    }

    /**
     * A seat as the river left it: name, chips behind, put in this hand, all in, folded, cards,
     * and any dead money it posted (a missed blind, an ante).
     */
    private record Seat(String name, int behind, int putIn, boolean allIn, boolean folded, String card1, String card2,
                        int dead) {
        Seat(String name, int behind, int putIn, boolean allIn, boolean folded, String card1, String card2) {
            this(name, behind, putIn, allIn, folded, card1, card2, 0);
        }
    }

    private static Game river(int button, String board, Seat... seats) {
        Game g = new Game();
        g.setId(UUID.randomUUID());
        g.setTableStatus(TableStatus.RUNNING);
        g.setPhase(GamePhase.RIVER);
        g.setHandNumber(7);
        int pot = 0;
        for (int i = 0; i < seats.length; i++) {
            Seat s = seats[i];
            Player p = new Player(s.name(), s.behind());
            p.setSeatPosition(i);
            p.setTotalBetInRound(s.putIn());
            p.setDeadInHand(s.dead());
            p.setAllIn(s.allIn());
            p.setFolded(s.folded());
            p.setHand(new ArrayList<>(List.of(card(s.card1()), card(s.card2()))));
            g.addPlayer(p);
            pot += s.putIn() + s.dead();
        }
        for (String c : board.split(" ")) {
            g.addCommunityCard(card(c));
        }
        g.setDealerPosition(button);
        g.setCurrentPot(pot);
        return g;
    }

    private static Card card(String s) {
        Value value = switch (s.charAt(0)) {
            case 'A' -> Value.ACE; case 'K' -> Value.KING; case 'Q' -> Value.QUEEN; case 'J' -> Value.JACK;
            case 'T' -> Value.TEN; case '9' -> Value.NINE; case '8' -> Value.EIGHT; case '7' -> Value.SEVEN;
            case '6' -> Value.SIX; case '5' -> Value.FIVE; case '4' -> Value.FOUR; case '3' -> Value.THREE;
            default -> Value.TWO;
        };
        Suit suit = switch (s.charAt(1)) {
            case 's' -> Suit.SPADES; case 'h' -> Suit.HEARTS; case 'd' -> Suit.DIAMONDS; default -> Suit.CLUBS;
        };
        return new Card(suit, value);
    }

    private static int chips(Game g, String name) {
        return g.getPlayers().stream().filter(p -> p.getName().equals(name)).findFirst().orElseThrow().getChips();
    }

    private static int total(Game g) {
        return g.getPlayers().stream().mapToInt(Player::getChips).sum() + g.getCurrentPot();
    }

    @Test
    @DisplayName("two all in at different levels, two betting on, one folded: three pots")
    void threePots() {
        // A all in 100; B all in 251; C and D 600 each; E folded after 120. Button D.
        // Main (0-100):   5 x 100                 = 500, A B C D can win
        // Side 1 (100-251): B C D 151 each + E 20 = 473, B C D
        // Side 2 (251-600): C D 349 each          = 698, C D
        // Board 2c 7d 9h Js Kc: A has three kings; B and C each a pair of jacks, A-K-9; D nines.
        // A takes 500; B and C split 473 -- 237 to B, first left of the button, 236 to C;
        // C takes 698.
        Game g = river(3, "2c 7d 9h Js Kc",
                new Seat("A", 0, 100, true, false, "Ks", "Kd"),
                new Seat("B", 0, 251, true, false, "Jh", "Ad"),
                new Seat("C", 400, 600, false, false, "Jc", "Ah"),
                new Seat("D", 400, 600, false, false, "9s", "8s"),
                new Seat("E", 880, 120, false, true, "2h", "3h"));
        int before = total(g);

        List<Pots.Pot> pots = Pots.settle(g);
        assertThat(pots).extracting(Pots.Pot::amount).containsExactly(500, 473, 698);

        service.resolveShowdown(g);

        assertThat(chips(g, "A")).isEqualTo(500);
        assertThat(chips(g, "B")).isEqualTo(237);
        assertThat(chips(g, "C")).isEqualTo(400 + 236 + 698);
        assertThat(chips(g, "D")).isEqualTo(400);
        assertThat(chips(g, "E")).isEqualTo(880);
        assertThat(total(g)).isEqualTo(before);
        assertThat(g.getPotShares()).filteredOn(s -> s.getPotIndex() == 1)
                .extracting(s -> s.getWon()).containsExactlyInAnyOrder(237, 236, 0);
    }

    @Test
    @DisplayName("an all in nobody could match: the excess goes back before the pot is played for")
    void uncalledExcess() {
        // A all in 500, B all in 200: 300 of A's was never matched. Pot 400, B's aces win it.
        Game g = river(0, "Ks Qh 9d 5c 4s",
                new Seat("A", 0, 500, true, false, "2c", "3d"),
                new Seat("B", 0, 200, true, false, "Ac", "Ad"));

        service.resolveShowdown(g);

        assertThat(chips(g, "A")).isEqualTo(300);
        assertThat(chips(g, "B")).isEqualTo(400);
        assertThat(g.getWinningAmount()).isEqualTo(400);
    }

    @Test
    @DisplayName("three all in at different stacks with a covering player: the cover's excess back, three pots")
    void threeAllIns() {
        // A 100, B 300, C 500 all in; D put in 800 and is not all in; E folded after 50.
        // D's 300 above C's 500 was never matched: back to D.
        // Main 450 (A B C D, + E's 50), side 1 600 (B C D), side 2 400 (C D). C's aces win all.
        Game g = river(4, "9c 8d 5h Js 2c",
                new Seat("A", 0, 100, true, false, "Qs", "Qd"),
                new Seat("B", 0, 300, true, false, "Kh", "Kd"),
                new Seat("C", 0, 500, true, false, "Ah", "Ad"),
                new Seat("D", 300, 800, false, false, "2s", "7d"),
                new Seat("E", 950, 50, false, true, "3h", "4h"));
        int before = total(g);

        service.resolveShowdown(g);

        assertThat(chips(g, "C")).isEqualTo(450 + 600 + 400);
        assertThat(chips(g, "D")).isEqualTo(600);
        assertThat(total(g)).isEqualTo(before);
    }

    @Test
    @DisplayName("a three-way tie with an odd chip: one each from the button's left")
    void oddChip() {
        // 300 each plus 1 dead chip = 901, everyone plays the board's royal flush. Button A:
        // B, first to its left, takes the odd chip. The dead chip is C's, a missed blind.
        Game g = river(0, "As Ks Qs Js Ts",
                new Seat("A", 0, 300, false, false, "2c", "3d"),
                new Seat("B", 0, 300, false, false, "4c", "5d"),
                new Seat("C", 0, 300, false, false, "6c", "7d", 1));

        service.resolveShowdown(g);

        assertThat(chips(g, "A")).isEqualTo(300);
        assertThat(chips(g, "B")).isEqualTo(301);
        assertThat(chips(g, "C")).isEqualTo(300);
    }

    @Test
    @DisplayName("an all-in player and a covering player tie the main pot; the covering player takes the side pot alone")
    void tieInMainPot() {
        // A all in 100, B and C 300 each. Main 300 (A B C), side 400 (B C).
        // A and B both have the same straight; C has less. A and B split 300: 150 each.
        // B beats C for the side pot: 400.
        Game g = river(2, "5s 6h 7d Kc 2s",
                new Seat("A", 0, 100, true, false, "8c", "9d"),
                new Seat("B", 700, 300, false, false, "8h", "9s"),
                new Seat("C", 700, 300, false, false, "Ks", "Kd"));

        service.resolveShowdown(g);

        assertThat(chips(g, "A")).isEqualTo(150);
        assertThat(chips(g, "B")).isEqualTo(700 + 150 + 400);
        assertThat(chips(g, "C")).isEqualTo(700);
    }

    @Test
    @DisplayName("a seat not all in wins folded chips only up to what it put in itself; the rest go back")
    void foldedChipsGoToLivePlayer() {
        // A all in 100; C in for 200, not all in; B folded after 300 (it left before C acted).
        // Main 300 (A, C); side 200 (B's and C's next 100 each), only C can win. B's last 100
        // nobody still in the hand matched: house rule 3 gives it back. A's aces win 300.
        Game g = river(0, "9c 8d 5h Js 2c",
                new Seat("A", 0, 100, true, false, "As", "Ad"),
                new Seat("B", 700, 300, false, true, "2h", "3h"),
                new Seat("C", 800, 200, false, false, "Kc", "Kd"));
        int before = total(g);

        service.resolveShowdown(g);

        assertThat(chips(g, "A")).isEqualTo(300);
        assertThat(chips(g, "C")).isEqualTo(800 + 200);
        assertThat(chips(g, "B")).isEqualTo(700 + 100);
        assertThat(total(g)).isEqualTo(before);
    }

    @Test
    @DisplayName("everyone else folded to an all-in player: chips nobody still in could win go back")
    void loneAllInPlayer() {
        // A all in 100 is the only player left; B folded after 400, C after 100.
        // A wins 100 from each = 300; B's 300 above that is B's again.
        Game g = river(0, "9c 8d 5h Js 2c",
                new Seat("A", 0, 100, true, false, "2s", "3d"),
                new Seat("B", 600, 400, false, true, "Ah", "Ad"),
                new Seat("C", 900, 100, false, true, "Kc", "Kd"));
        int before = total(g);

        service.resolveShowdown(g);

        assertThat(chips(g, "A")).isEqualTo(300);
        assertThat(chips(g, "B")).isEqualTo(900);
        assertThat(chips(g, "C")).isEqualTo(900);
        assertThat(total(g)).isEqualTo(before);
    }
}
