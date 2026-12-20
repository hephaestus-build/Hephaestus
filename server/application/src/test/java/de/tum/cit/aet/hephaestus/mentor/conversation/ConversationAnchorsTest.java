package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamEvidenceModel;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultHolds;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.Severity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integration.core.api.TeamItemAttribution;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedElements;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamItems;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ProjectTeamMembership;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamAiPermission;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import tools.jackson.databind.json.JsonMapper;

class ConversationAnchorsTest extends BaseUnitTest {

    private static final long WORKSPACE = 1L;
    private static final long ACCOUNT = 5L;

    @Mock
    ProjectTeamMembership teams;

    @Mock
    ContentAudienceGuard audience;

    @Mock
    TeamAiPermission teamAi;

    @Mock
    TeamEvidenceModel teamModel;

    @Mock
    TeamItems teamItems;

    @Mock
    SubmittedVersions versions;

    @Mock
    SubmittedElements elements;

    @Mock
    PersonProcessingSuppression suppression;

    @Mock
    AssessmentPort assessments;

    @Mock
    ConversationTurnRepository turns;

    @Mock
    ResultHolds results;

    /**
     * The team AI rule (ADR 0165) stops team evidence before any of it is read, as the model proxy refuses team work
     * before credentials: the send gets the one fixed answer, and a later check holds no team content.
     */
    @Test
    void shouldRefuseTeamEvidenceWhileTheTeamMentorIsOffBeforeReadingAnyOfIt() {
        when(teamAi.permitsTeamWork(WORKSPACE)).thenReturn(false);

        assertRefusedBeforeAnyTeamRead();
        verifyNoInteractions(teamModel);
    }

    /**
     * Team work uses only the course-approved model: a turn that would run on a model of the person's own choice gets
     * the same fixed answer, before any of the team's evidence is read.
     */
    @Test
    void shouldRefuseTeamEvidenceForATurnOnAnotherModelThanTheCoursesBeforeReadingAnyOfIt() {
        when(teamAi.permitsTeamWork(WORKSPACE)).thenReturn(true);
        when(teamModel.admitsNow(WORKSPACE, ACCOUNT)).thenReturn(false);

        assertRefusedBeforeAnyTeamRead();
    }

    /** EA1: one element's text at its byte cap is kept whole; one byte over, it is cut and marked. */
    @Test
    void shouldKeepAnElementsTextAtItsCapAndCutItOneByteOver() {
        int cap = ConversationAnchors.MAX_ELEMENT_TEXT_BYTES;

        assertThat(ConversationAnchors.cuts(List.of(List.of("a".repeat(cap)))))
                .containsExactly(new ConversationAnchors.Cut(List.of("a".repeat(cap)), cap, false));
        assertThat(ConversationAnchors.cuts(List.of(List.of("a".repeat(cap + 1)))))
                .containsExactly(new ConversationAnchors.Cut(
                        List.of("a".repeat(cap) + ConversationAnchors.CUT_MARK), cap, true));
    }

    /** EA1: all the elements' text at the total cap is kept; one byte more, and the element past it is cut. */
    @Test
    void shouldKeepAllTheElementsTextAtTheTotalCapAndCutOneByteOver() {
        int each = ConversationAnchors.MAX_ELEMENT_TEXT_BYTES;
        int count = ConversationAnchors.MAX_ELEMENTS_TEXT_BYTES / each;
        List<List<String>> atCap = new ArrayList<>(Collections.nCopies(count, List.of("a".repeat(each))));

        assertThat(ConversationAnchors.cuts(atCap)).noneMatch(ConversationAnchors.Cut::cut);
        atCap.add(List.of("b"));
        var cuts = ConversationAnchors.cuts(atCap);
        assertThat(cuts.subList(0, count)).noneMatch(ConversationAnchors.Cut::cut);
        assertThat(cuts.getLast())
                .isEqualTo(new ConversationAnchors.Cut(List.of(ConversationAnchors.CUT_MARK), 0, true));
    }

    /** EA1: a cut counts the line breaks between lines and never splits a character. */
    @Test
    void shouldCutAtACharacterAndCountTheLineBreaks() {
        String mark = ConversationAnchors.CUT_MARK;

        assertThat(ConversationAnchors.cut(List.of("aaa", "bbbb"), 8))
                .isEqualTo(new ConversationAnchors.Cut(List.of("aaa", "bbbb"), 8, false));
        assertThat(ConversationAnchors.cut(List.of("aaa", "bbbb"), 7))
                .isEqualTo(new ConversationAnchors.Cut(List.of("aaa", "bbb" + mark), 7, true));
        // The last character takes two bytes, and only one is left: it is left out whole.
        assertThat(ConversationAnchors.cut(List.of("abc\u00e9"), 4))
                .isEqualTo(new ConversationAnchors.Cut(List.of("abc" + mark), 3, true));
        assertThat(ConversationAnchors.cut(List.of("aaa", "bbb"), 3))
                .isEqualTo(new ConversationAnchors.Cut(List.of("aaa" + mark), 3, true));
    }

