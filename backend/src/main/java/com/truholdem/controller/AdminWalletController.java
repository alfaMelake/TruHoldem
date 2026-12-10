package com.truholdem.controller;

import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.truholdem.config.api.ApiV1Config;
import com.truholdem.dto.AdminWalletDto;
import com.truholdem.dto.AdminWalletRequest;
import com.truholdem.model.DepositStatus;
import com.truholdem.model.LedgerTransactionKind;
import com.truholdem.model.PaymentEvidence;
import com.truholdem.model.PaymentMethod;
import com.truholdem.model.ReconciliationRun;
import com.truholdem.model.SettingKey;
import com.truholdem.model.WithdrawalStatus;
import com.truholdem.service.AdminActor;
import com.truholdem.service.DepositService;
import com.truholdem.service.GameAuthorizationService;
import com.truholdem.service.LedgerService;
import com.truholdem.service.PlatformSettingsService;
import com.truholdem.service.ReconciliationService;
import com.truholdem.service.WalletAdjustmentService;
import com.truholdem.service.WalletService;
import com.truholdem.service.WithdrawalService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * The wallet's administration: deposit and withdrawal queues and decisions, players' balances and
 * adjustments, the ledger, reconciliation and the wallet's settings.
 *
 * <p>Administrators only: the ADMIN role is checked here and again by the URL rule in
 * {@code SecurityConfig}. Every action that decides a request or moves money takes its
 * administrator from the signed-in request, carries a reason or note, and is in the audit log.
 * Dates are calendar days in the platform's reporting time zone; amounts are santim.
 */
@RestController
@ApiV1Config
@RequestMapping("/admin/wallet")
@PreAuthorize("hasRole('ADMIN')")
@Validated
@Tag(name = "Wallet administration", description = "Administrators: deposits, withdrawals, balances and the ledger")
@SecurityRequirement(name = "bearerAuth")
public class AdminWalletController {

    private final WalletService wallets;
    private final DepositService deposits;
    private final WithdrawalService withdrawals;
    private final WalletAdjustmentService adjustments;
    private final ReconciliationService reconciliation;
    private final PlatformSettingsService settings;
    private final LedgerService ledger;
    private final GameAuthorizationService authorization;

    public AdminWalletController(WalletService wallets, DepositService deposits, WithdrawalService withdrawals,
                                 WalletAdjustmentService adjustments, ReconciliationService reconciliation,
                                 PlatformSettingsService settings, LedgerService ledger,
                                 GameAuthorizationService authorization) {
        this.wallets = wallets;
        this.deposits = deposits;
        this.withdrawals = withdrawals;
        this.adjustments = adjustments;
        this.reconciliation = reconciliation;
        this.settings = settings;
        this.ledger = ledger;
        this.authorization = authorization;
    }

    private AdminActor actor() {
        UUID id = authorization.getCurrentUserId()
                .orElseThrow(() -> new AccessDeniedException("Sign in as an administrator"));
        String name = authorization.getCurrentUsername()
                .orElseThrow(() -> new AccessDeniedException("Sign in as an administrator"));
        return new AdminActor(id, name);
    }

    private Instant startOf(LocalDate day) {
        return day == null ? null : day.atStartOfDay(ledger.zone()).toInstant();
    }

    private Instant endOf(LocalDate day) {
        return day == null ? null : day.plusDays(1).atStartOfDay(ledger.zone()).toInstant();
    }

    @GetMapping("/queues")
    @Operation(summary = "Requests by status", description = "How many deposits and withdrawals are in each status, and for how much")
    public ResponseEntity<AdminWalletDto.Queues> queues() {
        return ResponseEntity.ok(wallets.queues());
    }

    // ------------------------------------------------------------------------ deposits --

    @GetMapping("/deposits")
    @Operation(summary = "Find deposit requests",
            description = "Newest first. q matches the player, the request reference or the payment reference.")
    public ResponseEntity<AdminWalletDto.Page<AdminWalletDto.DepositRow>> deposits(
            @RequestParam(required = false) Set<DepositStatus> status,
            @RequestParam(required = false) PaymentMethod method,
            @RequestParam(required = false) UUID userId,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return ResponseEntity.ok(deposits.search(status, method, userId, q, startOf(from), endOf(to), page, size));
    }

    @GetMapping("/deposits/{id}")
    @Operation(summary = "One deposit request in full",
            description = "Payment details, attached files, other requests naming the same payment, its history, and the player's balances")
    public ResponseEntity<AdminWalletDto.DepositDetail> deposit(@PathVariable UUID id) {
        return ResponseEntity.ok(deposits.detail(id));
    }

    @GetMapping("/deposits/{id}/evidence/{evidenceId}")
    @Operation(summary = "An attached file", description = "Shown to administrators only; never proof of payment on its own")
    public ResponseEntity<byte[]> evidence(@PathVariable UUID id, @PathVariable UUID evidenceId) {
        PaymentEvidence file = deposits.evidenceFile(id, evidenceId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(file.getContentType()));
        headers.setContentDisposition(ContentDisposition.inline().filename(file.getFileName()).build());
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("Content-Security-Policy", "default-src 'none'; sandbox");
        headers.setCacheControl("private, no-store");
        return ResponseEntity.ok().headers(headers).body(file.getData());
    }

