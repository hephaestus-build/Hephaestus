package de.tum.cit.aet.hephaestus.mentor.review.team;

import static de.tum.cit.aet.hephaestus.mentor.review.team.TeamPacketFixtures.result;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Accepted;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Reason;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Refused;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamGuidanceChange.Invalid;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamDecisionReads;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.TeamGuidanceWrites;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The tool schema that the model answers with states what the reply check accepts, and the check is the authority.
 * Each test reads the shipped schema and holds it against the check's constants or its behavior, so neither can change
 * alone. No JSON Schema validator is on the classpath, so the tests read the schema's structure.
 *
 * <p>For the reply, the schema refuses what the check refuses as {@code MALFORMED}. For one guidance entry, the schema
 * refuses what the check leaves out as {@code SHAPE} or {@code UNKNOWN_VALUE}. The other reasons of an entry need the
 * review, which no schema can read. For the choice and a revisit, a small reader of the schema's keywords holds each
 * shape against the check in both directions.
 *
 * <p>Some rules stay in the check alone, because JSON Schema cannot state them exactly: text that is blank, that holds a
 * NUL or an unpaired surrogate, two options with the same id, one decision revisited twice, and parts on a revisit that
 * does not conclude {@code FULLY_EVIDENCED}. The schema accepts such a reply, and the check drops or refuses it. A list
 * of ids that names one id twice passes both: the check reads it once.
 */
@Tag("unit")
class TeamSealToolSchemaTest {
    private static final long PRACTICE = 3;
    private static final Set<Invalid.Reason> SHAPE_REASONS = Set.of(Invalid.Reason.SHAPE, Invalid.Reason.UNKNOWN_VALUE);
    private static final Instant SEALED = Instant.parse("2026-12-03T09:00:00Z");
    private static final String UUID_PATTERN = "^" + TeamSealReply.UUID_TEXT.pattern() + "$";

    /** The keywords that {@link #accepts} reads. A keyword that the schema gains fails the test until it reads it. */
    private static final Set<String> KEYWORDS = Set.of(
            "type",
            "description",
            "properties",
            "required",
            "additionalProperties",
            "items",
            "anyOf",
            "const",
            "enum",
            "pattern",
            "minItems",
            "maxItems",
            "maxLength");

    private final ObjectMapper mapper = new ObjectMapper();
    private final JsonNode schema = mapper.readTree(TeamSealHandler.TOOL_PARAMETERS);
    private final UUID routes = UUID.randomUUID();

    /** A decision on an earlier version, so the review owes it one revisit. */
    private final TeamDecisionReads.Head decision = new TeamDecisionReads.Head(
            UUID.randomUUID(),
            UUID.randomUUID(),
            PRACTICE,
            "key:other",
            UUID.randomUUID(),
            TeamDecisionReads.State.OPEN,
            "We will plan a fallback.",
            SEALED.minusSeconds(3600));

    private final TeamSealPacket packet = TeamSealPacket.of(
            mapper,
            new TeamSealPacket.Input(
                    41,
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    SEALED,
                    List.of(result(
                            routes,
                            PRACTICE,
                            ResultOutcome.NOT_MET,
                            "The route has no fallback",
                            UUID.randomUUID(),
                            SEALED)),
                    null,
                    List.of(decision),
                    Set.of(),
                    List.of()));
    private final List<TeamChoices.Candidate> candidates = TeamChoices.of(packet, List.of());

    @Test
    void shouldRequireExactlyTheFieldsOfAReplyThatTheCheckAccepts() {
        var fields = new HashSet<>(TeamSealReply.FIELDS);
        fields.add(TeamSealReply.GUIDANCE);

        assertThat(strings(schema.get("required"))).isEqualTo(TeamSealReply.FIELDS);
        assertThat(schema.get("properties").propertyNames()).containsExactlyInAnyOrderElementsOf(fields);
        assertThat(schema.get("additionalProperties").asBoolean()).isFalse();
        assertIds(schema.get("properties").get("citations"), 1);
        assertThat(schema.get("properties").get("body").get("maxLength").asInt())
                .isEqualTo(TeamSealReply.MAX_BODY);
    }

