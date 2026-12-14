package ua.kpi.comsys.vthreads;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class ThreadPoolScoringEngine implements FinancialScoringEngine, AutoCloseable {

    public static final int DEFAULT_POOL_SIZE = 10;
    public static final Duration DEFAULT_AGENCY_TIMEOUT = Duration.ofSeconds(5);

    private final List<ScoringAgency> agencies;
    private final ThreadPoolExecutor executor;
    private final Duration agencyTimeout;

    public ThreadPoolScoringEngine(List<ScoringAgency> agencies) {
        this(agencies, DEFAULT_POOL_SIZE, DEFAULT_AGENCY_TIMEOUT);
    }

    public ThreadPoolScoringEngine(List<ScoringAgency> agencies, int poolSize, Duration agencyTimeout) {
        this.agencies = List.copyOf(agencies);
        this.agencyTimeout = Objects.requireNonNull(agencyTimeout, "agencyTimeout");
        if (poolSize <= 0) {
            throw new IllegalArgumentException("poolSize must be positive");
        }
        this.executor = new ThreadPoolExecutor(
                poolSize, poolSize,
                0L, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(),
                namedFactory("scoring-platform-"));
    }

    @Override
    public ScoringVerdict evaluateRequest(CreditRequest request) {
        CreditRequestValidator.validate(request);
        long start = System.nanoTime();

        List<Future<RiskScore>> futures = agencies.stream()
                .map(agency -> executor.submit(() -> agency.assess(request)))
                .toList();
        List<RiskScore> scores = AgencyResults.collect(futures, agencyTimeout);

        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        return ScoringPolicy.decide(request, scores, agencies.size(), elapsedMs);
    }

    
    @Override
    public void close() {
        executor.close();
    }

    static ThreadFactory namedFactory(String prefix) {
        AtomicInteger counter = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }
}
