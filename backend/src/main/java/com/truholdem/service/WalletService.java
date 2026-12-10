package com.truholdem.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.ToLongFunction;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.truholdem.dto.AdminWalletDto;
import com.truholdem.dto.WalletDto;
import com.truholdem.model.DepositRequest;
import com.truholdem.model.DepositStatus;
import com.truholdem.model.LedgerAccount;
import com.truholdem.model.LedgerAccountType;
import com.truholdem.model.LedgerEntry;
import com.truholdem.model.LedgerTransaction;
import com.truholdem.model.LedgerTransactionKind;
import com.truholdem.model.Money;
import com.truholdem.model.User;
import com.truholdem.model.WithdrawalRequest;
import com.truholdem.model.WithdrawalStatus;
import com.truholdem.repository.DepositRequestRepository;
import com.truholdem.repository.LedgerAccountRepository;
import com.truholdem.repository.LedgerEntryRepository;
import com.truholdem.repository.LedgerTransactionRepository;
import com.truholdem.repository.UserRepository;
import com.truholdem.repository.WithdrawalRequestRepository;

/**
 * Reading the wallet: a player's balances and history, and the same for administrators along with
 * the ledger itself. Nothing here changes money; every figure comes from the ledger or the requests
 * as stored.
 */
@Service
@Transactional(readOnly = true)
public class WalletService {

    /** The most rows one page may ask for. */
    public static final int MAX_PAGE = 200;

    private final LedgerAccountRepository accounts;
    private final LedgerTransactionRepository transactions;
    private final LedgerEntryRepository entries;
    private final DepositRequestRepository deposits;
    private final WithdrawalRequestRepository withdrawals;
    private final UserRepository users;
    private final TableHoldings tableHoldings;

    public WalletService(LedgerAccountRepository accounts, LedgerTransactionRepository transactions,
                         LedgerEntryRepository entries, DepositRequestRepository deposits,
                         WithdrawalRequestRepository withdrawals, UserRepository users,
                         org.springframework.beans.factory.ObjectProvider<TableHoldings> tableHoldings) {
        this.accounts = accounts;
        this.transactions = transactions;
        this.entries = entries;
        this.deposits = deposits;
        this.withdrawals = withdrawals;
        this.users = users;
        this.tableHoldings = tableHoldings.getIfAvailable(() -> userId -> 0L);
    }

    /**
     * What a player has at real-money tables right now, in santim: their stacks and waiting
     * top-ups. Provided by the cash tables; none until they hold real money.
     */
    @FunctionalInterface
    public interface TableHoldings {
        long atTables(UUID userId);
    }

    /** A player's money in its three states. */
    public WalletDto.Summary summary(UUID userId) {
        return new WalletDto.Summary(Money.CURRENCY,
                balance(LedgerAccountType.PLAYER_AVAILABLE, userId),
                balance(LedgerAccountType.PLAYER_WITHDRAWAL_HOLD, userId),
                deposits.sumByUserAndStatus(userId, DepositStatus.PENDING),
                tableHoldings.atTables(userId),
                (int) deposits.countByUserIdAndStatus(userId, DepositStatus.PENDING),
                (int) withdrawals.countByUserIdAndStatusIn(userId, WithdrawalStatus.holding()));
    }

    /** The kept balance of one of a player's accounts; none if the account was never opened. */
    public long balance(LedgerAccountType type, UUID userId) {
        return accounts.findByAccountKey(LedgerAccount.keyOf(type, userId, null))
                .map(LedgerAccount::getBalance).orElse(0L);
    }

    /** A player's own history, newest first, as changes to their available and held balances. */
    public WalletDto.Page<WalletDto.Transaction> history(UUID userId, int page, int size) {
        Page<LedgerTransaction> found = transactions.findAll(
                (root, query, cb) -> cb.equal(root.get("userId"), userId), pageOf(page, size));
        Optional<LedgerAccount> available = accounts.findByAccountKey(
                LedgerAccount.keyOf(LedgerAccountType.PLAYER_AVAILABLE, userId, null));
        Optional<LedgerAccount> hold = accounts.findByAccountKey(
                LedgerAccount.keyOf(LedgerAccountType.PLAYER_WITHDRAWAL_HOLD, userId, null));
        Map<UUID, List<LedgerEntry>> legs = legsOf(found.getContent());
        Map<UUID, String> references = references(found.getContent());

        List<WalletDto.Transaction> items = new ArrayList<>();
        for (LedgerTransaction t : found.getContent()) {
            List<LedgerEntry> mine = legs.getOrDefault(t.getId(), List.of());
            items.add(new WalletDto.Transaction(t.getId(), t.getKind().name(), t.getCreatedAt(),
                    sum(mine, available.map(LedgerAccount::getId).orElse(null)),
                    sum(mine, hold.map(LedgerAccount::getId).orElse(null)),
                    references.get(t.getId()), t.getTableId(), t.getHandNumber(), playerMemo(t)));
        }
        return new WalletDto.Page<>(items, found.getNumber(), found.getSize(), found.getTotalElements());
    }

