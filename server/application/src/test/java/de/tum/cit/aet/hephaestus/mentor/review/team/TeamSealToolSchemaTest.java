package de.tum.cit.aet.hephaestus.mentor.review.team;

import static de.tum.cit.aet.hephaestus.mentor.review.team.TeamPacketFixtures.result;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Accepted;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Reason;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Refused;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamGuidanceChange.Invalid;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.TeamGuidanceWrites;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The tool schema that the model answers with states what the reply check accepts, and the check is the authority.
 * Each test reads the shipped schema and holds it against the check's constants or its behavior, so neither can change
 * alone. No JSON Schema validator is on the classpath, so the tests read the schema's structure.
 *
 * <p>For the reply, the schema refuses what the check refuses as {@code MALFORMED}. For one guidance entry, the schema
 * refuses what the check leaves out as {@code SHAPE} or {@code UNKNOWN_VALUE}. The other reasons of an entry need the
 * review, which no schema can read.
 */
@Tag("unit")
class TeamSealToolSchemaTest {
    private static final long PRACTICE = 3;
    private static final Set<Invalid.Reason> SHAPE_REASONS = Set.of(Invalid.Reason.SHAPE, Invalid.Reason.UNKNOWN_VALUE);
    private static final Instant SEALED = Instant.parse("2026-12-03T09:00:00Z");

    private final ObjectMapper mapper = new ObjectMapper();
    private final JsonNode schema = mapper.readTree(TeamSealHandler.TOOL_PARAMETERS);
    private final UUID routes = UUID.randomUUID();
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
                    List.of(),
                    Set.of(),
                    List.of()));

    @Test
    void shouldRequireExactlyTheFieldsOfAReplyThatTheCheckAccepts() {
        var fields = new HashSet<>(TeamSealReply.FIELDS);
        fields.add(TeamSealReply.GUIDANCE);

        assertThat(strings(schema.get("required"))).isEqualTo(TeamSealReply.FIELDS);
        assertThat(schema.get("properties").propertyNames()).containsExactlyInAnyOrderElementsOf(fields);
        assertThat(schema.get("additionalProperties").asBoolean()).isFalse();
        assertIds(schema.get("properties").get("citations"));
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
        assertIds(revise.get("observations"));
        assertIds(revise.get("decisions"));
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

    /** At most as many ids as the check reads, each in the form that the check reads. */
    private static void assertIds(JsonNode ids) {
        assertThat(ids.get("type").asString()).isEqualTo("array");
        assertThat(ids.get("maxItems").asInt()).isEqualTo(TeamSealReply.MAX_CITATIONS);
        assertThat(ids.get("items").get("type").asString()).isEqualTo("string");
        assertThat(ids.get("items").get("pattern").asString()).isEqualTo("^" + TeamSealReply.UUID_TEXT.pattern() + "$");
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
                mapper, reply.toString(), packet, List.of(), new TeamSealReply.MemberNames(Set.of(), Set.of()));
    }

    private static Set<String> strings(JsonNode values) {
        var strings = new HashSet<String>();
        for (var value : values) strings.add(value.asString());
        return strings;
    }
}