    @Test
    void shouldStateTheChoiceExactlyAsTheCheckReadsIt() {
        var choice = schema.get("properties").get("choice");
        assertThat(strings(choice.get("type"))).containsExactlyInAnyOrder("object", "null");
        assertObject(choice, TeamSealLoop.CHOICE_FIELDS);
        var properties = choice.get("properties");
        assertThat(properties.get("problem").get("pattern").asString()).isEqualTo(UUID_PATTERN);
        assertIds(properties.get("citations"), 1);

        var options = properties.get("options");
        assertThat(options.get("minItems").asInt()).isEqualTo(TeamSealLoop.MIN_OPTIONS);
        assertThat(options.get("maxItems").asInt()).isEqualTo(TeamSealLoop.MAX_OPTIONS);
        var option = options.get("items");
        assertObject(option, TeamSealLoop.OPTION_FIELDS);
        assertThat(option.get("properties").get("id").get("pattern").asString())
                .isEqualTo("^" + TeamSealLoop.OPTION_ID.pattern() + "$");
        assertThat(option.get("properties").get("text").get("maxLength").asInt())
                .isEqualTo(TeamSealLoop.MAX_OPTION);
    }

    @Test
    void shouldStateEachRevisitExactlyAsTheCheckReadsIt() {
        var revisit = schema.get("properties").get("revisits").get("items");
        assertObject(revisit, TeamSealLoop.REVISIT_FIELDS);
        var properties = revisit.get("properties");
        assertThat(properties.get("decision").get("pattern").asString()).isEqualTo(UUID_PATTERN);
        assertThat(strings(properties.get("conclusion").get("enum")))
                .containsExactlyInAnyOrderElementsOf(Arrays.stream(TeamPost.Conclusion.values())
                        .map(Enum::name)
                        .toList());
        assertThat(properties.get("statement").get("maxLength").asInt()).isEqualTo(TeamSealLoop.MAX_STATEMENT);
        assertIds(properties.get("citations"), 1);
        var part = properties.get("parts").get("items");
        assertObject(part, TeamSealLoop.PART_FIELDS);
        assertThat(part.get("properties").get("citation").get("pattern").asString())
                .isEqualTo(UUID_PATTERN);
    }

    /**
     * A reply with a choice and a revisit that the schema accepts keeps both. Each change of the choice or the revisit
     * that the schema refuses makes the check drop the choice, refuse the revisit or refuse the reply. The other way
     * round, every path of the choice and the revisits that the check can name for a malformed shape is one that a
     * change here breaks, and the schema refuses that change too.
     */
    @Test
    void shouldRefuseOrDropEachChoiceAndRevisitThatTheSchemaRefuses() {
        var sample = full();
        assertThat(accepts(schema, sample)).isTrue();
        assertThat(kept(sample)).isEqualTo(new Kept(true, null));

        var named = new LinkedHashSet<ReplyShape.Path>();
        for (var change : shapes()) {
            var reply = sample.deepCopy();
            change.getPayload().accept(reply);
            var kept = kept(reply);

            assertThat(accepts(schema, reply)).as(change.getName()).isFalse();
            assertThat(kept.all()).as(change.getName()).isFalse();
            var shape = kept.shape();
            if (shape != null) named.add(shape.path());
        }
        assertThat(named)
                .containsExactlyInAnyOrderElementsOf(Arrays.stream(ReplyShape.Path.values())
                        .filter(path ->
                                path.part() == ReplyShape.Part.CHOICE || path.part() == ReplyShape.Part.REVISITS)
                        .toList());
    }

