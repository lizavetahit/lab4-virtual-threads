package ua.kpi.comsys.vthreads;

import java.math.BigDecimal;

public record CreditRequest(
        String taxId,
        BigDecimal requestedAmount,
        int termMonths
) {}
