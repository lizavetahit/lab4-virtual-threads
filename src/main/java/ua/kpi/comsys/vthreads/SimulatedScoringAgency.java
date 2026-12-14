package ua.kpi.comsys.vthreads;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;


public final class SimulatedScoringAgency implements ScoringAgency {

    public static final String BUREAU_CREDIT_HISTORY = "BureauCreditHistory";
    public static final String BANK_INTERNAL_SCORING = "BankInternalScoring";
    public static final String BLACKLIST_REGISTRY = "BlacklistRegistry";

    /** Затримка згідно з методичкою: 300–700 мс. */
    public static final int DEFAULT_MIN_DELAY_MS = 300;
    public static final int DEFAULT_MAX_DELAY_MS = 700;

    private final String name;
    private final int minDelayMs;
    private final int maxDelayMs;
    private final double blacklistProbability;
    private final double failureProbability;

    public SimulatedScoringAgency(String name,
                                  int minDelayMs,
                                  int maxDelayMs,
                                  double blacklistProbability,
                                  double failureProbability) {
        this.name = Objects.requireNonNull(name, "name");
        if (minDelayMs < 0 || maxDelayMs < minDelayMs) {
            throw new IllegalArgumentException("Invalid delay range: [" + minDelayMs + ", " + maxDelayMs + "]");
        }
        requireProbability(blacklistProbability, "blacklistProbability");
        requireProbability(failureProbability, "failureProbability");
        this.minDelayMs = minDelayMs;
        this.maxDelayMs = maxDelayMs;
        this.blacklistProbability = blacklistProbability;
        this.failureProbability = failureProbability;
    }

    
    public static List<ScoringAgency> defaultAgencies(double failureProbability) {
        return List.of(
                new SimulatedScoringAgency(BUREAU_CREDIT_HISTORY,
                        DEFAULT_MIN_DELAY_MS, DEFAULT_MAX_DELAY_MS, 0.01, failureProbability),
                new SimulatedScoringAgency(BANK_INTERNAL_SCORING,
                        DEFAULT_MIN_DELAY_MS, DEFAULT_MAX_DELAY_MS, 0.01, failureProbability),
                new SimulatedScoringAgency(BLACKLIST_REGISTRY,
                        DEFAULT_MIN_DELAY_MS, DEFAULT_MAX_DELAY_MS, 0.05, failureProbability)
        );
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public RiskScore assess(CreditRequest request) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        try {
            Thread.sleep(random.nextInt(minDelayMs, maxDelayMs + 1));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AgencyUnavailableException(name + ": request interrupted", e);
        }
        if (random.nextDouble() < failureProbability) {
            throw new AgencyUnavailableException(name + ": connection timeout");
        }
        int score = random.nextInt(RiskScore.MIN_SCORE, RiskScore.MAX_SCORE + 1);
        boolean blacklisted = random.nextDouble() < blacklistProbability;
        return new RiskScore(name, score, blacklisted);
    }

    private static void requireProbability(double p, String field) {
        if (p < 0.0 || p > 1.0) {
            throw new IllegalArgumentException(field + " must be in [0, 1], got " + p);
        }
    }
}
