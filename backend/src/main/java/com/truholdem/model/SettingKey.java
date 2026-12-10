package com.truholdem.model;

import java.util.Locale;

/**
 * The settings administrators can change, each with its kind, its default and its limits. A value
 * is checked here before it is stored, so a stored value is always one the platform can use.
 *
 * <p>Money is kept in santim and written in birr ("150.50"); a money limit of 0 means "no limit".
 */
public enum SettingKey {

    // ------------------------------------------------------------------ wallet: deposits --
    DEPOSIT_TELEBIRR_ACCOUNT("wallet.deposit.telebirr.account", Kind.TELEBIRR_ACCOUNT, "",
            "The platform's Telebirr number that players pay deposits to. Telebirr deposits are offered only once it is set."),
    DEPOSIT_TELEBIRR_NAME("wallet.deposit.telebirr.name", Kind.TEXT, "",
            "The name players see on that Telebirr account."),
    DEPOSIT_CBE_ACCOUNT("wallet.deposit.cbe.account", Kind.CBE_ACCOUNT, "",
            "The platform's CBE account number that players pay deposits to. CBE deposits are offered only once it is set."),
    DEPOSIT_CBE_NAME("wallet.deposit.cbe.name", Kind.TEXT, "",
            "The account holder's name players see for that CBE account."),
    DEPOSIT_MIN("wallet.deposit.min", Kind.MONEY, "100",
            "The smallest deposit a player may ask for (birr)."),
    DEPOSIT_MAX("wallet.deposit.max", Kind.MONEY, "0",
            "The largest deposit a player may ask for (birr); 0 for no limit."),
    DEPOSIT_PENDING_LIMIT("wallet.deposit.pending-limit", Kind.COUNT, "3",
            "How many deposit requests one player may have waiting at once."),

    // --------------------------------------------------------------- wallet: withdrawals --
    WITHDRAWAL_TELEBIRR_ENABLED("wallet.withdrawal.telebirr.enabled", Kind.BOOLEAN, "true",
            "Whether players may ask to be paid by Telebirr."),
    WITHDRAWAL_CBE_ENABLED("wallet.withdrawal.cbe.enabled", Kind.BOOLEAN, "true",
            "Whether players may ask to be paid into a CBE account."),
    WITHDRAWAL_MIN("wallet.withdrawal.min", Kind.MONEY, "100",
            "The smallest withdrawal a player may ask for (birr)."),
    WITHDRAWAL_MAX("wallet.withdrawal.max", Kind.MONEY, "0",
            "The largest withdrawal a player may ask for (birr); 0 for no limit."),
    WITHDRAWAL_PENDING_LIMIT("wallet.withdrawal.pending-limit", Kind.COUNT, "1",
            "How many withdrawal requests one player may have open at once."),

    // ------------------------------------------------------------------- cash games --
    CASH_REAL_MONEY("cash.real-money.enabled", Kind.BOOLEAN, "false",
            "Whether cash tables play for money from players' wallets. Off: free chips. A table with players "
                    + "on it when this changes stops taking new players and changes once it is empty."),
    CASH_NEW_TABLE_MIN_BB("cash.new-table.min-buy-in-bb", Kind.BIG_BLINDS, "40",
            "The smallest buy-in, in big blinds, a new table starts with."),
    CASH_NEW_TABLE_MAX_BB("cash.new-table.max-buy-in-bb", Kind.BIG_BLINDS, "100",
            "The largest buy-in, in big blinds, a new table starts with."),
    CASH_NEW_TABLE_TURN_SECONDS("cash.new-table.turn-seconds", Kind.TURN_SECONDS, "40",
            "The time to act a new table starts with, in seconds."),
    CASH_ABSENT_SECONDS("cash.absent-seconds", Kind.SECONDS, "",
            "How long a seat with no table page open and no check-in is held before it is given up and its stack "
                    + "returned (disconnections). Empty: the server's configured value."),
    CASH_AWAY_SECONDS("cash.away-seconds", Kind.SECONDS, "",
            "How long a seat sitting out, or busted, is held for its player to come back or refill. Empty: the "
                    + "server's configured value."),
    CASH_STRADDLES("cash.straddles", Kind.OPTIONAL_BOOLEAN, "",
            "Whether players at cash tables may straddle. Empty: the server's configured value."),
    CASH_RUN_IT_TWICE("cash.run-it-twice", Kind.OPTIONAL_BOOLEAN, "",
            "Whether players all in at a cash table are asked to run the board once or twice. Empty: the server's "
                    + "configured value.");

