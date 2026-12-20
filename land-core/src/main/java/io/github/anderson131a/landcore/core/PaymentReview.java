package io.github.anderson131a.landcore.core;

import io.github.anderson131a.landcore.api.*;
import java.util.List;
import java.util.Objects;

/** Trusted host port. An invoice is a stable business obligation, never a transport request ID. */
public interface PaymentReview {
    enum Status { PAYMENT_UNKNOWN, PAID, NOT_CHARGED }
    record Key(SpaceId space, ActorId actor, String invoice) {
        public Key {
            Objects.requireNonNull(space);
            Objects.requireNonNull(actor);
            if (invoice.isBlank()) throw new IllegalArgumentException("Missing invoice");
        }
    }
    record Entry(Key key, String reference, long amount, Status status, String reviewer, String evidence) {
        public Entry {
            Objects.requireNonNull(key);
            Objects.requireNonNull(status);
            if (reference.isBlank() || amount <= 0) throw new IllegalArgumentException("Invalid charge");
            if (status == Status.PAYMENT_UNKNOWN) {
                if (reviewer != null || evidence != null) throw new IllegalArgumentException("Unexpected resolution");
            } else if (reviewer == null || reviewer.isBlank() || evidence == null || evidence.isBlank()) {
                throw new IllegalArgumentException("Reviewer and evidence required");
            }
        }
    }
    record Attempt(boolean firstAttempt, Entry entry) {}

    /** Persist before contacting the provider. Only the first caller may submit once. */
    Attempt beginPayment(Key key, String reference, long amount);
    List<Entry> pendingPayments(SpaceId space);
    Entry resolvePayment(Key key, String reference, Status status, String reviewer, String evidence);
}
