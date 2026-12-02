package com.lois.webtoontracker.reading;

/** Échec d'une source : code HTTP (0 : réseau), et s'il vaut la peine de réessayer plus tard. */
public final class ProviderException extends Exception {
    public final int http;
    public final boolean retryable;

    public ProviderException(String message, int http, boolean retryable) {
        super(message);
        this.http = http;
        this.retryable = retryable;
    }

    public ProviderException(String message, Throwable cause) {
        super(message, cause);
        this.http = 0;
        this.retryable = true;
    }
}
