package xyz.erupt.ai.resume;

/**
 * Raised when the in-memory event cache would exceed one of its hard limits. Callers must
 * either reject the new generation explicitly or terminate the current generation with an
 * error terminal event; events are never silently dropped.
 */
public class StreamLimitExceededException extends RuntimeException {

    public StreamLimitExceededException(String message) {
        super(message);
    }

}
