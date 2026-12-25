package de.tum.cit.aet.hephaestus.mentor.review.team;

import static de.tum.cit.aet.hephaestus.mentor.review.team.TeamPacketFixtures.result;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Accepted;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Reason;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Refused;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape.Path;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape.Rule;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamGuidanceChange;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamGuidanceChange.Invalid;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceReads.TeamGuidanceSince;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceWrites;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.PreviousTeamReview;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

/** The guidance changes of a seal post's reply (TEAM-GUIDANCE § 3.2; RV3b2b). */
@Tag("unit")
class TeamSealGuidanceTest {
    private static final Instant SEALED = Instant.parse("2026-12-03T09:00:00Z");
    private static final long NOT_MET = 3;
    private static final long MET = 5;
    private static final TeamSealReply.MemberNames MEMBERS =
            new TeamSealReply.MemberNames(Set.of("Alex Morgan"), Set.of("alex-m"));

    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID version = UUID.randomUUID();
    private final UUID routes = UUID.randomUUID();
    private final UUID tests = UUID.randomUUID();
    private final UUID revision = UUID.randomUUID();
    private final TeamSealPacket packet = packet();

    @Test
    void shouldChangeNoGuidanceWithoutTheField() {
        assertThat(check(reply(null)))
                .isInstanceOfSatisfying(
                        Accepted.class,
                        accepted -> assertThat(accepted.guidance()).isEmpty());
        assertThat(check(reply("[]")))
                .isInstanceOfSatisfying(
                        Accepted.class,
                        accepted -> assertThat(accepted.guidance()).isEmpty());
    }

    /** A revise writes over the revision that the call read, from the cited result at the version it observed. */
    @Test
    void shouldReviseFromTheCitedResultOverTheRevisionThatTheCallRead() {
        var checked = check(reply("[{\"practice\":" + NOT_MET + ",\"change\":\"REVISE\","
                + "\"text\":\"Plan a fallback for each route.\",\"observations\":[\"" + routes + "\"],"
                + "\"decisions\":[]}]"));

        assertThat(checked)
                .isInstanceOfSatisfying(
                        Accepted.class,
                        accepted -> assertThat(accepted.guidance())
                                .containsExactly(new TeamGuidanceChange.Revise(
                                        NOT_MET,
                                        revision,
                                        "Plan a fallback for each route.",
                                        new TeamGuidanceWrites.Sources(
                                                List.of(new TeamGuidanceWrites.ResultSource(routes, null, version)),
                                                List.of()))));
    }

    /** A first revise of a practice without guidance reads none. */
    @Test
    void shouldReviseAPracticeWithoutGuidanceOverNone() {
        var checked = check(reply("[{\"practice\":" + MET + ",\"change\":\"REVISE\",\"text\":\"Keep the tests.\","
                + "\"observations\":[\"" + tests + "\"],\"decisions\":[]}]"));

        assertThat(checked)
                .isInstanceOfSatisfying(
                        Accepted.class,
                        accepted -> assertThat(accepted.guidance())
                                .singleElement()
                                .isInstanceOfSatisfying(
                                        TeamGuidanceChange.Revise.class,
                                        revise -> assertThat(revise.seen()).isNull()));
    }

