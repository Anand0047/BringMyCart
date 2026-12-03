package com.bringmycart.bmc.productintelligence.comparison;

public class ApiShCallException extends RuntimeException {
    private final Kind kind;
    private final int status;
    public ApiShCallException(Kind kind, int status) { super("API.SH request failed"); this.kind = kind; this.status = status; }
    public ApiShCallException(Kind kind, Throwable cause) { super("API.SH request failed", cause); this.kind = kind; this.status = 0; }
    public ApiShCallException(Kind kind, int status, Throwable cause) {
        super("API.SH request failed", cause);
        this.kind = kind;
        this.status = status;
    }
    public Kind kind() { return kind; }
    public int status() { return status; }
    public enum Kind { NOT_CONFIGURED, APPLICATION_BUDGET_EXHAUSTED, PROVIDER_BUDGET_EXHAUSTED,
        AUTHENTICATION, FORBIDDEN, RATE_LIMITED, NOT_FOUND, REMOTE_FAILURE, INVALID_RESPONSE, TIMEOUT }
}
