package ua.kpi.comsys.vthreads;


public class AgencyUnavailableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public AgencyUnavailableException(String message) {
        super(message);
    }

    public AgencyUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
