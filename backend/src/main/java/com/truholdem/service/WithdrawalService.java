package com.truholdem.service;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.truholdem.dto.AdminWalletDto;
import com.truholdem.dto.AdminWalletRequest;
import com.truholdem.dto.WalletDto;
import com.truholdem.dto.WalletRequest;
import com.truholdem.model.LedgerAccountType;
import com.truholdem.model.LedgerTransactionKind;
import com.truholdem.model.Money;
import com.truholdem.model.PaymentMethod;
import com.truholdem.model.PaymentRequestEvent;
import com.truholdem.model.PaymentRequestEvent.ActorRole;
import com.truholdem.model.PaymentRequestEvent.RequestType;
import com.truholdem.model.SettingKey;
import com.truholdem.model.User;
import com.truholdem.model.WithdrawalRequest;
import com.truholdem.model.WithdrawalStatus;
import com.truholdem.repository.PaymentRequestEventRepository;
import com.truholdem.repository.UserRepository;
import com.truholdem.repository.WithdrawalRequestRepository;

/**
 * Withdrawals: a player asks to be paid out; administrators approve the request, send the money,
 * and confirm it was paid.
 *
 * <ul>
 *   <li><b>Held at once.</b> Asking takes the amount from the available balance into the
 *       withdrawal hold ({@code WITHDRAWAL_HOLD}), under the player's lock, so it cannot be spent
 *       at a table or asked for twice -- but it is still the player's.</li>
 *   <li><b>Approval pays nothing.</b> An administrator approves the request, marks it processing
 *       while sending the money, and completes it only once the payment has gone through, with the
 *       payment's own reference ({@code WITHDRAWAL_PAYOUT}: the money leaves the platform). The
 *       reference is unique, so one payment cannot be recorded against two withdrawals.</li>
 *   <li><b>Given back otherwise.</b> Rejected, cancelled by the player, or failed while being paid:
 *       the hold is released to the available balance ({@code WITHDRAWAL_RELEASE}).</li>
 *   <li>Each step locks the request, checks the move is allowed from where it stands, posts any
 *       money movement under a key named after the request, and is recorded in the request's
 *       history and the audit log -- all in one transaction.</li>
 * </ul>
 */
@Service
@Transactional
public class WithdrawalService {