    /**
     * Each entry stands alone: one that fails any check is left out with its reason, and the reply stands. V55: the text
     * of guidance names no member and grades nothing, and rests on an observation of its practice. The shape checks
     * come first, so an entry of the wrong shape is {@code SHAPE} also for a practice that the review did not assess.
     * An entry that the tool's schema refuses also names the schema path and the rule that it broke. An unknown key is
     * named before a missing one, and never by its name.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                SHAPE             |    | GUIDANCE_ENTRY        | WRONG_TYPE    | 7
                SHAPE             |    | GUIDANCE_ENTRY        | MISSING_KEY   | {"change":"RETIRE","reason":"RESOLVED"}
                SHAPE             |    | GUIDANCE_PRACTICE     | WRONG_TYPE    | {"practice":"3","change":"RETIRE","reason":"RESOLVED"}
                SHAPE             |    | GUIDANCE_PRACTICE     | WRONG_TYPE    | {"practice":3.5,"change":"RETIRE","reason":"RESOLVED"}
                SHAPE             |    | GUIDANCE_PRACTICE     | OUT_OF_RANGE  | {"practice":99999999999999999999,"change":"RETIRE","reason":"RESOLVED"}
                SHAPE             | 3  | GUIDANCE_ENTRY        | UNKNOWN_KEY   | {"practice":3,"change":"RETIRE","reason":"RESOLVED","text":"Done."}
                SHAPE             | 99 | GUIDANCE_ENTRY        | UNKNOWN_KEY   | {"practice":99,"change":"RETIRE","reason":"RESOLVED","text":"Done."}
                SHAPE             | 3  | GUIDANCE_ENTRY        | MISSING_KEY   | {"practice":3,"change":"RETIRE"}
                SHAPE             | 3  | GUIDANCE_ENTRY        | MISSING_KEY   | {"practice":3,"change":"REVISE","text":"Plan routes.","observations":["ROUTES"]}
                SHAPE             | 3  | GUIDANCE_ENTRY        | UNKNOWN_KEY   | {"practice":3,"change":"REVISE","text":"Plan routes.","observations":["ROUTES"],"note":"x"}
                SHAPE             | 3  | GUIDANCE_TEXT         | WRONG_TYPE    | {"practice":3,"change":"REVISE","text":7,"observations":[],"decisions":[]}
                SHAPE             | 3  | GUIDANCE_OBSERVATIONS | WRONG_TYPE    | {"practice":3,"change":"REVISE","text":"Plan routes.","observations":"ROUTES","decisions":[]}
                SHAPE             | 3  | GUIDANCE_OBSERVATIONS | WRONG_FORM    | {"practice":3,"change":"REVISE","text":"Plan routes.","observations":["route"],"decisions":[]}
                SHAPE             | 3  | GUIDANCE_OBSERVATIONS | OUT_OF_RANGE  | {"practice":3,"change":"REVISE","text":"Plan routes.","observations":["ROUTES","ROUTES","ROUTES","ROUTES","ROUTES","ROUTES","ROUTES","ROUTES","ROUTES"],"decisions":[]}
                SHAPE             | 3  | GUIDANCE_DECISIONS    | WRONG_TYPE    | {"practice":3,"change":"REVISE","text":"Plan routes.","observations":["ROUTES"],"decisions":null}
                SHAPE             | 3  | GUIDANCE_DECISIONS    | WRONG_FORM    | {"practice":3,"change":"REVISE","text":"Plan routes.","observations":["ROUTES"],"decisions":[7]}
                UNKNOWN_VALUE     | 3  | GUIDANCE_CHANGE       | UNKNOWN_VALUE | {"practice":3,"change":"REWRITE","text":"Plan routes."}
                UNKNOWN_VALUE     | 3  | GUIDANCE_ENTRY        | MISSING_KEY   | {"practice":3,"reason":"RESOLVED"}
                UNKNOWN_VALUE     | 3  | GUIDANCE_REASON       | UNKNOWN_VALUE | {"practice":3,"change":"RETIRE","reason":"PRACTICE_CHANGED"}
                NOT_ASSESSED      | 99 |                       |               | {"practice":99,"change":"RETIRE","reason":"RESOLVED"}
                TEXT              | 3  |                       |               | {"practice":3,"change":"REVISE","text":"Alex Morgan plans routes.","observations":["ROUTES"],"decisions":[]}
                TEXT              | 3  |                       |               | {"practice":3,"change":"REVISE","text":"The routes score low.","observations":["ROUTES"],"decisions":[]}
                TEXT              | 3  |                       |               | {"practice":3,"change":"REVISE","text":"   ","observations":["ROUTES"],"decisions":[]}
                SOURCES           | 3  |                       |               | {"practice":3,"change":"REVISE","text":"Plan routes.","observations":[],"decisions":[]}
                SOURCES           | 3  |                       |               | {"practice":3,"change":"REVISE","text":"Plan routes.","observations":["TESTS"],"decisions":[]}
                SOURCES           | 3  |                       |               | {"practice":3,"change":"REVISE","text":"Plan routes.","observations":["ROUTES"],"decisions":["3f6b2a52-0d8e-4c1f-9b55-6a0e8a8f1c01"]}
                UNEARNED          | 3  |                       |               | {"practice":3,"change":"RETIRE","reason":"RESOLVED"}
                UNEARNED          | 3  |                       |               | {"practice":3,"change":"RETIRE","reason":"NO_LONGER_APPLIES"}
                NOTHING_TO_RETIRE | 5  |                       |               | {"practice":5,"change":"RETIRE","reason":"RESOLVED"}
                """)
    void shouldLeaveOutAnEntryThatFailsItsCheckWithItsReason(
            Invalid.Reason reason, @Nullable Long practice, @Nullable Path path, @Nullable Rule rule, String entry) {
        var checked =
                check(reply("[" + entry.replace("ROUTES", routes.toString()).replace("TESTS", tests.toString()) + "]"));
        var shape = path == null || rule == null ? null : new ReplyShape(path, rule);

        assertThat(checked)
                .isInstanceOfSatisfying(
                        Accepted.class,
                        accepted ->
                                assertThat(accepted.guidance()).containsExactly(new Invalid(practice, reason, shape)));
    }

    /** A second change of the same practice is left out, and the first stands. */
    @Test
    void shouldLeaveOutASecondChangeOfTheSamePractice() {
        String revise = "{\"practice\":" + NOT_MET + ",\"change\":\"REVISE\",\"text\":\"Plan routes.\","
                + "\"observations\":[\"" + routes + "\"],\"decisions\":[]}";

        var checked = check(reply("[" + revise + "," + revise + "]"));

        assertThat(checked)
                .isInstanceOfSatisfying(
                        Accepted.class,
                        accepted -> assertThat(accepted.guidance())
                                .satisfiesExactly(
                                        first -> assertThat(first).isInstanceOf(TeamGuidanceChange.Revise.class),
                                        second -> assertThat(second)
                                                .isEqualTo(new Invalid(NOT_MET, Invalid.Reason.DUPLICATE))));
    }