    @Test
    void shouldCheckSubmittedTitlesInOneBatchForThePage() {
        UUID team = UUID.randomUUID();
        var restricted = new SubmittedVersions.Ref(7L, UUID.randomUUID());
        var readable = new SubmittedVersions.Ref(8L, UUID.randomUUID());
        UUID firstTurn = UUID.randomUUID();
        UUID secondTurn = UUID.randomUUID();
        UUID thirdTurn = UUID.randomUUID();
        when(teamAi.permitsTeamWork(WORKSPACE)).thenReturn(true);
        when(teamModel.admitsNow(WORKSPACE, ACCOUNT)).thenReturn(true);
        when(teams.isCurrentMember(WORKSPACE, team, ACCOUNT)).thenReturn(true);
        when(audience.mayReadTeam(WORKSPACE, team, ACCOUNT)).thenReturn(true);
        for (var ref : List.of(restricted, readable)) {
            when(teamItems.teamOf(WORKSPACE, ref.teamItemId())).thenReturn(Optional.of(team));
            when(versions.states(WORKSPACE, List.of(ref))).thenReturn(Map.of(ref, SubmittedVersions.State.AVAILABLE));
        }
        when(teamItems.kindsOf(WORKSPACE, Set.of(7L, 8L))).thenReturn(Map.of(7L, "team.board", 8L, "team.board"));
        when(suppression.suppressedSources(WORKSPACE, "team.board", Set.of(7L, 8L)))
                .thenReturn(Set.of(7L));
        when(versions.titles(WORKSPACE, List.of(readable))).thenReturn(Map.of(readable, "Readable board"));
        when(teamItems.kindsOf(WORKSPACE, Set.of(8L))).thenReturn(Map.of(8L, "team.board"));

        var checked = service()
                .checkPage(
                        WORKSPACE,
                        ACCOUNT,
                        Map.of(
                                firstTurn, List.of(work(team, restricted)),
                                secondTurn, List.of(work(team, restricted)),
                                thirdTurn, List.of(work(team, readable))));

        for (var turn : List.of(firstTurn, secondTurn)) {
            assertThat(checked.get(turn)).singleElement().satisfies(attachment -> {
                assertThat(attachment.available()).isFalse();
                assertThat(attachment.label()).isNull();
            });
        }
        assertThat(checked.get(thirdTurn)).singleElement().satisfies(attachment -> {
            assertThat(attachment.available()).isTrue();
            assertThat(attachment.label()).isEqualTo("Readable board");
        });
        verify(suppression).suppressedSources(WORKSPACE, "team.board", Set.of(7L, 8L));
        verify(suppression).suppressedSources(WORKSPACE, "team.board", Set.of(8L));
    }

