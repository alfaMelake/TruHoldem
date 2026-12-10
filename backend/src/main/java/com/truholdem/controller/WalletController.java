package com.truholdem.controller;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.truholdem.config.api.ApiV1Config;
import com.truholdem.dto.WalletDto;
import com.truholdem.dto.WalletRequest;
import com.truholdem.service.DepositService;
import com.truholdem.service.GameAuthorizationService;
import com.truholdem.service.WalletService;
import com.truholdem.service.WithdrawalService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * A player's own wallet: balances, history, deposit and withdrawal requests.
 *
 * <p>Every endpoint works on the signed-in account and nobody else's: the account comes from the
 * request's sign-in, never from the URL or the body, so one player cannot read or touch another's
 * wallet. Every amount the server returns is in santim.
 *
 * <p>Requests that create something take an {@code Idempotency-Key} header: the same key again
 * returns what the first one made instead of making a second.
 */
@RestController
@ApiV1Config
@RequestMapping("/wallet")
@Validated
@Tag(name = "Wallet", description = "Your balances, deposits and withdrawals")
@SecurityRequirement(name = "bearerAuth")
public class WalletController {

    private final WalletService wallets;
    private final DepositService deposits;
    private final WithdrawalService withdrawals;
    private final GameAuthorizationService authorization;

    public WalletController(WalletService wallets, DepositService deposits, WithdrawalService withdrawals,
                            GameAuthorizationService authorization) {
        this.wallets = wallets;
        this.deposits = deposits;
        this.withdrawals = withdrawals;
        this.authorization = authorization;
    }

    private UUID me() {
        return authorization.getCurrentUserId()
                .orElseThrow(() -> new AccessDeniedException("You must be signed in to use your wallet"));
    }

    @GetMapping
    @Operation(summary = "Your balances",
            description = "Available (spendable now), held (withdrawals asked for and not yet paid), pending "
                    + "deposits (waiting for approval: not money yet) and at tables. In santim.")
    public ResponseEntity<WalletDto.Summary> summary() {
        return ResponseEntity.ok(wallets.summary(me()));
    }

    @GetMapping("/transactions")
    @Operation(summary = "Your history", description = "Every movement of your money, newest first")
    public ResponseEntity<WalletDto.Page<WalletDto.Transaction>> history(
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return ResponseEntity.ok(wallets.history(me(), page, size));
    }

    @GetMapping("/methods")
    @Operation(summary = "How you can deposit and be paid",
            description = "Deposit methods with the account to pay, withdrawal methods, and the limits")
    public ResponseEntity<WalletDto.Methods> methods() {
        return ResponseEntity.ok(new WalletDto.Methods(deposits.methods(), withdrawals.methods(),
                settingsCount(true), settingsCount(false)));
    }

    private int settingsCount(boolean deposit) {
        return deposit ? deposits.pendingLimit() : withdrawals.pendingLimit();
    }

    // ------------------------------------------------------------------------ deposits --

    @GetMapping("/deposits")
    @Operation(summary = "Your deposit requests", description = "Newest first, with each step of each")
    public ResponseEntity<List<WalletDto.Deposit>> myDeposits(@RequestParam(defaultValue = "25") int limit) {
        return ResponseEntity.ok(deposits.mine(me(), limit));
    }

    @PostMapping("/deposits")
    @Operation(summary = "Tell us about a deposit you have paid",
            description = "Records the request; your balance does not change until an administrator has checked "
                    + "the payment and approved it.")
    public ResponseEntity<WalletDto.Deposit> deposit(@Valid @RequestBody WalletRequest.Deposit request,
                                                     @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        return ResponseEntity.status(HttpStatus.CREATED).body(deposits.create(me(), request, key));
    }

    @PostMapping(path = "/deposits/{id}/evidence", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Attach a receipt",
            description = "A JPEG, PNG or WebP picture or a PDF of at most 2 MB, while the request waits. Up to 3.")
    public ResponseEntity<WalletDto.Deposit> attach(@PathVariable UUID id, @RequestPart("file") MultipartFile file)
            throws IOException {
        return ResponseEntity.ok(deposits.attach(me(), id, file.getOriginalFilename(), file.getBytes()));
    }

    @PostMapping("/deposits/{id}/cancel")
    @Operation(summary = "Withdraw a deposit request that is still waiting")
    public ResponseEntity<WalletDto.Deposit> cancelDeposit(@PathVariable UUID id) {
        return ResponseEntity.ok(deposits.cancel(me(), id));
    }

    // --------------------------------------------------------------------- withdrawals --

    @GetMapping("/withdrawals")
    @Operation(summary = "Your withdrawal requests", description = "Newest first, with each step of each")
    public ResponseEntity<List<WalletDto.Withdrawal>> myWithdrawals(@RequestParam(defaultValue = "25") int limit) {
        return ResponseEntity.ok(withdrawals.mine(me(), limit));
    }

    @PostMapping("/withdrawals")
    @Operation(summary = "Ask to be paid out",
            description = "Sets the amount aside from your available balance at once, so it cannot be spent "
                    + "meanwhile. It is paid after an administrator approves it, or given back if not.")
    public ResponseEntity<WalletDto.Withdrawal> withdraw(@Valid @RequestBody WalletRequest.Withdrawal request,
                                                         @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        return ResponseEntity.status(HttpStatus.CREATED).body(withdrawals.create(me(), request, key));
    }

    @PostMapping("/withdrawals/{id}/cancel")
    @Operation(summary = "Take back a withdrawal request that is still waiting for approval",
            description = "The amount set aside returns to your available balance.")
    public ResponseEntity<WalletDto.Withdrawal> cancelWithdrawal(@PathVariable UUID id) {
        return ResponseEntity.ok(withdrawals.cancel(me(), id));
    }
}