    /** What a setting holds, and so how its value is checked. */
    public enum Kind {
        BOOLEAN, OPTIONAL_BOOLEAN, COUNT, MONEY, TEXT, TELEBIRR_ACCOUNT, CBE_ACCOUNT, BIG_BLINDS, TURN_SECONDS, SECONDS
    }

    private final String key;
    private final Kind kind;
    private final String defaultValue;
    private final String description;

    SettingKey(String key, Kind kind, String defaultValue, String description) {
        this.key = key;
        this.kind = kind;
        this.defaultValue = defaultValue;
        this.description = description;
    }

    public String key() { return key; }
    public Kind kind() { return kind; }
    public String description() { return description; }

    /** The default, in stored form (money in santim). */
    public String defaultValue() {
        return defaultValue;
    }

    /** The setting with this key, or null. */
    public static SettingKey byKey(String key) {
        for (SettingKey setting : values()) {
            if (setting.key.equals(key)) {
                return setting;
            }
        }
        return null;
    }

    /**
     * A value as an administrator wrote it, in the form it is stored in.
     *
     * @throws IllegalArgumentException if it is not a value this setting can hold
     */
    public String normalize(String written) {
        String value = written == null ? "" : written.trim();
        return switch (kind) {
            case BOOLEAN -> {
                String lower = value.toLowerCase(Locale.ROOT);
                if (!lower.equals("true") && !lower.equals("false")) {
                    throw new IllegalArgumentException(key + " is true or false");
                }
                yield lower;
            }
            case OPTIONAL_BOOLEAN -> {
                String lower = value.toLowerCase(Locale.ROOT);
                if (!lower.isEmpty() && !lower.equals("true") && !lower.equals("false")) {
                    throw new IllegalArgumentException(key + " is true, false, or empty for the server's value");
                }
                yield lower;
            }
            case COUNT -> {
                try {
                    int count = Integer.parseInt(value);
                    if (count < 1 || count > 100) {
                        throw new IllegalArgumentException(key + " is a whole number from 1 to 100");
                    }
                    yield Integer.toString(count);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException(key + " is a whole number from 1 to 100");
                }
            }
            case MONEY -> {
                if (value.equals("0") || value.equals("0.00")) {
                    yield "0";
                }
                yield Long.toString(Money.parseBirr(value));
            }
            case TEXT -> {
                if (value.length() > 100) {
                    throw new IllegalArgumentException(key + " is at most 100 characters");
                }
                yield value;
            }
            case TELEBIRR_ACCOUNT -> value.isEmpty() ? "" : PaymentMethod.TELEBIRR.normalizeAccount(value);
            case CBE_ACCOUNT -> value.isEmpty() ? "" : PaymentMethod.CBE.normalizeAccount(value);
            case BIG_BLINDS -> Integer.toString(wholeNumber(value, 1, 1000));
            case TURN_SECONDS -> Integer.toString(wholeNumber(value, 10, 120));
            case SECONDS -> value.isEmpty() ? "" : Integer.toString(wholeNumber(value, 30, 3600));
        };
    }

    private int wholeNumber(String value, int min, int max) {
        try {
            int n = Integer.parseInt(value);
            if (n < min || n > max) {
                throw new IllegalArgumentException(key + " is a whole number from " + min + " to " + max);
            }
            return n;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " is a whole number from " + min + " to " + max);
        }
    }
}
