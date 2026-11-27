package com.truholdem.model;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * A tournament's blind levels and how long each lasts.
 *
 * <p>Antes are big-blind antes: at a level with an ante, the big blind pays one ante for the
 * whole table, equal to the big blind, after posting the blind itself. Every level's ante is
 * therefore either 0 or the level's big blind.
 *
 * <p>A tournament can outlast its structure. Past the last level the blinds keep rising: each
 * further level is the last one's growth (its big blind over the one before, between 1.25x and
 * 2x) applied again, rounded to a chip-friendly number, with the ante kept on. Levels never
 * stop going up.
 */
@Embeddable
public class BlindStructure {

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(
        name = "tournament_blind_levels",
        joinColumns = @JoinColumn(name = "tournament_id")
    )
    @OrderColumn(name = "level_order")
    private List<BlindLevel> levels = new ArrayList<>();

    @Column(name = "level_duration_minutes")
    private int levelDurationMinutes;

    /** Round numbers a big blind can take, per power of ten. */
    private static final double[] NICE = { 1, 1.2, 1.5, 2, 2.5, 3, 4, 5, 6, 8, 10 };

    protected BlindStructure() {}

    private BlindStructure(List<BlindLevel> levels, int levelDurationMinutes) {
        if (levels == null || levels.isEmpty()) {
            throw new IllegalArgumentException("Blind structure must have at least one level");
        }
        if (levelDurationMinutes < 1) {
            throw new IllegalArgumentException("Level duration must be at least 1 minute");
        }
        validate(levels);
        this.levels = new ArrayList<>(levels);
        this.levelDurationMinutes = levelDurationMinutes;
    }

    /** Levels numbered 1, 2, 3... in order; blinds never going down; antes 0 or the big blind. */
    private static void validate(List<BlindLevel> levels) {
        int previousBig = 0;
        for (int i = 0; i < levels.size(); i++) {
            BlindLevel level = levels.get(i);
            if (level.getLevel() != i + 1) {
                throw new IllegalArgumentException("Blind levels must be numbered 1, 2, 3... in order");
            }
            if (level.getBigBlind() < previousBig) {
                throw new IllegalArgumentException("Level " + level.getLevel() + ": the big blind cannot go down");
            }
            if (level.getAnte() != 0 && level.getAnte() != level.getBigBlind()) {
                throw new IllegalArgumentException("Level " + level.getLevel()
                        + ": the ante is a big-blind ante, so it is either 0 or the big blind");
            }
            previousBig = level.getBigBlind();
        }
    }

    public static BlindStructure turbo() {
        return new BlindStructure(List.of(
            BlindLevel.of(1, 10, 20),
            BlindLevel.of(2, 15, 30),
            BlindLevel.of(3, 25, 50),
            BlindLevel.of(4, 50, 100),
            BlindLevel.of(5, 75, 150),
            BlindLevel.of(6, 100, 200),
            BlindLevel.withBigBlindAnte(7, 150, 300),
            BlindLevel.withBigBlindAnte(8, 200, 400),
            BlindLevel.withBigBlindAnte(9, 300, 600),
            BlindLevel.withBigBlindAnte(10, 500, 1000),
            BlindLevel.withBigBlindAnte(11, 750, 1500),
            BlindLevel.withBigBlindAnte(12, 1000, 2000)
        ), 5);
    }

    public static BlindStructure standard() {
        return new BlindStructure(List.of(
            BlindLevel.of(1, 10, 20),
            BlindLevel.of(2, 15, 30),
            BlindLevel.of(3, 20, 40),
            BlindLevel.of(4, 25, 50),
            BlindLevel.of(5, 50, 100),
            BlindLevel.of(6, 75, 150),
            BlindLevel.of(7, 100, 200),
            BlindLevel.withBigBlindAnte(8, 150, 300),
            BlindLevel.withBigBlindAnte(9, 200, 400),
            BlindLevel.withBigBlindAnte(10, 300, 600),
            BlindLevel.withBigBlindAnte(11, 400, 800),
            BlindLevel.withBigBlindAnte(12, 500, 1000),
            BlindLevel.withBigBlindAnte(13, 750, 1500),
            BlindLevel.withBigBlindAnte(14, 1000, 2000),
            BlindLevel.withBigBlindAnte(15, 1500, 3000)
        ), 15);
    }

