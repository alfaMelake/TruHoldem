package com.truholdem.domain.event;

import java.util.Map;
import java.util.UUID;

/**
 * Something about a tournament that its players should hear about straight away, but that
 * carries no more than a type and a few facts: a break starting or ending, the tournament
 * being paused or resumed, hand-for-hand play, a rebuy being offered, a player being
 * seated or moved.
 *
 * <p>The milestone events (started, level advanced, eliminated, completed...) keep their
 * own classes because other parts of the system act on their contents; these exist only
 * to be passed on to clients.
 */
public final class TournamentNotice extends TournamentEvent {

    private final String type;
    private final Map<String, Object> data;

    public TournamentNotice(UUID tournamentId, String type, Map<String, Object> data) {
        super(tournamentId);
        this.type = type;
        this.data = data == null ? Map.of() : Map.copyOf(data);
    }

    public String getType() {
        return type;
    }

    public Map<String, Object> getData() {
        return data;
    }
}
