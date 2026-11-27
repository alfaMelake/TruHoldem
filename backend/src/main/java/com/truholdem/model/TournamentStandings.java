package com.truholdem.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.IntUnaryOperator;

/**
 * Finishing places and prizes for entries that are out, worked out from how each went out.
 *
 * <p>Places count down from the number of entries: the first entry out finishes last. Entries
 * that went out together are ranked against each other by these rules, and never by the order
 * the tournament's tables happen to be processed in:
 *
 * <ul>
 *   <li><b>The same hand at the same table:</b> the entry that started the hand with more chips
 *       finishes higher; equal stacks tie.</li>
 *   <li><b>Hands at different tables:</b> the hand that ended first puts its players out first.
 *       Hands that ended at the same instant are treated as one moment, like hand-for-hand.</li>
 *   <li><b>Hand-for-hand:</b> players out on the same hand-for-hand hand at different tables
 *       tie, and at the same table the bigger starting stack finishes higher (TDA). When one
 *       round has both -- two out at one table, one at another -- each table's players are
 *       lined up from the bottom (smallest stack first) and those level with each other across
 *       tables tie. This last alignment is a house rule: the TDA rules do not cover the mix.</li>
 *   <li><b>A disqualification</b> is its own moment, at the time it was made.</li>
 * </ul>
 *
 * <p>Tied entries share the prizes of the places they cover equally; chips that do not divide
 * go one each to the tied entries in a fixed order (entry id), so the whole amount is paid.
 *
 * <p>Pure: no database, no clock. The same entries always give the same places.
 */
public final class TournamentStandings {

    private TournamentStandings() {
    }

    /** A place and prize worked out for an entry that is out. */
    public record Placement(TournamentRegistration entry, int position, int prize) {
    }

    /**
     * Places every entry that is out, from {@code totalEntries} down.
     *
     * @param entries      every entry of the tournament (those still in are ignored)
     * @param totalEntries the number of entries the places count down from
     * @param prizeForPlace the prize for a place (0 outside the money)
     * @return a placement for every entry that is out, in the order they went out
     */
    public static List<Placement> place(Collection<TournamentRegistration> entries, int totalEntries,
                                        IntUnaryOperator prizeForPlace) {
        List<Moment> moments = moments(entries);
        List<Placement> placements = new ArrayList<>();
        int bottom = totalEntries;
        for (Moment moment : moments) {
            for (List<TournamentRegistration> tier : moment.tiers()) {
                int size = tier.size();
                int best = bottom - size + 1;
                long prizeTotal = 0;
                for (int place = best; place <= bottom; place++) {
                    prizeTotal += Math.max(0, prizeForPlace.applyAsInt(place));
                }
                List<TournamentRegistration> ordered = new ArrayList<>(tier);
                ordered.sort(Comparator.comparing(r -> String.valueOf(r.getId())));
                long share = prizeTotal / size;
                long remainder = prizeTotal % size;
                for (int i = 0; i < ordered.size(); i++) {
                    int prize = (int) (share + (i < remainder ? 1 : 0));
                    placements.add(new Placement(ordered.get(i), best, prize));
                }
                bottom -= size;
            }
        }
        return placements;
    }

    // ------------------------------------------------------------------ moments --

    /** Entries that went out at one moment, ranked into tiers from the lowest place up. */
    private record Moment(Instant at, Map<Object, List<TournamentRegistration>> byTable) {

        List<List<TournamentRegistration>> tiers() {
            // Each table's players, smallest starting stack first, grouped by equal stacks.
            List<List<List<TournamentRegistration>>> perTable = new ArrayList<>();
            for (List<TournamentRegistration> players : byTable.values()) {
                TreeMap<Integer, List<TournamentRegistration>> byStack = new TreeMap<>();
                for (TournamentRegistration r : players) {
                    byStack.computeIfAbsent(stackOf(r), k -> new ArrayList<>()).add(r);
                }
                perTable.add(new ArrayList<>(byStack.values()));
            }
            // Aligned from the bottom: everyone at the same level across tables ties.
            int depth = perTable.stream().mapToInt(List::size).max().orElse(0);
            List<List<TournamentRegistration>> tiers = new ArrayList<>();
            for (int level = 0; level < depth; level++) {
                List<TournamentRegistration> tier = new ArrayList<>();
                for (List<List<TournamentRegistration>> table : perTable) {
                    if (level < table.size()) {
                        tier.addAll(table.get(level));
                    }
                }
                tiers.add(tier);
            }
            return tiers;
        }
    }

    private static int stackOf(TournamentRegistration r) {
        return r.getBustStack() == null ? 0 : r.getBustStack();
    }

    private static Instant timeOf(TournamentRegistration r) {
        if (r.getBustedAt() != null) {
            return r.getBustedAt();
        }
        return r.getEliminatedAt() != null ? r.getEliminatedAt() : Instant.EPOCH;
    }

    /** The key of the hand (or hand-for-hand round) an entry went out on. */
    private static Object handKey(TournamentRegistration r) {
        if (r.getBustRound() != null) {
            return "round:" + r.getBustRound();
        }
        if (r.getBustTableId() != null && r.getBustHandNumber() != null) {
            return "hand:" + r.getBustTableId() + ":" + r.getBustHandNumber();
        }
        return "alone:" + r.getId() + ":" + r.getPlayerId() + ":" + r.getEntryNumber();
    }

    /** Which table an entry went out at, for ranking within a moment. */
    private static Object tableKey(TournamentRegistration r) {
        UUID table = r.getBustTableId();
        return table != null ? table : "alone:" + r.getId() + ":" + r.getPlayerId() + ":" + r.getEntryNumber();
    }

    /**
     * Groups the entries that are out into moments, earliest first: one per hand (or
     * hand-for-hand round), with hands that ended at the same instant merged.
     */
    private static List<Moment> moments(Collection<TournamentRegistration> entries) {
        Map<Object, List<TournamentRegistration>> byHand = new LinkedHashMap<>();
        for (TournamentRegistration r : entries) {
            if (r.isOut()) {
                byHand.computeIfAbsent(handKey(r), k -> new ArrayList<>()).add(r);
            }
        }
        // A hand's moment is when its first player went out (all of a hand's players share it).
        TreeMap<Instant, List<TournamentRegistration>> byTime = new TreeMap<>();
        for (List<TournamentRegistration> hand : byHand.values()) {
            Instant at = hand.stream().map(TournamentStandings::timeOf).min(Comparator.naturalOrder())
                    .orElse(Instant.EPOCH);
            byTime.computeIfAbsent(at, k -> new ArrayList<>()).addAll(hand);
        }
        List<Moment> moments = new ArrayList<>();
        for (Map.Entry<Instant, List<TournamentRegistration>> e : byTime.entrySet()) {
            Map<Object, List<TournamentRegistration>> byTable = new LinkedHashMap<>();
            for (TournamentRegistration r : e.getValue()) {
                byTable.computeIfAbsent(tableKey(r), k -> new ArrayList<>()).add(r);
            }
            moments.add(new Moment(e.getKey(), byTable));
        }
        return moments;
    }
}