    private static final DateTimeFormatter NOTE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneOffset.UTC);

    private final WithdrawalRequestRepository withdrawals;
    private final PaymentRequestEventRepository events;
    private final UserRepository users;
    private final LedgerService ledger;
    private final PlatformSettingsService settings;
    private final AdminAuditService audit;
    private final WalletNotificationService notifications;
    private final WalletService wallets;

    public WithdrawalService(WithdrawalRequestRepository withdrawals, PaymentRequestEventRepository events,
                             UserRepository users, LedgerService ledger, PlatformSettingsService settings,
                             AdminAuditService audit, WalletNotificationService notifications, WalletService wallets) {
        this.withdrawals = withdrawals;
        this.events = events;
        this.users = users;
        this.ledger = ledger;
        this.settings = settings;
        this.audit = audit;
        this.notifications = notifications;
        this.wallets = wallets;
    }

    // ------------------------------------------------------------------------- players --

    @Transactional(readOnly = true)
    public List<WalletDto.WithdrawalMethod> methods() {
        long min = settings.getLong(SettingKey.WITHDRAWAL_MIN);
        long max = settings.getLong(SettingKey.WITHDRAWAL_MAX);
        List<WalletDto.WithdrawalMethod> methods = new ArrayList<>();
        for (PaymentMethod method : PaymentMethod.values()) {
            if (enabled(method)) {
                methods.add(new WalletDto.WithdrawalMethod(method.name(), method.getLabel(), min, max));
            }
        }
        return methods;
    }

    /** How many withdrawals a player may have in progress at once. */
    @Transactional(readOnly = true)
    public int pendingLimit() {
        return settings.getInt(SettingKey.WITHDRAWAL_PENDING_LIMIT);
    }

    private boolean enabled(PaymentMethod method) {
        return settings.getBoolean(method == PaymentMethod.TELEBIRR
                ? SettingKey.WITHDRAWAL_TELEBIRR_ENABLED : SettingKey.WITHDRAWAL_CBE_ENABLED);
    }

    /**
     * Records a withdrawal request and holds its amount.
     *
     * @param clientKey the client's key for this submission: the same key again returns the same
     *                  request instead of holding the amount twice
     */
    public WalletDto.Withdrawal create(UUID userId, WalletRequest.Withdrawal request, String clientKey) {
        User user = users.findById(userId).orElseThrow(() -> new NoSuchElementException("No such account"));
        if (!user.isActive()) {
            throw new IllegalStateException("This account is not active");
        }
        String key = DepositService.cleanKey(clientKey);
        PaymentMethod method = request.method();
        if (!enabled(method)) {
            throw new IllegalArgumentException("Withdrawals by " + method.getLabel() + " are not available");
        }
        long amount = Money.parseBirr(request.amount());
        long min = settings.getLong(SettingKey.WITHDRAWAL_MIN);
        long max = settings.getLong(SettingKey.WITHDRAWAL_MAX);
        if (amount < min) {
            throw new IllegalArgumentException("The smallest withdrawal is " + Money.format(min) + " birr");
        }
        if (max > 0 && amount > max) {
            throw new IllegalArgumentException("The largest withdrawal is " + Money.format(max) + " birr");
        }
        String payeeName = DepositService.trimmed(request.payeeName(), 100);
        if (payeeName == null) {
            throw new IllegalArgumentException("Enter the account holder's name");
        }
        String payeeAccount = method.normalizeAccount(request.payeeAccount());

        // From here on this player's money is ours alone until the transaction ends.
        LedgerService.PlayerAccounts player = ledger.lockPlayer(userId);
        if (key != null) {
            WithdrawalRequest earlier = withdrawals.findByUserIdAndClientKey(userId, key).orElse(null);
            if (earlier != null) {
                return toPlayer(earlier);
            }
        }
        int limit = settings.getInt(SettingKey.WITHDRAWAL_PENDING_LIMIT);
        if (withdrawals.countByUserIdAndStatusIn(userId, WithdrawalStatus.holding()) >= limit) {
            throw new IllegalStateException("You already have " + limit + " withdrawal" + (limit == 1 ? "" : "s")
                    + " in progress. Wait until it is paid before asking for another.");
        }

        WithdrawalRequest withdrawal = new WithdrawalRequest(userId, user.getUsername(), method, amount, payeeName,
                payeeAccount);
        withdrawal.setPlayerNote(DepositService.trimmed(request.note(), 500));
        withdrawal.setClientKey(key);
        LedgerService.Posted held = ledger.post(ledger.posting(LedgerTransactionKind.WITHDRAWAL_HOLD,
                        "withdrawal-hold:" + withdrawal.getId())
                .move(player.available(), player.hold(), amount)
                .user(userId)
                .withdrawal(withdrawal.getId())
                .memo("Withdrawal " + withdrawal.getReference() + " requested"));
        withdrawal.setHoldTransactionId(held.transaction().getId());
        withdrawals.save(withdrawal);
        record(withdrawal, null, userId, user.getUsername(), ActorRole.PLAYER, null);
        notifications.requestChanged(user.getUsername(), "WITHDRAWAL", withdrawal.getId(), withdrawal.getReference(),
                withdrawal.getStatus().name());
        return toPlayer(withdrawal);
    }

    /** The player takes back their own request while it is still waiting for approval. */
    public WalletDto.Withdrawal cancel(UUID userId, UUID withdrawalId) {
        WithdrawalRequest withdrawal = withdrawals.findForUpdate(withdrawalId)
                .filter(w -> w.getUserId().equals(userId))
                .orElseThrow(() -> new NoSuchElementException("No such withdrawal request"));
        if (withdrawal.getStatus() != WithdrawalStatus.PENDING) {
            throw new IllegalStateException("Withdrawal " + withdrawal.getReference() + " is already "
                    + withdrawal.getStatus().name().toLowerCase() + "; only a request waiting for approval can be cancelled");
        }
        release(withdrawal, WithdrawalStatus.CANCELLED, userId, withdrawal.getUsername(), ActorRole.PLAYER,
                "Cancelled by the player", null);
        return toPlayer(withdrawal);
    }

    @Transactional(readOnly = true)
    public List<WalletDto.Withdrawal> mine(UUID userId, int limit) {
        return withdrawals.findByUserIdOrderByCreatedAtDesc(userId, PageRequest.of(0, Math.max(1, Math.min(limit, 100))))
                .stream().map(this::toPlayer).toList();
    }

    // ------------------------------------------------------------------ administrators --

    /** Approves a waiting request. Pays nothing: the amount stays held until it is completed. */
    public AdminWalletDto.WithdrawalDetail approve(UUID id, AdminWalletRequest.Decision decision, AdminActor admin) {
        WithdrawalRequest withdrawal = locked(id, decision == null ? null : decision.expectedVersion());
        WithdrawalStatus was = withdrawal.moveTo(WithdrawalStatus.APPROVED, admin.userId(), admin.username());
        String checked = DepositService.requiredInternalNote(decision,
                "Say what you checked before approving this payout: it is recorded in the audit log");
        decided(withdrawal, decision, admin);
        record(withdrawal, was, admin.userId(), admin.username(), ActorRole.ADMIN, withdrawal.getDecisionNote());
        audit.record(admin, "WITHDRAWAL_APPROVED", "WITHDRAWAL", id, checked, details(withdrawal, Map.of()));
        notifications.requestChanged(withdrawal.getUsername(), "WITHDRAWAL", id, withdrawal.getReference(),
                withdrawal.getStatus().name());
        return written(withdrawal);
    }

    /** Marks an approved request as being paid now. */
    public AdminWalletDto.WithdrawalDetail markProcessing(UUID id, AdminWalletRequest.Decision decision, AdminActor admin) {
        WithdrawalRequest withdrawal = locked(id, decision == null ? null : decision.expectedVersion());
        WithdrawalStatus was = withdrawal.moveTo(WithdrawalStatus.PROCESSING, admin.userId(), admin.username());
        decided(withdrawal, decision, admin);
        record(withdrawal, was, admin.userId(), admin.username(), ActorRole.ADMIN, withdrawal.getDecisionNote());
        audit.record(admin, "WITHDRAWAL_PROCESSING", "WITHDRAWAL", id, withdrawal.getDecisionNote(),
                details(withdrawal, Map.of()));
        notifications.requestChanged(withdrawal.getUsername(), "WITHDRAWAL", id, withdrawal.getReference(),
                withdrawal.getStatus().name());
        return written(withdrawal);
    }

    /**
     * Confirms the payment went through: the held amount leaves the platform. Needs the payment's
     * own reference, which no other withdrawal may already have.
     */
    public AdminWalletDto.WithdrawalDetail complete(UUID id, AdminWalletRequest.Complete request, AdminActor admin) {
        WithdrawalRequest withdrawal = locked(id, request.expectedVersion());
        if (withdrawal.getStatus() != WithdrawalStatus.PROCESSING) {
            withdrawal.moveTo(WithdrawalStatus.COMPLETED, admin.userId(), admin.username()); // refuses, saying why
        }
        String reference = PaymentMethod.normalizeReference(request.paymentReference());
        String paymentKey = withdrawal.getMethod().paymentKey(reference);
        withdrawals.findByPayoutPaymentKey(paymentKey)
                .filter(other -> !other.getId().equals(id))
                .ifPresent(other -> {
                    throw new IllegalStateException("That payment reference is already recorded for withdrawal "
                            + other.getReference());
                });
        LedgerService.PlayerAccounts player = ledger.lockPlayer(withdrawal.getUserId());
        LedgerService.Posted paid = ledger.post(ledger.posting(LedgerTransactionKind.WITHDRAWAL_PAYOUT,
                        "withdrawal-payout:" + id)
                .move(player.hold(), ledger.platform(LedgerAccountType.WITHDRAWAL_CLEARING), withdrawal.getAmount())
                .user(withdrawal.getUserId())
                .withdrawal(id)
                .admin(admin)
                .providerReference(paymentKey)
                .memo("Withdrawal " + withdrawal.getReference() + " paid by " + withdrawal.getMethod().getLabel()));
        WithdrawalStatus was = withdrawal.moveTo(WithdrawalStatus.COMPLETED, admin.userId(), admin.username());
        withdrawal.setPaymentReference(reference);
        withdrawal.setPayoutPaymentKey(paymentKey);
        withdrawal.setPayoutTransactionId(paid.transaction().getId());
        if (request.note() != null && !request.note().isBlank()) {
            withdrawal.setDecisionNote(DepositService.trimmed(request.note(), 500));
        }
        appendInternal(withdrawal, request.internalNote(), admin);
        record(withdrawal, was, admin.userId(), admin.username(), ActorRole.ADMIN, "Paid, reference " + reference);
        audit.record(admin, "WITHDRAWAL_COMPLETED", "WITHDRAWAL", id, "Paid, reference " + reference,
                details(withdrawal, Map.of("ledgerTransaction", paid.transaction().getId())));
        notifications.requestChanged(withdrawal.getUsername(), "WITHDRAWAL", id, withdrawal.getReference(),
                withdrawal.getStatus().name());
        return written(withdrawal);
    }

    /** Rejects a request that is waiting or approved, giving the held amount back. */
    public AdminWalletDto.WithdrawalDetail reject(UUID id, AdminWalletRequest.Decision decision, AdminActor admin) {
        requireNote(decision, "Tell the player why the withdrawal is rejected");
        WithdrawalRequest withdrawal = locked(id, decision.expectedVersion());
        if (!withdrawal.getStatus().canBecome(WithdrawalStatus.REJECTED)) {
            withdrawal.moveTo(WithdrawalStatus.REJECTED, admin.userId(), admin.username()); // refuses, saying why
        }
        release(withdrawal, WithdrawalStatus.REJECTED, admin.userId(), admin.username(), ActorRole.ADMIN,
                decision.note().trim(), admin);
        appendInternal(withdrawal, decision.internalNote(), admin);
        return written(withdrawal);
    }

    /**
     * Records that paying an approved or processing request failed, giving the held amount back.
     * The player is told why.
     */
    public AdminWalletDto.WithdrawalDetail fail(UUID id, AdminWalletRequest.Decision decision, AdminActor admin) {
        requireNote(decision, "Tell the player why the payment failed");
        WithdrawalRequest withdrawal = locked(id, decision.expectedVersion());
        if (!withdrawal.getStatus().canBecome(WithdrawalStatus.FAILED)) {
            withdrawal.moveTo(WithdrawalStatus.FAILED, admin.userId(), admin.username()); // refuses, saying why
        }
        release(withdrawal, WithdrawalStatus.FAILED, admin.userId(), admin.username(), ActorRole.ADMIN,
                decision.note().trim(), admin);
        appendInternal(withdrawal, decision.internalNote(), admin);
        return written(withdrawal);
    }

    public AdminWalletDto.WithdrawalDetail note(UUID id, String note, AdminActor admin) {
        WithdrawalRequest withdrawal = withdrawals.findForUpdate(id)
                .orElseThrow(() -> new NoSuchElementException("No such withdrawal request"));
        appendInternal(withdrawal, note, admin);
        audit.record(admin, "WITHDRAWAL_NOTE", "WITHDRAWAL", id, DepositService.trimmed(note, 500), Map.of());
        return written(withdrawal);
    }

    /** Gives the held amount back and closes the request with this status. */
    private void release(WithdrawalRequest withdrawal, WithdrawalStatus status, UUID actorId, String actorName,
                         ActorRole role, String note, AdminActor admin) {
        LedgerService.PlayerAccounts player = ledger.lockPlayer(withdrawal.getUserId());
        LedgerService.Posted released = ledger.post(ledger.posting(LedgerTransactionKind.WITHDRAWAL_RELEASE,
                        "withdrawal-release:" + withdrawal.getId())
                .move(player.hold(), player.available(), withdrawal.getAmount())
                .user(withdrawal.getUserId())
                .withdrawal(withdrawal.getId())
                .reverses(withdrawal.getHoldTransactionId())
                .admin(admin)
                .memo("Withdrawal " + withdrawal.getReference() + " " + status.name().toLowerCase()));
        WithdrawalStatus was = withdrawal.moveTo(status, actorId, actorName);
        withdrawal.setReleaseTransactionId(released.transaction().getId());
        withdrawal.setDecisionNote(DepositService.trimmed(note, 500));
        record(withdrawal, was, actorId, actorName, role, note);
        if (admin != null) {
            audit.record(admin, "WITHDRAWAL_" + status.name(), "WITHDRAWAL", withdrawal.getId(), note,
                    details(withdrawal, Map.of("ledgerTransaction", released.transaction().getId())));
        }
        notifications.requestChanged(withdrawal.getUsername(), "WITHDRAWAL", withdrawal.getId(),
                withdrawal.getReference(), withdrawal.getStatus().name());
    }

    private WithdrawalRequest locked(UUID id, Long expectedVersion) {
        WithdrawalRequest withdrawal = withdrawals.findForUpdate(id)
                .orElseThrow(() -> new NoSuchElementException("No such withdrawal request"));
        if (expectedVersion != null && !expectedVersion.equals(withdrawal.getVersion())) {
            throw new IllegalStateException("Withdrawal " + withdrawal.getReference()
                    + " has changed since you opened it. Reload it and try again.");
        }
        return withdrawal;
    }

    private static void requireNote(AdminWalletRequest.Decision decision, String message) {
        if (decision == null || decision.note() == null || decision.note().isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }

    private static void decided(WithdrawalRequest withdrawal, AdminWalletRequest.Decision decision, AdminActor admin) {
        if (decision == null) {
            return;
        }
        if (decision.note() != null && !decision.note().isBlank()) {
            withdrawal.setDecisionNote(DepositService.trimmed(decision.note(), 500));
        }
        appendInternal(withdrawal, decision.internalNote(), admin);
    }

    private AdminWalletDto.WithdrawalDetail written(WithdrawalRequest withdrawal) {
        withdrawals.saveAndFlush(withdrawal);
        return detail(withdrawal.getId());
    }

    @Transactional(readOnly = true)
    public AdminWalletDto.Page<AdminWalletDto.WithdrawalRow> search(Collection<WithdrawalStatus> statuses,
                                                                  PaymentMethod method, UUID userId, String text,
                                                                  Instant from, Instant to, int page, int size) {
        Specification<WithdrawalRequest> spec = (root, query, cb) -> cb.conjunction();
        if (statuses != null && !statuses.isEmpty()) {
            spec = spec.and((root, query, cb) -> root.get("status").in(statuses));
        }
        if (method != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("method"), method));
        }
        if (userId != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("userId"), userId));
        }
        if (text != null && !text.isBlank()) {
            String like = "%" + text.trim().toLowerCase(java.util.Locale.ROOT) + "%";
            spec = spec.and((root, query, cb) -> cb.or(
                    cb.like(cb.lower(root.get("username")), like),
                    cb.like(cb.lower(root.get("reference")), like),
                    cb.like(cb.lower(root.get("payeeAccount")), like),
                    cb.like(cb.lower(cb.coalesce(root.get("paymentReference"), "")), like)));
        }
        if (from != null) {
            spec = spec.and((root, query, cb) -> cb.greaterThanOrEqualTo(root.get("createdAt"), from));
        }
        if (to != null) {
            spec = spec.and((root, query, cb) -> cb.lessThan(root.get("createdAt"), to));
        }
        Page<WithdrawalRequest> found = withdrawals.findAll(spec, PageRequest.of(Math.max(0, page),
                Math.max(1, Math.min(size, WalletService.MAX_PAGE)), Sort.by(Sort.Order.desc("createdAt"))));
        return new AdminWalletDto.Page<>(found.getContent().stream().map(WithdrawalService::row).toList(),
                found.getNumber(), found.getSize(), found.getTotalElements());
    }

    @Transactional(readOnly = true)
    public AdminWalletDto.WithdrawalDetail detail(UUID id) {
        WithdrawalRequest w = withdrawals.findById(id)
                .orElseThrow(() -> new NoSuchElementException("No such withdrawal request"));
        List<AdminWalletDto.Event> history = events.findByRequestIdOrderByCreatedAtAsc(id).stream()
                .map(e -> new AdminWalletDto.Event(e.getFromStatus(), e.getToStatus(), e.getActorName(),
                        e.getActorRole().name(), e.getNote(), e.getCreatedAt()))
                .toList();
        return new AdminWalletDto.WithdrawalDetail(row(w), w.getPlayerNote(), w.getDecisionNote(), w.getInternalNote(),
                w.getApprovedByName(), w.getApprovedAt(), w.getProcessingByName(), w.getProcessingAt(),
                w.getCompletedByName(), w.getCompletedAt(), w.getClosedByName(), w.getClosedAt(),
                w.getHoldTransactionId(), w.getReleaseTransactionId(), w.getPayoutTransactionId(), w.getVersion(),
                history, wallets.playerWallet(w.getUserId()));
    }

    private static AdminWalletDto.WithdrawalRow row(WithdrawalRequest w) {
        String last = switch (w.getStatus()) {
            case APPROVED -> w.getApprovedByName();
            case PROCESSING -> w.getProcessingByName();
            case COMPLETED -> w.getCompletedByName();
            case REJECTED, CANCELLED, FAILED -> w.getClosedByName();
            default -> null;
        };
        return new AdminWalletDto.WithdrawalRow(w.getId(), w.getReference(), w.getUserId(), w.getUsername(),
                w.getMethod().name(), w.getAmount(), w.getPayeeName(), w.getPayeeAccount(), w.getStatus().name(),
                w.getCreatedAt(), w.getUpdatedAt(), last, w.getPaymentReference());
    }

    // ----------------------------------------------------------------------- helpers --

    private void record(WithdrawalRequest w, WithdrawalStatus was, UUID actorId, String actorName, ActorRole role,
                        String note) {
        events.save(new PaymentRequestEvent(RequestType.WITHDRAWAL, w.getId(), was == null ? null : was.name(),
                w.getStatus().name(), actorId, actorName, role, note));
    }

    private static void appendInternal(WithdrawalRequest w, String note, AdminActor admin) {
        if (note == null || note.isBlank()) {
            return;
        }
        String line = "[" + NOTE_TIME.format(Instant.now()) + " UTC, " + admin.username() + "] " + note.trim();
        String all = w.getInternalNote() == null ? line : w.getInternalNote() + "\n" + line;
        w.setInternalNote(all.length() > 1000 ? all.substring(all.length() - 1000) : all);
    }

    private static Map<String, Object> details(WithdrawalRequest w, Map<String, Object> extra) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reference", w.getReference());
        details.put("player", w.getUsername());
        details.put("userId", w.getUserId());
        details.put("method", w.getMethod().name());
        details.put("amount", Money.format(w.getAmount()));
        details.put("payeeAccount", w.getPayeeAccount());
        details.put("status", w.getStatus().name());
        details.putAll(extra);
        return details;
    }

    private WalletDto.Withdrawal toPlayer(WithdrawalRequest w) {
        List<WalletDto.Event> history = events.findByRequestIdOrderByCreatedAtAsc(w.getId()).stream()
                .map(e -> new WalletDto.Event(e.getFromStatus(), e.getToStatus(),
                        e.getActorRole() == ActorRole.PLAYER ? "You" : "TruHoldem",
                        e.getActorRole() == ActorRole.PLAYER ? null : e.getNote(), e.getCreatedAt()))
                .toList();
        return new WalletDto.Withdrawal(w.getId(), w.getReference(), w.getMethod().name(), w.getAmount(),
                w.getPayeeName(), w.getPayeeAccount(), w.getPlayerNote(), w.getStatus().name(), w.getDecisionNote(),
                w.getPaymentReference(), w.getCreatedAt(), w.getUpdatedAt(), history);
    }
}
