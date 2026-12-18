package io.github.anderson131a.landcore.testkit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.core.StreamReadFeature;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Strict JSON loader for checked-in scenarios. Duplicate keys are rejected,
 * mirroring tools/check_plan.py; the domain never reads files, only tests do.
 */
public final class JsonScenarios {

    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();

    private JsonScenarios() {
    }

    /** Parses a scenario file into a tree. */
    public static JsonNode parse(Path file) {
        Objects.requireNonNull(file, "file");
        try {
            return MAPPER.readTree(file.toFile());
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + file, e);
        }
    }

    /** Parses a scenario from text; used by tests that build small fixtures inline. */
    public static JsonNode parseString(String json) {
        Objects.requireNonNull(json, "json");
        try {
            return MAPPER.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("invalid JSON: " + e.getMessage(), e);
        }
    }

    /** @return the child of {@code node} named {@code field}, never null */
    public static JsonNode require(JsonNode node, String field) {
        JsonNode child = node.get(field);
        if (child == null || child.isMissingNode()) {
            throw new IllegalArgumentException("missing field: " + field);
        }
        return child;
    }
}
