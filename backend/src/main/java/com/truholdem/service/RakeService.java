package com.truholdem.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.truholdem.model.Game;
import com.truholdem.model.GameType;
import com.truholdem.model.HandSettlement;
import com.truholdem.model.LedgerAccountType;
import com.truholdem.model.LedgerTransactionKind;
import com.truholdem.model.Money;
import com.truholdem.model.Pots;
import com.truholdem.model.RakeAttribution;
import com.truholdem.model.RakePolicy;
import com.truholdem.model.RakeRule;
import com.truholdem.repository.RakeAttributionRepository;
import com.truholdem.repository.RakeRuleRepository;

/**
 * The house's share of real-money cash hands: which rule is in force, how much a hand pays, and
 * where it goes.
 *
 * <ul>
 *   <li><b>Rules</b> are versioned ({@link RakeRule}): a global rule per game type, and optionally
 *       a table's own. The global No-Limit Hold'em rule is made at start-up if there is none:
 *       7%, no cap, <b>switched off</b> -- it can only be switched on once an administrator has set
 *       the cap (decision B-2).</li>
 *   <li><b>Snapshot.</b> As each hand is dealt the table keeps the id of the rule in force
 *       ({@link #ruleIdInForce}); the hand is raked by that version even if the rule changes before
 *       it ends. Free-chip tables and tournament tables take no rake.</li>
 *   <li><b>Once.</b> The table's settlement asks {@link #rakeFor} exactly once per hand, on the
 *       pots played for, and takes the rake from them before any pot is divided between runs. It
 *       then {@link #collect}s it: one ledger transaction from the table's escrow to the house's
 *       rake account, keyed by table and hand so it can never be posted twice, in the same
 *       database transaction as the settlement.</li>
 * </ul>
 */
@Service
public class RakeService implements RakePolicy {

    private static final Logger log = LoggerFactory.getLogger(RakeService.class);

    private final RakeRuleRepository rules;
    private final RakeAttributionRepository attributions;
    private final LedgerService ledger;
    private final AdminAuditService audit;
    private final TransactionTemplate ownTransaction;

    public RakeService(RakeRuleRepository rules, RakeAttributionRepository attributions, LedgerService ledger,
                       AdminAuditService audit, PlatformTransactionManager transactionManager) {
        this.rules = rules;
        this.attributions = attributions;
        this.ledger = ledger;
        this.audit = audit;
        this.ownTransaction = new TransactionTemplate(transactionManager);
    }

    /** Makes the global rule for each game type that has none: 7%, no cap, off. */
    @EventListener(ApplicationReadyEvent.class)
    public void seedDefaultRules() {
        ownTransaction.executeWithoutResult(status -> {
            for (GameType type : GameType.values()) {
                if (rules.findFirstByScopeAndGameTypeAndSupersededAtIsNullOrderByEffectiveFromDesc(
                        RakeRule.Scope.GLOBAL, type).isEmpty()) {
                    rules.save(new RakeRule(RakeRule.Scope.GLOBAL, type, null, 700, null, 0, false, false, null,
                            "system", "Initial rule: 7%, off until an administrator sets the cap and the rules "
                                    + "and switches it on"));
                    log.info("Made the initial {} rake rule: 7%, no cap, switched off", type);
                }
            }
        });
    }

    // ---------------------------------------------------------------------- in force --

    /** The rule a hand dealt now at this table would be raked by; null for a table that takes none. */
    @Transactional(propagation = Propagation.SUPPORTS, readOnly = true)
    public RakeRule ruleInForce(Game table) {
        if (table == null || !table.isRealMoney()) {
            return null;
        }
        return rules.findFirstByScopeAndTableIdAndSupersededAtIsNullOrderByEffectiveFromDesc(RakeRule.Scope.TABLE, table.getId())
                .or(() -> rules.findFirstByScopeAndGameTypeAndSupersededAtIsNullOrderByEffectiveFromDesc(
                        RakeRule.Scope.GLOBAL, table.getGameType()))
                .orElse(null);
    }

    @Transactional(propagation = Propagation.SUPPORTS, readOnly = true)
    public UUID ruleIdInForce(Game table) {
        RakeRule rule = ruleInForce(table);
        return rule == null ? null : rule.getId();
    }

