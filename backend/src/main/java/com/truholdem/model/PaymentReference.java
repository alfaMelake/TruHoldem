package com.truholdem.model;

import java.security.SecureRandom;

/**
 * The reference a player and an administrator use to talk about one request: {@code DEP-7K3Q9XHM}
 * for a deposit, {@code WDR-...} for a withdrawal. Random, so it says nothing about how many
 * requests there are, and written without letters that are easily confused (no 0/O, 1/I/L).
 */
public final class PaymentReference {

    private static final String ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
    private static final int LENGTH = 8;
    private static final SecureRandom RANDOM = new SecureRandom();

    private PaymentReference() {
    }

    public static String deposit() {
        return next("DEP");
    }

    public static String withdrawal() {
        return next("WDR");
    }

    private static String next(String prefix) {
        StringBuilder reference = new StringBuilder(prefix).append('-');
        for (int i = 0; i < LENGTH; i++) {
            reference.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return reference.toString();
    }
}
