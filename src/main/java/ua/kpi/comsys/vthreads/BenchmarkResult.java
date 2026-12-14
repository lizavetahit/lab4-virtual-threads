package ua.kpi.comsys.vthreads;

public record BenchmarkResult(
        String approach,
        int requests,
        long totalTimeMs,
        double throughputOpsSec,
        double p50Ms,
        double p95Ms,
        double p99Ms,
        double maxMs,
        int peakThreads,
        long heapAfterMb,
        long heapPeakMb,
        int approved,
        int rejected,
        int failed
) {}
