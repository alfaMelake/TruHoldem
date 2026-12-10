package com.truholdem.model;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * How money reaches the platform or leaves it. Neither is connected to the platform: a player pays
 * or is paid outside it, and an administrator checks the payment against the platform's own
 * statement before approving or completing the request.
 */
public enum PaymentMethod {

    /** Telebirr mobile money: an account is an Ethiopian mobile number. */
    TELEBIRR("Telebirr"),
    /** A Commercial Bank of Ethiopia account: an account is its number. */
    CBE("Commercial Bank of Ethiopia");

    /** A bank account number: digits only, once spaces and dashes are taken out. */
    private static final Pattern ACCOUNT_NUMBER = Pattern.compile("\\d{8,20}");

    /** A payment's own reference as the provider shows it: letters, digits and dashes. */
    private static final Pattern PROVIDER_REFERENCE = Pattern.compile("[A-Z0-9][A-Z0-9\\-]{3,79}");

    private final String label;

    PaymentMethod(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    /**
     * An account as a person typed it, in the one form it is stored and compared in.
     *
     * @throws IllegalArgumentException if it is not an account of this kind
     */
    public String normalizeAccount(String typed) {
        if (typed == null || typed.isBlank()) {
            throw new IllegalArgumentException(this == TELEBIRR ? "Enter the Telebirr phone number" : "Enter the account number");
        }
        if (this == TELEBIRR) {
            return PhoneNumber.parse(typed)
                    .map(PhoneNumber::e164)
                    .filter(n -> n.startsWith("+251"))
                    .orElseThrow(() -> new IllegalArgumentException(
                            "A Telebirr account is an Ethiopian mobile number, such as 0911 234 567"));
        }
        String digits = typed.replaceAll("[\\s\\-]", "");
        if (!ACCOUNT_NUMBER.matcher(digits).matches()) {
            throw new IllegalArgumentException("A CBE account number is 8 to 20 digits");
        }
        return digits;
    }

    /**
     * A provider's payment reference in the form it is compared in: upper case, no spaces. Two
     * requests naming the same payment are recognised however it was typed.
     *
     * @throws IllegalArgumentException if it does not look like a payment reference
     */
    public static String normalizeReference(String typed) {
        if (typed == null || typed.isBlank()) {
            throw new IllegalArgumentException("Enter the payment's transaction reference");
        }
        String reference = typed.replaceAll("\\s", "").toUpperCase(Locale.ROOT);
        if (!PROVIDER_REFERENCE.matcher(reference).matches()) {
            throw new IllegalArgumentException(
                    "A transaction reference is 4 to 80 letters, digits or dashes, as the payment receipt shows it");
        }
        return reference;
    }

    /** The key that makes one payment usable once: the method and its reference. */
    public String paymentKey(String normalizedReference) {
        return name() + ":" + normalizedReference;
    }
}