    @Test
    void shouldWithholdTheTitleAndTheContentWhenTheRestrictionCommitsDuringTheLoad() {
        UUID team = UUID.randomUUID();
        var version = new SubmittedVersions.Ref(7L, UUID.randomUUID());
        UUID result = UUID.randomUUID();
        var observation = new AssessmentPort.TeamObservation(
                result,
                "team-practice",
                "Team practice",
                ResultOutcome.NOT_MET,
                "Observation summary",
                "Observation explanation",
                Instant.EPOCH,
                List.of(new AssessmentPort.Problem(UUID.randomUUID(), Severity.MAJOR, "Problem summary", null, null)));
        var attached = List.of(
                work(team, version),
                new ConversationAnchors.Anchor(
                        ConversationAnchors.Kind.ELEMENT,
                        "11:2",
                        version.versionId().toString(),
                        team),
                new ConversationAnchors.Anchor(
                        ConversationAnchors.Kind.OBSERVATION, result.toString(), result.toString(), team));
        var turn = new ConversationTurn(
                Conversation.main(WORKSPACE, ACCOUNT, Instant.EPOCH),
                "request",
                ConversationTurn.Surface.APP,
                null,
                ConversationAnchors.stored(attached),
                UUID.randomUUID(),
                Instant.EPOCH);
        when(turns.findByIdAndWorkspaceId(turn.getId(), WORKSPACE)).thenReturn(Optional.of(turn));
        when(teamAi.permitsTeamWork(WORKSPACE)).thenReturn(true);
        when(teams.isCurrentMember(WORKSPACE, team, ACCOUNT)).thenReturn(true);
        when(audience.mayReadTeam(WORKSPACE, team, ACCOUNT)).thenReturn(true);
        when(teamItems.teamOf(WORKSPACE, version.teamItemId())).thenReturn(Optional.of(team));
        when(versions.states(WORKSPACE, List.of(version)))
                .thenReturn(Map.of(version, SubmittedVersions.State.AVAILABLE));
        // The first check passes the one item as a list, the check after the load as a set.
        when(teamItems.kindsOf(eq(WORKSPACE), anyCollection())).thenReturn(Map.of(version.teamItemId(), "team.board"));
        when(versions.titles(WORKSPACE, List.of(version))).thenReturn(Map.of(version, "Sentinel board title"));
        when(elements.elements(WORKSPACE, version, List.of("11:2")))
                .thenReturn(Map.of(
                        "11:2",
                        new SubmittedElements.Element(
                                "11:2", "figma.sticky", "Sentinel element label", List.of("Sentinel element text"))));
        var restricted = new AtomicBoolean();
        var loaded = Map.of(result, observation);
        when(assessments.teamObservations(
                        WORKSPACE, ACCOUNT, team, version.teamItemId(), version.versionId(), List.of(result)))
                .thenReturn(loaded)
                .thenAnswer(call -> {
                    restricted.set(true);
                    return loaded;
                });
        var sourceIds = Set.of(version.teamItemId());
        when(suppression.suppressedSources(WORKSPACE, "team.board", sourceIds))
                .thenAnswer(call -> restricted.get() ? sourceIds : Set.of());

        var anchors = service();
        assertThat(anchors.situation(WORKSPACE, turn.getId(), ACCOUNT, true, new ArrayList<>())
                        .orElseThrow())
                .contains(
                        "Sentinel board title",
                        "Sentinel element label",
                        "Sentinel element text",
                        "Observation summary",
                        "Observation explanation",
                        "Problem summary");
        assertThat(anchors.situation(WORKSPACE, turn.getId(), ACCOUNT, true, new ArrayList<>())
                        .orElseThrow())
                .contains("\"kind\":\"WORK_ITEM\",\"available\":false")
                .contains("\"kind\":\"ELEMENT\",\"available\":false")
                .contains("\"kind\":\"OBSERVATION\",\"available\":false")
                .doesNotContain(
                        "Sentinel board title",
                        "Sentinel element label",
                        "Sentinel element text",
                        "Observation summary",
                        "Observation explanation",
                        "Problem summary",
                        result.toString());
    }

    private static ConversationAnchors.Anchor work(UUID team, SubmittedVersions.Ref ref) {
        return new ConversationAnchors.Anchor(
                ConversationAnchors.Kind.WORK_ITEM,
                Long.toString(ref.teamItemId()),
                ref.versionId().toString(),
                team);
    }

    private ConversationAnchors service() {
        var access = new TeamEvidenceAccess(
                teams,
                audience,
                teamAi,
                teamModel,
                teamItems,
                versions,
                elements,
                new TeamItemAttribution(teamItems, suppression),
                assessments,
                results);
        return new ConversationAnchors(
                teamAi, teamModel, access, turns, JsonMapper.builder().build());
    }

    private void assertRefusedBeforeAnyTeamRead() {
        var anchors = service();
        UUID team = UUID.randomUUID();
        String observation = UUID.randomUUID().toString();
        List<ConversationAnchors.Anchor> attached = List.of(
                new ConversationAnchors.Anchor(
                        ConversationAnchors.Kind.WORK_ITEM,
                        "7",
                        UUID.randomUUID().toString(),
                        team),
                new ConversationAnchors.Anchor(ConversationAnchors.Kind.OBSERVATION, observation, observation, team));

        assertThatThrownBy(() -> anchors.admit(WORKSPACE, ACCOUNT, attached))
                .isInstanceOfSatisfying(
                        ConversationRejectedException.class,
                        rejected -> assertThat(rejected.reason())
                                .isEqualTo(ConversationRejectedException.Reason.ANCHOR_UNAVAILABLE));
        assertThat(anchors.check(WORKSPACE, ACCOUNT, attached)).allSatisfy(checked -> {
            assertThat(checked.available()).isFalse();
            assertThat(checked.label()).isNull();
            assertThat(checked.observation()).isNull();
        });
        verifyNoInteractions(teams, audience, teamItems, versions, elements, suppression, assessments, turns);
    }
}