    /**
     * The team already has guidance on both practices, and the reply cites this review. Its guidance holds a retire
     * that the review earned but that carries a text, which a retire does not have. It also holds a revise of a
     * practice that no observation of this review assessed. The team still gets its post: each entry is left out with
     * its own reason.
     */
    @Test
    void shouldAcceptTheReplyAndLeaveOutEachEntryWhenNoGuidanceEntryCanBeUsed() {
        var both = packet(List.of(
                guidance(NOT_MET),
                new TeamGuidanceSince(UUID.randomUUID(), UUID.randomUUID(), MET, "Keep the tests.", SEALED, SEALED)));
        String retire = "{\"practice\":" + MET + ",\"change\":\"RETIRE\",\"reason\":\"RESOLVED\"%s}";
        String revise = "{\"practice\":99,\"change\":\"REVISE\",\"text\":\"Plan a fallback for each route.\","
                + "\"observations\":[\"" + routes + "\"],\"decisions\":[]}";

        var checked = TeamSealReply.check(
                mapper,
                reply("[" + retire.formatted(",\"text\":\"The tests cover each route now.\"") + "," + revise + "]"),
                both,
                List.of(),
                MEMBERS);
        var withoutText =
                TeamSealReply.check(mapper, reply("[" + retire.formatted("") + "]"), both, List.of(), MEMBERS);

        assertThat(checked).isInstanceOfSatisfying(Accepted.class, accepted -> {
            assertThat(accepted.body()).isEqualTo("The route has no fallback.");
            assertThat(accepted.citations()).containsExactly(routes);
            assertThat(accepted.guidance())
                    .containsExactly(
                            new Invalid(
                                    MET, Invalid.Reason.SHAPE, new ReplyShape(Path.GUIDANCE_ENTRY, Rule.UNKNOWN_KEY)),
                            new Invalid(99L, Invalid.Reason.NOT_ASSESSED));
        });
        // Without its text, the same retire is earned: the text alone left it out.
        assertThat(withoutText)
                .isInstanceOfSatisfying(
                        Accepted.class,
                        accepted -> assertThat(accepted.guidance())
                                .singleElement()
                                .isInstanceOf(TeamGuidanceChange.Retire.class));
    }

