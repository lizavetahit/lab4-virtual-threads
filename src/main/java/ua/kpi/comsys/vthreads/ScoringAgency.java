package ua.kpi.comsys.vthreads;

public interface ScoringAgency {

    String name();

    RiskScore assess(CreditRequest request);
}