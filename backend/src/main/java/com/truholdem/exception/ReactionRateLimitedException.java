package com.truholdem.exception;

/** A player is sending emotes or throwables faster than the table allows. */
public class ReactionRateLimitedException extends RuntimeException {

    public ReactionRateLimitedException(String message) {
        super(message);
    }
}
