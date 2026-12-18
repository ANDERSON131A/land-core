package io.github.anderson131a.landcore.api;

/** Client-supplied idempotency key of one command. Retries reuse the same value. */
public record RequestId(String value) implements Id {
    public RequestId {
        Ids.requireValid("requestId", value);
    }
}
