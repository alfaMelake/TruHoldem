package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.truholdem.model.Card;
import com.truholdem.model.Game;
import com.truholdem.model.GamePhase;
import com.truholdem.model.Player;
import com.truholdem.model.PlayerAction;
import com.truholdem.model.Suit;
import com.truholdem.model.Value;
import com.truholdem.repository.GameRepository;

/**
 * No-Limit Hold'em rules, checked against results worked out by hand from the rules
 * themselves -- never against the engine's own arithmetic. Every figure in these tests is
 * the answer a floor person would give.
 *
 * <p>Blinds are 10/20 throughout. With three players in seats 0-2 the first hand puts the
 * button on seat 0 (A), the small blind on seat 1 (B) and the big blind on seat 2 (C), so A
 * acts first before the flop and B first after it.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Rules: expected results")
class RulesExpectedResultsTest {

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
    private final List<Game> tables = new ArrayList<>();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        lenient().when(metricsService.timeActionProcessing(any(Supplier.class)))
                .thenAnswer(invocation -> ((Supplier<?>) invocation.getArgument(0)).get());
        lenient().when(gameRepository.save(any(Game.class))).thenAnswer(invocation -> {
            Game game = invocation.getArgument(0);
            if (game.getId() == null) {
                game.setId(UUID.randomUUID());
            }
            return game;
        });
        service = new PokerGameService(gameRepository, new HandEvaluator(), handHistoryService,
                playerStatisticsService, notificationService, metricsService, new TablePresenceService(), 40);
    }

    /** No table may ever be left in a contradictory state. */
    @AfterEach
    void noContradictions() {
        for (Game table : tables) {
            assertThat(table.stateViolations()).as("state of " + table.getName()).isEmpty();
        }
    }

    // ------------------------------------------------------------------ helpers --

    private Game table(int... stacks) {
        Game table = service.createTable("Rules " + tables.size(), 10, 10, 20);
        lenient().when(gameRepository.findById(table.getId())).thenReturn(Optional.of(table));
        for (int i = 0; i < stacks.length; i++) {
            service.joinTable(table.getId(), name(i), stacks[i], UUID.randomUUID());
        }
        tables.add(table);
        return table;
    }

    /** Seats players in chosen seats, each with 1000. */
    private Game tableInSeats(int... seats) {
        Game table = service.createTable("Seats " + tables.size(), 10, 10, 20);
        lenient().when(gameRepository.findById(table.getId())).thenReturn(Optional.of(table));
        for (int seat : seats) {
            service.takeSeat(table.getId(), "S" + seat, 1000, UUID.randomUUID(), seat);
        }
        tables.add(table);
        return table;
    }

    private static String name(int i) {
        return String.valueOf((char) ('A' + i));
    }

    private static Player p(Game table, String name) {
        return table.getPlayers().stream().filter(x -> x.getName().equals(name)).findFirst().orElseThrow();
    }

    private void act(Game table, String name, PlayerAction action, int amount) {
        service.playerAct(table.getId(), p(table, name).getId(), action, amount);
    }

    private void deal(Game table) {
        service.startTableHand(table.getId());
    }

    /** Folds round until the hand is over. */
    private void foldOut(Game table) {
        for (int i = 0; i < 20 && table.isHandInProgress(); i++) {
            Player current = table.getCurrentPlayer();
            service.playerAct(table.getId(), current.getId(), PlayerAction.FOLD, 0);
        }
    }

    private static int chipsAtTable(Game table) {
        return table.getPlayers().stream().mapToInt(Player::getChips).sum() + table.getCurrentPot();
    }

    private static Card c(String s) {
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

    private static List<Card> cards(String... cs) {
        List<Card> list = new ArrayList<>();
        for (String s : cs) {
            list.add(c(s));
        }
        return list;
    }

    // ---------------------------------------------------------------- betting --

    @Nested
    @DisplayName("short all-in raises")
    class ShortAllIns {

        @Test
        @DisplayName("do not re-open the betting to players who already acted: they may only call or fold")
        void doNotReopen() {
            Game t = table(1000, 1000, 120);
            deal(t);
            act(t, "A", PlayerAction.RAISE, 100);        // full raise: increment 80
            act(t, "B", PlayerAction.CALL, 0);
            act(t, "C", PlayerAction.ALL_IN, 0);         // to 120: a raise of 20, short of 80

            assertThat(t.getCurrentBet()).isEqualTo(120);
            assertThat(t.mayRaise(p(t, "A"))).isFalse();
            assertThatThrownBy(() -> act(t, "A", PlayerAction.RAISE, 300)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> act(t, "A", PlayerAction.ALL_IN, 0)).isInstanceOf(IllegalStateException.class);
            act(t, "A", PlayerAction.CALL, 0);
            assertThat(t.mayRaise(p(t, "B"))).isFalse();
            act(t, "B", PlayerAction.CALL, 0);

            // 10 + 20 blinds, 100 + 90, C's 100 more, 20 + 20 to call the shove.
            assertThat(t.getPhase()).isEqualTo(GamePhase.FLOP);
            assertThat(t.getCurrentPot()).isEqualTo(360);
        }

        @Test
        @DisplayName("that add up to a full raise do re-open it")
        void cumulativeReopens() {
            // D under the gun raises to 100 (a full raise of 80); A all in for 150 (+50,
            // short); B all in for 200 (+50, short). Together +100 over D's 100: a full raise.
            Game t = table(150, 200, 1000, 1000);
            deal(t);
            act(t, "D", PlayerAction.RAISE, 100);
            act(t, "A", PlayerAction.ALL_IN, 0);
            act(t, "B", PlayerAction.ALL_IN, 0);
            act(t, "C", PlayerAction.CALL, 0);

            assertThat(t.getCurrentPlayer().getName()).isEqualTo("D");
            assertThat(t.mayRaise(p(t, "D"))).isTrue();
            assertThat(t.minRaiseTo()).isEqualTo(280);
            act(t, "D", PlayerAction.RAISE, 400);
            assertThat(p(t, "D").getBetAmount()).isEqualTo(400);
        }

        @Test
        @DisplayName("that do not add up to a full raise still do not")
        void cumulativeShortStillClosed() {
            // As above, but B is all in for 170: +50 and +20 are only 70 over D's 100.
            Game t = table(150, 170, 1000, 1000);
            deal(t);
            act(t, "D", PlayerAction.RAISE, 100);
            act(t, "A", PlayerAction.ALL_IN, 0);
            act(t, "B", PlayerAction.ALL_IN, 0);
            act(t, "C", PlayerAction.CALL, 0);

            assertThat(t.mayRaise(p(t, "D"))).isFalse();
            assertThatThrownBy(() -> act(t, "D", PlayerAction.RAISE, 400)).isInstanceOf(IllegalStateException.class);
            act(t, "D", PlayerAction.CALL, 0);
            // The call closes the round: on to the flop, D in for 170 in all.
            assertThat(p(t, "D").getTotalBetInRound()).isEqualTo(170);
            assertThat(t.getPhase()).isEqualTo(GamePhase.FLOP);
        }
    }

    @Nested
    @DisplayName("minimum raises")
    class MinimumRaises {

        @Test
        @DisplayName("after an all-in bet of 15 at 10/20, the next raise is to at least 35")
        void underBigBlindBet() {
            Game t = table(1000, 1000, 1000);
            deal(t);
            act(t, "A", PlayerAction.CALL, 0);
            act(t, "B", PlayerAction.CALL, 0);
            act(t, "C", PlayerAction.CHECK, 0);
            p(t, "B").setChips(15);

            act(t, "B", PlayerAction.BET, 20);            // all he has: 15
            assertThat(t.getCurrentBet()).isEqualTo(15);
            assertThat(t.minRaiseTo()).isEqualTo(35);
            assertThatThrownBy(() -> act(t, "C", PlayerAction.RAISE, 30)).isInstanceOf(IllegalArgumentException.class);
            act(t, "C", PlayerAction.RAISE, 35);
            assertThat(p(t, "C").getBetAmount()).isEqualTo(35);
        }

        @Test
        @DisplayName("a player who checked may not raise an all-in bet smaller than the big blind")
        void checkerFacesShortBet() {
            Game t = table(1000, 1000, 1000);
            deal(t);
            act(t, "A", PlayerAction.CALL, 0);
            act(t, "B", PlayerAction.CALL, 0);
            act(t, "C", PlayerAction.CHECK, 0);
            act(t, "B", PlayerAction.CHECK, 0);
            p(t, "C").setChips(15);
            act(t, "C", PlayerAction.ALL_IN, 0);          // a 15 bet

            assertThat(t.mayRaise(p(t, "A"))).isTrue();   // A has not acted on this street
            act(t, "A", PlayerAction.CALL, 0);
            assertThat(t.mayRaise(p(t, "B"))).isFalse();  // B checked, and 15 is not a full bet
            assertThatThrownBy(() -> act(t, "B", PlayerAction.RAISE, 100)).isInstanceOf(IllegalStateException.class);
            act(t, "B", PlayerAction.CALL, 0);
            assertThat(t.getPhase()).isEqualTo(GamePhase.TURN);
        }

        @Test
        @DisplayName("is the size of the last full raise: 20 to 60 makes the next at least 100")
        void lastFullRaise() {
            Game t = table(1000, 1000, 1000);
            deal(t);
            act(t, "A", PlayerAction.RAISE, 60);
            assertThat(t.minRaiseTo()).isEqualTo(100);
            assertThatThrownBy(() -> act(t, "B", PlayerAction.RAISE, 90)).isInstanceOf(IllegalArgumentException.class);
            act(t, "B", PlayerAction.RAISE, 150);
            assertThat(t.minRaiseTo()).isEqualTo(240);
        }
    }

    @Nested
    @DisplayName("before the flop")
    class PreFlop {

        @Test
        @DisplayName("the big blind has the option after everyone limps, and may check")
        void bigBlindChecks() {
            Game t = table(1000, 1000, 1000);
            deal(t);
            act(t, "A", PlayerAction.CALL, 0);
            act(t, "B", PlayerAction.CALL, 0);
            assertThat(t.getCurrentPlayer().getName()).isEqualTo("C");
            assertThat(t.mayRaise(p(t, "C"))).isTrue();
            act(t, "C", PlayerAction.CHECK, 0);
            assertThat(t.getPhase()).isEqualTo(GamePhase.FLOP);
            assertThat(t.getCurrentPot()).isEqualTo(60);
        }

        @Test
        @DisplayName("the big blind's raise re-opens the betting to the limpers")
        void bigBlindRaises() {
            Game t = table(1000, 1000, 1000);
            deal(t);
            act(t, "A", PlayerAction.CALL, 0);
            act(t, "B", PlayerAction.CALL, 0);
            act(t, "C", PlayerAction.RAISE, 60);
            assertThat(t.getCurrentPlayer().getName()).isEqualTo("A");
            assertThat(t.mayRaise(p(t, "A"))).isTrue();
            act(t, "A", PlayerAction.RAISE, 100);
            assertThat(p(t, "A").getBetAmount()).isEqualTo(100);
        }

        @Test
        @DisplayName("heads-up, the button completes the small blind and the big blind acts first after the flop")
        void headsUp() {
            Game t = table(1000, 1000);
            deal(t);
            assertThat(p(t, "A").getBetAmount()).isEqualTo(10);   // the button posts the small blind
            assertThat(t.getCurrentPlayer().getName()).isEqualTo("A");
            act(t, "A", PlayerAction.CALL, 0);
            act(t, "B", PlayerAction.CHECK, 0);
            assertThat(t.getPhase()).isEqualTo(GamePhase.FLOP);
            assertThat(t.getCurrentPlayer().getName()).isEqualTo("B");
        }
    }

    // ------------------------------------------------------------ settlement --

    @Nested
    @DisplayName("uncontested pots")
    class Uncontested {

        @Test
        @DisplayName("the raiser gets the uncalled part back and wins only what others put in")
        void raiseFoldsAround() {
            Game t = table(1000, 1000, 1000);
            deal(t);
            act(t, "A", PlayerAction.RAISE, 100);
            act(t, "B", PlayerAction.FOLD, 0);
            act(t, "C", PlayerAction.FOLD, 0);

            // A's 100 was matched only up to C's blind of 20: 80 comes back. The pot is
            // A 20 + B 10 + C 20 = 50.
            assertThat(t.getWinningAmount()).isEqualTo(50);
            assertThat(p(t, "A").getChips()).isEqualTo(1030);
            assertThat(p(t, "B").getChips()).isEqualTo(990);
            assertThat(p(t, "C").getChips()).isEqualTo(980);
            assertThat(t.getPotShares()).hasSize(1);
            assertThat(t.getPotShares().get(0).getPotAmount()).isEqualTo(50);
        }

        @Test
        @DisplayName("a lone all-in player wins only what was matched: a departed bettor's unmatched bet goes back")
        void bettorLeaves() {
            Game t = table(100, 1000, 1000);
            deal(t);
            act(t, "A", PlayerAction.ALL_IN, 0);
            act(t, "B", PlayerAction.CALL, 0);
            act(t, "C", PlayerAction.CALL, 0);
            act(t, "B", PlayerAction.BET, 300);
            service.leaveTable(t.getId(), p(t, "B").getId());
            act(t, "C", PlayerAction.FOLD, 0);

            assertThat(p(t, "A").getChips()).isEqualTo(300);       // 100 from each
            assertThat(p(t, "B").getChips()).isEqualTo(900);       // 1000 - 100, the 300 back
            assertThat(p(t, "C").getChips()).isEqualTo(900);
            assertThat(t.getCurrentPot()).isZero();
        }

        @Test
        @DisplayName("a big blind who walks away loses what the player left matched, and gets the rest back")
        void bigBlindWalksAway() {
            Game t = table(1000, 1000, 1000);
            deal(t);
            act(t, "A", PlayerAction.FOLD, 0);
            Player c = p(t, "C");
            service.leaveTable(t.getId(), c.getId());

            // House rule 3: B, the small blind, matched 10 of C's 20. B wins those 10 with its own;
            // the other 10 nobody left in the hand matched, and they go back to C.
            assertThat(p(t, "B").getChips()).isEqualTo(1010);
            assertThat(c.getChips()).isEqualTo(990);
        }
    }

    @Nested
    @DisplayName("all-in players who leave or disconnect")
    class AllInLeavers {

        @Test
        @DisplayName("stay in the hand and win the pot they are entitled to")
        void stayLive() {
            Game t = table(100, 1000, 1000);
            deal(t);
            p(t, "A").setHand(cards("As", "Ah"));
            p(t, "B").setHand(cards("7c", "2d"));
            p(t, "C").setHand(cards("8s", "3d"));
            t.setDeck(cards("2c", "Kc", "Qd", "9h", "3c", "5s", "4d", "4c", "6h", "6d", "Ts"));
            act(t, "A", PlayerAction.ALL_IN, 0);
            act(t, "B", PlayerAction.CALL, 0);
            act(t, "C", PlayerAction.CALL, 0);

            service.leaveTable(t.getId(), p(t, "A").getId());
            assertThat(p(t, "A").isFolded()).isFalse();
            assertThat(p(t, "A").isLeaving()).isTrue();

            for (int street = 0; street < 3; street++) {
                act(t, "B", PlayerAction.CHECK, 0);
                act(t, "C", PlayerAction.CHECK, 0);
            }
            assertThat(t.isFinished()).isTrue();
            assertThat(p(t, "A").getChips()).isEqualTo(300);
        }

        @Test
        @DisplayName("cannot refill before the hand is over")
        void noRefillMidHand() {
            Game t = table(100, 1000, 1000);
            deal(t);
            act(t, "A", PlayerAction.ALL_IN, 0);
            assertThatThrownBy(() -> service.refill(t.getId(), p(t, "A").getId(), 1000))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(p(t, "A").getChips()).isZero();
        }
    }

    // ---------------------------------------------------------- action guards --

    @Nested
    @DisplayName("repeated, stale and out-of-turn actions")
    class Guards {

        @Test
        @DisplayName("the same action id sent twice is applied once")
        void duplicate() {
            Game t = table(1000, 1000, 1000);
            deal(t);
            UUID a = p(t, "A").getId();
            service.playerAct(t.getId(), a, PlayerAction.CALL, 0, "click-1", null);
            service.playerAct(t.getId(), a, PlayerAction.CALL, 0, "click-1", null);

            assertThat(p(t, "A").getBetAmount()).isEqualTo(20);
            assertThat(t.getCurrentPot()).isEqualTo(50);
            assertThat(t.getCurrentPlayer().getName()).isEqualTo("B");
        }

        @Test
        @DisplayName("an action chosen against an earlier state of the table is refused")
        void stale() {
            Game t = table(1000, 1000, 1000);
            deal(t);
            int seen = t.getActionSequence();
            service.playerAct(t.getId(), p(t, "A").getId(), PlayerAction.CALL, 0, null, seen);

            assertThatThrownBy(() -> service.playerAct(t.getId(), p(t, "B").getId(), PlayerAction.CALL, 0, null, seen))
                    .isInstanceOf(IllegalStateException.class);
            service.playerAct(t.getId(), p(t, "B").getId(), PlayerAction.CALL, 0, null, t.getActionSequence());
            assertThat(p(t, "B").getBetAmount()).isEqualTo(20);
        }

        @Test
        @DisplayName("the clock cannot act on a turn the player has already taken, nor before it runs out")
        void clockRace() {
            Game t = table(1000, 1000, 1000);
            deal(t);
            int seenByClock = t.getActionSequence();
            UUID a = p(t, "A").getId();
            assertThatThrownBy(() -> service.playerActOnTimeout(t.getId(), a, PlayerAction.FOLD, seenByClock))
                    .isInstanceOf(IllegalStateException.class);       // not run out yet

            act(t, "A", PlayerAction.CALL, 0);
            t.setTurnEndsAt(Instant.now().minusSeconds(1));
            assertThatThrownBy(() -> service.playerActOnTimeout(t.getId(), a, PlayerAction.FOLD, seenByClock))
                    .isInstanceOf(IllegalStateException.class);       // A acted: the sequence moved on
            assertThat(p(t, "A").isFolded()).isFalse();
        }

        @Test
        @DisplayName("nobody acts out of turn, after folding, or once the hand is over")
        void outOfTurn() {
            Game t = table(1000, 1000, 1000);
            deal(t);
            assertThatThrownBy(() -> act(t, "B", PlayerAction.CALL, 0)).isInstanceOf(IllegalStateException.class);
            act(t, "A", PlayerAction.FOLD, 0);
            assertThatThrownBy(() -> act(t, "A", PlayerAction.FOLD, 0)).isInstanceOf(IllegalStateException.class);
            act(t, "B", PlayerAction.FOLD, 0);
            assertThatThrownBy(() -> act(t, "C", PlayerAction.CHECK, 0)).isInstanceOf(IllegalStateException.class);
        }
    }

    // --------------------------------------------------------------- blinds --

    @Nested
    @DisplayName("players coming into the game")
    class ComingIn {

        @Test
        @DisplayName("a new player waits for the big blind to reach them, then is dealt in as the big blind")
        void waitsForBigBlind() {
            Game t = tableInSeats(0, 2, 3);
            deal(t);                                    // button 0, blinds 2 and 3
            foldOut(t);
            service.takeSeat(t.getId(), "New", 1000, UUID.randomUUID(), 1);
            Player newcomer = p(t, "New");

            deal(t);                                    // button 2, blinds 3 and 0: seat 1 waits
            assertThat(newcomer.isSittingOut()).isTrue();
            assertThat(newcomer.isWaitingForBigBlind()).isTrue();
            assertThat(newcomer.getHand()).isEmpty();
            foldOut(t);

            deal(t);                                    // button 3, blinds 0 and 1: the big blind reaches seat 1
            assertThat(newcomer.isSittingOut()).isFalse();
            assertThat(newcomer.isWaitingForBigBlind()).isFalse();
            assertThat(newcomer.getBetAmount()).isEqualTo(20);
            assertThat(newcomer.getHand()).hasSize(2);
        }

        @Test
        @DisplayName("a new player who posts now is dealt into the next hand for a big blind, with the option")
        void postsNow() {
            Game t = tableInSeats(0, 2, 3);
            deal(t);
            foldOut(t);
            service.takeSeat(t.getId(), "New", 1000, UUID.randomUUID(), 1);
            Player newcomer = p(t, "New");
            service.postBlindNow(t.getId(), newcomer.getId(), true);

            deal(t);                                    // button 2, blinds 3 and 0; seat 1 posts
            assertThat(newcomer.getHand()).hasSize(2);
            assertThat(newcomer.getBetAmount()).isEqualTo(20);
            assertThat(newcomer.getChips()).isEqualTo(980);
            assertThat(t.getCurrentPot()).isEqualTo(50);   // 10 + 20 + 20
            assertThat(t.getCurrentPlayer()).isEqualTo(newcomer);   // first after the big blind
            act(t, "New", PlayerAction.CHECK, 0);          // already matched: its option
        }

        @Test
        @DisplayName("a player back from sitting out owes the blinds they missed: big blind live, small blind dead")
        void missedBlinds() {
            Game t = tableInSeats(0, 1, 2, 3);
            deal(t);                                    // button 0, blinds 1 and 2
            foldOut(t);
            Player away = p(t, "S3");
            service.setSittingOut(t.getId(), away.getId(), true);
            deal(t);                                    // button 1, blinds 2 and 0: the big blind passed seat 3
            foldOut(t);
            deal(t);                                    // button 2, blinds 0 and 1: so did the small blind
            foldOut(t);
            assertThat(away.isMissedBigBlind()).isTrue();
            assertThat(away.isMissedSmallBlind()).isTrue();

            service.setSittingOut(t.getId(), away.getId(), false);
            assertThat(away.isWaitingForBigBlind()).isTrue();
            service.postBlindNow(t.getId(), away.getId(), true);
            int before = away.getChips();
            deal(t);

            assertThat(away.getHand()).hasSize(2);
            assertThat(away.getChips()).isEqualTo(before - 30);
            assertThat(away.getBetAmount()).isEqualTo(20);          // live
            assertThat(t.getCurrentPot()).isEqualTo(60);            // 10 + 20 + 20 live + 10 dead
            assertThat(away.isMissedBigBlind()).isFalse();
            assertThat(away.isMissedSmallBlind()).isFalse();
        }

        @Test
        @DisplayName("leaving and coming back does not skip the blinds")
        void rejoinWaits() {
            Game t = tableInSeats(0, 1, 2);
            deal(t);
            foldOut(t);
            Player s1 = p(t, "S1");
            UUID owner = s1.getUserId();
            service.leaveTable(t.getId(), s1.getId());
            service.takeSeat(t.getId(), "S1", 1000, owner, 1);

            assertThat(p(t, "S1").isWaitingForBigBlind()).isTrue();
        }

        @Test
        @DisplayName("a table short of active players deals a waiting player straight in")
        void freeEntryWhenShort() {
            Game t = tableInSeats(0, 1);
            deal(t);
            foldOut(t);
            service.leaveTable(t.getId(), p(t, "S1").getId());
            service.takeSeat(t.getId(), "New", 1000, UUID.randomUUID(), 2);

            deal(t);
            assertThat(p(t, "New").getHand()).hasSize(2);
        }
    }

    // ------------------------------------------------------------- timeouts --

    @Nested
    @DisplayName("timeouts")
    class Timeouts {

        @Test
        @DisplayName("check when checking is free, fold when facing a bet")
        void checkOrFold() {
            Game t = table(1000, 1000, 1000);
            deal(t);
            t.setTurnEndsAt(Instant.now().minusSeconds(1));
            service.playerActOnTimeout(t.getId(), p(t, "A").getId(), PlayerAction.FOLD, t.getActionSequence());
            assertThat(p(t, "A").isFolded()).isTrue();
        }

        @Test
        @DisplayName("a cash player who keeps timing out is sat out from the next hand")
        void sitOut() {
            service.setTimeoutsBeforeSitOut(2);
            Game t = table(1000, 1000, 1000);
            for (int hand = 0; hand < 2; hand++) {
                deal(t);
                Player a = p(t, "A");
                // Everybody else calls or checks until it is A's turn, and A's clock runs out:
                // A checks if that is free, and folds otherwise, as the table clock would.
                while (t.isHandInProgress() && t.getCurrentPlayer() != a) {
                    Player current = t.getCurrentPlayer();
                    PlayerAction move = t.getCurrentBet() > current.getBetAmount() ? PlayerAction.CALL : PlayerAction.CHECK;
                    service.playerAct(t.getId(), current.getId(), move, 0);
                }
                assertThat(t.getCurrentPlayer()).isEqualTo(a);
                t.setTurnEndsAt(Instant.now().minusSeconds(1));
                PlayerAction byClock = t.getCurrentBet() > a.getBetAmount() ? PlayerAction.FOLD : PlayerAction.CHECK;
                service.playerActOnTimeout(t.getId(), a.getId(), byClock, t.getActionSequence());
                foldOut(t);
                assertThat(a.isAway()).isEqualTo(hand == 1);
            }
            // Sat out: not dealt into the next hand.
            deal(t);
            assertThat(p(t, "A").getHand()).isEmpty();
        }

        @Test
        @DisplayName("all players all in: the board is run out and the pot settled, chips intact")
        void runout() {
            Game t = table(500, 800);
            int before = chipsAtTable(t);
            deal(t);
            act(t, "A", PlayerAction.ALL_IN, 0);
            act(t, "B", PlayerAction.CALL, 0);

            assertThat(t.isFinished()).isTrue();
            assertThat(t.getCommunityCards()).hasSize(5);
            assertThat(t.getCurrentPot()).isZero();
            assertThat(chipsAtTable(t)).isEqualTo(before);
        }
    }

    // ---------------------------------------------------------- settlement --

    @Test
    @DisplayName("a settled hand is never paid twice")
    void idempotentSettlement() {
        Game t = table(500, 800);
        deal(t);
        act(t, "A", PlayerAction.ALL_IN, 0);
        act(t, "B", PlayerAction.CALL, 0);
        int after = chipsAtTable(t);

        service.resolveShowdown(t);

        assertThat(chipsAtTable(t)).isEqualTo(after);
    }

    @Test
    @DisplayName("the first button is drawn among the players, as the draw says")
    void firstButtonDrawn() {
        service.setFirstButton(n -> n - 1);
        Game t = table(1000, 1000, 1000);
        deal(t);
        assertThat(t.getPlayers().get(t.getDealerPosition()).getName()).isEqualTo("C");
    }
}
