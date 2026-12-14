package ua.kpi.comsys.vthreads;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;


final class AgencyResults {

    private AgencyResults() {
    }
    static List<RiskScore> collect(List<Future<RiskScore>> futures, Duration timeout) {
        List<RiskScore> scores = new ArrayList<>(futures.size());
        long deadline = System.nanoTime() + timeout.toNanos();
        for (Future<RiskScore> future : futures) {
            try {
                long remaining = Math.max(0, deadline - System.nanoTime());
                scores.add(future.get(remaining, TimeUnit.NANOSECONDS));
            } catch (ExecutionException e) {
                // Збій I/O конкретного агентства: ігноруємо його відповідь.
            } catch (TimeoutException e) {
                future.cancel(true);
            } catch (InterruptedException e) {
                futures.forEach(f -> f.cancel(true));
                Thread.currentThread().interrupt();
                throw new ScoringInterruptedException("Scoring was interrupted", e);
            }
        }
        return scores;
    }
}
