package ua.kpi.comsys.vthreads;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import org.junit.jupiter.api.Test;


class ScoringEnginesTest {

    private static final long DELAY_MS = 200;
    private static final CreditRequest VALID =
            new CreditRequest("1234567890", new BigDecimal("15000.00"), 36);

    
    private record StubAgency(String name, int score, boolean blacklisted, long delayMs, boolean fails)
            implements ScoringAgency {

        @Override
        public RiskScore assess(CreditRequest request) {
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AgencyUnavailableException(name + ": interrupted", e);
            }
            if (fails) {
                throw new AgencyUnavailableException(name + ": connection timeout");
            }
            return new RiskScore(name, score, blacklisted);
        }
    }

    private static List<ScoringAgency> agencies(int s1, int s2, int s3, boolean blacklist, boolean failSecond) {
        return List.of(
                new StubAgency("BureauCreditHistory", s1, false, DELAY_MS, false),
                new StubAgency("BankInternalScoring", s2, false, DELAY_MS, failSecond),
                new StubAgency("BlacklistRegistry", s3, blacklist, DELAY_MS, false));
    }

    
    private static List<Function<List<ScoringAgency>, ClosableEngine>> factories() {
        return List.of(
                a -> ClosableEngine.of(new ThreadPoolScoringEngine(a)),
                a -> ClosableEngine.of(new CompletableFutureScoringEngine(a)),
                a -> ClosableEngine.of(new VirtualThreadScoringEngine(a)));
    }

    private interface ClosableEngine extends FinancialScoringEngine, AutoCloseable {
        @Override
        void close();

        static ClosableEngine of(FinancialScoringEngine engine) {
            return new ClosableEngine() {
                @Override
                public ScoringVerdict evaluateRequest(CreditRequest request) {
                    return engine.evaluateRequest(request);
                }

                @Override
                public void close() {
                    if (engine instanceof AutoCloseable closeable) {
                        try {
                            closeable.close();
                        } catch (Exception e) {
                            throw new IllegalStateException(e);
                        }
                    }
                }

                @Override
                public String toString() {
                    return engine.getClass().getSimpleName();
                }
            };
        }
    }

    @Test
    void approvesGoodBorrowerInParallel() {
        for (var factory : factories()) {
            try (ClosableEngine engine = factory.apply(agencies(700, 680, 660, false, false))) {
                long start = System.nanoTime();
                ScoringVerdict verdict = engine.evaluateRequest(VALID);
                long elapsedMs = (System.nanoTime() - start) / 1_000_000;

                assertEquals(680, verdict.finalScore(), engine.toString());
                assertTrue(verdict.approved(), engine.toString());
                assertTrue(verdict.traceId().startsWith("TRACE-FIN-"), engine.toString());
                // Послідовно було б ≥ 600 мс; паралельно — близько 200 мс.
                assertTrue(elapsedMs < 3 * DELAY_MS - 50,
                        engine + " is not parallel, took " + elapsedMs + " ms");
                assertTrue(verdict.processingTimeMs() >= DELAY_MS - 5, engine.toString());
            }
        }
    }

    @Test
    void rejectsLowScore() {
        for (var factory : factories()) {
            try (ClosableEngine engine = factory.apply(agencies(500, 600, 700, false, false))) {
                ScoringVerdict verdict = engine.evaluateRequest(VALID);
                assertEquals(600, verdict.finalScore(), engine.toString());
                assertFalse(verdict.approved(), engine.toString());
            }
        }
    }

    @Test
    void blacklistIsStopFactor() {
        for (var factory : factories()) {
            try (ClosableEngine engine = factory.apply(agencies(850, 850, 850, true, false))) {
                ScoringVerdict verdict = engine.evaluateRequest(VALID);
                assertEquals(0, verdict.finalScore(), engine.toString());
                assertFalse(verdict.approved(), engine.toString());
            }
        }
    }

    @Test
    void agencyFailureDoesNotBreakProcessing() {
        for (var factory : factories()) {
            try (ClosableEngine engine = factory.apply(agencies(850, 850, 850, false, true))) {
                ScoringVerdict verdict = engine.evaluateRequest(VALID);
                assertFalse(verdict.approved(), engine.toString());
                assertEquals(0, verdict.finalScore(), engine.toString());
            }
        }
    }

    @Test
    void invalidRequestIsRejectedBeforeCallingAgencies() {
        CreditRequest invalid = new CreditRequest("12345", new BigDecimal("15000.00"), 36);
        for (var factory : factories()) {
            try (ClosableEngine engine = factory.apply(agencies(700, 700, 700, false, false))) {
                assertThrows(IllegalArgumentException.class, () -> engine.evaluateRequest(invalid),
                        engine.toString());
            }
        }
    }

    @Test
    void completableFutureValidationIsSynchronous() {
        try (var engine = new CompletableFutureScoringEngine(agencies(700, 700, 700, false, false))) {
            assertThrows(IllegalArgumentException.class, () -> engine.evaluateRequestAsync(null));
        }
    }

    @Test
    void hungAgencyIsCancelledByTimeout() {
        List<ScoringAgency> withHungAgency = List.of(
                new StubAgency("BureauCreditHistory", 700, false, DELAY_MS, false),
                new StubAgency("BankInternalScoring", 700, false, 60_000, false),
                new StubAgency("BlacklistRegistry", 700, false, DELAY_MS, false));
        var engine = new VirtualThreadScoringEngine(withHungAgency, Duration.ofMillis(500));

        long start = System.nanoTime();
        ScoringVerdict verdict = engine.evaluateRequest(VALID);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertFalse(verdict.approved());
        assertTrue(elapsedMs < 2_000, "hung agency was not cancelled, took " + elapsedMs + " ms");
    }

    @Test
    void virtualThreadsHandleThousandsOfConcurrentRequests() throws Exception {
        int requests = 5_000;
        var engine = new VirtualThreadScoringEngine(agencies(700, 700, 700, false, false));

        long start = System.nanoTime();
        List<Future<ScoringVerdict>> futures = new ArrayList<>(requests);
        try (ExecutorService clients = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < requests; i++) {
                futures.add(clients.submit(() -> engine.evaluateRequest(VALID)));
            }
        }
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        for (Future<ScoringVerdict> future : futures) {
            assertTrue(future.get().approved());
        }
        // 15 000 блокуючих викликів по 200 мс на пулі з 10 потоків тривали б ~300 с.
        assertTrue(elapsedMs < 10_000, "took " + elapsedMs + " ms");
    }
}
