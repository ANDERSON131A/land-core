package io.github.anderson131a.landcore.testkit;

import java.nio.file.Path;
import java.util.Objects;

/**
 * Resolves the checked-in examples directory. Test builds inject it via
 * {@code -Dlandcore.examples}; no hard-coded repository paths in the code.
 */
public final class Examples {

    private static final String PROPERTY = "landcore.examples";

    private Examples() {
    }

    /** @return absolute path of the examples directory */
    public static Path dir() {
        String path = System.getProperty(PROPERTY);
        if (path == null || path.isEmpty()) {
            throw new IllegalStateException("missing system property -D" + PROPERTY);
        }
        return Objects.requireNonNull(Path.of(path).toAbsolutePath().normalize());
    }
}
