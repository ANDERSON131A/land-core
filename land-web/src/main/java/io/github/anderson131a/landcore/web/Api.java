package io.github.anderson131a.landcore.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.anderson131a.landcore.testkit.PolicyOverrides;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Transport-independent dispatcher. The lock also serializes access to each sandbox. */
final class Api {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
    private final LinkedHashMap<String, Sandbox> games = new LinkedHashMap<>(16, .75f, true);
    record Response(int status, JsonNode body) {}

    static Response error(int status, String code) {
        return new Response(status, JSON.createObjectNode().put("code", code));
    }

    static String text(JsonNode body, String key) {
        if (!body.path(key).isTextual()) throw new IllegalArgumentException(key);
        return body.path(key).textValue();
    }

    /** Optional per-sandbox policy overrides; unknown or mistyped fields are rejected. */
    private static PolicyOverrides overrides(JsonNode node) {
        if (!node.isObject()) throw new IllegalArgumentException("policy");
        return new PolicyOverrides(
                optionalLong(node, "pricePerCell"),
                optionalLong(node, "maxRadius"),
                optionalLong(node, "minHoldDays"),
                optionalText(node, "earlyMode"),
                optionalLong(node, "noticeDays"),
                optionalLong(node, "caretakerDays"),
                optionalBool(node, "bargaining"),
                optionalBool(node, "auction"),
                optionalLong(node, "offlineDays"),
                optionalLong(node, "windowHours"),
                optionalLong(node, "floorPrice"),
                optionalBool(node, "partialExpansion"),
                optionalBool(node, "requireFullPurchasingPower"));
    }

    private static Long optionalLong(JsonNode node, String key) {
        JsonNode value = node.get(key);
        if (value == null || value.isNull()) return null;
        if (!value.isIntegralNumber() || !value.canConvertToLong()) throw new IllegalArgumentException(key);
        return value.longValue();
    }

    private static String optionalText(JsonNode node, String key) {
        JsonNode value = node.get(key);
        if (value == null || value.isNull()) return null;
        if (!value.isTextual()) throw new IllegalArgumentException(key);
        return value.textValue();
    }

    private static Boolean optionalBool(JsonNode node, String key) {
        JsonNode value = node.get(key);
        if (value == null || value.isNull()) return null;
        if (!value.isBoolean()) throw new IllegalArgumentException(key);
        return value.booleanValue();
    }

    static long number(JsonNode body, String key) {
        JsonNode value = body.path(key);
        if (!value.isIntegralNumber() || !value.canConvertToLong()) throw new IllegalArgumentException(key);
        return value.longValue();
    }

    synchronized Response route(String method, String url, String payload) {
        try {
            String[] parts = url.split("\\?", 2);
            String[] path = parts[0].split("/", -1);
            if (path.length < 3 || path.length > 5 || !path[1].equals("api") || !path[2].equals("sandboxes"))
                return error(404, "NOT_FOUND");
            JsonNode body = method.equals("POST") ? JSON.readTree(payload) : JSON.createObjectNode();
            if (!body.isObject()) return error(400, "INVALID_INPUT");
            if (path.length == 3 && method.equals("POST")) {
                String id = UUID.randomUUID().toString();
                var game = new Sandbox(id, body.has("scenario") ? text(body, "scenario") : "east",
                        body.has("program") ? text(body, "program") : "manual",
                        body.has("round") ? Math.toIntExact(number(body, "round")) : 1,
                        body.has("policy") ? overrides(body.get("policy")) : PolicyOverrides.none());
                games.put(id, game);
                if (games.size() > 64) games.pollFirstEntry();
                return new Response(200, game.state());
            }
            if (path.length == 3) return error(405, "METHOD_NOT_ALLOWED");
            Sandbox game = games.get(path[3]);
            if (game == null) return error(404, "NOT_FOUND");
            Map<String, Long> params = new LinkedHashMap<>();
            if (parts.length > 1) {
                for (String pair : parts[1].split("&")) {
                    String[] kv = pair.split("=", 2);
                    if (kv.length != 2) throw new IllegalArgumentException();
                    params.put(kv[0], Long.parseLong(kv[1]));
                }
            }
            String action = path.length == 4 ? method : method + "/" + path[4];
            JsonNode result = switch (action) {
                case "GET" -> game.state();
                case "DELETE" -> {
                    games.remove(path[3]);
                    yield JSON.createObjectNode().put("deleted", true);
                }
                case "GET/events" -> game.events(params.getOrDefault("after", 0L));
                case "GET/map" -> game.map(params);
                case "GET/standing" -> game.standings();
                case "POST/preview" -> game.preview(body);
                case "POST/commands" -> game.command(body);
                case "POST/advance" -> game.advance(body);
                default -> null;
            };
            return result == null ? error(404, "NOT_FOUND") : new Response(200, result);
        } catch (JsonProcessingException | IllegalArgumentException | ArithmeticException invalid) {
            return error(400, "INVALID_INPUT");
        }
    }
}