    /** What only the check reads: the schema accepts each of these, and the check does not keep it. */
    @Test
    void shouldLeaveToTheCheckWhatTheSchemaCannotState() {
        var sample = full();
        List<Named<Consumer<ObjectNode>>> checkOnly = List.of(
                Named.of("blank option text", reply -> option(reply).put("text", "   ")),
                Named.of("option text with a NUL", reply -> option(reply).put("text", "Plan\0 a route")),
                Named.of("two options with one id", reply -> {
                    var options = choiceOf(reply).withArray("options");
                    ((ObjectNode) options.get(1))
                            .put("id", options.get(0).get("id").asString());
                }),
                Named.of("blank statement", reply -> revisitOf(reply).put("statement", "   ")),
                Named.of(
                        "one decision revisited twice",
                        reply ->
                                reply.withArray("revisits").add(revisitOf(reply).deepCopy())));
        for (var change : checkOnly) {
            var reply = sample.deepCopy();
            change.getPayload().accept(reply);

            assertThat(accepts(schema, reply)).as(change.getName()).isTrue();
            assertThat(kept(reply).all()).as(change.getName()).isFalse();
        }
    }

    /**
     * JSON Schema counts a string's length in code points, and so does the check. A character outside the Basic
     * Multilingual Plane is one code point and two Java chars, so text of such characters exactly at the limit passes
     * both, and one more character fails both.
     */
    @ParameterizedTest
    @ValueSource(strings = {"body", "option", "statement"})
    void shouldCountALimitInCodePointsAsTheCheckDoes(String field) {
        var emoji = "\uD83D\uDEA6";
        int max = switch (field) {
            case "body" -> TeamSealReply.MAX_BODY;
            case "option" -> TeamSealLoop.MAX_OPTION;
            default -> TeamSealLoop.MAX_STATEMENT;
        };
        Consumer<ObjectNode> fill = reply -> {
            var text = emoji.repeat(max);
            switch (field) {
                case "body" -> reply.put("body", text);
                case "option" -> option(reply).put("text", text);
                default -> revisitOf(reply).put("statement", text);
            }
        };
        var atLimit = full();
        fill.accept(atLimit);
        assertThat(emoji.repeat(max).length()).isEqualTo(2 * max);
        assertThat(accepts(schema, atLimit)).isTrue();
        assertThat(kept(atLimit).all()).isTrue();

        var past = atLimit.deepCopy();
        switch (field) {
            case "body" -> past.put("body", emoji.repeat(max + 1));
            case "option" -> option(past).put("text", emoji.repeat(max + 1));
            default -> revisitOf(past).put("statement", emoji.repeat(max + 1));
        }
        assertThat(accepts(schema, past)).isFalse();
        assertThat(kept(past).all()).isFalse();
    }

    @Test
    void shouldStateEachGuidanceEntryExactlyAsTheCheckReadsIt() {
        var guidance = schema.get("properties").get("guidance");
        assertThat(guidance.get("type").asString()).isEqualTo("array");
        var branches = branches();

        assertThat(branches.keySet()).containsExactlyInAnyOrder("REVISE", "RETIRE");
        assertBranch(branch("REVISE"), TeamSealGuidance.REVISE);
        assertBranch(branch("RETIRE"), TeamSealGuidance.RETIRE);
        var revise = branch("REVISE").get("properties");
        assertThat(revise.get("text").get("type").asString()).isEqualTo("string");
        assertIds(revise.get("observations"), 0);
        assertIds(revise.get("decisions"), 0);
    }

    /** Every reason that the schema offers is one that the check knows, and the check knows no other. */
    @Test
    void shouldOfferExactlyTheRetireReasonsThatTheCheckKnows() {
        var retire = branch("RETIRE");
        var offered = strings(retire.get("properties").get("reason").get("enum"));

        for (var reason : TeamGuidanceWrites.RetireReason.values()) {
            var entry = sample(retire);
            entry.put("reason", reason.name());
            var known = !SHAPE_REASONS.contains(reasonOf(entry));
            assertThat(known).as(reason.name()).isEqualTo(offered.contains(reason.name()));
        }
        // A reason that only the schema offers would reach the check as an unknown value.
        assertThat(offered)
                .isSubsetOf(Arrays.stream(TeamGuidanceWrites.RetireReason.values())
                        .map(Enum::name)
                        .toList());
    }

