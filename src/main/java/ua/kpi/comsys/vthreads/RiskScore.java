package ua.kpi.comsys.vthreads;

import java.util.Objects;


public record RiskScore(
        String agencyName,
        int score,
        boolean isBlacklisted
) {
    public static final int MIN_SCORE = 300;
    public static final int MAX_SCORE = 850;

    public RiskScore {
        Objects.requireNonNull(agencyName, "agencyName must not be null");
        if (score < MIN_SCORE || score > MAX_SCORE) {
            throw new IllegalArgumentException(
                    "score must be in [" + MIN_SCORE + ", " + MAX_SCORE + "], got " + score);
        }
    }
}
