package com.truholdem.service;

import java.util.UUID;

/**
 * Who is asking for a tournament action: the signed-in account and whether it is an
 * administrator. Built by the controllers from the authenticated request, never from what
 * the request body says.
 */
public record TournamentActor(UUID userId, String username, boolean admin) {

    public static TournamentActor admin(UUID userId, String username) {
        return new TournamentActor(userId, username, true);
    }

    public static TournamentActor player(UUID userId, String username) {
        return new TournamentActor(userId, username, false);
    }
}