    /**
     * The rake for this hand, in whole chips: by the rule the hand was dealt under, on the pots
     * played for (uncalled and unwinnable chips have already gone back). Nothing at a free-chip
     * table, or a hand dealt with no rule.
     */
    @Override
    @Transactional(propagation = Propagation.SUPPORTS, readOnly = true)
    public int rakeFor(Game game, List<Pots.Pot> pots) {
        if (!game.isRealMoney() || game.getRakeRuleId() == null) {
            return 0;
        }
        RakeRule rule = rules.findById(game.getRakeRuleId()).orElse(null);
        if (rule == null) {
            return 0;
        }
        return rule.rakeFor(eligible(pots), !game.getCommunityCards().isEmpty());
    }

    private static long eligible(List<Pots.Pot> pots) {
        return pots.stream().mapToLong(Pots.Pot::amount).sum();
    }

    /** Writes on the settlement record which rule raked the hand, and from how much. */
    @Transactional(propagation = Propagation.SUPPORTS, readOnly = true)
    public void describe(HandSettlement record, Game game, List<Pots.Pot> pots) {
        if (!game.isRealMoney() || game.getRakeRuleId() == null) {
            return;
        }
        RakeRule rule = rules.findById(game.getRakeRuleId()).orElse(null);
        record.rakedBy(game.getRakeRuleId(), rule == null ? null : rule.getPercentBp(),
                rule == null ? null : rule.getCapChips(), (int) eligible(pots));
    }

    /**
     * Takes a settled hand's rake to the house: from the table's escrow to the house's rake
     * account, once per table and hand, in the settlement's own transaction. Shares it among the
     * players for reports, in proportion to what each put into the pots played for.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void collect(Game game, HandSettlement record, int rake) {
        if (rake <= 0 || !game.isRealMoney()) {
            return;
        }
        ledger.post(ledger.posting(LedgerTransactionKind.RAKE, "rake:" + game.getId() + ":" + game.getHandNumber())
                .move(ledger.tableEscrow(game.getId()), ledger.platform(LedgerAccountType.HOUSE_RAKE), Money.ofChips(rake))
                .table(game.getId())
                .hand(game.getHandNumber())
                .settlement(record.getId())
                .gameType(game.getGameType().name())
                .memo("Rake, hand " + game.getHandNumber() + " at " + game.getName()));
        attribute(game, record, rake);
    }

    /** Shares the rake by what each seat put into the pots played for, largest remainders first. */
    private void attribute(Game game, HandSettlement record, int rake) {
        List<HandSettlement.Seat> seats = record.getSeats();
        long[] put = new long[seats.size()];
        long total = 0;
        for (int i = 0; i < seats.size(); i++) {
            HandSettlement.Seat s = seats.get(i);
            put[i] = Math.max(0, (long) s.getLiveContribution() + s.getDeadContribution() - s.getRefunded());
            total += put[i];
        }
        if (total <= 0) {
            return;
        }
        long[] share = new long[seats.size()];
        long[] remainder = new long[seats.size()];
        long given = 0;
        for (int i = 0; i < seats.size(); i++) {
            share[i] = put[i] * rake / total;
            remainder[i] = put[i] * rake % total;
            given += share[i];
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < seats.size(); i++) {
            order.add(i);
        }
        order.sort((a, b) -> Long.compare(remainder[b], remainder[a]));
        for (int k = 0; given < rake && k < order.size(); k++) {
            share[order.get(k)]++;
            given++;
        }
        java.time.LocalDate day = ledger.today();
        for (int i = 0; i < seats.size(); i++) {
            if (share[i] > 0) {
                HandSettlement.Seat s = seats.get(i);
                attributions.save(new RakeAttribution(record.getId(), game.getId(), game.getHandNumber(), s.getPlayerId(),
                        s.getUserId(), game.getGameType(), (int) share[i], day));
            }
        }
    }

    // --------------------------------------------------------------- administrators --

    /** A rule as an administrator writes it. */
    public record RuleChange(int percentBp, Integer capChips, int minPotChips, boolean noFlopNoDrop, boolean enabled,
                             String reason) {
    }

