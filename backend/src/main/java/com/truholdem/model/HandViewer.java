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
        return played(seat.getUserId(), seat.getPlayerName());
    }

    /** Whether the seat played by this account (or, for a seat from before it was kept, this name) was theirs. */
    public boolean played(UUID seatUserId, String seatName) {
        return seatUserId != null
                ? seatUserId.equals(userId)
                : username != null && username.equals(seatName);
    }
}
