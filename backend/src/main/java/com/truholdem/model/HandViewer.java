package com.truholdem.model;

import com.truholdem.model.HandHistory.HandHistoryPlayer;

import java.util.UUID;

/**
 * Who is looking at a hand that has been played.
 *
 * <p>A hand remembers the account behind each seat. Hands from before it did have only the
 * name, which is the account's own.
 */
public record HandViewer(UUID userId, String username) {

    /** Whether a seat in the hand was theirs. */
    public boolean played(HandHistoryPlayer seat) {
        return seat.getUserId() != null
                ? seat.getUserId().equals(userId)
                : username != null && username.equals(seat.getPlayerName());
    }
}
