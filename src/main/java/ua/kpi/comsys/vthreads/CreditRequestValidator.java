package ua.kpi.comsys.vthreads;

import java.math.BigDecimal;
import java.util.regex.Pattern;

public final class CreditRequestValidator {

    static final Pattern TAX_ID_PATTERN = Pattern.compile("\\d{10}");
    static final BigDecimal MIN_AMOUNT = new BigDecimal("1000.00");
    static final BigDecimal MAX_AMOUNT = new BigDecimal("1000000.00");
    static final int MIN_TERM_MONTHS = 1;
    static final int MAX_TERM_MONTHS = 120;

    private CreditRequestValidator() {
    }

   
    public static void validate(CreditRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("CreditRequest must not be null");
        }

        String taxId = request.taxId();
        if (taxId == null || !TAX_ID_PATTERN.matcher(taxId).matches()) {
            throw new IllegalArgumentException(
                    "taxId must consist of exactly 10 digits, got: " + taxId);
        }

        BigDecimal amount = request.requestedAmount();
        if (amount == null) {
            throw new IllegalArgumentException("requestedAmount must not be null");
        }
        if (amount.compareTo(MIN_AMOUNT) < 0 || amount.compareTo(MAX_AMOUNT) > 0) {
            throw new IllegalArgumentException(
                    "requestedAmount must be in [" + MIN_AMOUNT + ", " + MAX_AMOUNT + "] UAH, got: " + amount);
        }

        int term = request.termMonths();
        if (term < MIN_TERM_MONTHS || term > MAX_TERM_MONTHS) {
            throw new IllegalArgumentException(
                    "termMonths must be in [" + MIN_TERM_MONTHS + ", " + MAX_TERM_MONTHS + "], got: " + term);
        }
    }
}
