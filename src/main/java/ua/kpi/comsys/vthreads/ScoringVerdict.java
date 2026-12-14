package ua.kpi.comsys.vthreads;


public record ScoringVerdict(
        String traceId,
        CreditRequest request,
        int finalScore,
        boolean approved,
        long processingTimeMs
) {}
