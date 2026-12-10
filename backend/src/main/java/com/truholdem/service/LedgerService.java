package com.truholdem.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.truholdem.exception.InsufficientFundsException;
import com.truholdem.model.LedgerAccount;
import com.truholdem.model.LedgerAccountType;
import com.truholdem.model.LedgerEntry;
import com.truholdem.model.LedgerTransaction;
import com.truholdem.model.LedgerTransactionKind;
import com.truholdem.model.Money;
import com.truholdem.repository.LedgerEntryRepository;
import com.truholdem.repository.LedgerTransactionRepository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

/**
 * The only way money moves: by posting a balanced transaction to the ledger.
 *
 * <p>Rules every posting obeys, checked here before anything is written:
 * <ul>
 *   <li><b>Balanced.</b> Two or more legs, none of them zero, adding up to exactly zero: money
 *       is never made or lost, only moved.</li>
 *   <li><b>Once.</b> Each posting names the thing it records in its idempotency key. Posting the
 *       same key again returns the first transaction and moves nothing; posting it with different
 *       legs is refused. The key is also unique in the database, as a last line.</li>
 *   <li><b>Covered.</b> An account that may not go below zero -- a player's, a table's escrow --
 *       never does. A player's accounts are {@link #lockPlayer locked} first, so their balance is
 *       read and changed by one transaction at a time and the same money can never be spent
 *       twice.</li>
 *   <li><b>Part of the change it pays for.</b> Every posting joins the caller's transaction
 *       ({@link Propagation#MANDATORY}): a deposit is approved and credited together, a buy-in
 *       debited and seated together, or neither happens.</li>
 * </ul>
 *
 * <p>Lock order, to keep requests from waiting on each other in a circle: a payment request row
 * first, then the player's accounts (available, then hold), then the table. A hand's settlement
 * locks no player account.
 */
@Service
public class LedgerService {

    private static final Logger log = LoggerFactory.getLogger(LedgerService.class);

    private final LedgerAccountService accounts;
    private final LedgerTransactionRepository transactions;
    private final LedgerEntryRepository entries;
    private final EntityManager entityManager;
    private final ZoneId zone;

    public LedgerService(LedgerAccountService accounts, LedgerTransactionRepository transactions,
                         LedgerEntryRepository entries, EntityManager entityManager,
                         @Value("${app.reporting.time-zone:Africa/Addis_Ababa}") String zone) {
        this.accounts = accounts;
        this.transactions = transactions;
        this.entries = entries;
        this.entityManager = entityManager;
        this.zone = ZoneId.of(zone);
    }

    /** A player's two accounts, locked for the rest of the caller's transaction. */
    public record PlayerAccounts(LedgerAccount available, LedgerAccount hold) {
    }

    /** One leg of a posting: this amount into (positive) or out of (negative) this account. */
    public record Leg(LedgerAccount account, long amount) {
    }

    /** What a posting did: the transaction, and whether it had already been posted before. */
    public record Posted(LedgerTransaction transaction, boolean replay) {
    }

    /**
     * Locks a player's accounts -- available, then hold, always in that order -- and reads their
     * balances fresh, so what this transaction then sees is what it may spend. Opens them first if
     * the player has none yet.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public PlayerAccounts lockPlayer(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        LedgerAccount available = accounts.findOrOpen(LedgerAccountType.PLAYER_AVAILABLE, userId, null);
        LedgerAccount hold = accounts.findOrOpen(LedgerAccountType.PLAYER_WITHDRAWAL_HOLD, userId, null);
        available = lock(available);
        hold = lock(hold);
        return new PlayerAccounts(available, hold);
    }

    private LedgerAccount lock(LedgerAccount account) {
        LedgerAccount managed = entityManager.contains(account) ? account
                : entityManager.find(LedgerAccount.class, account.getId());
        // Already locked by this transaction: it holds the row, and the balance in memory is the
        // one this transaction has been changing. Refreshing would throw those changes away --
        // a cash-out and a new buy-in in one request would lose the cash-out.
        if (entityManager.getLockMode(managed) == LockModeType.PESSIMISTIC_WRITE) {
            return managed;
        }
        // Refresh with the lock: whatever this transaction had read of the row before is replaced
        // by the row as it is once nobody else holds it.
        entityManager.refresh(managed, LockModeType.PESSIMISTIC_WRITE);
        return managed;
    }

    /** The platform's account of this type. */
    public LedgerAccount platform(LedgerAccountType type) {
        if (!type.isPlatform()) {
            throw new IllegalArgumentException(type + " is not one of the platform's accounts");
        }
        return accounts.findOrOpen(type, null, null);
    }

