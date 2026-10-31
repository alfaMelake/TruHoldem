package com.truholdem.exception;

/** A player is sending chat messages faster than the table allows. */
public class ChatRateLimitedException extends RuntimeException {

    public ChatRateLimitedException(String message) {
        super(message);
    }
}
