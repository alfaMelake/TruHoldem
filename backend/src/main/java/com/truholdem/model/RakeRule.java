package com.truholdem.model;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/**
 * How much the house takes from a real-money cash hand: one version of a rule.
 *
 * <p>Rules are never edited. A change writes a new version and closes the old one
 * ({@link #getSupersededAt()}), so every version that was ever in force is kept, with who made it
 * and why. Each hand keeps the id of the version in force when it was dealt, and is raked by that
 * version however the rule changes before the hand ends.
 *
 * <p>There is one current rule per game type for every table ({@link Scope#GLOBAL}), and a table
 * may have its own ({@link Scope#TABLE}), which then replaces the global one for that table.
 *
 * <ul>
 *   <li>{@link #getPercentBp() percentBp}: the share of the pots played for, in basis points
 *       (700 is 7%).</li>
 *   <li>{@link #getCapChips() capChips}: the most taken from one hand, in chips (birr).</li>
 *   <li>{@link #getMinPotChips() minPotChips}: pots played for below this are not raked.</li>
 *   <li>{@link #isNoFlopNoDrop() noFlopNoDrop}: a hand that ends before the flop is not raked.</li>
 *   <li>{@link #isEnabled() enabled}: off, nothing is taken. A rule can only be switched on with
 *       a cap set (decision B-2).</li>
 * </ul>
 */
@Entity
@Table(name = "rake_rules", indexes = {
    @Index(name = "idx_rake_rules_current", columnList = "scope, game_type, table_id, superseded_at")
})
public class RakeRule {

    public enum Scope { GLOBAL, TABLE }

    /** The largest share a rule may take: a guard against a mistyped percentage, not a business rule. */
    public static final int MAX_PERCENT_BP = 2000;

    @Id
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(name = "scope", nullable = false, length = 8)
    private Scope scope;

    @Enumerated(EnumType.STRING)
    @Column(name = "game_type", nullable = false, length = 16)
    private GameType gameType;

    @Column(name = "table_id")
    private UUID tableId;

    @Column(name = "percent_bp", nullable = false)
    private int percentBp;

    @Column(name = "cap_chips")
    private Integer capChips;

    @Column(name = "min_pot_chips", nullable = false)
    private int minPotChips;

    @Column(name = "no_flop_no_drop", nullable = false)
    private boolean noFlopNoDrop;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "effective_from", nullable = false)
    private Instant effectiveFrom;

    @Column(name = "superseded_at")
    private Instant supersededAt;

    @Column(name = "created_by_id")
    private UUID createdById;

    @Column(name = "created_by_name", length = 100)
    private String createdByName;

    @Column(name = "reason", length = 500)
    private String reason;

    /** Two administrators replacing the same version at once: the second is refused, not doubled. */
    @jakarta.persistence.Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected RakeRule() {
    }

    public RakeRule(Scope scope, GameType gameType, UUID tableId, int percentBp, Integer capChips, int minPotChips,
                    boolean noFlopNoDrop, boolean enabled, UUID createdById, String createdByName, String reason) {
        if (scope == Scope.TABLE && tableId == null) {
            throw new IllegalArgumentException("A table's rule needs the table");
        }
        if (percentBp < 0 || percentBp > MAX_PERCENT_BP) {
            throw new IllegalArgumentException("The rake is between 0% and " + (MAX_PERCENT_BP / 100) + "%");
        }
        if (capChips != null && capChips <= 0) {
            throw new IllegalArgumentException("The cap is at least one chip, or none");
        }
        if (minPotChips < 0) {
            throw new IllegalArgumentException("The smallest raked pot cannot be negative");
        }
        if (enabled && capChips == null) {
            throw new IllegalArgumentException("Set the cap per hand before switching the rake on");
        }
        if (enabled && percentBp == 0) {
            throw new IllegalArgumentException("A rake that is switched on takes more than 0%");
        }
        this.id = UUID.randomUUID();
        this.scope = scope;
        this.gameType = gameType;
        this.tableId = scope == Scope.TABLE ? tableId : null;
        this.percentBp = percentBp;
        this.capChips = capChips;
        this.minPotChips = minPotChips;
        this.noFlopNoDrop = noFlopNoDrop;
        this.enabled = enabled;
        this.effectiveFrom = Instant.now();
        this.createdById = createdById;
        this.createdByName = createdByName;
        this.reason = reason == null ? null : reason.length() > 500 ? reason.substring(0, 500) : reason;
    }

    /** Closes this version: the next one takes over for hands dealt from now. */
    public void supersede() {
        if (supersededAt == null) {
            supersededAt = Instant.now();
        }
    }

    /**
     * The rake this rule takes from a hand, in whole chips, rounded down (the house never rounds
     * up): nothing if it is off, if the hand ended before the flop under no-flop-no-drop, or if
     * the pots played for come to less than the minimum; otherwise the percentage of them, at
     * most the cap.
     *
     * @param potsPlayedFor every chip in the pots played for -- uncalled and unwinnable chips have
     *                      already gone back and are never raked
     * @param flopDealt     whether the flop was dealt in this hand
     */
    public int rakeFor(long potsPlayedFor, boolean flopDealt) {
        if (!enabled || potsPlayedFor <= 0) {
            return 0;
        }
        if (noFlopNoDrop && !flopDealt) {
            return 0;
        }
        if (potsPlayedFor < minPotChips) {
            return 0;
        }
        long rake = Math.multiplyExact(potsPlayedFor, (long) percentBp) / 10_000L;
        if (capChips != null) {
            rake = Math.min(rake, capChips);
        }
        return (int) Math.min(rake, potsPlayedFor);
    }

    public UUID getId() { return id; }
    public Scope getScope() { return scope; }
    public GameType getGameType() { return gameType; }
    public UUID getTableId() { return tableId; }
    public int getPercentBp() { return percentBp; }
    public Integer getCapChips() { return capChips; }
    public int getMinPotChips() { return minPotChips; }
    public boolean isNoFlopNoDrop() { return noFlopNoDrop; }
    public boolean isEnabled() { return enabled; }
    public Instant getEffectiveFrom() { return effectiveFrom; }
    public Instant getSupersededAt() { return supersededAt; }
    public UUID getCreatedById() { return createdById; }
    public String getCreatedByName() { return createdByName; }
    public String getReason() { return reason; }
}
