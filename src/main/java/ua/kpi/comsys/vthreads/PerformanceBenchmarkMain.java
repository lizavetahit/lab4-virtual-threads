package ua.kpi.comsys.vthreads;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;


public final class PerformanceBenchmarkMain {

    private static final int DEFAULT_REQUESTS = 10_000;
    private static final int DEFAULT_WARMUP = 1_000;
    private static final int DEFAULT_POOL_SIZE = 100;
    private static final double DEFAULT_FAILURE_PROBABILITY = 0.02;
    private static final long MB = 1024L * 1024L;

    private PerformanceBenchmarkMain() {
    }

    
    private interface LoadTarget extends AutoCloseable {
        String name();

        CompletableFuture<ScoringVerdict> submit(CreditRequest request);

        @Override
        void close();
    }

    public static void main(String[] args) {
        int requests = intArg(args, "requests", DEFAULT_REQUESTS);
        int warmup = intArg(args, "warmup", DEFAULT_WARMUP);
        int poolSize = intArg(args, "pool", DEFAULT_POOL_SIZE);
        double failure = doubleArg(args, "failure", DEFAULT_FAILURE_PROBABILITY);

        System.out.printf(Locale.ROOT, "=== Financial Scoring Benchmark (Java %s, %d CPU) ===%n",
                Runtime.version(), Runtime.getRuntime().availableProcessors());
        System.out.printf(Locale.ROOT,
                "requests=%d, warmup=%d, platform pool size=%d, agency failure probability=%.2f%n%n",
                requests, warmup, poolSize, failure);

        List<ScoringAgency> agencies = SimulatedScoringAgency.defaultAgencies(failure);
        List<BenchmarkResult> results = new ArrayList<>();

        results.add(runScenario(threadPoolTarget(agencies, poolSize), warmup, requests));
        results.add(runScenario(completableFutureTarget(agencies, poolSize), warmup, requests));
        results.add(runScenario(virtualThreadTarget(agencies), warmup, requests));

        printReport(results);
    }

    
    private static LoadTarget threadPoolTarget(List<ScoringAgency> agencies, int poolSize) {
        ThreadPoolScoringEngine engine = new ThreadPoolScoringEngine(
                agencies, poolSize, ThreadPoolScoringEngine.DEFAULT_AGENCY_TIMEOUT);
        ExecutorService requestPool = Executors.newFixedThreadPool(
                poolSize, ThreadPoolScoringEngine.namedFactory("request-platform-"));
        return new LoadTarget() {
            @Override
            public String name() {
                return "ThreadPoolExecutor (" + poolSize + " platform threads)";
            }

            @Override
            public CompletableFuture<ScoringVerdict> submit(CreditRequest request) {
                return CompletableFuture.supplyAsync(() -> engine.evaluateRequest(request), requestPool);
            }

            @Override
            public void close() {
                requestPool.close();
                engine.close();
            }
        };
    }

    
    private static LoadTarget completableFutureTarget(List<ScoringAgency> agencies, int poolSize) {
        CompletableFutureScoringEngine engine = new CompletableFutureScoringEngine(agencies, poolSize);
        return new LoadTarget() {
            @Override
            public String name() {
                return "CompletableFuture (" + poolSize + " platform threads)";
            }

            @Override
            public CompletableFuture<ScoringVerdict> submit(CreditRequest request) {
                return engine.evaluateRequestAsync(request);
            }

            @Override
            public void close() {
                engine.close();
            }
        };
    }

   
    private static LoadTarget virtualThreadTarget(List<ScoringAgency> agencies) {
        VirtualThreadScoringEngine engine = new VirtualThreadScoringEngine(agencies);
        ExecutorService requestExecutor = Executors.newVirtualThreadPerTaskExecutor();
        return new LoadTarget() {
            @Override
            public String name() {
                return "Virtual Threads (thread-per-task)";
            }

            @Override
            public CompletableFuture<ScoringVerdict> submit(CreditRequest request) {
                return CompletableFuture.supplyAsync(() -> engine.evaluateRequest(request), requestExecutor);
            }

            @Override
            public void close() {
                requestExecutor.close();
            }
        };
    }

    