    /** What a player is shown as the description of a movement: never an administrator's note. */
    private static String playerMemo(LedgerTransaction t) {
        return switch (t.getKind()) {
            case ADMIN_CREDIT, ADMIN_DEBIT -> "Adjustment by the platform: " + Objects.toString(t.getMemo(), "");
            default -> t.getMemo();
        };
    }

    private static long sum(List<LedgerEntry> legs, UUID accountId) {
        if (accountId == null) {
            return 0;
        }
        return legs.stream().filter(e -> e.getAccount().getId().equals(accountId)).mapToLong(LedgerEntry::getAmount).sum();
    }

    private Map<UUID, List<LedgerEntry>> legsOf(List<LedgerTransaction> found) {
        Map<UUID, List<LedgerEntry>> legs = new HashMap<>();
        if (found.isEmpty()) {
            return legs;
        }
        for (LedgerEntry entry : entries.findByTransactionIds(found.stream().map(LedgerTransaction::getId).toList())) {
            legs.computeIfAbsent(entry.getTransaction().getId(), id -> new ArrayList<>()).add(entry);
        }
        return legs;
    }

    /** The deposit or withdrawal reference each transaction belongs to, if any. */
    private Map<UUID, String> references(List<LedgerTransaction> found) {
        List<UUID> depositIds = found.stream().map(LedgerTransaction::getDepositId).filter(Objects::nonNull).toList();
        List<UUID> withdrawalIds = found.stream().map(LedgerTransaction::getWithdrawalId).filter(Objects::nonNull).toList();
        Map<UUID, String> depositRefs = new HashMap<>();
        deposits.findAllById(depositIds).forEach(d -> depositRefs.put(d.getId(), d.getReference()));
        Map<UUID, String> withdrawalRefs = new HashMap<>();
        withdrawals.findAllById(withdrawalIds).forEach(w -> withdrawalRefs.put(w.getId(), w.getReference()));
        Map<UUID, String> references = new HashMap<>();
        for (LedgerTransaction t : found) {
            if (t.getDepositId() != null) {
                references.put(t.getId(), depositRefs.get(t.getDepositId()));
            } else if (t.getWithdrawalId() != null) {
                references.put(t.getId(), withdrawalRefs.get(t.getWithdrawalId()));
            }
        }
        return references;
    }

    // -------------------------------------------------------------------- administrators --

    /** One player's money, for administrators. */
    public AdminWalletDto.PlayerWallet playerWallet(UUID userId) {
        User user = users.findById(userId).orElse(null);
        return new AdminWalletDto.PlayerWallet(userId, user == null ? null : user.getUsername(),
                user != null && user.isActive(),
                balance(LedgerAccountType.PLAYER_AVAILABLE, userId),
                balance(LedgerAccountType.PLAYER_WITHDRAWAL_HOLD, userId),
                deposits.sumByUserAndStatus(userId, DepositStatus.PENDING),
                tableHoldings.atTables(userId),
                deposits.sumByUserAndStatuses(userId, EnumSet.of(DepositStatus.APPROVED)),
                withdrawals.sumByUserAndStatuses(userId, EnumSet.of(WithdrawalStatus.COMPLETED)));
    }

    /** Players found by name (or exactly by id), with their money. */
    public List<AdminWalletDto.PlayerWallet> findPlayers(String text, int limit) {
        String query = text == null ? "" : text.trim();
        if (query.isEmpty()) {
            return List.of();
        }
        List<User> found = new ArrayList<>();
        try {
            users.findById(UUID.fromString(query)).ifPresent(found::add);
        } catch (IllegalArgumentException notAnId) {
            found.addAll(users.findByUsernameContainingIgnoreCase(query, PageRequest.of(0, Math.min(limit, 50))));
        }
        return found.stream().map(u -> playerWallet(u.getId())).toList();
    }