    /**
     * Each branch's entry, with every required field and none other, passes the check's shape rules. Without a required
     * field, with a field of the other branch, or with a field that no branch has, the schema refuses it, and the
     * check leaves it out for its shape.
     */
    @Test
    void shouldLeaveOutForItsShapeEachEntryThatTheSchemaRefuses() {
        for (var branch : branches().values()) {
            var entry = sample(branch);
            assertThat(reasonOf(entry)).as(entry.toString()).isNotIn(SHAPE_REASONS);

            var refused = new ArrayList<ObjectNode>();
            for (var field : strings(branch.get("required"))) {
                var without = entry.deepCopy();
                without.remove(field);
                refused.add(without);
            }
            for (var field : List.of("text", "reason", "note")) {
                if (entry.has(field)) continue;
                var with = entry.deepCopy();
                with.put(field, "RESOLVED");
                refused.add(with);
            }
            var unknown = entry.deepCopy();
            unknown.put("change", "REWRITE");
            refused.add(unknown);
            var named = entry.deepCopy();
            named.put("practice", String.valueOf(PRACTICE));
            refused.add(named);

            for (var each : refused) {
                assertThat(reasonOf(each)).as(each.toString()).isIn(SHAPE_REASONS);
            }
        }
    }

    /** Without a required field, or with a field that the schema does not list, the check refuses the whole reply. */
    @Test
    void shouldRefuseAReplyThatTheSchemaRefusesAsMalformed() {
        var reply = reply();
        assertThat(check(reply)).isInstanceOf(Accepted.class);

        var refused = new ArrayList<ObjectNode>();
        for (var field : strings(schema.get("required"))) {
            var without = reply.deepCopy();
            without.remove(field);
            refused.add(without);
        }
        var extra = reply.deepCopy();
        extra.put("note", "Plan routes.");
        refused.add(extra);
        var guidance = reply.deepCopy();
        guidance.putObject(TeamSealReply.GUIDANCE);
        refused.add(guidance);

        for (var each : refused) {
            assertThat(check(each))
                    .as(each.toString())
                    .isInstanceOfSatisfying(
                            Refused.class,
                            refusal -> assertThat(refusal.reason()).isEqualTo(Reason.MALFORMED));
        }
    }

    private void assertBranch(JsonNode branch, Set<String> fields) {
        assertThat(branch.get("type").asString()).isEqualTo("object");
        assertThat(strings(branch.get("required"))).isEqualTo(fields);
        assertThat(branch.get("properties").propertyNames()).containsExactlyInAnyOrderElementsOf(fields);
        assertThat(branch.get("additionalProperties").asBoolean()).isFalse();
        assertThat(branch.get("properties").get("practice").get("type").asString())
                .isEqualTo("integer");
    }

    /**
     * At least {@code minItems} and at most as many ids as the check reads, each in the form that the check reads. A
     * list that the check keeps empty has no {@code minItems}.
     */
    private static void assertIds(JsonNode ids, int minItems) {
        assertThat(ids.get("type").asString()).isEqualTo("array");
        assertThat(ids.has("minItems") ? ids.get("minItems").asInt() : 0).isEqualTo(minItems);
        assertThat(ids.get("maxItems").asInt()).isEqualTo(TeamSealReply.MAX_CITATIONS);
        assertThat(ids.get("items").get("type").asString()).isEqualTo("string");
        assertThat(ids.get("items").get("pattern").asString()).isEqualTo(UUID_PATTERN);
    }

    /** An object with exactly these fields, each required, and no other. */
    private static void assertObject(JsonNode object, Set<String> fields) {
        assertThat(strings(object.get("required"))).isEqualTo(fields);
        assertThat(object.get("properties").propertyNames()).containsExactlyInAnyOrderElementsOf(fields);
        assertThat(object.get("additionalProperties").asBoolean()).isFalse();
    }

