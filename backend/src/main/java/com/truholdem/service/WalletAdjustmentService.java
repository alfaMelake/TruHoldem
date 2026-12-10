package com.truholdem.service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NoSuchElementException;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.truholdem.dto.AdminWalletDto;
import com.truholdem.dto.AdminWalletRequest;
import com.truholdem.exception.InsufficientFundsException;
import com.truholdem.model.LedgerAccountType;
import com.truholdem.model.LedgerTransactionKind;
import com.truholdem.model.Money;
import com.truholdem.model.User;
import com.truholdem.repository.UserRepository;

/**
 * An administrator adding to or taking from a player's available balance: to put right a mistake
 * the system cannot see, or a goodwill credit. Never silent:
 * <ul>
 *   <li>a reason is required, and goes into the ledger transaction and the audit log;</li>
 *   <li>the money moves between the player and the platform's adjustments account, so every
 *       adjustment ever made adds up there;</li>
 *   <li>the client's key names the adjustment, so a click sent twice adjusts once;</li>
 *   <li>a debit can never take the available balance below zero.</li>
 * </ul>
 */
@Service
@Transactional
public class WalletAdjustmentService {

    private final LedgerService ledger;
    private final UserRepository users;
    private final AdminAuditService audit;
    private final WalletNotificationService notifications;
    private final WalletService wallets;

    public WalletAdjustmentService(LedgerService ledger, UserRepository users, AdminAuditService audit,
                                   WalletNotificationService notifications, WalletService wallets) {
        this.ledger = ledger;
        this.users = users;
        this.audit = audit;
        this.notifications = notifications;
        this.wallets = wallets;
    }

    public AdminWalletDto.PlayerWallet adjust(AdminWalletRequest.Adjustment request, AdminActor admin) {
        User user = users.findById(request.userId()).orElseThrow(() -> new NoSuchElementException("No such player"));
        long amount = Money.parseBirr(request.amount());
        boolean credit = "CREDIT".equals(request.direction());
        String reason = request.reason().trim();
        String key = DepositService.cleanKey(request.clientKey());
        if (key == null) {
            throw new IllegalArgumentException("Send a key for this adjustment");
        }

        LedgerService.PlayerAccounts player = ledger.lockPlayer(user.getId());
        LedgerService.Posting posting = ledger.posting(credit ? LedgerTransactionKind.ADMIN_CREDIT
                        : LedgerTransactionKind.ADMIN_DEBIT, "adjustment:" + admin.userId() + ":" + key)
                .user(user.getId())
                .admin(admin)
                .memo(reason);
        if (credit) {
            posting.move(ledger.platform(LedgerAccountType.HOUSE_ADJUSTMENTS), player.available(), amount);
        } else {
            posting.move(player.available(), ledger.platform(LedgerAccountType.HOUSE_ADJUSTMENTS), amount);
        }
        LedgerService.Posted posted;
        try {
            posted = ledger.post(posting);
        } catch (InsufficientFundsException e) {
            throw new IllegalStateException(user.getUsername() + " has " + Money.format(e.getAvailable())
                    + " birr available; a debit of " + Money.format(amount) + " birr would take it below zero. "
                    + "Nothing was changed.");
        }
        if (!posted.replay()) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("player", user.getUsername());
            details.put("direction", credit ? "CREDIT" : "DEBIT");
            details.put("amount", Money.format(amount));
            details.put("availableAfter", Money.format(player.available().getBalance()));
            details.put("ledgerTransaction", posted.transaction().getId());
            audit.record(admin, credit ? "WALLET_CREDITED" : "WALLET_DEBITED", "WALLET", user.getId(), reason, details);
            notifications.balanceChanged(user.getUsername(), "ADJUSTMENT");
        }
        return wallets.playerWallet(user.getId());
    }
}