    /** The ledger, newest first, filtered by whatever is given. */
    public AdminWalletDto.Page<AdminWalletDto.LedgerRow> ledger(UUID transactionId, UUID userId, UUID tableId,
                                                              Integer handNumber, Collection<LedgerTransactionKind> kinds,
                                                              Instant from, Instant to, int page, int size) {
        Specification<LedgerTransaction> spec = (root, query, cb) -> cb.conjunction();
        if (transactionId != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("id"), transactionId));
        }
        if (userId != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("userId"), userId));
        }
        if (tableId != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("tableId"), tableId));
        }
        if (handNumber != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("handNumber"), handNumber));
        }
        if (kinds != null && !kinds.isEmpty()) {
            spec = spec.and((root, query, cb) -> root.get("kind").in(kinds));
        }
        if (from != null) {
            spec = spec.and((root, query, cb) -> cb.greaterThanOrEqualTo(root.get("createdAt"), from));
        }
        if (to != null) {
            spec = spec.and((root, query, cb) -> cb.lessThan(root.get("createdAt"), to));
        }
        Page<LedgerTransaction> found = transactions.findAll(spec, pageOf(page, size));
        Map<UUID, List<LedgerEntry>> legs = legsOf(found.getContent());
        Map<UUID, String> names = usernames(found.getContent().stream().map(LedgerTransaction::getUserId)
                .filter(java.util.Objects::nonNull).distinct().toList());
        List<AdminWalletDto.LedgerRow> rows = found.getContent().stream().map(t -> new AdminWalletDto.LedgerRow(
                t.getId(), t.getKind().name(), t.getCreatedAt(), t.getBusinessDate(), t.getUserId(),
                t.getUserId() == null ? null : names.get(t.getUserId()), t.getTableId(),
                t.getHandNumber(), t.getDepositId(), t.getWithdrawalId(), t.getReversesId(), t.getAdminName(),
                t.getProviderReference(), t.getGameType(), t.getMemo(),
                legs.getOrDefault(t.getId(), List.of()).stream().map(e -> new AdminWalletDto.Leg(
                        e.getAccount().getAccountKey(), e.getAccount().getType().name(), e.getAccount().getUserId(),
                        e.getAccount().getTableId(), e.getAmount())).toList())).toList();
        return new AdminWalletDto.Page<>(rows, found.getNumber(), found.getSize(), found.getTotalElements());
    }

    /** What the platform's own accounts, and all players' and tables' accounts together, hold. */
    public AdminWalletDto.PlatformTotals platformTotals() {
        ToLongFunction<LedgerAccountType> total = type -> accounts.sumsByAccount(type).stream()
                .mapToLong(row -> ((Number) row[3]).longValue()).sum();
        return new AdminWalletDto.PlatformTotals(
                total.applyAsLong(LedgerAccountType.HOUSE_RAKE),
                total.applyAsLong(LedgerAccountType.HOUSE_ADJUSTMENTS),
                -total.applyAsLong(LedgerAccountType.DEPOSIT_CLEARING),
                total.applyAsLong(LedgerAccountType.WITHDRAWAL_CLEARING),
                total.applyAsLong(LedgerAccountType.PLAYER_AVAILABLE),
                total.applyAsLong(LedgerAccountType.PLAYER_WITHDRAWAL_HOLD),
                total.applyAsLong(LedgerAccountType.TABLE_ESCROW));
    }

    static PageRequest pageOf(int page, int size) {
        return PageRequest.of(Math.max(0, page), Math.max(1, Math.min(size, MAX_PAGE)),
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
    }

    /** Usernames for these ids, for lists that show who a row belongs to. */
    public Map<UUID, String> usernames(Collection<UUID> ids) {
        Map<UUID, String> names = new HashMap<>();
        users.findAllById(ids).forEach(u -> names.put(u.getId(), u.getUsername()));
        return names;
    }

    /** Deposits and withdrawals, by status: how many, and for how much. */
    public AdminWalletDto.Queues queues() {
        Map<String, AdminWalletDto.Count> d = new java.util.LinkedHashMap<>();
        for (DepositStatus s : DepositStatus.values()) {
            d.put(s.name(), new AdminWalletDto.Count(0, 0));
        }
        for (Object[] row : deposits.countsByStatus()) {
            d.put(((DepositStatus) row[0]).name(), new AdminWalletDto.Count(((Number) row[1]).longValue(),
                    ((Number) row[2]).longValue()));
        }
        Map<String, AdminWalletDto.Count> w = new java.util.LinkedHashMap<>();
        for (WithdrawalStatus s : WithdrawalStatus.values()) {
            w.put(s.name(), new AdminWalletDto.Count(0, 0));
        }
        for (Object[] row : withdrawals.countsByStatus()) {
            w.put(((WithdrawalStatus) row[0]).name(), new AdminWalletDto.Count(((Number) row[1]).longValue(),
                    ((Number) row[2]).longValue()));
        }
        return new AdminWalletDto.Queues(d, w);
    }

    /** For request pages: requests by id, so a list can show the reference of each. */
    List<DepositRequest> depositsById(Collection<UUID> ids) {
        return deposits.findAllById(ids);
    }

    List<WithdrawalRequest> withdrawalsById(Collection<UUID> ids) {
        return withdrawals.findAllById(ids);
    }
}