    /** A cash table's escrow: the money behind every chip at that table. */
    public LedgerAccount tableEscrow(UUID tableId) {
        return accounts.findOrOpen(LedgerAccountType.TABLE_ESCROW, null, tableId);
    }

    /** An account's balance as its entries make it (for accounts that keep none on the row). */
    @Transactional(readOnly = true)
    public long sumOf(LedgerAccount account) {
        return entries.sumFor(account.getId());
    }

    /** Whether a transaction has been posted under this key. */
    @Transactional(readOnly = true)
    public boolean isPosted(String idempotencyKey) {
        return transactions.findByIdempotencyKey(idempotencyKey).isPresent();
    }

    /** The day a transaction made now counts towards in reports. */
    public LocalDate today() {
        return LocalDate.now(zone);
    }

    public ZoneId zone() {
        return zone;
    }

    /** Starts a posting of this kind, named by its idempotency key. */
    public Posting posting(LedgerTransactionKind kind, String idempotencyKey) {
        return new Posting(kind, idempotencyKey);
    }

    /**
     * A transaction about to be posted: its kind, key, legs and references. Built with the
     * methods below and handed to {@link #post}.
     */
    public static final class Posting {
        private final LedgerTransactionKind kind;
        private final String key;
        private final List<Leg> legs = new ArrayList<>();
        private UUID userId;
        private UUID tableId;
        private Integer handNumber;
        private UUID settlementId;
        private UUID depositId;
        private UUID withdrawalId;
        private UUID reversesId;
        private UUID sessionId;
        private AdminActor admin;
        private String gameType;
        private String providerReference;
        private String memo;

        private Posting(LedgerTransactionKind kind, String key) {
            if (key == null || key.isBlank() || key.length() > 160) {
                throw new IllegalArgumentException("A posting needs an idempotency key of at most 160 characters");
            }
            this.kind = Objects.requireNonNull(kind, "kind");
            this.key = key;
        }

        /** Moves {@code amount} santim from one account to another. */
        public Posting move(LedgerAccount from, LedgerAccount to, long amount) {
            if (amount <= 0) {
                throw new IllegalArgumentException("A movement of money must be more than zero, not " + amount);
            }
            legs.add(new Leg(from, -amount));
            legs.add(new Leg(to, amount));
            return this;
        }

        public Posting user(UUID userId) { this.userId = userId; return this; }
        public Posting table(UUID tableId) { this.tableId = tableId; return this; }
        public Posting hand(Integer handNumber) { this.handNumber = handNumber; return this; }
        public Posting settlement(UUID settlementId) { this.settlementId = settlementId; return this; }
        public Posting deposit(UUID depositId) { this.depositId = depositId; return this; }
        public Posting withdrawal(UUID withdrawalId) { this.withdrawalId = withdrawalId; return this; }
        public Posting reverses(UUID reversesId) { this.reversesId = reversesId; return this; }
        public Posting session(UUID sessionId) { this.sessionId = sessionId; return this; }
        public Posting admin(AdminActor admin) { this.admin = admin; return this; }
        public Posting gameType(String gameType) { this.gameType = gameType; return this; }
        public Posting providerReference(String reference) { this.providerReference = reference; return this; }
        public Posting memo(String memo) { this.memo = memo; return this; }

        public LedgerTransactionKind kind() { return kind; }
        public String key() { return key; }
        public List<Leg> legs() { return List.copyOf(legs); }
    }

