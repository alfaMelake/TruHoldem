package com.truholdem.model;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A phone number in the one form it is stored and looked up in: E.164, such as
 * {@code +251911234567}.
 *
 * <p>People write the same number many ways -- {@code 0911 234 567}, {@code 911-234-567},
 * {@code +251911234567}, {@code 00251 911 234 567} -- and an account is found by its
 * number, so they all have to come out the same. A number without a country code is taken
 * to be an Ethiopian mobile; one from anywhere else is written with its code.
 *
 * @param e164 a plus sign, the country code and the number, digits only
 */
public record PhoneNumber(String e164) {

    /**
     * How people space a number out, and the invisible marks a phone's contact list copies
     * along with one; none of it is part of the number.
     */
    private static final Pattern SEPARATORS = Pattern.compile(
            "[\\s\\u00A0().\\-\\u2010-\\u2015\\u200B-\\u200F\\u202A-\\u202E\\u2060\\uFEFF]");

    /** An Ethiopian mobile (09... or 07...), with or without its country code and leading zero. */
    private static final Pattern ETHIOPIAN = Pattern.compile("(?:\\+?251)?0?([79]\\d{8})");

    private static final Pattern INTERNATIONAL = Pattern.compile("\\+[1-9]\\d{7,14}");

    private static final String ETHIOPIA = "+251";

    /** Reads a number as somebody typed it, or nothing if it is not one. */
    public static Optional<PhoneNumber> parse(String typed) {
        if (typed == null) {
            return Optional.empty();
        }
        String number = SEPARATORS.matcher(typed).replaceAll("");
        if (number.startsWith("00")) {
            number = "+" + number.substring(2);
        }

        Matcher ethiopian = ETHIOPIAN.matcher(number);
        if (ethiopian.matches()) {
            return Optional.of(new PhoneNumber(ETHIOPIA + ethiopian.group(1)));
        }
        // An Ethiopian number that is not a mobile is a mistyped one.
        if (INTERNATIONAL.matcher(number).matches() && !number.startsWith(ETHIOPIA)) {
            return Optional.of(new PhoneNumber(number));
        }
        return Optional.empty();
    }

    /** The last digits only: enough to tell numbers apart in a log, and not enough to call one. */
    @Override
    public String toString() {
        return "***" + e164.substring(Math.max(0, e164.length() - 3));
    }
}
