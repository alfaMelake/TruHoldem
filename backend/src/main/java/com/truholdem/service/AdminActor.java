package com.truholdem.service;

import java.util.UUID;

/**
 * The administrator taking an action: built by a controller from the signed-in request, never from
 * anything the request body says. Recorded on every audit entry and every ledger transaction an
 * administrator causes.
 */
public record AdminActor(UUID userId, String username) {

    public AdminActor {
        if (userId == null || username == null || username.isBlank()) {
            throw new IllegalArgumentException("An administrative action needs a signed-in administrator");
        }
    }
}
