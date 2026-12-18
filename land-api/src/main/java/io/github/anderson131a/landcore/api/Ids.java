package io.github.anderson131a.landcore.api;

import java.util.Objects;

/** Shared validation rules applied by every typed id. */
public final class Ids {

    /** Maximum accepted length for any identifier text. */
    public static final int MAX_LENGTH = 64;

    private Ids() {
    }

    /**
     * Validates an identifier text and returns it unchanged.
     *
     * @param kind  label used in error messages, e.g. {@code "spaceId"}
     * @param value candidate identifier text
     * @return the validated text
     * @throws NullPointerException     if the value is null
     * @throws IllegalArgumentException if the value is empty, longer than
     *                                  {@link #MAX_LENGTH} or contains control characters
     */
    public static String requireValid(String kind, String value) {
        Objects.requireNonNull(value, kind);
        if (value.isEmpty() || value.length() > MAX_LENGTH) {
            throw new IllegalArgumentException(
                    kind + " length must be 1.." + MAX_LENGTH + " but was " + value.length());
        }
        for (int i = 0; i < value.length(); i++) {
            if (Character.isISOControl(value.charAt(i))) {
                throw new IllegalArgumentException(kind + " must not contain control characters");
            }
        }
        return value;
    }
}
