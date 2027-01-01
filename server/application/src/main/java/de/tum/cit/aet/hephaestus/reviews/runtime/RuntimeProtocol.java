package de.tum.cit.aet.hephaestus.reviews.runtime;

import de.tum.cit.aet.hephaestus.platform.persistence.StorableText;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

final class RuntimeProtocol {
    private RuntimeProtocol() {}

    /** The summary columns of a result and of a problem hold this many characters. */
    private static final int SUMMARY = 255;

    private static final Set<String> REASONS = Set.of(
            "INELIGIBLE",
            "WITHHELD",
            "SUPERSEDED",
            "STOPPED",
            "WAIT_EXPIRED",
            "UNAVAILABLE",
            "UNSUPPORTED",
            "ERASED",
            "EXPIRED",
            "INCOMPLETE",
            "MODEL_UNBOUND",
            "BUDGET_REACHED",
            "TIME_LIMIT",
            "ANSWER_TOO_LONG",
            "INVALID_ANSWER",
            "PROVIDER_FAILED",
            "UNCERTAIN",
            "RESOURCE_LIMIT",
            "WORKFLOW_FAILED",
            "NO_CHECK",
            "DUPLICATE_CHECK",
            "BAD_TARGET",
            "BAD_QUOTE",
            "UNPROVEN_ABSENCE",
            "CONTRADICTION");

    static ObjectNode object() {
        return JsonNodeFactory.instance.objectNode();
    }

    static void require(boolean valid, String reason) {
        if (!valid) throw new IllegalArgumentException(reason);
    }

    static void fields(JsonNode node, String names) {
        require(node.isObject() && Set.of(names.split(" ")).containsAll(node.propertyNames()), "invalid");
    }

    static String text(JsonNode node, String key) {
        var value = node.path(key);
        require(
                value.isString()
                        && !value.asString().isBlank()
                        && value.asString().length() <= 4096
                        && StorableText.isStorable(value.asString()),
                "invalid");
        return value.asString();
    }

    static int positive(JsonNode value, String name) {
        var n = value.path(name);
        require(n.isIntegralNumber() && n.canConvertToInt() && n.intValue() > 0, "invalid");
        return n.intValue();
    }

    static JsonNode some(JsonNode node, String key) {
        var array = node.path(key);
        require(array.isArray() && !array.isEmpty(), "invalid");
        return array;
    }

    static void settlement(JsonNode body) {
        text(body, "lease");
        if (text(body, "end").equals("usable")) {
            fields(body, "owner call attempt inputDigest lease end usage response");
            var ref = body.path("response");
            fields(ref, "id digest");
            text(ref, "id");
            text(ref, "digest");
        } else {
            fields(body, "owner call attempt inputDigest lease end usage reason cooldownMs");
            require(Set.of("uncertain", "refused", "failed").contains(text(body, "end")), "invalid");
            text(body, "reason");
            if (body.has("cooldownMs")) {
                require(text(body, "end").equals("failed") && !body.has("usage"), "invalid");
                positive(body, "cooldownMs");
            }
        }
    }

    static String digest(JsonNode node) {
        var digest = new CanonicalDigest();
        add(digest, node);
        return digest.hex();
    }

    private static void add(CanonicalDigest digest, JsonNode node) {
        if (node.isObject()) {
            digest.add("{");
            node.propertyNames().stream().sorted().forEach(key -> add(digest.add(key), node.path(key)));
            digest.add("}");
        } else if (node.isArray()) {
            digest.add("[");
            for (var item : node) add(digest, item);
            digest.add("]");
        } else digest.add(node.toString());
    }

    static boolean append(long last, long position, @Nullable String prior, String digest) {
        if (position == last + 1) return true;
        require(position <= last, "outOfOrder");
        require(digest.equals(prior), "conflict");
        return false;
    }

    static String gap(String state, String reason) {
        String fallback = switch (state) {
            case "finished" -> "NO_CHECK";
            case "failed" -> "WORKFLOW_FAILED";
            case "canceled" -> "STOPPED";
            default -> throw new IllegalArgumentException("invalid");
        };
        if (reason.isEmpty()) return fallback;
        require(REASONS.contains(reason), "invalid");
        return reason;
    }

