package io.github.anderson131a.landcore.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Immutable rule snapshot. Open cases keep the version they were created with,
 * so the normalized content travels with a stable digest (docs/architecture.md).
 * Values are scalars stored as strings, matching examples/policies.
 */
public final class PolicySnapshot {

    private static final int MAX_TEXT_LENGTH = 64;
    private static final int MAX_FIELD_LENGTH = 256;

    private final String version;
    private final SortedMap<String, String> entries;
    private final String digest;

    private PolicySnapshot(String version, SortedMap<String, String> entries, String digest) {
        this.version = version;
        this.entries = entries;
        this.digest = digest;
    }

    /**
     * Creates a snapshot; the digest is derived from the normalized content,
     * so equal content always yields the same digest regardless of map order.
     *
     * @param version policy version label, e.g. {@code "baseline-1"}
     * @param entries scalar settings, keys and values must be non-blank
     * @return an immutable snapshot
     */
    public static PolicySnapshot of(String version, Map<String, String> entries) {
        requireText("policyVersion", version, MAX_TEXT_LENGTH);
        Objects.requireNonNull(entries, "entries");
        SortedMap<String, String> normalized = new TreeMap<>();
        for (Map.Entry<String, String> entry : entries.entrySet()) {
            Objects.requireNonNull(entry.getKey(), "policy key");
            requireText("policy key", entry.getKey(), MAX_FIELD_LENGTH);
            String value = Objects.requireNonNull(entry.getValue(), "policy value for " + entry.getKey());
            requireText("policy value", value, MAX_FIELD_LENGTH);
            if (normalized.put(entry.getKey(), value) != null) {
                throw new IllegalArgumentException("duplicate policy key: " + entry.getKey());
            }
        }
        return new PolicySnapshot(
                version,
                Collections.unmodifiableSortedMap(normalized),
                digest(normalized));
    }

    /** @return the policy version label */
    public String version() {
        return version;
    }

    /** @return the normalized entries, sorted by key and unmodifiable */
    public SortedMap<String, String> entries() {
        return entries;
    }

    /** @return the value for {@code key}, or null when absent */
    public String value(String key) {
        return entries.get(key);
    }

    /** @return hex SHA-256 digest over the sorted {@code key=value} lines */
    public String digest() {
        return digest;
    }

    private static void requireText(String label, String text, int maxLength) {
        Objects.requireNonNull(text, label);
        if (text.isEmpty() || text.length() > maxLength) {
            throw new IllegalArgumentException(
                    label + " length must be 1.." + maxLength + " but was " + text.length());
        }
        for (int i = 0; i < text.length(); i++) {
            if (Character.isISOControl(text.charAt(i))) {
                throw new IllegalArgumentException(label + " must not contain control characters");
            }
        }
    }

    private static String digest(SortedMap<String, String> entries) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                md.update(entry.getKey().getBytes(StandardCharsets.UTF_8));
                md.update((byte) '=');
                md.update(entry.getValue().getBytes(StandardCharsets.UTF_8));
                md.update((byte) '\n');
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof PolicySnapshot snapshot
                && version.equals(snapshot.version)
                && digest.equals(snapshot.digest);
    }

    @Override
    public int hashCode() {
        return Objects.hash(version, digest);
    }

    @Override
    public String toString() {
        return "PolicySnapshot[version=" + version + ", digest=" + digest + ", entries=" + entries.size() + "]";
    }
}