    /** The changes of the choice and the revisit that break the schema, each by its name. */
    private static List<Named<Consumer<ObjectNode>>> shapes() {
        var id = UUID.randomUUID().toString();
        return List.of(
                Named.of("choice is text", reply -> reply.put("choice", "verify")),
                Named.of("choice is a list", reply -> reply.putArray("choice")),
                Named.of("choice has an extra key", reply -> choiceOf(reply).put("note", "x")),
                Named.of("choice has no problem", reply -> choiceOf(reply).remove("problem")),
                Named.of("choice has no options", reply -> choiceOf(reply).remove("options")),
                Named.of("choice has no citations", reply -> choiceOf(reply).remove("citations")),
                Named.of("problem is no id", reply -> choiceOf(reply).put("problem", "route")),
                Named.of(
                        "problem in capitals",
                        reply -> choiceOf(reply)
                                .put(
                                        "problem",
                                        choiceOf(reply)
                                                .get("problem")
                                                .asString()
                                                .toUpperCase(Locale.ROOT))),
                Named.of("problem is a number", reply -> choiceOf(reply).put("problem", 7)),
                Named.of("options are text", reply -> choiceOf(reply).put("options", "verify")),
                Named.of(
                        "one option",
                        reply -> choiceOf(reply).withArray("options").remove(1)),
                Named.of("four options", reply -> {
                    var options = choiceOf(reply).withArray("options");
                    options.addObject().put("id", "third").put("text", "A third way");
                    options.addObject().put("id", "fourth").put("text", "A fourth way");
                }),
                Named.of(
                        "options are text items",
                        reply -> choiceOf(reply)
                                .putArray("options")
                                .add("verify")
                                .add("compare")),
                Named.of("an option has an extra key", reply -> option(reply).put("note", "x")),
                Named.of("an option has no id", reply -> option(reply).remove("id")),
                Named.of("an option has no text", reply -> option(reply).remove("text")),
                Named.of("option id is a number", reply -> option(reply).put("id", 7)),
                Named.of("option id in capitals", reply -> option(reply).put("id", "Verify")),
                Named.of("option id is empty", reply -> option(reply).put("id", "")),
                Named.of("option id past 16 characters", reply -> option(reply).put("id", "a".repeat(17))),
                Named.of("option text is a number", reply -> option(reply).put("text", 7)),
                Named.of(
                        "option text past its bound",
                        reply -> option(reply).put("text", "a".repeat(TeamSealLoop.MAX_OPTION + 1))),
                Named.of("choice citations are text", reply -> choiceOf(reply).put("citations", id)),
                Named.of("choice cites nothing", reply -> choiceOf(reply).putArray("citations")),
                Named.of(
                        "a choice citation is no id",
                        reply -> choiceOf(reply).putArray("citations").add("route")),
                Named.of(
                        "too many choice citations",
                        reply -> tooMany(choiceOf(reply).putArray("citations"))),
                Named.of("revisits are an object", reply -> reply.putObject("revisits")),
                Named.of(
                        "a revisit is text", reply -> reply.putArray("revisits").add("revisit")),
                Named.of("a revisit has an extra key", reply -> revisitOf(reply).put("draftNote", "x")),
                Named.of("a revisit has no decision", reply -> revisitOf(reply).remove("decision")),
                Named.of(
                        "a revisit has no conclusion", reply -> revisitOf(reply).remove("conclusion")),
                Named.of("a revisit has no statement", reply -> revisitOf(reply).remove("statement")),
                Named.of("a revisit has no citations", reply -> revisitOf(reply).remove("citations")),
                Named.of("a revisit has no parts", reply -> revisitOf(reply).remove("parts")),
                Named.of("decision is no id", reply -> revisitOf(reply).put("decision", "route")),
                Named.of("an unknown conclusion", reply -> revisitOf(reply).put("conclusion", "RESOLVED")),
                Named.of("conclusion is a number", reply -> revisitOf(reply).put("conclusion", 7)),
                Named.of("statement is a number", reply -> revisitOf(reply).put("statement", 7)),
                Named.of(
                        "statement past its bound",
                        reply -> revisitOf(reply).put("statement", "a".repeat(TeamSealLoop.MAX_STATEMENT + 1))),
                Named.of("revisit citations are text", reply -> revisitOf(reply).put("citations", id)),
                Named.of("a revisit cites nothing", reply -> revisitOf(reply).putArray("citations")),
                Named.of(
                        "a revisit citation is no id",
                        reply -> revisitOf(reply).putArray("citations").add("route")),
                Named.of(
                        "too many revisit citations",
                        reply -> tooMany(revisitOf(reply).putArray("citations"))),
                Named.of("parts are text", reply -> revisitOf(reply).put("parts", "route")),
                Named.of(
                        "a part is text",
                        reply -> revisitOf(reply).withArray("parts").add("route")),
                Named.of(
                        "a part has an extra key",
                        reply -> revisitOf(reply)
                                .withArray("parts")
                                .addObject()
                                .put("text", "We will plan a fallback.")
                                .put("citation", id)
                                .put("note", "x")),
                Named.of(
                        "a part has no citation",
                        reply -> revisitOf(reply)
                                .withArray("parts")
                                .addObject()
                                .put("text", "We will plan a fallback.")),
                Named.of(
                        "a part citation is no id",
                        reply -> revisitOf(reply)
                                .withArray("parts")
                                .addObject()
                                .put("text", "We will plan a fallback.")
                                .put("citation", "route")));
    }

