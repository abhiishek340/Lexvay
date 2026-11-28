package com.lexvay.academic;

import java.math.BigDecimal;

final class Numbers {

    private Numbers() {
    }

    /** Both are unknown (null), or both are the same amount whatever their scale: 3 and 3.00 are the same credits. */
    static boolean same(BigDecimal stored, BigDecimal exported) {
        return stored == null ? exported == null : exported != null && stored.compareTo(exported) == 0;
    }
}