    /**
     * Guidance rests on an observation of this review: one that cites only the earlier review's reading of its practice
     * is left out. Cited beside this review's, the earlier reading is a source too.
     */
    @Test
    void shouldLeaveOutARevisionThatCitesOnlyTheEarlierReview() {
        UUID earlier = UUID.randomUUID();
        var withEarlier = TeamSealPacket.of(
                mapper,
                new TeamSealPacket.Input(
                        41,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        SEALED,
                        List.of(result(
                                routes, NOT_MET, ResultOutcome.NOT_MET, "The route has no fallback", version, SEALED)),
                        new PreviousTeamReview(
                                UUID.randomUUID(),
                                SEALED.minusSeconds(60),
                                List.of(result(
                                        earlier,
                                        NOT_MET,
                                        ResultOutcome.NOT_MET,
                                        "The route had no fallback",
                                        version,
                                        SEALED.minusSeconds(60)))),
                        List.of(),
                        Set.of(),
                        List.of(),
                        new TeamSealReply.MemberNames(Set.of(), Set.of()),
                        Map.of()));
        String revise = "[{\"practice\":3,\"change\":\"REVISE\",\"text\":\"Plan a fallback route.\","
                + "\"observations\":[%s],\"decisions\":[]}]";

        var alone = TeamSealReply.check(
                mapper, reply(revise.formatted("\"" + earlier + "\"")), withEarlier, List.of(), MEMBERS);
        var beside = TeamSealReply.check(
                mapper,
                reply(revise.formatted("\"" + routes + "\",\"" + earlier + "\"")),
                withEarlier,
                List.of(),
                MEMBERS);

        assertThat(alone)
                .isInstanceOfSatisfying(
                        Accepted.class,
                        accepted -> assertThat(accepted.guidance())
                                .containsExactly(new Invalid(NOT_MET, Invalid.Reason.SOURCES)));
        assertThat(beside)
                .isInstanceOfSatisfying(
                        Accepted.class,
                        accepted -> assertThat(accepted.guidance())
                                .singleElement()
                                .isInstanceOfSatisfying(
                                        TeamGuidanceChange.Revise.class,
                                        change -> assertThat(change.sources().results())
                                                .extracting(TeamGuidanceWrites.ResultSource::resultId)
                                                .containsExactlyInAnyOrder(routes, earlier)));
    }

    /** A retire is earned only when the review met the practice, and retires only the guidance that the call read. */
    @Test
    void shouldRetireGuidanceOnAPracticeThatTheReviewMet() {
        var packet = packet(List.of(guidance(MET)));

        var checked = TeamSealReply.check(
                mapper,
                reply("[{\"practice\":" + MET + ",\"change\":\"RETIRE\",\"reason\":\"RESOLVED\"}]"),
                packet,
                List.of(),
                MEMBERS);

        assertThat(checked)
                .isInstanceOfSatisfying(
                        Accepted.class,
                        accepted -> assertThat(accepted.guidance())
                                .containsExactly(new TeamGuidanceChange.Retire(
                                        MET, revision, TeamGuidanceWrites.RetireReason.RESOLVED)));
    }

    /** Only a guidance field that is no array refuses the reply as a whole. */
    @ParameterizedTest
    @ValueSource(strings = {"{}", "7", "\"REVISE\""})
    void shouldRefuseGuidanceThatIsNoArrayAsMalformed(String guidance) {
        assertThat(check(reply(guidance)))
                .isEqualTo(new Refused(Reason.MALFORMED, new ReplyShape(Path.GUIDANCE, Rule.WRONG_TYPE)));
    }

    private TeamSealReply.Checked check(String output) {
        return TeamSealReply.check(mapper, output, packet, List.of(), MEMBERS);
    }

    /** A reply that cites the routes result, with {@code guidance} as given, or without the field when null. */
    private String reply(@Nullable String guidance) {
        return "{\"body\":\"The route has no fallback.\",\"citations\":[\"" + routes + "\"],\"choice\":null,"
                + "\"revisits\":[]" + (guidance == null ? "" : ",\"guidance\":" + guidance) + "}";
    }

    private TeamGuidanceSince guidance(long practice) {
        return new TeamGuidanceSince(UUID.randomUUID(), revision, practice, "Plan routes.", SEALED, SEALED);
    }

    private TeamSealPacket packet() {
        return packet(List.of(guidance(NOT_MET)));
    }

    private TeamSealPacket packet(List<TeamGuidanceSince> guidance) {
        return TeamSealPacket.of(
                mapper,
                new TeamSealPacket.Input(
                        41,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        SEALED,
                        List.of(
                                result(
                                        routes,
                                        NOT_MET,
                                        ResultOutcome.NOT_MET,
                                        "The route has no fallback",
                                        version,
                                        SEALED),
                                result(tests, MET, ResultOutcome.MET, "The tests cover each route", version, SEALED)),
                        null,
                        List.of(),
                        Set.of(),
                        guidance,
                        new TeamSealReply.MemberNames(Set.of(), Set.of()),
                        Map.of()));
    }
}