    @Transactional(readOnly = true)
    public RakeRule globalRule(GameType type) {
        return rules.findFirstByScopeAndGameTypeAndSupersededAtIsNullOrderByEffectiveFromDesc(RakeRule.Scope.GLOBAL, type)
                .orElse(null);
    }

    @Transactional(readOnly = true)
    public List<RakeRule> tableRules() {
        return rules.findByScopeAndSupersededAtIsNull(RakeRule.Scope.TABLE);
    }

    @Transactional(readOnly = true)
    public RakeRule tableRule(UUID tableId) {
        return rules.findFirstByScopeAndTableIdAndSupersededAtIsNullOrderByEffectiveFromDesc(RakeRule.Scope.TABLE, tableId)
                .orElse(null);
    }

    @Transactional(readOnly = true)
    public List<RakeRule> history(int limit) {
        return rules.findAllByOrderByEffectiveFromDesc(PageRequest.of(0, Math.max(1, Math.min(limit, 500))));
    }

    /**
     * A new version of a game type's global rule, for hands dealt from now; hands already dealt keep
     * the version they were dealt under.
     */
    @Transactional
    public RakeRule changeGlobal(GameType type, RuleChange change, AdminActor admin) {
        requireReason(change);
        RakeRule before = globalRule(type);
        RakeRule next = new RakeRule(RakeRule.Scope.GLOBAL, type, null, change.percentBp(), change.capChips(),
                change.minPotChips(), change.noFlopNoDrop(), change.enabled(), admin.userId(), admin.username(),
                change.reason().trim());
        if (before != null) {
            before.supersede();
            rules.saveAndFlush(before);
        }
        rules.save(next);
        audit.record(admin, "RAKE_RULE_CHANGED", "RAKE_RULE", next.getId(), change.reason().trim(),
                details(type.name(), null, before, next));
        return next;
    }

    /** A table's own rule, replacing the global one there for hands dealt from now. */
    @Transactional
    public RakeRule changeForTable(UUID tableId, GameType type, RuleChange change, AdminActor admin) {
        requireReason(change);
        RakeRule before = tableRule(tableId);
        RakeRule next = new RakeRule(RakeRule.Scope.TABLE, type, tableId, change.percentBp(), change.capChips(),
                change.minPotChips(), change.noFlopNoDrop(), change.enabled(), admin.userId(), admin.username(),
                change.reason().trim());
        if (before != null) {
            before.supersede();
            rules.saveAndFlush(before);
        }
        rules.save(next);
        audit.record(admin, "TABLE_RAKE_RULE_CHANGED", "TABLE", tableId, change.reason().trim(),
                details(type.name(), tableId, before, next));
        return next;
    }

    /** Ends a table's own rule: from the next hand the global rule applies there again. */
    @Transactional
    public void clearForTable(UUID tableId, String reason, AdminActor admin) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Give a reason: it is recorded in the audit log");
        }
        RakeRule before = tableRule(tableId);
        if (before == null) {
            throw new NoSuchElementException("This table has no rule of its own");
        }
        before.supersede();
        rules.save(before);
        audit.record(admin, "TABLE_RAKE_RULE_REMOVED", "TABLE", tableId, reason.trim(),
                details(before.getGameType().name(), tableId, before, null));
    }

    private static void requireReason(RuleChange change) {
        if (change.reason() == null || change.reason().isBlank()) {
            throw new IllegalArgumentException("Give a reason: it is recorded in the audit log");
        }
    }

    private static Map<String, Object> details(String type, UUID tableId, RakeRule before, RakeRule after) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("gameType", type);
        if (tableId != null) {
            details.put("table", tableId);
        }
        details.put("before", describe(before));
        details.put("after", describe(after));
        return details;
    }

    private static Map<String, Object> describe(RakeRule rule) {
        if (rule == null) {
            return null;
        }
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("id", rule.getId());
        d.put("percentBp", rule.getPercentBp());
        d.put("capChips", rule.getCapChips());
        d.put("minPotChips", rule.getMinPotChips());
        d.put("noFlopNoDrop", rule.isNoFlopNoDrop());
        d.put("enabled", rule.isEnabled());
        return d;
    }
}