    @PostMapping("/deposits/{id}/approve")
    @Operation(summary = "Approve and credit",
            description = "Credits the player once. Check the payment on the platform's own statement first: a receipt "
                    + "or reference from the player is not proof.")
    public ResponseEntity<AdminWalletDto.DepositDetail> approve(@PathVariable UUID id,
                                                                @Valid @RequestBody AdminWalletRequest.Decision decision) {
        return ResponseEntity.ok(deposits.approve(id, decision, actor()));
    }

    @PostMapping("/deposits/{id}/reject")
    @Operation(summary = "Reject", description = "The note tells the player why. Moves no money.")
    public ResponseEntity<AdminWalletDto.DepositDetail> reject(@PathVariable UUID id,
                                                               @Valid @RequestBody AdminWalletRequest.Decision decision) {
        return ResponseEntity.ok(deposits.reject(id, decision, actor()));
    }

    @PostMapping("/deposits/{id}/reverse")
    @Operation(summary = "Reverse an approved deposit",
            description = "Takes the amount back out of the player's available balance with a new ledger transaction. "
                    + "Refused if they no longer have it available.")
    public ResponseEntity<AdminWalletDto.DepositDetail> reverse(@PathVariable UUID id,
                                                                @Valid @RequestBody AdminWalletRequest.Reverse request) {
        return ResponseEntity.ok(deposits.reverse(id, request, actor()));
    }

    @PostMapping("/deposits/{id}/notes")
    @Operation(summary = "Add an internal note")
    public ResponseEntity<AdminWalletDto.DepositDetail> depositNote(@PathVariable UUID id,
                                                                    @Valid @RequestBody AdminWalletRequest.Note note) {
        return ResponseEntity.ok(deposits.note(id, note.internalNote(), actor()));
    }

    // --------------------------------------------------------------------- withdrawals --

    @GetMapping("/withdrawals")
    @Operation(summary = "Find withdrawal requests",
            description = "Newest first. q matches the player, the request reference, the account or the payment reference.")
    public ResponseEntity<AdminWalletDto.Page<AdminWalletDto.WithdrawalRow>> withdrawals(
            @RequestParam(required = false) Set<WithdrawalStatus> status,
            @RequestParam(required = false) PaymentMethod method,
            @RequestParam(required = false) UUID userId,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return ResponseEntity.ok(withdrawals.search(status, method, userId, q, startOf(from), endOf(to), page, size));
    }

    @GetMapping("/withdrawals/{id}")
    @Operation(summary = "One withdrawal request in full")
    public ResponseEntity<AdminWalletDto.WithdrawalDetail> withdrawal(@PathVariable UUID id) {
        return ResponseEntity.ok(withdrawals.detail(id));
    }

    @PostMapping("/withdrawals/{id}/approve")
    @Operation(summary = "Approve", description = "Pays nothing yet: the amount stays held")
    public ResponseEntity<AdminWalletDto.WithdrawalDetail> approveWithdrawal(
            @PathVariable UUID id, @Valid @RequestBody AdminWalletRequest.Decision decision) {
        return ResponseEntity.ok(withdrawals.approve(id, decision, actor()));
    }

    @PostMapping("/withdrawals/{id}/processing")
    @Operation(summary = "Mark as being paid")
    public ResponseEntity<AdminWalletDto.WithdrawalDetail> processing(
            @PathVariable UUID id, @Valid @RequestBody AdminWalletRequest.Decision decision) {
        return ResponseEntity.ok(withdrawals.markProcessing(id, decision, actor()));
    }

    @PostMapping("/withdrawals/{id}/complete")
    @Operation(summary = "Confirm the payment went through",
            description = "Only once the money has actually been sent and confirmed. Needs the payment's reference.")
    public ResponseEntity<AdminWalletDto.WithdrawalDetail> complete(
            @PathVariable UUID id, @Valid @RequestBody AdminWalletRequest.Complete request) {
        return ResponseEntity.ok(withdrawals.complete(id, request, actor()));
    }

    @PostMapping("/withdrawals/{id}/reject")
    @Operation(summary = "Reject", description = "Gives the held amount back. The note tells the player why.")
    public ResponseEntity<AdminWalletDto.WithdrawalDetail> rejectWithdrawal(
            @PathVariable UUID id, @Valid @RequestBody AdminWalletRequest.Decision decision) {
        return ResponseEntity.ok(withdrawals.reject(id, decision, actor()));
    }

    @PostMapping("/withdrawals/{id}/fail")
    @Operation(summary = "Record a failed payment", description = "Gives the held amount back. The note tells the player why.")
    public ResponseEntity<AdminWalletDto.WithdrawalDetail> fail(
            @PathVariable UUID id, @Valid @RequestBody AdminWalletRequest.Decision decision) {
        return ResponseEntity.ok(withdrawals.fail(id, decision, actor()));
    }

