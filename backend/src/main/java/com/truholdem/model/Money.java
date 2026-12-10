package com.truholdem.model;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Money on the platform: Ethiopian birr, kept in <b>santim</b> (100 to the birr) as a {@code long},
 * so no amount is ever rounded by floating point.
 *
 * <p>One table chip is one birr (decision B-1). Tables count whole chips, the wallet counts santim:
 * a buy-in of 400 chips moves 40 000 santim, and a wallet holding 150.50 birr can buy in for at
 * most 150 chips.
 */
public final class Money {

    /** The platform's currency. */
    public static final String CURRENCY = "ETB";

    /** Santim in one birr, and so in one chip. */
    public static final long SANTIM_PER_CHIP = 100;

    private Money() {
    }

    /** The santim that this many chips are worth. */
    public static long ofChips(long chips) {
        return Math.multiplyExact(chips, SANTIM_PER_CHIP);
    }

    /** The whole chips an amount of santim pays for; what is left over stays in the wallet. */
    public static long wholeChips(long santim) {
        return Math.floorDiv(santim, SANTIM_PER_CHIP);
    }

    /**
     * Birr as written by a person ("150", "150.5", "150.50") in santim.
     *
     * @throws IllegalArgumentException for anything that is not a positive amount with at most two
     *                                  decimals
     */
    public static long parseBirr(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Enter an amount");
        }
        BigDecimal birr;
        try {
            birr = new BigDecimal(text.trim().replace(",", ""));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Enter the amount in birr, for example 150 or 150.50");
        }
        if (birr.scale() > 2 && birr.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("An amount can have at most two decimals (santim)");
        }
        if (birr.signum() <= 0) {
            throw new IllegalArgumentException("The amount must be more than zero");
        }
        try {
            return birr.movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).longValueExact();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("That amount is too large");
        }
    }

    /** Santim as birr with two decimals: 15050 is "150.50". */
    public static String format(long santim) {
        return BigDecimal.valueOf(santim).movePointLeft(2).setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }
}