    private static ObjectNode choiceOf(ObjectNode reply) {
        return reply.withObject("choice");
    }

    private static ObjectNode option(ObjectNode reply) {
        return (ObjectNode) choiceOf(reply).withArray("options").get(0);
    }

    private static ObjectNode revisitOf(ObjectNode reply) {
        return (ObjectNode) reply.withArray("revisits").get(0);
    }

    /** One citation more than a list of ids may hold, each a canonical id. */
    private static void tooMany(ArrayNode citations) {
        for (int each = 0; each <= TeamSealReply.MAX_CITATIONS; each++) {
            citations.add(UUID.randomUUID().toString());
        }
    }

    /** A reply with a choice on the review's one candidate and a revisit of the due decision, both of which pass. */
    private ObjectNode full() {
        var reply = reply();
        var choice = reply.putObject("choice")
                .put("problem", candidates.getFirst().problemId().toString());
        var options = choice.putArray("options");
        options.addObject().put("id", "verify").put("text", "Verify the current route");
        options.addObject().put("id", "compare").put("text", "Compare another route");
        choice.putArray("citations").add(routes.toString());
        var revisit = reply.putArray("revisits")
                .addObject()
                .put("decision", decision.id().toString())
                .put("conclusion", "CHANGE_SHOWN")
                .put("statement", "The route now has a fallback.");
        revisit.putArray("citations").add(routes.toString());
        revisit.putArray("parts");
        return reply;
    }

    /**
     * Whether the check kept the reply's choice and its one revisit, and the shape of what it did not keep: the reply
     * that it refused, the choice that it dropped, or the revisit that it refused.
     */
    private record Kept(boolean all, @Nullable ReplyShape shape) {}

    private Kept kept(JsonNode reply) {
        return switch (check(reply)) {
            case Refused refused -> new Kept(false, refused.shape());
            case Accepted accepted -> {
                var dropped = accepted.droppedChoice();
                if (dropped != null) yield new Kept(false, dropped.shape());
                if (!accepted.refusedRevisits().isEmpty()) {
                    yield new Kept(false, accepted.refusedRevisits().getFirst().shape());
                }
                yield new Kept(accepted.choice() != null && accepted.revisits().size() == 1, null);
            }
        };
    }

