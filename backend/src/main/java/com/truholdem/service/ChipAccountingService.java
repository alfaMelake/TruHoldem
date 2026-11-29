package com.truholdem.service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.truholdem.exception.ChipAccountingException;
import com.truholdem.model.Game;
import com.truholdem.model.Player;
import com.truholdem.model.Pots;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * Keeps the chips at every table honest.
 *
 * <p>A table holds {@code Σ (stack + top-up waiting) + pot} chips. Within a hand -- betting,
 * all-ins, refunds, settlement -- that number never moves: chips only change hands. It changes
 * only when chips come to the table or leave it, which the operation doing so declares: a
 * buy-in, a refill or top-up, a seat given up -- and when a hand is settled with rake, which
 * leaves for the house. Every chip-moving operation measures the table before it starts
 * ({@link #snapshot}) and proves the result afterwards ({@link #verify}); the pot is also
 * checked seat by seat ({@link Pots#accountingProblems}).
 *
 * <p>Rake is the one change an operation does not declare itself, because any operation that
 * ends a hand -- an action, a timeout, a runout, a player leaving -- may take it. The settlement
 * records what it took on the table ({@link Game#addRakeTaken}), and every check allows for
 * exactly the rake taken since its snapshot: no more, and none that was not recorded.
 *
 * <p>Anything that does not add up is <b>never repaired</b>: it raises an accounting alert -- an
 * ERROR on the {@code com.truholdem.ACCOUNTING_ALERT} log and a count on
 * {@code poker.accounting.violations} -- and throws {@link ChipAccountingException}, which rolls
 * the operation's transaction back so the table stays exactly as it was before it.
 */
@Service
public class ChipAccountingService {

    private static final Logger alerts = LoggerFactory.getLogger("com.truholdem.ACCOUNTING_ALERT");

    private final MeterRegistry registry;
    private final AtomicLong raised = new AtomicLong();

    /** No metrics: for services built by hand in tests. */
    public ChipAccountingService() {
        this.registry = null;
    }

    @Autowired
    public ChipAccountingService(ObjectProvider<MeterRegistry> registry) {
        this.registry = registry.getIfAvailable();
    }

    /** The chips at a table, and the rake taken from it so far, measured before an operation. */
    public record Snapshot(UUID tableId, long chips, long rakeTaken) {
    }

    /** Every chip at the table: stacks, top-ups waiting to join them, and the pot. */
    public static long tableChips(Game game) {
        long total = game.getCurrentPot();
        for (Player p : game.getPlayers()) {
            total += (long) p.getChips() + p.getPendingTopUp();
        }
        return total;
    }

    public Snapshot snapshot(Game game) {
        return new Snapshot(game.getId(), tableChips(game), game.getRakeTaken());
    }

    /**
     * Requires the table to hold exactly {@code change} chips more than it did at {@code before}
     * (negative when chips left it), less any rake a settlement took meanwhile, and its pot to
     * be exactly what the seats put in.
     *
     * @throws ChipAccountingException otherwise, after raising an alert
     */
    public void verify(Game game, Snapshot before, long change, String operation) {
        List<String> problems = new ArrayList<>(Pots.accountingProblems(game));
        long now = tableChips(game);
        long raked = game.getRakeTaken() - before.rakeTaken();
        long expected = before.chips() + change - raked;
        if (raked < 0) {
            problems.add("the rake taken from the table went down, by " + (-raked));
        }
        if (now != expected) {
            problems.add("the table holds " + now + " chips; it should hold " + expected
                    + " (" + before.chips() + (change >= 0 ? " + " : " - ") + Math.abs(change)
                    + (raked != 0 ? " - rake " + raked : "") + ")");
        }
        if (!problems.isEmpty()) {
            throw reject(game, operation, problems);
        }
    }

    /**
     * Requires the pot to be exactly what the seats put in (during a hand) or empty (between
     * hands), with nothing negative anywhere.
     *
     * @throws ChipAccountingException otherwise, after raising an alert
     */
    public void requireConsistent(Game game, String operation) {
        List<String> problems = Pots.accountingProblems(game);
        if (!problems.isEmpty()) {
            throw reject(game, operation, problems);
        }
    }

    /** Raises the alert for these problems, and returns the exception that refuses the operation. */
    public ChipAccountingException reject(Game game, String operation, List<String> problems) {
        UUID tableId = game == null ? null : game.getId();
        raised.incrementAndGet();
        alerts.error("ACCOUNTING ALERT at table {} (hand {}) during {}: {} -- the change was refused and rolled back",
                tableId, game == null ? "-" : game.getHandNumber(), operation, String.join("; ", problems));
        if (registry != null) {
            Counter.builder("poker.accounting.violations")
                    .description("Operations refused because the chips at a table did not add up")
                    .tag("operation", operation)
                    .register(registry)
                    .increment();
        }
        return new ChipAccountingException(tableId, operation, problems);
    }

    /** How many alerts this service has raised since it started. */
    public long alertsRaised() {
        return raised.get();
    }
}
