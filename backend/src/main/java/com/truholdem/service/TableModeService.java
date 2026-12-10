package com.truholdem.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.truholdem.model.Game;
import com.truholdem.model.SettingKey;
import com.truholdem.model.TableMoneyMode;
import com.truholdem.repository.GameRepository;

/**
 * Keeps every cash table in the money mode the platform's real-money setting asks for (decision
 * B-4): an empty table changes at once; one with players on it stops taking new players and
 * changes as soon as its last player has gone ({@link PokerGameService#applyMoneyMode}). Run when
 * the setting changes, and every little while after, for tables that have emptied since.
 */
@Service
public class TableModeService {

    private static final Logger log = LoggerFactory.getLogger(TableModeService.class);

    private final PokerGameService games;
    private final GameRepository tables;
    private final TableMoneyService money;
    private final boolean scheduled;
    private final TransactionTemplate ownTransaction;

    public TableModeService(PokerGameService games, GameRepository tables, TableMoneyService money,
                            PlatformTransactionManager transactionManager,
                            @Value("${app.cash.mode-check.enabled:true}") boolean scheduled) {
        this.games = games;
        this.tables = tables;
        this.money = money;
        this.scheduled = scheduled;
        // Each table in a transaction of its own: called after the setting's transaction has
        // committed, work joining that one would never be written.
        this.ownTransaction = new TransactionTemplate(transactionManager);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void settingChanged(PlatformSettingsService.SettingChanged changed) {
        if (changed.key() == SettingKey.CASH_REAL_MONEY) {
            log.info("Real money switched {} at the platform: bringing the cash tables into line",
                    Boolean.parseBoolean(changed.after()) ? "on" : "off");
            applyToAllTables();
        }
    }

    @Scheduled(fixedDelayString = "${app.cash.mode-check.interval-ms:15000}",
            initialDelayString = "${app.cash.mode-check.initial-delay-ms:20000}")
    public void scheduledCheck() {
        if (scheduled) {
            applyToAllTables();
        }
    }

    /**
     * Brings every cash table towards the mode the setting asks for.
     *
     * @return how many tables were changed or marked to change
     */
    public int applyToAllTables() {
        TableMoneyMode desired = money.desiredMode();
        int touched = 0;
        for (Game table : tables.findCashTables()) {
            boolean inLine = table.getMoneyMode() == desired && table.getPendingMoneyMode() == null;
            boolean waiting = table.getPendingMoneyMode() == desired && !table.getPlayers().isEmpty();
            if (inLine || waiting) {
                continue;
            }
            try {
                ownTransaction.executeWithoutResult(status -> games.applyMoneyMode(table.getId(), desired));
                touched++;
            } catch (ObjectOptimisticLockingFailureException e) {
                // The table changed at the same moment: the next check picks it up.
                log.debug("Table {} changed while its money mode was being set; trying again later", table.getId());
            } catch (RuntimeException e) {
                log.warn("Could not set the money mode of table {}: {}", table.getId(), e.getMessage());
            }
        }
        return touched;
    }
}
