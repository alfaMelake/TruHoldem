package com.truholdem.model;

import java.util.ArrayList;
import java.util.List;

/**
 * How a prize pool is split, by the number of entrants.
 *
 * <p>Follows the shape online rooms use: winner-take-all for the smallest fields, two or
 * three places for a single-table Sit &amp; Go, and about the top 15% of a larger field,
 * with each place paying noticeably more than the one below it. Percentages are whole
 * numbers and always add up to exactly 100, so the whole pool is paid out.
 */
public final class PayoutCalculator {

    /** Share of a large field that finishes in the money. */
    private static final double PAID_FRACTION = 0.15;

    private PayoutCalculator() {
    }

    public static List<Integer> percentagesFor(int entrants) {
        if (entrants <= 3) {
            return List.of(100);
        }
        if (entrants <= 6) {
            return List.of(65, 35);
        }
        if (entrants <= 10) {
            return List.of(50, 30, 20);
        }
        if (entrants <= 18) {
            return List.of(40, 25, 17, 11, 7);
        }
        if (entrants <= 27) {
            return List.of(32, 20, 14, 10, 8, 6, 5, 5);
        }
        if (entrants <= 40) {
            return List.of(28, 18, 13, 10, 8, 7, 5, 4, 4, 3);
        }
        return harmonic((int) Math.round(entrants * PAID_FRACTION));
    }

    /**
     * Pays {@code places} places in proportion to 1, 1/2, 1/3, ... -- a steep but smooth
     * curve -- with every place getting at least 1% and rounding settled on first place.
     */
    static List<Integer> harmonic(int places) {
        // Beyond 40 places a whole-percent split would leave the bottom of the ladder at
        // zero; cap the ladder where every place still gets something.
        int paid = Math.max(1, Math.min(places, 40));
        double total = 0;
        for (int i = 1; i <= paid; i++) {
            total += 1.0 / i;
        }

        List<Integer> shares = new ArrayList<>();
        int sum = 0;
        for (int i = 1; i <= paid; i++) {
            int share = Math.max(1, (int) Math.floor(100.0 / i / total));
            shares.add(share);
            sum += share;
        }
        shares.set(0, shares.get(0) + (100 - sum));
        return List.copyOf(shares);
    }
}