    /**
     * Posts a transaction, or -- when its key has been posted before -- returns the one already
     * posted and moves nothing.
     *
     * @throws IllegalArgumentException if the legs do not balance
     * @throws IllegalStateException    if the key was used before for a different movement
     * @throws InsufficientFundsException if an account that may not go below zero would
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Posted post(Posting posting) {
        LedgerTransaction earlier = transactions.findByIdempotencyKey(posting.key).orElse(null);
        if (earlier != null) {
            if (!sameMovement(earlier, posting)) {
                throw new IllegalStateException("Ledger key " + posting.key + " was already used for a different "
                        + earlier.getKind().name().toLowerCase() + " transaction");
            }
            log.info("Ledger {} {} was posted before; not posting it again", posting.kind, posting.key);
            return new Posted(earlier, true);
        }

        List<Leg> legs = posting.legs;
        if (legs.size() < 2) {
            throw new IllegalArgumentException("A transaction needs at least two legs");
        }
        long sum = 0;
        Map<UUID, Long> byAccount = new HashMap<>();
        Map<UUID, LedgerAccount> touched = new HashMap<>();
        for (Leg leg : legs) {
            if (leg.account() == null || leg.account().getId() == null) {
                throw new IllegalArgumentException("Every leg needs an account");
            }
            if (leg.amount() == 0) {
                throw new IllegalArgumentException("A leg of zero moves nothing");
            }
            sum = Math.addExact(sum, leg.amount());
            byAccount.merge(leg.account().getId(), leg.amount(), Math::addExact);
            touched.putIfAbsent(leg.account().getId(), leg.account());
        }
        if (sum != 0) {
            throw new IllegalArgumentException("A transaction must balance; these legs add up to " + sum);
        }

        // Every account that may not go below zero is checked before anything changes.
        for (Map.Entry<UUID, Long> change : byAccount.entrySet()) {
            LedgerAccount account = touched.get(change.getKey());
            if (account.getType().mayGoNegative() || change.getValue() >= 0) {
                continue;
            }
            long before = account.getType().keepsBalance() ? account.getBalance() : entries.sumFor(account.getId());
            long after = before + change.getValue();
            if (after < 0) {
                throw new InsufficientFundsException(insufficient(account, before, -change.getValue()), before,
                        -change.getValue());
            }
        }

        LedgerTransaction transaction = new LedgerTransaction(posting.kind, posting.key, Instant.now(), today());
        transaction.setUserId(posting.userId);
        transaction.setTableId(posting.tableId);
        transaction.setHandNumber(posting.handNumber);
        transaction.setSettlementId(posting.settlementId);
        transaction.setDepositId(posting.depositId);
        transaction.setWithdrawalId(posting.withdrawalId);
        transaction.setReversesId(posting.reversesId);
        transaction.setSessionId(posting.sessionId);
        if (posting.admin != null) {
            transaction.setAdminUserId(posting.admin.userId());
            transaction.setAdminName(posting.admin.username());
        }
        transaction.setGameType(posting.gameType);
        transaction.setProviderReference(posting.providerReference);
        transaction.setMemo(posting.memo);
        for (Leg leg : legs) {
            transaction.addEntry(leg.account(), leg.amount());
        }
        for (Map.Entry<UUID, Long> change : byAccount.entrySet()) {
            LedgerAccount account = touched.get(change.getKey());
            if (account.getType().keepsBalance()) {
                account.applyToBalance(change.getValue());
            }
        }
        // Persisted, never merged: the transaction is new by construction, and persisting it is what
        // writes its entries with it.
        entityManager.persist(transaction);
        log.info("Ledger {} {}: {}", posting.kind, posting.key, describe(legs));
        return new Posted(transaction, false);
    }

    /** Whether a transaction already posted is the same movement as this posting. */
    private static boolean sameMovement(LedgerTransaction earlier, Posting posting) {
        if (earlier.getKind() != posting.kind) {
            return false;
        }
        Map<UUID, Long> before = new HashMap<>();
        for (LedgerEntry entry : earlier.getEntries()) {
            before.merge(entry.getAccount().getId(), entry.getAmount(), Long::sum);
        }
        Map<UUID, Long> now = new HashMap<>();
        for (Leg leg : posting.legs) {
            now.merge(leg.account().getId(), leg.amount(), Long::sum);
        }
        return before.equals(now);
    }

    private static String insufficient(LedgerAccount account, long has, long wanted) {
        return switch (account.getType()) {
            case PLAYER_AVAILABLE -> "Your available balance is " + Money.format(has) + " birr; this needs "
                    + Money.format(wanted) + " birr";
            case PLAYER_WITHDRAWAL_HOLD -> "Only " + Money.format(has) + " birr is held for withdrawals; "
                    + Money.format(wanted) + " birr was to be released";
            default -> account.getAccountKey() + " holds " + Money.format(has) + " birr; " + Money.format(wanted)
                    + " birr was to be taken from it";
        };
    }

    private static String describe(List<Leg> legs) {
        StringBuilder text = new StringBuilder();
        for (Leg leg : legs) {
            if (!text.isEmpty()) {
                text.append(", ");
            }
            text.append(leg.account().getAccountKey()).append(' ').append(leg.amount() > 0 ? "+" : "")
                    .append(Money.format(leg.amount()));
        }
        return text.toString();
    }
}