    private static BenchmarkResult runScenario(LoadTarget target, int warmup, int requests) {
        try (target) {
            System.out.println(">>> " + target.name());

            System.out.printf(Locale.ROOT, "    Warm-up phase: %d requests...%n", warmup);
            long warmupStart = System.nanoTime();
            runPhase(target, generateRequests(warmup));
            System.out.printf(Locale.ROOT, "    Warm-up done in %d ms%n",
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - warmupStart));

            List<CreditRequest> load = generateRequests(requests);
            ThreadMXBean threadBean = ManagementFactory.getThreadMXBean();
            System.gc();
            threadBean.resetPeakThreadCount();

            AtomicLong peakHeap = new AtomicLong(usedHeapBytes());
            AtomicBoolean sampling = new AtomicBoolean(true);
            Thread sampler = Thread.ofPlatform().daemon().name("heap-sampler").start(() -> {
                while (sampling.get()) {
                    peakHeap.accumulateAndGet(usedHeapBytes(), Math::max);
                    try {
                        Thread.sleep(20);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            });

            System.out.printf(Locale.ROOT, "    Execution phase: %d requests...%n", requests);
            PhaseOutcome outcome = runPhase(target, load);

            sampling.set(false);
            sampler.interrupt();
            int peakThreads = threadBean.getPeakThreadCount();
            long heapAfter = usedHeapBytes();
            peakHeap.accumulateAndGet(heapAfter, Math::max);

            BenchmarkResult result = toResult(target.name(), requests, outcome, peakThreads,
                    heapAfter / MB, peakHeap.get() / MB);
            System.out.printf(Locale.ROOT,
                    "    Done: %d ms, %.1f ops/sec, p50=%.0f ms, p95=%.0f ms, p99=%.0f ms, "
                            + "peak threads=%d, heap=%d MB (peak %d MB)%n%n",
                    result.totalTimeMs(), result.throughputOpsSec(), result.p50Ms(), result.p95Ms(),
                    result.p99Ms(), result.peakThreads(), result.heapAfterMb(), result.heapPeakMb());
            return result;
        }
    }

    private record PhaseOutcome(long totalNanos, long[] latenciesNanos,
                                int approved, int rejected, int failed) {}

    
    private static PhaseOutcome runPhase(LoadTarget target, List<CreditRequest> load) {
        int n = load.size();
        long[] latencies = new long[n];
        AtomicInteger approved = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();
        CompletableFuture<?>[] all = new CompletableFuture<?>[n];

        long phaseStart = System.nanoTime();
        for (int i = 0; i < n; i++) {
            int index = i;
            long submittedAt = System.nanoTime();
            all[i] = target.submit(load.get(i)).whenComplete((verdict, error) -> {
                latencies[index] = System.nanoTime() - submittedAt;
                if (error != null) {
                    failed.incrementAndGet();
                } else if (verdict.approved()) {
                    approved.incrementAndGet();
                } else {
                    rejected.incrementAndGet();
                }
            });
        }
        
        CompletableFuture.allOf(all).handle((ok, error) -> null).join();
        long total = System.nanoTime() - phaseStart;
        return new PhaseOutcome(total, latencies, approved.get(), rejected.get(), failed.get());
    }

    private static BenchmarkResult toResult(String name, int requests, PhaseOutcome outcome,
                                            int peakThreads, long heapAfterMb, long heapPeakMb) {
        long[] sorted = outcome.latenciesNanos().clone();
        Arrays.sort(sorted);
        long totalMs = TimeUnit.NANOSECONDS.toMillis(outcome.totalNanos());
        double seconds = outcome.totalNanos() / 1_000_000_000.0;
        return new BenchmarkResult(
                name, requests, totalMs, requests / seconds,
                percentileMs(sorted, 50), percentileMs(sorted, 95), percentileMs(sorted, 99),
                sorted[sorted.length - 1] / 1_000_000.0,
                peakThreads, heapAfterMb, heapPeakMb,
                outcome.approved(), outcome.rejected(), outcome.failed());
    }

   
    static double percentileMs(long[] sortedNanos, double percentile) {
        if (sortedNanos.length == 0) {
            return 0;
        }
        int rank = (int) Math.ceil(percentile / 100.0 * sortedNanos.length);
        int index = Math.min(Math.max(rank - 1, 0), sortedNanos.length - 1);
        return sortedNanos[index] / 1_000_000.0;
    }

    private static long usedHeapBytes() {
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    private static List<CreditRequest> generateRequests(int count) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        List<CreditRequest> requests = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String taxId = String.format("%010d", random.nextLong(1_000_000_000L, 10_000_000_000L));
            BigDecimal amount = BigDecimal.valueOf(random.nextLong(100_000L, 100_000_001L), 2)
                    .setScale(2, RoundingMode.UNNECESSARY);
            int term = random.nextInt(1, 121);
            requests.add(new CreditRequest(taxId, amount, term));
        }
        return requests;
    }

   

    private static void printReport(List<BenchmarkResult> results) {
        String separator = "-".repeat(152);
        System.out.println("=== Comparative report (Execution Phase) ===");
        System.out.println(separator);
        System.out.printf(Locale.ROOT, "%-42s %10s %12s %9s %9s %9s %9s %8s %10s %10s %18s%n",
                "Approach", "Total, ms", "Throughput", "p50, ms", "p95, ms", "p99, ms", "max, ms",
                "Threads", "Heap, MB", "Heap pk,MB", "ok/rejected/fail");
        System.out.println(separator);
        for (BenchmarkResult r : results) {
            System.out.printf(Locale.ROOT, "%-42s %10d %12.1f %9.0f %9.0f %9.0f %9.0f %8d %10d %10d %18s%n",
                    r.approach(), r.totalTimeMs(), r.throughputOpsSec(), r.p50Ms(), r.p95Ms(), r.p99Ms(),
                    r.maxMs(), r.peakThreads(), r.heapAfterMb(), r.heapPeakMb(),
                    r.approved() + "/" + r.rejected() + "/" + r.failed());
        }
        System.out.println(separator);

        BenchmarkResult virtual = results.getLast();
        for (BenchmarkResult r : results.subList(0, results.size() - 1)) {
            System.out.printf(Locale.ROOT, "Virtual Threads vs %s: throughput x%.1f, p99 latency x%.1f lower%n",
                    r.approach(), virtual.throughputOpsSec() / r.throughputOpsSec(),
                    r.p99Ms() / Math.max(virtual.p99Ms(), 1));
        }
        System.out.println("Throughput is measured in ops/sec; latency includes time spent waiting in pool queues.");
    }

    

    private static int intArg(String[] args, String key, int defaultValue) {
        String value = argValue(args, key);
        return value == null ? defaultValue : Integer.parseInt(value);
    }

    private static double doubleArg(String[] args, String key, double defaultValue) {
        String value = argValue(args, key);
        return value == null ? defaultValue : Double.parseDouble(value);
    }

    private static String argValue(String[] args, String key) {
        String prefix = key + "=";
        for (String arg : args) {
            String normalized = arg.startsWith("--") ? arg.substring(2) : arg;
            if (normalized.startsWith(prefix)) {
                return normalized.substring(prefix.length());
            }
        }
        return null;
    }
}