    static void event(JsonNode event) {
        switch (text(event, "kind")) {
            case "end" -> {
                fields(event, "run position kind state reason");
                gap(text(event, "state"), event.has("reason") ? text(event, "reason") : "");
            }
            case "expected" -> {
                fields(event, "run position kind path ids");
                strings(event.path("path"));
                strings(event.path("ids"));
                require(
                        event.path("ids").valueStream().distinct().count()
                                == event.path("ids").size(),
                        "invalid");
            }
            case "progress" -> {
                fields(event, "run position kind progress");
                var step = event.path("progress");
                text(step, "node");
                strings(step.path("path"));
                positive(step, "attempt");
                Instant.parse(text(step, "at"));
                String variant = switch (text(step, "state")) {
                    case "queued", "running", "finished" -> "";
                    case "waiting" -> {
                        text(step, "why");
                        if (step.has("until")) Instant.parse(text(step, "until"));
                        yield " why until";
                    }
                    case "failed", "blocked", "canceled" -> {
                        require(REASONS.contains(text(step, "reason")), "invalid");
                        yield " reason";
                    }
                    case "notTaken" -> {
                        text(step, "decision");
                        yield " decision";
                    }
                    case "reused" -> {
                        text(step, "sourceRun");
                        strings(step.path("sourcePath"));
                        yield " sourceRun sourcePath";
                    }
                    default -> throw new IllegalArgumentException("invalid");
                };
                fields(step, "node path attempt at counts childRun detail state operation calls" + variant);
                if (step.has("operation"))
                    require(
                            Set.of(
                                            "step",
                                            "find",
                                            "open",
                                            "search",
                                            "follow",
                                            "agent",
                                            "each",
                                            "parallel",
                                            "pipeline",
                                            "child",
                                            "log",
                                            "waitFor",
                                            "wait",
                                            "group",
                                            "begin",
                                            "finish",
                                            "fail",
                                            "expected")
                                    .contains(text(step, "operation")),
                            "invalid");
                if (step.has("calls")) {
                    var calls = step.path("calls");
                    require(
                            "agent".equals(step.path("operation").asString(""))
                                    && calls.isArray()
                                    && calls.valueStream()
                                            .allMatch(call -> call.isString()
                                                    && call.asString().matches("[0-9a-f]{64}"))
                                    && calls.valueStream().distinct().count() == calls.size(),
                            "invalid");
                }
                if (step.has("childRun")) text(step, "childRun");
                if (step.has("detail")) {
                    fields(step.path("detail"), "id digest");
                    text(step.path("detail"), "id");
                    text(step.path("detail"), "digest");
                }
                if (step.has("counts")) {
                    var counts = step.path("counts");
                    fields(counts, "expected finished failed canceled blocked");
                    require(counts.size() == 5, "invalid");
                    long sum = 0;
                    for (var count : counts) {
                        require(
                                count.isIntegralNumber() && count.canConvertToInt() && count.intValue() >= 0,
                                "invalid");
                        sum += count.intValue();
                    }
                    require(sum <= 2L * counts.path("expected").intValue(), "invalid");
                }
            }
            default -> throw new IllegalArgumentException("invalid");
        }
    }

    private static void strings(JsonNode list) {
        require(
                list.isArray()
                        && list.valueStream()
                                .allMatch(item -> item.isString()
                                        && !item.asString().isBlank()
                                        && item.asString().length() <= 512
                                        && StorableText.isStorable(item.asString())),
                "invalid");
    }