    @PostMapping("/withdrawals/{id}/notes")
    @Operation(summary = "Add an internal note")
    public ResponseEntity<AdminWalletDto.WithdrawalDetail> withdrawalNote(
            @PathVariable UUID id, @Valid @RequestBody AdminWalletRequest.Note note) {
        return ResponseEntity.ok(withdrawals.note(id, note.internalNote(), actor()));
    }

    // ------------------------------------------------------------------ players, ledger --

    @GetMapping("/players")
    @Operation(summary = "Find players' wallets", description = "By part of the username, or exactly by id")
    public ResponseEntity<List<AdminWalletDto.PlayerWallet>> players(@RequestParam String q) {
        return ResponseEntity.ok(wallets.findPlayers(q, 25));
    }

    @GetMapping("/players/{userId}")
    @Operation(summary = "One player's wallet")
    public ResponseEntity<AdminWalletDto.PlayerWallet> player(@PathVariable UUID userId) {
        return ResponseEntity.ok(wallets.playerWallet(userId));
    }

    @PostMapping("/adjustments")
    @Operation(summary = "Credit or debit a player's available balance",
            description = "With a reason, in the ledger and the audit log. A debit can never take the balance below zero.")
    public ResponseEntity<AdminWalletDto.PlayerWallet> adjust(@Valid @RequestBody AdminWalletRequest.Adjustment request) {
        return ResponseEntity.ok(adjustments.adjust(request, actor()));
    }

    @GetMapping("/ledger")
    @Operation(summary = "The ledger", description = "Transactions with their legs, newest first, filtered by whatever is given")
    public ResponseEntity<AdminWalletDto.Page<AdminWalletDto.LedgerRow>> ledger(
            @RequestParam(required = false) UUID transactionId,
            @RequestParam(required = false) UUID userId,
            @RequestParam(required = false) UUID tableId,
            @RequestParam(required = false) Integer hand,
            @RequestParam(required = false) Set<LedgerTransactionKind> kind,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return ResponseEntity.ok(wallets.ledger(transactionId, userId, tableId, hand, kind == null ? EnumSet.noneOf(LedgerTransactionKind.class) : kind,
                startOf(from), endOf(to), page, size));
    }

    @GetMapping("/totals")
    @Operation(summary = "The platform's accounts",
            description = "Rake earned, adjustments, deposits received and withdrawals paid, and what players and tables hold")
    public ResponseEntity<AdminWalletDto.PlatformTotals> totals() {
        return ResponseEntity.ok(wallets.platformTotals());
    }

    // -------------------------------------------------------------------- reconciliation --

    @GetMapping("/reconciliation")
    @Operation(summary = "Latest checks of the books")
    public ResponseEntity<List<AdminWalletDto.ReconciliationRun>> reconciliationRuns(
            @RequestParam(defaultValue = "20") int limit) {
        return ResponseEntity.ok(reconciliation.latest(limit));
    }

    @GetMapping("/reconciliation/{id}")
    @Operation(summary = "One check of the books, with what it found")
    public ResponseEntity<AdminWalletDto.ReconciliationRun> reconciliationRun(@PathVariable UUID id) {
        return ResponseEntity.ok(reconciliation.get(id));
    }

    @PostMapping("/reconciliation/run")
    @Operation(summary = "Check the books now", description = "Reports what does not add up; never changes anything")
    public ResponseEntity<AdminWalletDto.ReconciliationRun> runReconciliation() {
        return ResponseEntity.ok(reconciliation.run(ReconciliationRun.Trigger.MANUAL, actor().username()));
    }

    // -------------------------------------------------------------------------- settings --

    @GetMapping("/settings")
    @Operation(summary = "The platform's settings",
            description = "Wallet and cash-game settings, each with its value, default and who changed it last")
    public ResponseEntity<List<AdminWalletDto.Setting>> settings() {
        Map<SettingKey, String> values = settings.all();
        Map<String, com.truholdem.model.PlatformSetting> stored = new java.util.HashMap<>();
        settings.stored().forEach(s -> stored.put(s.getKey(), s));
        return ResponseEntity.ok(values.entrySet().stream().map(e -> {
            com.truholdem.model.PlatformSetting s = stored.get(e.getKey().key());
            return new AdminWalletDto.Setting(e.getKey().key(), e.getKey().kind().name(), e.getValue(),
                    e.getKey().defaultValue(), e.getKey().description(), settings.serverValue(e.getKey()),
                    s == null ? null : s.getUpdatedAt(), s == null ? null : s.getUpdatedByName());
        }).toList());
    }

    @PutMapping("/settings/{key}")
    @Operation(summary = "Change a setting", description = "Checked, recorded with who changed it, and in the audit log")
    public ResponseEntity<Map<String, String>> changeSetting(@PathVariable String key,
                                                             @Valid @RequestBody AdminWalletRequest.Setting request) {
        SettingKey setting = SettingKey.byKey(key);
        if (setting == null) {
            throw new java.util.NoSuchElementException("No such setting: " + key);
        }
        String stored = settings.change(setting, request.value(), request.reason(), actor());
        return ResponseEntity.ok(Map.of("key", setting.key(), "value", stored));
    }
}
