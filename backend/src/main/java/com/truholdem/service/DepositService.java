package com.truholdem.service;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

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
import com.truholdem.exception.InsufficientFundsException;
import com.truholdem.model.DepositRequest;
import com.truholdem.model.DepositStatus;
import com.truholdem.model.LedgerAccountType;
import com.truholdem.model.LedgerTransactionKind;
import com.truholdem.model.Money;
import com.truholdem.model.PaymentEvidence;
import com.truholdem.model.PaymentMethod;
import com.truholdem.model.PaymentRequestEvent;
import com.truholdem.model.PaymentRequestEvent.ActorRole;
import com.truholdem.model.PaymentRequestEvent.RequestType;
import com.truholdem.model.SettingKey;
import com.truholdem.model.User;
import com.truholdem.repository.DepositRequestRepository;
import com.truholdem.repository.PaymentEvidenceRepository;
import com.truholdem.repository.PaymentRequestEventRepository;
import com.truholdem.repository.UserRepository;

/**
 * Deposits: a player says they have paid the platform; an administrator checks the payment on the
 * platform's own statement and approves or rejects the request.
 *
 * <ul>
 *   <li>Submitting a request moves no money. Only {@link #approve} credits the wallet: it locks the
 *       request, checks it is still waiting, posts the deposit to the ledger under the key
 *       {@code deposit:<id>}, and marks it approved -- all in one transaction. Two administrators
 *       pressing approve at once, or one pressing it twice, credit it once; the second is told who
 *       decided it.</li>
 *   <li>One payment is credited once: its method and reference are unique among approved
 *       requests, and a player cannot submit a payment that has already been credited.</li>
 *   <li>A rejected or cancelled request never touched the wallet. An approved one can only be
 *       undone by a reversal, a new ledger transaction, never by editing anything.</li>
 *   <li>Every decision is written to the request's history and the audit log, in the same
 *       transaction, and the player is told once it has committed.</li>
 * </ul>
 */
@Service
@Transactional
public class DepositService {

    /** How many files a request may carry. */
    public static final int MAX_EVIDENCE_FILES = 3;

