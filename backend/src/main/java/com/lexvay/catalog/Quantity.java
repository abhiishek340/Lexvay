package com.lexvay.catalog;

import java.math.BigDecimal;

/**
 * An amount the page states, as a range. A single number has {@code min} equal to {@code max}. A range is kept as the page
 * gives it and is never averaged or rounded to one end (product rule 3).
 */
public record Quantity(BigDecimal min, BigDecimal max) {

    public static Quantity of(BigDecimal value) {
        return new Quantity(value, value);
    }

    public boolean isRange() {
        return min.compareTo(max) != 0;
    }

    /** Whether the page's amount is one number equal to {@code value}, whatever its scale: 3 and 3.00 are the same credits. */
    public boolean isExactly(BigDecimal value) {
        return !isRange() && min.compareTo(value) == 0;
    }

    /** Whether {@code value} is one of the amounts the page allows. */
    public boolean admits(BigDecimal value) {
        return min.compareTo(value) <= 0 && value.compareTo(max) <= 0;
    }

    @Override
    public String toString() {
        return isRange() ? min.toPlainString() + " to " + max.toPlainString() : min.toPlainString();
    }
}