    public static BlindStructure deep() {
        return new BlindStructure(List.of(
            BlindLevel.of(1, 10, 20),
            BlindLevel.of(2, 10, 25),
            BlindLevel.of(3, 15, 30),
            BlindLevel.of(4, 20, 40),
            BlindLevel.of(5, 25, 50),
            BlindLevel.withBigBlindAnte(6, 50, 100),
            BlindLevel.withBigBlindAnte(7, 75, 150),
            BlindLevel.withBigBlindAnte(8, 100, 200),
            BlindLevel.withBigBlindAnte(9, 125, 250),
            BlindLevel.withBigBlindAnte(10, 150, 300),
            BlindLevel.withBigBlindAnte(11, 200, 400),
            BlindLevel.withBigBlindAnte(12, 250, 500),
            BlindLevel.withBigBlindAnte(13, 300, 600),
            BlindLevel.withBigBlindAnte(14, 400, 800),
            BlindLevel.withBigBlindAnte(15, 500, 1000),
            BlindLevel.withBigBlindAnte(16, 600, 1200),
            BlindLevel.withBigBlindAnte(17, 800, 1600),
            BlindLevel.withBigBlindAnte(18, 1000, 2000)
        ), 20);
    }

    public static BlindStructure custom(List<BlindLevel> levels, int levelDurationMinutes) {
        return new BlindStructure(levels, levelDurationMinutes);
    }

    /** The same levels, each lasting the given number of minutes. */
    public BlindStructure withLevelDuration(int minutes) {
        return new BlindStructure(levels, minutes);
    }

    /**
     * The level with this number: a defined one, or past the end of the structure an
     * extrapolated one (see the class comment).
     */
    public BlindLevel getLevelAt(int levelNumber) {
        if (levelNumber < 1) {
            throw new IllegalArgumentException("Level number must be positive");
        }
        if (levelNumber <= levels.size()) {
            return levels.get(levelNumber - 1);
        }
        BlindLevel last = levels.get(levels.size() - 1);
        double growth = growth();
        int bigBlind = last.getBigBlind();
        for (int n = levels.size() + 1; n <= levelNumber; n++) {
            bigBlind = nextNice(bigBlind, growth);
        }
        int smallBlind = Math.max(1, bigBlind / 2);
        boolean ante = levels.stream().anyMatch(BlindLevel::hasAnte);
        return new BlindLevel(levelNumber, smallBlind, bigBlind, ante ? bigBlind : 0);
    }

    /** How fast the structure's last levels grow, kept between 1.25x and 2x. */
    private double growth() {
        if (levels.size() < 2) {
            return 1.5;
        }
        double last = levels.get(levels.size() - 1).getBigBlind();
        double before = levels.get(levels.size() - 2).getBigBlind();
        double ratio = before > 0 ? last / before : 1.5;
        return Math.max(1.25, Math.min(2.0, ratio));
    }

    /** The smallest round number at least {@code value × growth}, and always above {@code value}. */
    static int nextNice(int value, double growth) {
        double target = Math.max(value + 1, value * growth);
        double unit = Math.pow(10, Math.floor(Math.log10(target)));
        for (double m : NICE) {
            long candidate = Math.round(m * unit);
            if (candidate >= target - 1e-9) {
                return (int) Math.min(Integer.MAX_VALUE, candidate);
            }
        }
        return (int) Math.min(Integer.MAX_VALUE, Math.round(10 * unit));
    }

    public List<BlindLevel> getLevels() {
        return Collections.unmodifiableList(levels);
    }

    public int getLevelDurationMinutes() {
        return levelDurationMinutes;
    }

    public int getTotalLevels() {
        return levels.size();
    }

    public boolean hasMoreLevels(int currentLevel) {
        return currentLevel < levels.size();
    }

    public int getAnteStartLevel() {
        for (BlindLevel level : levels) {
            if (level.hasAnte()) {
                return level.getLevel();
            }
        }
        return -1;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        BlindStructure that = (BlindStructure) o;
        return levelDurationMinutes == that.levelDurationMinutes &&
               Objects.equals(levels, that.levels);
    }

    @Override
    public int hashCode() {
        return Objects.hash(levels, levelDurationMinutes);
    }

    @Override
    public String toString() {
        return String.format("BlindStructure{levels=%d, duration=%d min}",
                             levels.size(), levelDurationMinutes);
    }
}