    static void closure(JsonNode body) {
        for (var coverage : some(body, "coverage")) {
            fields(coverage, "step receipts read presented omitted checks");
            text(coverage, "step");
            for (var array : new String[] {"receipts", "read", "presented", "omitted"})
                require(coverage.path(array).isArray(), "invalid");
            if (coverage.has("checks")) require(coverage.path("checks").isArray(), "invalid");
            for (var omission : coverage.path("omitted")) {
                fields(omission, "reason source");
                require(REASONS.contains(text(omission, "reason")), "invalid");
                if (omission.has("source")) text(omission, "source");
            }
        }
        String base = "review run version pin target coverage kind ";
        switch (text(body, "kind")) {
            case "check" -> {
                fields(body, base + "judgment");
                judgment(body.path("judgment"));
            }
            case "checked" -> {
                fields(body, base + "reason evidence");
                text(body, "reason");
                claims(some(body, "evidence"), false);
            }
            case "partial" -> {
                fields(body, base + "missing");
                for (var omission : some(body, "missing")) {
                    fields(omission, "reason source");
                    if (omission.has("source")) text(omission, "source");
                    require(REASONS.contains(text(omission, "reason")), "invalid");
                }
            }
            case "unchecked" -> {
                fields(body, base + "reason");
                require(REASONS.contains(text(body, "reason")), "invalid");
            }
            default -> throw new IllegalArgumentException("invalid");
        }
    }

    static void judgment(JsonNode value) {
        require(text(value, "summary").length() <= SUMMARY, "invalid");
        var outcome = text(value, "outcome");
        switch (outcome) {
            case "MET" -> {
                fields(value, "summary outcome evidence example");
                if (value.has("example")) quote(value.path("example"));
            }
            case "DOES_NOT_APPLY" -> fields(value, "summary outcome evidence");
            case "NOT_MET" -> fields(value, "summary outcome findings");
            case "COULD_NOT_DETERMINE" -> {
                fields(value, "summary outcome evidence question settledBy");
                text(value, "question");
                text(value, "settledBy");
            }
            default -> throw new IllegalArgumentException("invalid");
        }
        boolean problems = outcome.equals("NOT_MET");
        claims(some(value, problems ? "findings" : "evidence"), problems);
    }

    private static void claims(JsonNode claims, boolean problems) {
        for (var claim : claims) {
            String names = "kind statement quotes";
            if (problems) {
                names += " severity why nextStep known key";
                Severity.valueOf(text(claim, "severity"));
                for (var optional : List.of("why", "nextStep"))
                    if (claim.has(optional)) require(text(claim, optional).length() <= 4000, "invalid");
                for (var optional : List.of("known", "key"))
                    if (claim.has(optional)) require(text(claim, optional).length() <= 512, "invalid");
            }
            require(text(claim, "statement").length() <= (problems ? SUMMARY : 4000), "invalid");
            if (text(claim, "kind").equals("missing")) {
                names += " expected scope search";
                var search = claim.path("search");
                var query = search.path("query");
                var scope = text(claim, "scope");
                var expected = text(claim, "expected");
                boolean matches = switch (text(query, "op")) {
                    case "search" -> expected.equals(text(query, "text"));
                    case "follow" ->
                        scope.equals("record")
                                && expected.equals("issue reference")
                                && text(query, "relation").equals("issues")
                                && !query.path("incoming").asBoolean(false);
                    default -> false;
                };
                require(
                        matches
                                && scope.equals(text(search, "scope"))
                                && scope.equals(text(query, "part"))
                                && text(query, "item").equals(text(search.path("pin"), "work"))
                                && text(search, "status").equals("complete")
                                && !query.has("cursor")
                                && !query.has("member")
                                && !search.has("cursor")
                                && search.path("matches").isIntegralNumber()
                                && search.path("matches").canConvertToLong()
                                && search.path("matches").asLong() == 0,
                        "invalid");
            } else require(text(claim, "kind").equals("observed"), "invalid");
            fields(claim, names);
            var quotes = claim.path("quotes");
            require(
                    quotes.isArray()
                            && (!quotes.isEmpty()
                                    || (problems && text(claim, "kind").equals("missing"))),
                    "invalid");
            for (var quote : quotes) quote(quote);
        }
    }

    private static void quote(JsonNode quote) {
        fields(quote, "source revision from to quote");
        text(quote, "source");
        text(quote, "revision");
        text(quote, "quote");
        require(positive(quote, "from") <= positive(quote, "to"), "invalid");
    }
}