    private static final DateTimeFormatter NOTE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneOffset.UTC);

    private final DepositRequestRepository deposits;
    private final PaymentEvidenceRepository evidence;
    private final PaymentRequestEventRepository events;
    private final UserRepository users;
    private final LedgerService ledger;
    private final PlatformSettingsService settings;
    private final AdminAuditService audit;
    private final WalletNotificationService notifications;
    private final WalletService wallets;

    public DepositService(DepositRequestRepository deposits, PaymentEvidenceRepository evidence,
                          PaymentRequestEventRepository events, UserRepository users, LedgerService ledger,
                          PlatformSettingsService settings, AdminAuditService audit,
                          WalletNotificationService notifications, WalletService wallets) {
        this.deposits = deposits;
        this.evidence = evidence;
        this.events = events;
        this.users = users;
        this.ledger = ledger;
        this.settings = settings;
        this.audit = audit;
        this.notifications = notifications;
        this.wallets = wallets;
    }

    // ------------------------------------------------------------------------- players --

    /** The ways a player can deposit now: only those whose receiving account has been set. */
    @Transactional(readOnly = true)
    public List<WalletDto.DepositMethod> methods() {
        long min = settings.getLong(SettingKey.DEPOSIT_MIN);
        long max = settings.getLong(SettingKey.DEPOSIT_MAX);
        List<WalletDto.DepositMethod> methods = new ArrayList<>();
        for (PaymentMethod method : PaymentMethod.values()) {
            String account = settings.get(accountSetting(method));
            if (account != null && !account.isBlank()) {
                methods.add(new WalletDto.DepositMethod(method.name(), method.getLabel(), account,
                        settings.get(nameSetting(method)), min, max));
            }
        }
        return methods;
    }

    /** How many deposit requests a player may have waiting at once. */
    @Transactional(readOnly = true)
    public int pendingLimit() {
        return settings.getInt(SettingKey.DEPOSIT_PENDING_LIMIT);
    }

    private static SettingKey accountSetting(PaymentMethod method) {
        return method == PaymentMethod.TELEBIRR ? SettingKey.DEPOSIT_TELEBIRR_ACCOUNT : SettingKey.DEPOSIT_CBE_ACCOUNT;
    }

    private static SettingKey nameSetting(PaymentMethod method) {
        return method == PaymentMethod.TELEBIRR ? SettingKey.DEPOSIT_TELEBIRR_NAME : SettingKey.DEPOSIT_CBE_NAME;
    }

    /**
     * Records a player's deposit request. Moves no money.
     *
     * @param clientKey the client's key for this submission: the same key again returns the same
     *                  request instead of making a second one
     */
    public WalletDto.Deposit create(UUID userId, WalletRequest.Deposit request, String clientKey) {
        User user = activeUser(userId);
        String key = cleanKey(clientKey);
        if (key != null) {
            DepositRequest earlier = deposits.findByUserIdAndClientKey(userId, key).orElse(null);
            if (earlier != null) {
                return toPlayer(earlier);
            }
        }
        PaymentMethod method = request.method();
        String receiving = settings.get(accountSetting(method));
        if (receiving == null || receiving.isBlank()) {
            throw new IllegalArgumentException("Deposits by " + method.getLabel() + " are not available yet");
        }
        long amount = Money.parseBirr(request.amount());
        long min = settings.getLong(SettingKey.DEPOSIT_MIN);
        long max = settings.getLong(SettingKey.DEPOSIT_MAX);
        if (amount < min) {
            throw new IllegalArgumentException("The smallest deposit is " + Money.format(min) + " birr");
        }
        if (max > 0 && amount > max) {
            throw new IllegalArgumentException("The largest deposit is " + Money.format(max) + " birr");
        }
        String reference = PaymentMethod.normalizeReference(request.providerReference());
        String payerAccount = method.normalizeAccount(request.payerAccount());

        // One request at a time per player, so the limit below cannot be raced past.
        ledger.lockPlayer(userId);

        if (deposits.findByApprovedPaymentKey(method.paymentKey(reference)).isPresent()) {
            throw new IllegalStateException("A payment with this reference has already been credited");
        }
        boolean alreadyAsked = deposits.findByMethodAndProviderReference(method, reference).stream()
                .anyMatch(d -> d.getUserId().equals(userId) && d.getStatus() == DepositStatus.PENDING);
        if (alreadyAsked) {
            throw new IllegalStateException("You have already sent a request for this payment; it is waiting for review");
        }
        int limit = settings.getInt(SettingKey.DEPOSIT_PENDING_LIMIT);
        if (deposits.countByUserIdAndStatus(userId, DepositStatus.PENDING) >= limit) {
            throw new IllegalStateException("You have " + limit + " deposit request" + (limit == 1 ? "" : "s")
                    + " waiting for review. Wait for a decision before sending another.");
        }

        DepositRequest deposit = new DepositRequest(userId, user.getUsername(), method, amount, reference);
        deposit.setPayerName(trimmed(request.payerName(), 100));
        deposit.setPayerAccount(payerAccount);
        deposit.setPlayerNote(trimmed(request.note(), 500));
        deposit.setClientKey(key);
        deposits.save(deposit);
        record(deposit, null, userId, user.getUsername(), ActorRole.PLAYER, null);
        notifications.requestChanged(user.getUsername(), "DEPOSIT", deposit.getId(), deposit.getReference(),
                deposit.getStatus().name());
        return toPlayer(deposit);
    }

    /**
     * Attaches a receipt or screenshot to the player's own request while it waits.
     *
     * @throws IllegalArgumentException for an empty, too large or unrecognised file
     */
    public WalletDto.Deposit attach(UUID userId, UUID depositId, String fileName, byte[] data) {
        DepositRequest deposit = deposits.findForUpdate(depositId)
                .filter(d -> d.getUserId().equals(userId))
                .orElseThrow(() -> new NoSuchElementException("No such deposit request"));
        if (deposit.getStatus() != DepositStatus.PENDING) {
            throw new IllegalStateException("Files can only be added while the request is waiting for review");
        }
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("The file is empty");
        }
        if (data.length > PaymentEvidence.MAX_BYTES) {
            throw new IllegalArgumentException("A file can be at most " + (PaymentEvidence.MAX_BYTES / (1024 * 1024)) + " MB");
        }
        if (evidence.countByDepositId(depositId) >= MAX_EVIDENCE_FILES) {
            throw new IllegalStateException("A request can carry at most " + MAX_EVIDENCE_FILES + " files");
        }
        String type = detectType(data);
        if (type == null) {
            throw new IllegalArgumentException("Only pictures (JPEG, PNG, WebP) and PDF files can be attached");
        }
        String sha = sha256(data);
        if (evidence.existsByDepositIdAndSha256(depositId, sha)) {
            throw new IllegalStateException("That file is already attached");
        }
        evidence.save(new PaymentEvidence(depositId, cleanFileName(fileName), type, data, sha));
        return toPlayer(deposit);
    }

    /** The player withdraws their own request while it waits. */
    public WalletDto.Deposit cancel(UUID userId, UUID depositId) {
        DepositRequest deposit = deposits.findForUpdate(depositId)
                .filter(d -> d.getUserId().equals(userId))
                .orElseThrow(() -> new NoSuchElementException("No such deposit request"));
        DepositStatus was = deposit.moveTo(DepositStatus.CANCELLED);
        record(deposit, was, userId, deposit.getUsername(), ActorRole.PLAYER, "Cancelled by the player");
        notifications.requestChanged(deposit.getUsername(), "DEPOSIT", deposit.getId(), deposit.getReference(),
                deposit.getStatus().name());
        return toPlayer(deposit);
    }

    /** The player's own requests, newest first. */
    @Transactional(readOnly = true)
    public List<WalletDto.Deposit> mine(UUID userId, int limit) {
        return deposits.findByUserIdOrderByCreatedAtDesc(userId, PageRequest.of(0, Math.max(1, Math.min(limit, 100))))
                .stream().map(this::toPlayer).toList();
    }

    // ------------------------------------------------------------------ administrators --

    /**
     * Approves a waiting request and credits the player: once, whoever presses approve and however
     * often.
     *
     * @throws IllegalStateException if it is no longer waiting, has changed since the administrator
     *                               looked, or its payment was already credited by another request
     */
    public AdminWalletDto.DepositDetail approve(UUID depositId, AdminWalletRequest.Decision decision, AdminActor admin) {
        DepositRequest deposit = lockedForDecision(depositId, decision == null ? null : decision.expectedVersion());
        if (deposit.getStatus() != DepositStatus.PENDING) {
            deposit.moveTo(DepositStatus.APPROVED); // refuses, naming who decided it
        }
        // Money is credited on the administrator's word that it arrived: what they checked is the
        // approval's reason in the audit log (decision B-3).
        String checked = requiredInternalNote(decision,
                "Say how you checked that the payment arrived: it is recorded in the audit log");
        String paymentKey = deposit.getMethod().paymentKey(deposit.getProviderReference());
        deposits.findByApprovedPaymentKey(paymentKey)
                .filter(other -> !other.getId().equals(depositId))
                .ifPresent(other -> {
                    throw new IllegalStateException("This payment was already credited by deposit " + other.getReference()
                            + "; reject this request instead");
                });
        if (users.findById(deposit.getUserId()).isEmpty()) {
            throw new IllegalStateException("The player's account no longer exists; this deposit cannot be credited");
        }

        LedgerService.PlayerAccounts player = ledger.lockPlayer(deposit.getUserId());
        LedgerService.Posted posted = ledger.post(ledger.posting(LedgerTransactionKind.DEPOSIT, "deposit:" + depositId)
                .move(ledger.platform(LedgerAccountType.DEPOSIT_CLEARING), player.available(), deposit.getAmount())
                .user(deposit.getUserId())
                .deposit(depositId)
                .admin(admin)
                .providerReference(paymentKey)
                .memo("Deposit " + deposit.getReference() + " by " + deposit.getMethod().getLabel()));

        DepositStatus was = deposit.moveTo(DepositStatus.APPROVED);
        deposit.decidedBy(admin.userId(), admin.username());
        deposit.setApprovedPaymentKey(paymentKey);
        deposit.setLedgerTransactionId(posted.transaction().getId());
        if (decision != null) {
            deposit.setDecisionNote(trimmed(decision.note(), 500));
            appendInternal(deposit, decision.internalNote(), admin);
        }
        record(deposit, was, admin.userId(), admin.username(), ActorRole.ADMIN, deposit.getDecisionNote());
        audit.record(admin, "DEPOSIT_APPROVED", "DEPOSIT", depositId, checked,
                details(deposit, Map.of("ledgerTransaction", posted.transaction().getId())));
        notifications.requestChanged(deposit.getUsername(), "DEPOSIT", depositId, deposit.getReference(),
                deposit.getStatus().name());
        return written(deposit);
    }

    /** Rejects a waiting request. The player must be told why. Moves no money. */
    public AdminWalletDto.DepositDetail reject(UUID depositId, AdminWalletRequest.Decision decision, AdminActor admin) {
        if (decision == null || decision.note() == null || decision.note().isBlank()) {
            throw new IllegalArgumentException("Tell the player why the deposit is rejected");
        }
        DepositRequest deposit = lockedForDecision(depositId, decision.expectedVersion());
        DepositStatus was = deposit.moveTo(DepositStatus.REJECTED);
        deposit.decidedBy(admin.userId(), admin.username());
        deposit.setDecisionNote(trimmed(decision.note(), 500));
        appendInternal(deposit, decision.internalNote(), admin);
        record(deposit, was, admin.userId(), admin.username(), ActorRole.ADMIN, deposit.getDecisionNote());
        audit.record(admin, "DEPOSIT_REJECTED", "DEPOSIT", depositId, deposit.getDecisionNote(), details(deposit, Map.of()));
        notifications.requestChanged(deposit.getUsername(), "DEPOSIT", depositId, deposit.getReference(),
                deposit.getStatus().name());
        return written(deposit);
    }

    /**
     * Undoes an approved deposit whose payment turned out not to be real: a new ledger transaction
     * taking the amount back out of the player's available balance. Refused if the player no
     * longer has that much available -- the money has been played or held -- and nothing changes.
     */
    public AdminWalletDto.DepositDetail reverse(UUID depositId, AdminWalletRequest.Reverse request, AdminActor admin) {
        DepositRequest deposit = lockedForDecision(depositId, request.expectedVersion());
        if (deposit.getStatus() != DepositStatus.APPROVED) {
            deposit.moveTo(DepositStatus.REVERSED); // refuses with the reason
        }
        LedgerService.PlayerAccounts player = ledger.lockPlayer(deposit.getUserId());
        LedgerService.Posted posted;
        try {
            posted = ledger.post(ledger.posting(LedgerTransactionKind.DEPOSIT_REVERSAL, "deposit-reversal:" + depositId)
                    .move(player.available(), ledger.platform(LedgerAccountType.DEPOSIT_CLEARING), deposit.getAmount())
                    .user(deposit.getUserId())
                    .deposit(depositId)
                    .reverses(deposit.getLedgerTransactionId())
                    .admin(admin)
                    .memo("Deposit " + deposit.getReference() + " reversed: " + request.reason().trim()));
        } catch (InsufficientFundsException e) {
            throw new IllegalStateException("The player has " + Money.format(e.getAvailable())
                    + " birr available; reversing this deposit needs " + Money.format(e.getRequested())
                    + " birr. Nothing was changed.");
        }
        DepositStatus was = deposit.moveTo(DepositStatus.REVERSED);
        deposit.setReversalTransactionId(posted.transaction().getId());
        deposit.setDecisionNote(trimmed(request.reason(), 500));
        record(deposit, was, admin.userId(), admin.username(), ActorRole.ADMIN, request.reason().trim());
        audit.record(admin, "DEPOSIT_REVERSED", "DEPOSIT", depositId, request.reason().trim(),
                details(deposit, Map.of("ledgerTransaction", posted.transaction().getId())));
        notifications.requestChanged(deposit.getUsername(), "DEPOSIT", depositId, deposit.getReference(),
                deposit.getStatus().name());
        return written(deposit);
    }

    /** Adds an internal note, kept with who wrote it and when. */
    public AdminWalletDto.DepositDetail note(UUID depositId, String note, AdminActor admin) {
        DepositRequest deposit = deposits.findForUpdate(depositId)
                .orElseThrow(() -> new NoSuchElementException("No such deposit request"));
        appendInternal(deposit, note, admin);
        audit.record(admin, "DEPOSIT_NOTE", "DEPOSIT", depositId, trimmed(note, 500), Map.of());
        return written(deposit);
    }

    private DepositRequest lockedForDecision(UUID depositId, Long expectedVersion) {
        DepositRequest deposit = deposits.findForUpdate(depositId)
                .orElseThrow(() -> new NoSuchElementException("No such deposit request"));
        if (expectedVersion != null && !expectedVersion.equals(deposit.getVersion())) {
            throw new IllegalStateException("Deposit " + deposit.getReference()
                    + " has changed since you opened it. Reload it and decide again.");
        }
        return deposit;
    }

    /** Requests, newest first, filtered by whatever is given. */
    @Transactional(readOnly = true)
    public AdminWalletDto.Page<AdminWalletDto.DepositRow> search(Collection<DepositStatus> statuses, PaymentMethod method,
                                                               UUID userId, String text, Instant from, Instant to,
                                                               int page, int size) {
        Specification<DepositRequest> spec = (root, query, cb) -> cb.conjunction();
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
                    cb.like(cb.lower(root.get("providerReference")), like)));
        }
        if (from != null) {
            spec = spec.and((root, query, cb) -> cb.greaterThanOrEqualTo(root.get("createdAt"), from));
        }
        if (to != null) {
            spec = spec.and((root, query, cb) -> cb.lessThan(root.get("createdAt"), to));
        }
        Page<DepositRequest> found = deposits.findAll(spec, PageRequest.of(Math.max(0, page),
                Math.max(1, Math.min(size, WalletService.MAX_PAGE)), Sort.by(Sort.Order.desc("createdAt"))));
        Map<UUID, Integer> files = evidenceCounts(found.getContent());
        Set<String> seenTwice = referencesSeenTwice(found.getContent());
        List<AdminWalletDto.DepositRow> rows = found.getContent().stream()
                .map(d -> row(d, files.getOrDefault(d.getId(), 0), seenTwice.contains(d.getMethod().paymentKey(d.getProviderReference()))))
                .toList();
        return new AdminWalletDto.Page<>(rows, found.getNumber(), found.getSize(), found.getTotalElements());
    }

    /** Everything a reviewer needs to decide one request. */
    @Transactional(readOnly = true)
    public AdminWalletDto.DepositDetail detail(UUID depositId) {
        DepositRequest deposit = deposits.findById(depositId)
                .orElseThrow(() -> new NoSuchElementException("No such deposit request"));
        List<AdminWalletDto.Evidence> files = evidence.listFor(depositId).stream()
                .map(r -> new AdminWalletDto.Evidence((UUID) r[0], (String) r[1], (String) r[2], ((Number) r[3]).intValue(),
                        (Instant) r[4]))
                .toList();
        List<DepositRequest> same = deposits.findByMethodAndProviderReference(deposit.getMethod(), deposit.getProviderReference())
                .stream().filter(d -> !d.getId().equals(depositId)).toList();
        Map<UUID, Integer> sameFiles = evidenceCounts(same);
        List<AdminWalletDto.DepositRow> sameRows = same.stream()
                .map(d -> row(d, sameFiles.getOrDefault(d.getId(), 0), true)).toList();
        return new AdminWalletDto.DepositDetail(row(deposit, files.size(), !same.isEmpty()), deposit.getPayerName(),
                deposit.getPayerAccount(), deposit.getPlayerNote(), deposit.getDecisionNote(), deposit.getInternalNote(),
                deposit.getLedgerTransactionId(), deposit.getReversalTransactionId(), deposit.getVersion(), files, sameRows,
                adminEvents(depositId), wallets.playerWallet(deposit.getUserId()));
    }

    /** One attached file, for an administrator to look at. */
    @Transactional(readOnly = true)
    public PaymentEvidence evidenceFile(UUID depositId, UUID evidenceId) {
        return evidence.findById(evidenceId)
                .filter(e -> e.getDepositId().equals(depositId))
                .orElseThrow(() -> new NoSuchElementException("No such file"));
    }

    // ----------------------------------------------------------------------- helpers --

    private User activeUser(UUID userId) {
        User user = users.findById(userId).orElseThrow(() -> new NoSuchElementException("No such account"));
        if (!user.isActive()) {
            throw new IllegalStateException("This account is not active");
        }
        return user;
    }

    private void record(DepositRequest deposit, DepositStatus was, UUID actorId, String actorName, ActorRole role,
                        String note) {
        events.save(new PaymentRequestEvent(RequestType.DEPOSIT, deposit.getId(), was == null ? null : was.name(),
                deposit.getStatus().name(), actorId, actorName, role, note));
    }

    private static void appendInternal(DepositRequest deposit, String note, AdminActor admin) {
        if (note == null || note.isBlank()) {
            return;
        }
        String line = "[" + NOTE_TIME.format(Instant.now()) + " UTC, " + admin.username() + "] " + note.trim();
        String all = deposit.getInternalNote() == null ? line : deposit.getInternalNote() + "\n" + line;
        deposit.setInternalNote(all.length() > 1000 ? all.substring(all.length() - 1000) : all);
    }

    private static Map<String, Object> details(DepositRequest d, Map<String, Object> extra) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reference", d.getReference());
        details.put("player", d.getUsername());
        details.put("userId", d.getUserId());
        details.put("method", d.getMethod().name());
        details.put("amount", Money.format(d.getAmount()));
        details.put("providerReference", d.getProviderReference());
        details.put("status", d.getStatus().name());
        details.putAll(extra);
        return details;
    }

    private Map<UUID, Integer> evidenceCounts(List<DepositRequest> found) {
        Map<UUID, Integer> counts = new LinkedHashMap<>();
        if (found.isEmpty()) {
            return counts;
        }
        for (Object[] row : evidence.countsFor(found.stream().map(DepositRequest::getId).toList())) {
            counts.put((UUID) row[0], ((Number) row[1]).intValue());
        }
        return counts;
    }

    /**
     * The request as it now stands, written first so its version is the one a further decision
     * must name.
     */
    private AdminWalletDto.DepositDetail written(DepositRequest deposit) {
        deposits.saveAndFlush(deposit);
        return detail(deposit.getId());
    }

    /** Payment keys among these requests that more than one request names. */
    private Set<String> referencesSeenTwice(List<DepositRequest> found) {
        if (found.isEmpty()) {
            return Set.of();
        }
        Set<String> references = found.stream().map(DepositRequest::getProviderReference).collect(Collectors.toSet());
        Map<String, Long> counts = deposits.findByProviderReferenceIn(references).stream()
                .collect(Collectors.groupingBy(d -> d.getMethod().paymentKey(d.getProviderReference()), Collectors.counting()));
        return counts.entrySet().stream().filter(e -> e.getValue() > 1).map(Map.Entry::getKey).collect(Collectors.toSet());
    }

    private static AdminWalletDto.DepositRow row(DepositRequest d, int files, boolean seenElsewhere) {
        return new AdminWalletDto.DepositRow(d.getId(), d.getReference(), d.getUserId(), d.getUsername(),
                d.getMethod().name(), d.getAmount(), d.getProviderReference(), d.getStatus().name(), d.getCreatedAt(),
                d.getDecidedByName(), d.getDecidedAt(), files, seenElsewhere);
    }

    private List<AdminWalletDto.Event> adminEvents(UUID requestId) {
        return events.findByRequestIdOrderByCreatedAtAsc(requestId).stream()
                .map(e -> new AdminWalletDto.Event(e.getFromStatus(), e.getToStatus(), e.getActorName(),
                        e.getActorRole().name(), e.getNote(), e.getCreatedAt()))
                .toList();
    }

    private WalletDto.Deposit toPlayer(DepositRequest d) {
        List<WalletDto.Event> history = events.findByRequestIdOrderByCreatedAtAsc(d.getId()).stream()
                .map(e -> new WalletDto.Event(e.getFromStatus(), e.getToStatus(),
                        e.getActorRole() == ActorRole.PLAYER ? "You" : "TruHoldem",
                        e.getActorRole() == ActorRole.PLAYER ? null : e.getNote(), e.getCreatedAt()))
                .toList();
        return new WalletDto.Deposit(d.getId(), d.getReference(), d.getMethod().name(), d.getAmount(),
                d.getProviderReference(), d.getPayerName(), d.getPayerAccount(), d.getPlayerNote(), d.getStatus().name(),
                d.getDecisionNote(), d.getCreatedAt(), d.getDecidedAt(), (int) evidence.countByDepositId(d.getId()), history);
    }

    static String trimmed(String text, int max) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String t = text.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    /**
     * The administrator's internal note on a decision, which that decision requires: it is the
     * reason recorded in the audit log.
     *
     * @throws IllegalArgumentException with this message when there is none
     */
    static String requiredInternalNote(AdminWalletRequest.Decision decision, String message) {
        String note = decision == null ? null : trimmed(decision.internalNote(), 500);
        if (note == null) {
            throw new IllegalArgumentException(message);
        }
        return note;
    }

    static String cleanKey(String clientKey) {
        if (clientKey == null || clientKey.isBlank()) {
            return null;
        }
        String key = clientKey.trim();
        if (key.length() > 64 || !key.matches("[A-Za-z0-9\\-_]+")) {
            throw new IllegalArgumentException("The request key must be up to 64 letters, digits, dashes or underscores");
        }
        return key;
    }

    /** JPEG, PNG, WebP or PDF, recognised by the file's first bytes, never by its name. */
    static String detectType(byte[] data) {
        if (data.length >= 3 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8 && (data[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (data.length >= 8 && (data[0] & 0xFF) == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G'
                && data[4] == 0x0D && data[5] == 0x0A && data[6] == 0x1A && data[7] == 0x0A) {
            return "image/png";
        }
        if (data.length >= 12 && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') {
            return "image/webp";
        }
        if (data.length >= 5 && data[0] == '%' && data[1] == 'P' && data[2] == 'D' && data[3] == 'F' && data[4] == '-') {
            return "application/pdf";
        }
        return null;
    }

    private static String cleanFileName(String name) {
        if (name == null || name.isBlank()) {
            return "file";
        }
        String base = name.replace('\\', '/');
        base = base.substring(base.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._\\- ]", "_").trim();
        if (base.isEmpty()) {
            return "file";
        }
        return base.length() > 120 ? base.substring(base.length() - 120) : base;
    }

    private static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    /** For the reconciliation: approved requests, and the ids of their ledger transactions. */
    @Transactional(readOnly = true)
    List<DepositRequest> settledRequests() {
        return deposits.findByStatusIn(Set.of(DepositStatus.APPROVED, DepositStatus.REVERSED));
    }

    static boolean same(Object a, Object b) {
        return Objects.equals(a, b);
    }
}