    /**
     * Whether the schema accepts the value. It reads the keywords that the tool schema uses, with their JSON Schema
     * meaning: {@code pattern} matches anywhere unless anchored, and {@code maxLength} counts code points.
     */
    private static boolean accepts(JsonNode schema, JsonNode value) {
        assertThat(KEYWORDS).containsAll(schema.propertyNames());
        if (schema.has("anyOf")) {
            boolean any = false;
            for (var branch : schema.get("anyOf")) any |= accepts(branch, value);
            if (!any) return false;
        }
        if (schema.has("type") && !typed(schema.get("type"), value)) return false;
        if (schema.has("const") && !schema.get("const").equals(value)) return false;
        if (schema.has("enum") && !strings(schema.get("enum")).contains(value.asString(""))) return false;
        if (value.isString()) {
            var text = value.asString();
            if (schema.has("pattern")
                    && !Pattern.compile(schema.get("pattern").asString())
                            .matcher(text)
                            .find()) return false;
            if (schema.has("maxLength")
                    && text.codePointCount(0, text.length())
                            > schema.get("maxLength").asInt()) {
                return false;
            }
        }
        if (value.isArray()) {
            if (schema.has("minItems") && value.size() < schema.get("minItems").asInt()) return false;
            if (schema.has("maxItems") && value.size() > schema.get("maxItems").asInt()) return false;
            if (schema.has("items")) {
                for (var item : value) {
                    if (!accepts(schema.get("items"), item)) return false;
                }
            }
        }
        if (value.isObject()) {
            if (schema.has("required")) {
                for (var field : schema.get("required")) {
                    if (!value.has(field.asString())) return false;
                }
            }
            var properties = schema.path("properties");
            boolean closed = schema.has("additionalProperties")
                    && !schema.get("additionalProperties").asBoolean();
            for (var field : value.propertyNames()) {
                if (properties.has(field)) {
                    if (!accepts(properties.get(field), value.get(field))) return false;
                } else if (closed) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean typed(JsonNode type, JsonNode value) {
        if (type.isArray()) {
            for (var each : type) {
                if (typed(each, value)) return true;
            }
            return false;
        }
        return switch (type.asString()) {
            case "object" -> value.isObject();
            case "array" -> value.isArray();
            case "string" -> value.isString();
            case "integer" -> value.isIntegralNumber();
            case "null" -> value.isNull();
            default -> throw new AssertionError("The test reads no type " + type.asString());
        };
    }

    /** The branches of a guidance entry, by the one change that each allows. */
    private Map<String, JsonNode> branches() {
        var branches = new LinkedHashMap<String, JsonNode>();
        for (var branch : schema.get("properties").get("guidance").get("items").get("anyOf")) {
            branches.put(branch.get("properties").get("change").get("const").asString(), branch);
        }
        return branches;
    }

    private JsonNode branch(String change) {
        return Objects.requireNonNull(branches().get(change));
    }

    /** An entry with each required field of the branch and no other, for the practice that the review assessed. */
    private ObjectNode sample(JsonNode branch) {
        var entry = mapper.createObjectNode();
        var properties = branch.get("properties");
        for (var field : strings(branch.get("required"))) {
            var property = properties.get(field);
            if (property.has("const")) {
                entry.set(field, property.get("const"));
            } else if (property.has("enum")) {
                entry.set(field, property.get("enum").get(0));
            } else {
                switch (field) {
                    case "practice" -> entry.put(field, PRACTICE);
                    case "text" -> entry.put(field, "Plan a fallback for each route.");
                    case "observations" -> entry.putArray(field).add(routes.toString());
                    default -> entry.putArray(field);
                }
            }
        }
        return entry;
    }

    /** Why the check left out the reply's one guidance entry, or null when it did not. */
    private Invalid.@Nullable Reason reasonOf(ObjectNode entry) {
        var reply = reply();
        reply.putArray(TeamSealReply.GUIDANCE).add(entry);
        var checked = check(reply);
        assertThat(checked).isInstanceOf(Accepted.class);
        var guidance = ((Accepted) checked).guidance();
        assertThat(guidance).hasSize(1);
        return guidance.getFirst() instanceof Invalid invalid ? invalid.reason() : null;
    }

    private ObjectNode reply() {
        var reply = mapper.createObjectNode();
        reply.put("body", "The route has no fallback.");
        reply.putArray("citations").add(routes.toString());
        reply.putNull("choice");
        reply.putArray("revisits");
        return reply;
    }

    private TeamSealReply.Checked check(JsonNode reply) {
        return TeamSealReply.check(
                mapper, reply.toString(), packet, candidates, new TeamSealReply.MemberNames(Set.of(), Set.of()));
    }

    private static Set<String> strings(JsonNode values) {
        var strings = new HashSet<String>();
        for (var value : values) strings.add(value.asString());
        return strings;
    }
}
