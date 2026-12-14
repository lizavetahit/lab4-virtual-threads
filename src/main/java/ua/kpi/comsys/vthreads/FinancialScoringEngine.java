package ua.kpi.comsys.vthreads;


public interface FinancialScoringEngine {
    ScoringVerdict evaluateRequest(CreditRequest request);
}
