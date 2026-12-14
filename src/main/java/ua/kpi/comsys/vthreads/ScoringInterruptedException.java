package ua.kpi.comsys.vthreads;


public class ScoringInterruptedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ScoringInterruptedException(String message, Throwable cause) {
        super(message, cause);
    }
}
