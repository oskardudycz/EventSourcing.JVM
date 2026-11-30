package io.eventdriven.core.http;

/** Thrown when a change needs the version the client read, and the request doesn't name one. */
public class PreconditionRequiredException extends RuntimeException {
    public PreconditionRequiredException(String message) {
        super(message);
    }
}
