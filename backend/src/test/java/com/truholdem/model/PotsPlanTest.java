package com.truholdem.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The settlement arithmetic on its own ({@link Pots#plan}): which chips go back, which are
 * played for, and who can win each pot -- against the house rules, by hand-worked examples and
 * by invariants over thousands of random hands.
 */
@DisplayName("Pots: the settlement plan")
class PotsPlanTest {

    /** A seat: name, bets in the hand, dead money, folded, all in. */
    private record Seat(String name, int bets, int dead, boolean folded, boolean allIn) {
        static Seat in(String name, int bets) { return new Seat(name, bets, 0, false, false); }
        static Seat allIn(String name, int bets) { return new Seat(name, bets, 0, false, true); }
        static Seat folded(String name, int bets) { return new Seat(name, bets, 0, true, false); }
        Seat dead(int amount) { return new Seat(name, bets, amount, folded, allIn); }
    }

    private static Game table(Seat... seats) {
        Game game = new Game();
        game.setId(UUID.randomUUID());
        game.setTableStatus(TableStatus.RUNNING);
        int pot = 0;
        for (int i = 0; i < seats.length; i++) {
            Seat s = seats[i];
            Player p = new Player(s.name(), s.allIn() ? 0 : 1000);
            p.setSeatPosition(i);
            p.setTotalBetInRound(s.bets());
            p.setDeadInHand(s.dead());
            p.setFolded(s.folded());
            p.setAllIn(s.allIn());
            game.addPlayer(p);
            pot += s.bets() + s.dead();
        }
        game.setCurrentPot(pot);
        return game;
    }

    private static UUID id(Game game, String name) {
        return game.getPlayers().stream().filter(p -> p.getName().equals(name)).findFirst().orElseThrow().getId();
    }

    private static List<UUID> ids(Game game, String... names) {
        return java.util.Arrays.stream(names).map(n -> id(game, n)).toList();
    }

    private static Map<String, Integer> refunds(Game game, Pots.Plan plan, Pots.RefundReason reason) {
        Map<String, Integer> back = new HashMap<>();
        plan.refunds().stream().filter(r -> r.reason() == reason)
                .forEach(r -> back.merge(r.player().getName(), r.amount(), Integer::sum));
        return back;
    }

    @Nested
    @DisplayName("house rule 3: chips nobody matched go back")
    class Refunds {

        @Test
        @DisplayName("the part of the biggest bet nobody called goes back to the bettor")
        void uncalled() {
            Game g = table(Seat.in("A", 900), Seat.folded("B", 300), Seat.folded("C", 300));
            Pots.Plan plan = Pots.plan(g);

            assertThat(refunds(g, plan, Pots.RefundReason.UNCALLED)).containsExactly(Map.entry("A", 600));
            assertThat(plan.pots()).containsExactly(new Pots.Pot(900, ids(g, "A")));
            assertThat(plan.accountsFor(1500)).isTrue();
        }

        @Test
        @DisplayName("folded round to the big blind: the blind's own uncalled half comes back, it wins the small blind")
        void walk() {
            Game g = table(Seat.folded("SB", 10), Seat.in("BB", 20));
            Pots.Plan plan = Pots.plan(g);

            assertThat(refunds(g, plan, Pots.RefundReason.UNCALLED)).containsExactly(Map.entry("BB", 10));
            assertThat(plan.pots()).containsExactly(new Pots.Pot(20, ids(g, "BB")));
        }

        @Test
        @DisplayName("an all-in nobody could match: the excess goes back before the pot is played for")
        void allInExcess() {
            Game g = table(Seat.allIn("A", 500), Seat.allIn("B", 200));
            Pots.Plan plan = Pots.plan(g);

            assertThat(refunds(g, plan, Pots.RefundReason.UNCALLED)).containsExactly(Map.entry("A", 300));
            assertThat(plan.pots()).containsExactly(new Pots.Pot(400, ids(g, "A", "B")));
        }

        @Test
        @DisplayName("a bettor who left before being called gets back what the player left never matched (house rule)")
        void departedBettor() {
            // Heads-up: A bet 300 and left; B, still in with 100, never matched the other 200.
            Game g = table(Seat.folded("A", 300), Seat.in("B", 100));
            Pots.Plan plan = Pots.plan(g);

            assertThat(refunds(g, plan, Pots.RefundReason.UNWINNABLE)).containsExactly(Map.entry("A", 200));
            assertThat(plan.pots()).containsExactly(new Pots.Pot(200, ids(g, "B")));
        }

        @Test
        @DisplayName("a big blind who walks away loses the half the small blind matched, and gets the rest back")
        void bigBlindWalksAway() {
            Game g = table(Seat.in("SB", 10), Seat.folded("BB", 20));
            Pots.Plan plan = Pots.plan(g);

            assertThat(refunds(g, plan, Pots.RefundReason.UNWINNABLE)).containsExactly(Map.entry("BB", 10));
            assertThat(plan.pots()).containsExactly(new Pots.Pot(20, ids(g, "SB")));
        }

        @Test
        @DisplayName("everyone else folded to an all-in player: folded chips above it go back")
        void loneAllIn() {
            Game g = table(Seat.allIn("A", 100), Seat.folded("B", 400), Seat.folded("C", 100));
            Pots.Plan plan = Pots.plan(g);

            assertThat(refunds(g, plan, Pots.RefundReason.UNWINNABLE)).containsExactly(Map.entry("B", 300));
            assertThat(plan.pots()).containsExactly(new Pots.Pot(300, ids(g, "A")));
        }
    }

    @Nested
    @DisplayName("house rules 1 and 2: eligibility comes from what a seat put in")
    class Eligibility {

        @Test
        @DisplayName("two all in at different levels, two betting on, one folded: three pots")
        void threePots() {
            Game g = table(Seat.allIn("A", 100), Seat.allIn("B", 251), Seat.in("C", 600), Seat.in("D", 600),
                    Seat.folded("E", 120));
            Pots.Plan plan = Pots.plan(g);

            assertThat(plan.refunds()).isEmpty();
            assertThat(plan.pots()).containsExactly(
                    new Pots.Pot(500, ids(g, "A", "B", "C", "D")),
                    new Pots.Pot(473, ids(g, "B", "C", "D")),
                    new Pots.Pot(698, ids(g, "C", "D")));
        }

        @Test
        @DisplayName("nine players, five all-in levels, two folds: every pot only for seats that reached its level")
        void nineHanded() {
            Game g = table(
                    Seat.allIn("S1", 50),
                    Seat.allIn("S2", 120),
                    Seat.allIn("S3", 120),
                    Seat.allIn("S4", 300),
                    Seat.allIn("S5", 450),
                    Seat.in("S6", 800),
                    Seat.in("S7", 800),
                    Seat.folded("F1", 30),
                    Seat.folded("F2", 400));
            Pots.Plan plan = Pots.plan(g);

            assertThat(plan.refunds()).isEmpty();
            assertThat(plan.pots()).containsExactly(
                    // 0-50: everybody's first 50, F1's 30.
                    new Pots.Pot(8 * 50 + 30, ids(g, "S1", "S2", "S3", "S4", "S5", "S6", "S7")),
                    // 50-120: S2..S7 and F2, 70 each.
                    new Pots.Pot(7 * 70, ids(g, "S2", "S3", "S4", "S5", "S6", "S7")),
                    // 120-300: S4..S7 and F2, 180 each.
                    new Pots.Pot(5 * 180, ids(g, "S4", "S5", "S6", "S7")),
                    // 300-450: S5, S6, S7 150 each, F2's last 100.
                    new Pots.Pot(3 * 150 + 100, ids(g, "S5", "S6", "S7")),
                    // 450-800: S6 and S7.
                    new Pots.Pot(2 * 350, ids(g, "S6", "S7")));
            assertThat(plan.accountsFor(g.getCurrentPot())).isTrue();
        }

        @Test
        @DisplayName("folded chips stay in the pot they reached, and a folded seat is never eligible")
        void foldedNeverEligible() {
            Game g = table(Seat.allIn("A", 100), Seat.folded("B", 300), Seat.in("C", 300));
            Pots.Plan plan = Pots.plan(g);

            assertThat(plan.refunds()).isEmpty();
            assertThat(plan.pots()).containsExactly(
                    new Pots.Pot(300, ids(g, "A", "C")),
                    new Pots.Pot(400, ids(g, "C")));
            plan.pots().forEach(pot -> assertThat(pot.eligible()).doesNotContain(id(g, "B")));
        }

        @Test
        @DisplayName("a seat not all in is eligible only up to what it put in: folded chips above it go back")
        void notAllInStopsAtItsOwnTotal() {
            Game g = table(Seat.allIn("A", 100), Seat.folded("B", 300), Seat.in("C", 200));
            Pots.Plan plan = Pots.plan(g);

            assertThat(refunds(g, plan, Pots.RefundReason.UNWINNABLE)).containsExactly(Map.entry("B", 100));
            assertThat(plan.pots()).containsExactly(
                    new Pots.Pot(300, ids(g, "A", "C")),
                    new Pots.Pot(200, ids(g, "C")));
        }
    }

    @Nested
    @DisplayName("house rule 4: dead money")
    class DeadMoney {

        @Test
        @DisplayName("is in the main pot, never a level of its own")
        void inTheMainPot() {
            Game g = table(Seat.allIn("A", 100).dead(10), Seat.in("B", 300), Seat.in("C", 300));
            Pots.Plan plan = Pots.plan(g);

            assertThat(plan.pots()).containsExactly(
                    new Pots.Pot(310, ids(g, "A", "B", "C")),
                    new Pots.Pot(400, ids(g, "B", "C")));
        }

        @Test
        @DisplayName("is still played for when every bet went back")
        void aloneInThePot() {
            // The big blind alone put chips in, and a returning player posted a dead small blind.
            Game g = table(Seat.in("BB", 20), Seat.folded("P", 0).dead(10));
            Pots.Plan plan = Pots.plan(g);

            assertThat(refunds(g, plan, Pots.RefundReason.UNCALLED)).containsExactly(Map.entry("BB", 20));
            assertThat(plan.pots()).containsExactly(new Pots.Pot(10, ids(g, "BB")));
        }

        @Test
        @DisplayName("goes back to its owner only when nobody at all is left in the hand")
        void abandoned() {
            Game g = table(Seat.folded("A", 100).dead(20), Seat.folded("B", 250), Seat.folded("C", 40));
            Pots.Plan plan = Pots.plan(g);

            assertThat(plan.pots()).isEmpty();
            assertThat(refunds(g, plan, Pots.RefundReason.UNWINNABLE))
                    .containsOnly(Map.entry("A", 120), Map.entry("B", 250), Map.entry("C", 40));
            assertThat(plan.accountsFor(410)).isTrue();
        }
    }

    @Nested
    @DisplayName("over 20,000 random hands of 2 to 9 seats")
    class Invariants {

        @Test
        @DisplayName("every chip is given back or played for exactly once, and nobody can win what they never matched")
        void holdEverywhere() {
            Random rnd = new Random(20261128L);
            for (int hand = 0; hand < 20_000; hand++) {
                int seats = 2 + rnd.nextInt(8);
                List<Seat> list = new ArrayList<>();
                for (int s = 0; s < seats; s++) {
                    int bets = rnd.nextInt(4) == 0 ? 0 : 1 + rnd.nextInt(rnd.nextBoolean() ? 200 : 2000);
                    int roll = rnd.nextInt(10);
                    int dead = rnd.nextInt(12) == 0 ? 1 + rnd.nextInt(40) : 0;
                    Seat seat = roll < 3 ? Seat.folded("P" + s, bets)
                            : roll < 6 ? Seat.allIn("P" + s, bets) : Seat.in("P" + s, bets);
                    list.add(seat.dead(dead));
                }
                Game g = table(list.toArray(Seat[]::new));
                Pots.Plan plan = Pots.plan(g);

                // Every chip exactly once.
                assertThat(plan.accountsFor(g.getCurrentPot())).as("hand %d accounts for the pot", hand).isTrue();
                // Nobody is refunded more than they put in, and only once per reason.
                Map<Player, Integer> back = new HashMap<>();
                plan.refunds().forEach(r -> {
                    assertThat(r.live()).isLessThanOrEqualTo(r.player().getTotalBetInRound());
                    assertThat(r.dead()).isLessThanOrEqualTo(r.player().getDeadInHand());
                    back.merge(r.player(), r.amount(), Integer::sum);
                });
                back.forEach((p, amount) -> assertThat(amount).isLessThanOrEqualTo(p.getInPot()));
                // A seat still in the hand only ever gets an uncalled bet back.
                plan.refunds().stream().filter(r -> !r.player().isFolded())
                        .forEach(r -> assertThat(r.reason()).isEqualTo(Pots.RefundReason.UNCALLED));

                boolean anyoneIn = g.getPlayers().stream().anyMatch(p -> !p.isFolded());
                for (Pots.Pot pot : plan.pots()) {
                    assertThat(pot.amount()).isPositive();
                    assertThat(pot.eligible()).as("hand %d: every pot can be won", hand).isNotEmpty();
                    for (UUID seat : pot.eligible()) {
                        Player p = g.getPlayers().stream().filter(x -> x.getId().equals(seat)).findFirst().orElseThrow();
                        assertThat(p.isFolded()).as("a folded seat is never eligible").isFalse();
                    }
                }
                if (!anyoneIn) {
                    assertThat(plan.pots()).as("nobody in the hand: nothing is played for").isEmpty();
                }
                // Each seat could win at most what it matched from every seat (its own chips
                // included), plus the dead money.
                int dead = g.getPlayers().stream().mapToInt(Player::getDeadInHand).sum();
                Map<Player, Integer> liveBack = new HashMap<>();
                plan.refunds().forEach(r -> liveBack.merge(r.player(), r.live(), Integer::sum));
                for (Player p : g.getPlayers()) {
                    if (p.isFolded()) {
                        continue;
                    }
                    int own = p.getTotalBetInRound() - liveBack.getOrDefault(p, 0);
                    int canWin = plan.pots().stream().filter(pot -> pot.eligible().contains(p.getId()))
                            .mapToInt(Pots.Pot::amount).sum();
                    int matched = dead;
                    for (Player q : g.getPlayers()) {
                        matched += Math.min(own, q.getTotalBetInRound() - liveBack.getOrDefault(q, 0));
                    }
                    assertThat(canWin).as("hand %d: %s can win at most what it matched", hand, p.getName())
                            .isLessThanOrEqualTo(matched);
                }
            }
        }

        @Test
        @DisplayName("once refunds are made, planning again gives back nothing more and the same pots")
        void idempotent() {
            Random rnd = new Random(7L);
            for (int hand = 0; hand < 5_000; hand++) {
                int seats = 2 + rnd.nextInt(8);
                List<Seat> list = new ArrayList<>();
                for (int s = 0; s < seats; s++) {
                    int bets = 1 + rnd.nextInt(1500);
                    int roll = rnd.nextInt(3);
                    list.add(roll == 0 ? Seat.folded("P" + s, bets) : roll == 1 ? Seat.allIn("P" + s, bets) : Seat.in("P" + s, bets));
                }
                Game g = table(list.toArray(Seat[]::new));
                Pots.Plan first = Pots.plan(g);
                for (Pots.Refund r : first.refunds()) {
                    r.player().setTotalBetInRound(r.player().getTotalBetInRound() - r.live());
                    r.player().setDeadInHand(r.player().getDeadInHand() - r.dead());
                    g.setCurrentPot(g.getCurrentPot() - r.amount());
                }
                Pots.Plan second = Pots.plan(g);
                assertThat(second.refunds()).as("hand %d: nothing more goes back", hand).isEmpty();
                assertThat(second.pots()).isEqualTo(first.pots());
            }
        }
    }

    @Test
    @DisplayName("finds the pot that does not match what the seats put in")
    void accountingProblems() {
        Game g = table(Seat.in("A", 100), Seat.in("B", 100));
        assertThat(Pots.accountingProblems(g)).isEmpty();

        g.setCurrentPot(201);
        assertThat(Pots.accountingProblems(g)).anyMatch(p -> p.contains("the pot holds 201 but the seats put in 200"));

        g.setCurrentPot(200);
        g.getPlayers().get(0).setChips(-5);
        assertThat(Pots.accountingProblems(g)).anyMatch(p -> p.contains("negative stack"));

        Game between = new Game();
        between.setTableStatus(TableStatus.WAITING);
        between.setCurrentPot(30);
        assertThat(Pots.accountingProblems(between)).anyMatch(p -> p.contains("no hand is being played"));
    }
}
