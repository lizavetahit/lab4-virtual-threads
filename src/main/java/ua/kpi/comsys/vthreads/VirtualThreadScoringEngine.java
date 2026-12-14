package ua.kpi.comsys.vthreads;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;


public final class VirtualThreadScoringEngine implements FinancialScoringEngine {

    public static final Duration DEFAULT_AGENCY_TIMEOUT = Duration.ofSeconds(2);

    private final List<ScoringAgency> agencies;
    private final Duration agencyTimeout;

    public VirtualThreadScoringEngine(List<ScoringAgency> agencies) {
        this(agencies, DEFAULT_AGENCY_TIMEOUT);
    }

    public VirtualThreadScoringEngine(List<ScoringAgency> agencies, Duration agencyTimeout) {
        this.agencies = List.copyOf(agencies);
        this.agencyTimeout = Objects.requireNonNull(agencyTimeout, "agencyTimeout");
    }

    @Override
    public ScoringVerdict evaluateRequest(CreditRequest request) {
        CreditRequestValidator.validate(request);
        long start = System.nanoTime();

        List<RiskScore> scores;
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<RiskScore>> futures = agencies.stream()
                    .map(agency -> executor.submit(() -> agency.assess(request)))
                    .toList();
            scores = AgencyResults.collect(futures, agencyTimeout);
        }

        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        return ScoringPolicy.decide(request, scores, agencies.size(), elapsedMs);
    }
}
