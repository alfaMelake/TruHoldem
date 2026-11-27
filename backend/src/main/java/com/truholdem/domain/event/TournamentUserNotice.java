package com.truholdem.domain.event;

import java.util.Map;
import java.util.UUID;

/**
 * A message for one player about their own part in a tournament -- registered, the
 * tournament has started, moved to another table, out in a place, offered a rebuy. Sent to
 * that player's private queue wherever they are in the app; not numbered, not broadcast.
 */
public final class TournamentUserNotice extends TournamentEvent {

    private final String username;
    private final String type;
    private final Map<String, Object> data;

    public TournamentUserNotice(UUID tournamentId, String username, String type, Map<String, Object> data) {
        super(tournamentId);
        this.username = username;
        this.type = type;
        this.data = data == null ? Map.of() : Map.copyOf(data);
    }

    public String getUsername() {
        return username;
    }

    public String getType() {
        return type;
    }

    public Map<String, Object> getData() {
        return data;
    }
}
