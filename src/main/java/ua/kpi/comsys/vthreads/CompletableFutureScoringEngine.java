package ua.kpi.comsys.vthreads;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;


public final class CompletableFutureScoringEngine implements FinancialScoringEngine, AutoCloseable {

    private final List<ScoringAgency> agencies;
    private final ExecutorService executor;

    public CompletableFutureScoringEngine(List<ScoringAgency> agencies) {
        this(agencies, ThreadPoolScoringEngine.DEFAULT_POOL_SIZE);
    }

    public CompletableFutureScoringEngine(List<ScoringAgency> agencies, int poolSize) {
        this.agencies = List.copyOf(agencies);
        if (poolSize <= 0) {
            throw new IllegalArgumentException("poolSize must be positive");
        }
        this.executor = Executors.newFixedThreadPool(poolSize,
                ThreadPoolScoringEngine.namedFactory("scoring-cf-"));
    }

    
    @Override
    public ScoringVerdict evaluateRequest(CreditRequest request) {
        return evaluateRequestAsync(request).join();
    }

    public CompletableFuture<ScoringVerdict> evaluateRequestAsync(CreditRequest request) {
        CreditRequestValidator.validate(request);
        long start = System.nanoTime();

        List<CompletableFuture<Optional<RiskScore>>> calls = agencies.stream()
                .map(agency -> CompletableFuture
                        .supplyAsync(() -> agency.assess(request), executor)
                        .handle((score, error) -> error == null
                                ? Optional.of(score)
                                : Optional.<RiskScore>empty()))
                .toList();

        return CompletableFuture.allOf(calls.toArray(CompletableFuture[]::new))
                .thenApply(ignored -> {
                    List<RiskScore> scores = calls.stream()
                            .map(CompletableFuture::join)
                            .flatMap(Optional::stream)
                            .toList();
                    long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                    return ScoringPolicy.decide(request, scores, agencies.size(), elapsedMs);
                });
    }

    @Override
    public void close() {
        executor.close();
    }
}
