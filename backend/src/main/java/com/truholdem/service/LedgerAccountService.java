package com.truholdem.service;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.truholdem.model.LedgerAccount;
import com.truholdem.model.LedgerAccountType;
import com.truholdem.repository.LedgerAccountRepository;

/**
 * Opens ledger accounts: each one exactly once, however many requests need it at the same moment.
 *
 * <p>An account is opened in a transaction of its own and committed straight away. Opening it inside
 * the money movement that first needs it would be worse twice over: two such movements racing would
 * both try to create it and one would fail on the unique key, and on PostgreSQL a failed statement
 * spoils the whole transaction it is in. Here the loser of that race simply finds the winner's
 * account.
 *
 * <p>The platform's own accounts are opened when the server starts.
 */
@Service
public class LedgerAccountService {

    private static final Logger log = LoggerFactory.getLogger(LedgerAccountService.class);

    private final LedgerAccountRepository accounts;
    private final TransactionTemplate ownTransaction;

    public LedgerAccountService(LedgerAccountRepository accounts, PlatformTransactionManager transactionManager) {
        this.accounts = accounts;
        this.ownTransaction = new TransactionTemplate(transactionManager);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** The account of this type for this user or table, opened first if it did not exist. */
    public LedgerAccount findOrOpen(LedgerAccountType type, UUID userId, UUID tableId) {
        String key = LedgerAccount.keyOf(type, userId, tableId);
        return accounts.findByAccountKey(key).orElseGet(() -> {
            open(type, userId, tableId);
            return accounts.findByAccountKey(key)
                    .orElseThrow(() -> new IllegalStateException("Ledger account " + key + " could not be opened"));
        });
    }

    /** Opens the account in its own transaction, unless it exists; a lost race is not an error. */
    private void open(LedgerAccountType type, UUID userId, UUID tableId) {
        String key = LedgerAccount.keyOf(type, userId, tableId);
        try {
            ownTransaction.executeWithoutResult(status -> {
                if (accounts.findByAccountKey(key).isEmpty()) {
                    accounts.saveAndFlush(LedgerAccount.open(type, userId, tableId));
                    log.info("Opened ledger account {}", key);
                }
            });
        } catch (DataIntegrityViolationException e) {
            log.debug("Ledger account {} was opened by another request at the same moment", key);
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void openPlatformAccounts() {
        for (LedgerAccountType type : LedgerAccountType.values()) {
            if (type.isPlatform()) {
                findOrOpen(type, null, null);
            }
        }
    }
}
