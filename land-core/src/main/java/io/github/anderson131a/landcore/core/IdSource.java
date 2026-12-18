package io.github.anderson131a.landcore.core;

/**
 * Source of opaque identifiers, injected by the host (docs/architecture.md).
 * Implementations must never repeat a value for the same kind; determinism
 * across identical runs is desirable for tests and replays.
 */
public interface IdSource {

    /**
     * @param kind label of the id family, e.g. {@code "territory"}
     * @return a fresh identifier text unique within the kind, never blank
     */
    String next(String kind);
}
