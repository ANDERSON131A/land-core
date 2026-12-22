package io.github.anderson131a.landcore.web;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ApiTest {
    private final Api api = new Api();
    private final String root = "/api/sandboxes";

    private JsonNode post(String url, String body) {
        var response = api.route("POST", url, body);
        assertEquals(200, response.status(), response.body()::toString);
        return response.body();
    }

    @Test void fromEmptyToPartialExpansion() {
        var initial = post(root, "{\"scenario\":\"empty\"}");
        String url = root + "/" + initial.path("id").asText();
        var q = post(url + "/preview", "{\"x\":0,\"z\":0,\"radius\":5}");
        assertEquals(242, q.required("purchaseCost").intValue());
        var command = "{\"requestId\":\"first\",\"quoteId\":\"" + q.required("quoteId").asText() + "\"}";
        var receipt = post(url + "/commands", command);
        assertEquals(4758, receipt.required("balance").intValue());
        assertEquals(receipt, post(url + "/commands", command));
        var expand = "{\"territoryId\":\"" + receipt.required("territoryId").asText() + "\",\"radius\":12}";
        var preview = post(url + "/preview", expand);
        assertEquals(453, preview.required("purchasable").intValue());
        assertEquals(51, preview.required("frozen").intValue());
        assertEquals(1008, preview.required("purchasingPower").intValue());
        assertEquals(906, preview.required("purchaseCost").intValue());
        var result = post(url + "/commands", "{\"requestId\":\"second\",\"quoteId\":\""
                + preview.required("quoteId").asText() + "\"}");
        assertEquals(3852, result.required("balance").intValue());
        assertEquals(574, result.required("owned").intValue());
        var replay = post(url + "/commands", command);
        assertEquals(receipt.required("receiptRevision"), replay.required("receiptRevision"));
        assertEquals(3852, replay.required("balance").intValue());
        assertFalse(initial.has("events"), "state must not embed the full event list");
        var allEvents = api.route("GET", url + "/events?after=0", "").body();
        var cursor = allEvents.get(allEvents.size() - 2).required("sequence").longValue();
        var tail = api.route("GET", url + "/events?after=" + cursor, "").body();
        assertEquals(1, tail.size());
        assertEquals("ConflictDetected", tail.get(0).required("type").asText());
        assertEquals(51, tail.get(0).required("area").intValue());
        var layers = api.route("GET", url + "/map?minX=10&maxX=10&minZ=0&maxZ=0", "").body();
        assertEquals(2, layers.size());
        for (var layer : layers) {
            var rects = layer.required(layer.required("mine").asBoolean() ? "frozen" : "owned");
            assertEquals(1, rects.get(0).required("w").intValue());
        }
        assertEquals("KIND", layers.get(0).required("trait").asText());
        assertFalse(layers.get(1).has("trait"));
        assertEquals(200, api.route("DELETE", url, "").status());
        assertEquals(404, api.route("GET", url, "").status());
    }

    @Test void policyOverridesFollowTheSandboxAndValidate() {
        assertEquals(400, api.route("POST", root, "{\"policy\":{\"maxRadius\":200}}").status());
        assertEquals(400, api.route("POST", root, "{\"policy\":{\"earlyMode\":\"SOFT\"}}").status());
        assertEquals(400, api.route("POST", root, "{\"policy\":{\"bargaining\":\"yes\"}}").status());
        var game = post(root, """
                {"scenario":"empty","policy":{"pricePerCell":3,"maxRadius":10,"minHoldDays":2,
                 "earlyMode":"EARLY_VETO","noticeDays":1,"caretakerDays":7,"bargaining":true,
                 "auction":true,"floorPrice":2,"offlineDays":10,"windowHours":24,
                 "partialExpansion":true,"requireFullPurchasingPower":false}}
                """);
        String url = root + "/" + game.required("id").asText();
        assertEquals(3, game.required("pricePerCell").intValue());
        assertEquals(10, game.required("maxRadius").intValue());
        assertEquals(2, game.required("minHoldDays").intValue());
        assertEquals("EARLY_VETO", game.required("earlyMode").asText());
        var quote = post(url + "/preview", "{\"x\":0,\"z\":0,\"radius\":5}");
        assertEquals(121, quote.required("newCells").intValue());
        assertEquals(363, quote.required("purchaseCost").intValue());
        assertEquals(363, quote.required("purchasingPower").intValue());
        var tooFar = post(url + "/preview", "{\"x\":0,\"z\":0,\"radius\":12}");
        assertEquals("OUT_OF_BOUNDS", tooFar.required("code").asText());
    }

    @Test void staleAndReusedRequestsCannotChargeAgain() {
        String url = root + "/" + post(root, "{}").required("id").asText();
        String intent = "{\"territoryId\":\"initial-me\",\"radius\":12}";
        String first = post(url + "/preview", intent).required("quoteId").asText();
        String second = post(url + "/preview", intent).required("quoteId").asText();
        String command = "{\"requestId\":\"buy\",\"quoteId\":\"%s\"}";
        post(url + "/commands", command.formatted(first));
        var conflict = post(url + "/commands", command.formatted(second));
        assertEquals("IDEMPOTENCY_CONFLICT", conflict.required("code").asText());
        var stale = post(url + "/commands", command.formatted(second).replace("buy", "later"));
        assertEquals("STALE_REVISION", stale.required("code").asText());
        assertEquals(4094, stale.required("balance").intValue());
    }

    @Test void rejectsMalformedInputWithoutChangingState() {
        var state = post(root, "{}");
        String url = root + "/" + state.required("id").asText();
        for (String body : new String[]{"{", "{}", "{\"x\":1.5,\"z\":1,\"radius\":5}",
                "{\"x\":0,\"z\":1,\"radius\":18446744073709551617}"}) {
            assertEquals(400, api.route("POST", url + "/preview", body).status());
        }
        assertEquals(state, api.route("GET", url, "").body());
    }

    @Test void incomingProposalRequiresNoticeAndMatchingVersion() {
        var game = post(root, "{\"scenario\":\"invite\"}");
        String url = root + "/" + game.required("id").asText();
        var incoming = game.required("cases").get(0);
        String answer = """
                {"type":"accept","requestId":"accept","caseId":"%s","version":%d}
                """.formatted(incoming.required("id").asText(), incoming.required("version").longValue());
        var result = post(url + "/commands", answer);
        assertEquals("ACCEPTED_PENDING", result.at("/cases/0/state").asText());
        assertEquals(result, post(url + "/commands", answer));
        var stale = post(url + "/commands", answer.replace("\"requestId\":\"accept\"", "\"requestId\":\"late\""));
        assertEquals("STALE_REVISION", stale.required("code").asText());
        assertEquals("ACTIVE", post(url + "/advance", "{\"hour\":48}").at("/cases/0/state").asText());
        assertEquals(400, api.route("POST", url + "/advance", "{\"hour\":47}").status());
    }

    @Test void demoOutcomesAndManualIsolation() {
        var manual = post(root, "{}");
        for (var scenario : java.util.Map.of("east", "ACTIVE", "empty", "ACTIVE", "veto", "REJECTED",
                "away", "CARETAKER", "invite", "ACTIVE").entrySet()) {
            var game = post(root, "{\"scenario\":\"" + scenario.getKey() + "\",\"program\":\"demo\"}");
            String url = root + "/" + game.required("id").asText();
            for (int stage = 1; stage <= 3; stage++)
                game = post(url + "/advance", "{\"stage\":" + stage + "}");
            assertEquals(scenario.getValue(), game.at("/cases/0/state").asText(), scenario.getKey());
        }
        assertEquals(manual, api.route("GET", root + "/" + manual.required("id").asText(), "").body());
    }

    @Test void eligibilityWaitSurvivesAmbientSimulationAndStillRequiresConfirmation() {
        var game = post(root, "{\"scenario\":\"empty\"}");
        String url = root + "/" + game.required("id").asText();
        var quote = post(url + "/preview", "{\"x\":0,\"z\":0,\"radius\":12}");
        var bought = post(url + "/commands", "{\"requestId\":\"buy\",\"quoteId\":\""
                + quote.required("quoteId").asText() + "\"}");
        var started = post(url + "/commands", """
                {"requestId":"start","type":"start","source":"%s","target":"initial-Mika"}
                """.formatted(bought.required("territoryId").asText()));
        assertEquals("WAITING_ELIGIBILITY", started.at("/cases/0/state").asText());
        String confirm = """
                {"requestId":"open","type":"confirmEligibility","caseId":"%s","version":%d}
                """.formatted(started.required("caseId").asText(), started.at("/cases/0/version").longValue());
        assertEquals("HOLD_TOO_SHORT", post(url + "/commands", confirm).required("code").asText());
        post(url + "/advance", "{\"hour\":120}");
        var opened = post(url + "/commands", confirm.replace("open", "retry"));
        assertEquals("COMMITTED", opened.required("code").asText());
        var after = post(url + "/advance", "{\"hour\":174}");
        assertTrue(after.required("cases").findValuesAsText("state").contains("ACTIVE"));
    }

    @Test void auctionOnlyAndFullTourShareTheSameLedgerAndReceipt() {
        for (String program : new String[]{"full", "auction"}) {
            var game = post(root, "{\"program\":\"" + program + "\"}");
            String url = root + "/" + game.required("id").asText();
            if (program.equals("full")) {
                var stage = post(url + "/advance", "{\"stage\":4}");
                assertEquals(4923, stage.required("balance").intValue());
                game = post(url + "/advance", "{\"stage\":5}");
            }
            assertEquals(168, game.required("hour").intValue());
            assertEquals(153, game.required("held").intValue());
            assertEquals(3864, game.required("balance").intValue());
            var last = post(url + "/advance", "{\"stage\":15}");
            assertEquals(3819, last.required("balance").intValue());
            assertEquals(0, last.required("held").intValue());
            var rows = api.route("GET", url + "/standing", "").body();
            assertEquals(last.required("auctions"), rows);
            assertEquals(430, rows.at("/0/ownerIncome").intValue());
            assertEquals(22, rows.at("/0/rows/0/won").intValue());
            assertEquals(198, rows.at("/0/rows/0/paid").intValue());
            assertEquals(last, post(url + "/advance", "{\"stage\":15}"));
        }
    }

    @Test void thirtySixRoundsKeepManualStateAndAllocateEachCellOnce() {
        var manual = post(root, "{}");
        String original = root + "/" + manual.required("id").asText();
        for (int round = 1; round <= 36; round++) {
            String program = round % 2 == 0 ? "auction" : "full";
            var game = post(root, "{\"program\":\"" + program + "\",\"round\":" + round + "}");
            String url = root + "/" + game.required("id").asText();
            var paused = post(url + "/advance", "{\"stage\":6}");
            assertEquals(paused, api.route("GET", url, "").body());
            post(url + "/advance", "{\"stage\":7}");
            var end = post(url + "/advance", "{\"stage\":15}");
            assertEquals(0, end.required("held").intValue());
            assertEquals(new int[]{430, 462, 408}[(round - 1) % 3], end.at("/auctions/0/ownerIncome").intValue());
            var cells = new java.util.HashSet<String>();
            for (var row : end.at("/auctions/0/rows")) {
                int previous = cells.size();
                for (var rect : row.required("scope")) {
                    int x = rect.required("x").intValue(), z = rect.required("z").intValue();
                    for (int dx = 0; dx < rect.required("w").intValue(); dx++)
                        for (int dz = 0; dz < rect.required("h").intValue(); dz++) {
                            assertTrue(x + dx >= 10 && x + dx <= 12 && z + dz >= -9 && z + dz <= 7);
                            assertTrue(cells.add((x + dx) + ":" + (z + dz)));
                        }
                }
                assertEquals(row.required("won").intValue(), cells.size() - previous);
            }
            assertEquals(51, cells.size());
            assertEquals(200, api.route("DELETE", url, "").status());
        }
        assertEquals(manual, api.route("GET", original, "").body());
    }

    @Test void interactiveBidsRespectReplayAndReleaseOnReturn() {
        var game = post(root, "{\"scenario\":\"auction\"}");
        String url = root + "/" + game.required("id").asText();
        String bid = """
                {"type":"bid","requestId":"replace","source":"initial-me","auctionId":"%s","unitPrice":9,"quantity":22}
                """.formatted(game.at("/auctions/0/id").asText());
        var updated = post(url + "/commands", bid);
        assertEquals(198, updated.required("held").intValue());
        assertEquals(updated, post(url + "/commands", bid));
        var failed = post(url + "/commands", bid.replace("replace", "invalid").replace(":22", ":52"));
        assertEquals("INVALID_INPUT", failed.required("code").asText());
        assertEquals(updated.required("auctions"), failed.required("auctions"));
        var returned = post(url + "/advance", "{\"event\":\"ownerReturn\"}");
        assertEquals("CANCELLED", returned.at("/auctions/0/status").asText());
        assertEquals(4094, returned.required("balance").intValue());
        assertEquals(0, returned.required("held").intValue());
        var manual = post(root, "{}");
        assertEquals(400, api.route("POST", root + "/" + manual.required("id").asText() + "/advance",
                "{\"event\":\"ownerReturn\"}").status());
    }
}
