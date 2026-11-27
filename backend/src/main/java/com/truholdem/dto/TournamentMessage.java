package com.truholdem.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * A tournament event as clients receive it.
 *
 * @param sequence the event's number within its tournament (0 for a private notice): a
 *                 client holding a state at a higher number ignores the message
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TournamentMessage(
    String type,
    UUID tournamentId,
    Map<String, Object> data,
    Instant timestamp,
    long sequence
) {
    public static TournamentMessage of(String type, UUID tournamentId, Map<String, Object> data, long sequence) {
        return new TournamentMessage(type, tournamentId, data, Instant.now(), sequence);
    }
}
