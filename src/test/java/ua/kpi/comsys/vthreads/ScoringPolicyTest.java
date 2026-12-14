package ua.kpi.comsys.vthreads;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class ScoringPolicyTest {

    private static final CreditRequest REQUEST =
            new CreditRequest("1234567890", new BigDecimal("25000.00"), 12);

    @Test
    void approvesWhenAverageReachesThreshold() {
        ScoringVerdict verdict = ScoringPolicy.decide(REQUEST, List.of(
                new RiskScore("A", 700, false),
                new RiskScore("B", 650, false),
                new RiskScore("C", 600, false)), 3, 42);

        assertEquals(650, verdict.finalScore());
        assertTrue(verdict.approved());
        assertEquals(42, verdict.processingTimeMs());
        assertEquals(REQUEST, verdict.request());
        assertTrue(verdict.traceId().startsWith("TRACE-FIN-"));
    }

    @Test
    void rejectsWhenAverageIsBelowThreshold() {
        ScoringVerdict verdict = ScoringPolicy.decide(REQUEST, List.of(
                new RiskScore("A", 700, false),
                new RiskScore("B", 649, false),
                new RiskScore("C", 600, false)), 3, 1);

        assertEquals(649, verdict.finalScore()); // (700 + 649 + 600) / 3 = 649 (цілочисельно)
        assertFalse(verdict.approved());
    }

    @Test
    void blacklistResetsScoreAndRejects() {
        ScoringVerdict verdict = ScoringPolicy.decide(REQUEST, List.of(
                new RiskScore("A", 850, false),
                new RiskScore("B", 850, false),
                new RiskScore("C", 850, true)), 3, 1);

        assertEquals(0, verdict.finalScore());
        assertFalse(verdict.approved());
    }

    @Test
    void missingAgencyResponseRejectsConservatively() {
        ScoringVerdict verdict = ScoringPolicy.decide(REQUEST, List.of(
                new RiskScore("A", 850, false),
                new RiskScore("B", 850, false)), 3, 1);

        assertEquals(0, verdict.finalScore());
        assertFalse(verdict.approved());
    }

    @Test
    void traceIdsAreUnique() {
        List<RiskScore> scores = List.of(new RiskScore("A", 700, false));
        String first = ScoringPolicy.decide(REQUEST, scores, 1, 0).traceId();
        String second = ScoringPolicy.decide(REQUEST, scores, 1, 0).traceId();
        assertFalse(first.equals(second));
    }

    @Test
    void riskScoreRejectsOutOfRangeScore() {
        assertThrows(IllegalArgumentException.class, () -> new RiskScore("A", 299, false));
        assertThrows(IllegalArgumentException.class, () -> new RiskScore("A", 851, false));
    }
}
