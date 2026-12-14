package ua.kpi.comsys.vthreads;

import java.util.List;
import java.util.UUID;


public final class ScoringPolicy {

    public static final int APPROVAL_THRESHOLD = 650;
    public static final String TRACE_PREFIX = "TRACE-FIN-";

    private ScoringPolicy() {
    }

 
    public static ScoringVerdict decide(CreditRequest request,
                                        List<RiskScore> scores,
                                        int expectedAgencies,
                                        long processingTimeMs) {
        String traceId = TRACE_PREFIX + UUID.randomUUID();

        
        boolean blacklisted = scores.stream().anyMatch(RiskScore::isBlacklisted);
        if (blacklisted) {
            return new ScoringVerdict(traceId, request, 0, false, processingTimeMs);
        }

        
        if (scores.size() < expectedAgencies || scores.isEmpty()) {
            return new ScoringVerdict(traceId, request, 0, false, processingTimeMs);
        }

        int sum = 0;
        for (RiskScore score : scores) {
            sum += score.score();
        }
        int finalScore = sum / scores.size();
        boolean approved = finalScore >= APPROVAL_THRESHOLD;
        return new ScoringVerdict(traceId, request, finalScore, approved, processingTimeMs);
    }
}
