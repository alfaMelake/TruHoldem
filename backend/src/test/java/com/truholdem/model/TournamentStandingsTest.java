package com.truholdem.model;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntUnaryOperator;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Finishing places and prizes worked out from how entries went out -- with the answers
 * worked out by hand from the rules, not from the code.
 */
@DisplayName("Tournament standings")
class TournamentStandingsTest {

    private Tournament tournament;
    private final Instant t0 = Instant.parse("2026-11-01T12:00:00Z");
    private final UUID tableA = UUID.randomUUID();
    private final UUID tableB = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        tournament = Tournament.builder("Standings").type(TournamentType.FREEZEOUT).players(2, 100).build();
    }

    private TournamentRegistration entry(String name) {
        TournamentRegistration r = new TournamentRegistration(tournament, UUID.randomUUID(), name);
        setId(r);
        return r;
    }

    /** Out at {@code seconds} after t0, having started the hand with {@code stack}. */
    private TournamentRegistration out(String name, int seconds, int stack, UUID table, int hand, Integer round) {
        TournamentRegistration r = entry(name);
        r.startPlaying(1000);
        r.recordBust(t0.plusSeconds(seconds), stack, table, hand, round);
        r.eliminate();
        return r;
    }

    private static Map<String, Integer> places(List<TournamentStandings.Placement> placements) {
        return placements.stream().collect(Collectors.toMap(p -> p.entry().getPlayerName(), TournamentStandings.Placement::position));
    }

    private static Map<String, Integer> prizes(List<TournamentStandings.Placement> placements) {
        return placements.stream().collect(Collectors.toMap(p -> p.entry().getPlayerName(), TournamentStandings.Placement::prize));
    }

    @Test
    @DisplayName("the first out finishes last; later busts finish higher")
    void inOrder() {
        List<TournamentRegistration> all = List.of(out("a", 10, 500, tableA, 1, null), out("b", 20, 500, tableA, 2, null),
                entry("winner"));
        var placed = TournamentStandings.place(all, 3, p -> 0);
        assertThat(places(placed)).containsEntry("a", 3).containsEntry("b", 2);
    }

    @Test
    @DisplayName("same hand, same table: the bigger starting stack finishes higher; equal stacks tie and share")
    void sameHandSameTable() {
        List<TournamentRegistration> all = List.of(
                out("small", 10, 200, tableA, 5, null),
                out("big", 10, 800, tableA, 5, null),
                out("evenA", 30, 400, tableB, 9, null),
                out("evenB", 30, 400, tableB, 9, null),
                entry("p5"), entry("p6"));
        // Six entries. small 6th, big 5th; evenA and evenB tie for 3rd-4th.
        IntUnaryOperator prize = p -> switch (p) { case 1 -> 500; case 2 -> 300; case 3 -> 150; case 4 -> 51; default -> 0; };
        var placed = TournamentStandings.place(all, 6, prize);
        assertThat(places(placed)).containsEntry("small", 6).containsEntry("big", 5)
                .containsEntry("evenA", 3).containsEntry("evenB", 3);
        // (150 + 51) / 2 = 100 each, and the odd chip to one of them: 201 paid in all.
        assertThat(prizes(placed).get("evenA") + prizes(placed).get("evenB")).isEqualTo(201);
        assertThat(prizes(placed).values()).allMatch(v -> v == 0 || v == 100 || v == 101);
    }

    @Test
    @DisplayName("different tables, not hand for hand: the hand that ended first puts its players out first, whatever the table")
    void differentTablesByTime() {
        // Listed table B first: the order the tables are processed in must not matter.
        List<TournamentRegistration> all = new ArrayList<>(List.of(
                out("lateAtB", 50, 9000, tableB, 3, null),
                out("earlyAtA", 40, 100, tableA, 7, null),
                entry("p3"), entry("p4")));
        var placed = TournamentStandings.place(all, 4, p -> 0);
        assertThat(places(placed)).containsEntry("earlyAtA", 4).containsEntry("lateAtB", 3);
    }

    @Test
    @DisplayName("hand for hand at different tables: they tie, whatever their stacks")
    void handForHandTies() {
        List<TournamentRegistration> all = List.of(
                out("atA", 40, 5000, tableA, 7, 3),
                out("atB", 41, 100, tableB, 4, 3),
                entry("p3"), entry("p4"), entry("p5"));
        var placed = TournamentStandings.place(all, 5, p -> p == 4 ? 100 : 0);
        assertThat(places(placed)).containsEntry("atA", 4).containsEntry("atB", 4);
        assertThat(prizes(placed).values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(100);
    }

    @Test
    @DisplayName("hand for hand, two out at one table and one at another: the bigger stack at the shared table finishes higher")
    void handForHandMixed() {
        List<TournamentRegistration> all = List.of(
                out("bigAtA", 40, 2000, tableA, 7, 3),
                out("smallAtA", 40, 500, tableA, 7, 3),
                out("atB", 42, 9000, tableB, 4, 3),
                entry("p4"), entry("p5"), entry("p6"), entry("p7"), entry("p8"), entry("p9"), entry("p10"));
        // Ten entries. Bottom-aligned: smallAtA and atB tie for 9th-10th, bigAtA is 8th.
        IntUnaryOperator prize = p -> switch (p) { case 8 -> 300; case 9 -> 200; default -> 0; };
        var placed = TournamentStandings.place(all, 10, prize);
        assertThat(places(placed)).containsEntry("bigAtA", 8).containsEntry("smallAtA", 9).containsEntry("atB", 9);
        assertThat(prizes(placed)).containsEntry("bigAtA", 300);
        assertThat(prizes(placed).get("smallAtA") + prizes(placed).get("atB")).isEqualTo(200);
    }

    @Test
    @DisplayName("hands that ended at the same instant at two tables are one moment")
    void simultaneousAcrossTables() {
        List<TournamentRegistration> all = List.of(out("x", 40, 700, tableA, 7, null),
                out("y", 40, 100, tableB, 2, null), entry("p3"));
        var placed = TournamentStandings.place(all, 3, p -> 0);
        assertThat(places(placed)).containsEntry("x", 2).containsEntry("y", 2);
    }

    @Test
    @DisplayName("every place from the entry count down to two is given once: no gaps, no repeats")
    void noGapsNoRepeats() {
        List<TournamentRegistration> all = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            all.add(out("p" + i, i, 1000 + i, tableA, i, null));
        }
        all.add(entry("winner"));
        var placed = TournamentStandings.place(all, 16, p -> 0);
        assertThat(placed.stream().map(TournamentStandings.Placement::position).sorted().toList())
                .isEqualTo(java.util.stream.IntStream.rangeClosed(2, 16).boxed().toList());
    }

    @Test
    @DisplayName("a disqualification is its own moment, at the time it was made")
    void disqualification() {
        TournamentRegistration dq = entry("dq");
        dq.startPlaying(1000);
        dq.disqualify("collusion", t0.plusSeconds(25));
        List<TournamentRegistration> all = List.of(out("first", 10, 100, tableA, 1, null), dq,
                out("third", 30, 100, tableA, 3, null), entry("winner"));
        var placed = TournamentStandings.place(all, 4, p -> 0);
        assertThat(places(placed)).containsEntry("first", 4).containsEntry("dq", 3).containsEntry("third", 2);
        assertThat(dq.getChipsRemoved()).isEqualTo(1000);
    }

    private static void setId(TournamentRegistration r) {
        try {
            Field f = TournamentRegistration.class.getDeclaredField("id");
            f.setAccessible(true);
            f.set(r, UUID.randomUUID());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
