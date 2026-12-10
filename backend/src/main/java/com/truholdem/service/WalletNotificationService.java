package com.truholdem.service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Tells a player, on their own WebSocket queue ({@code /user/queue/wallet}), that their wallet
 * changed: a deposit or withdrawal moved on, or their balance moved. Sent only once the change has
 * committed -- a rolled-back change says nothing -- and carrying no amounts or balances: the page
 * reads those from the server, so the message cannot show a figure that is not real.
 */
@Service
public class WalletNotificationService {

    private static final Logger log = LoggerFactory.getLogger(WalletNotificationService.class);

    private final ObjectProvider<SimpMessagingTemplate> messaging;

    public WalletNotificationService(ObjectProvider<SimpMessagingTemplate> messaging) {
        this.messaging = messaging;
    }

    /** A request of the player's moved to a new status. */
    public void requestChanged(String username, String requestType, UUID requestId, String reference, String status) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("type", requestType + "_" + status);
        message.put("requestId", requestId);
        message.put("reference", reference);
        message.put("status", status);
        send(username, message);
    }

    /** The player's balance moved for another reason (an adjustment, a buy-in, a cash-out). */
    public void balanceChanged(String username, String reason) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("type", "BALANCE_CHANGED");
        message.put("reason", reason);
        send(username, message);
    }

    private void send(String username, Map<String, Object> message) {
        if (username == null) {
            return;
        }
        Runnable deliver = () -> {
            SimpMessagingTemplate template = messaging.getIfAvailable();
            if (template == null) {
                return;
            }
            try {
                template.convertAndSendToUser(username, "/queue/wallet", message);
            } catch (RuntimeException e) {
                // The page reloads its wallet on its own; a lost nudge costs nothing.
                log.debug("Wallet message to {} not delivered: {}", username, e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    deliver.run();
                }
            });
        } else {
            deliver.run();
        }
    }
}
