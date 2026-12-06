package de.tum.cit.aet.hephaestus.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.conversation.spi.TeamEvidenceModel;
import de.tum.cit.aet.hephaestus.integration.core.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.integration.core.spi.ProjectTeamMembership;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedElements;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamItems;
import de.tum.cit.aet.hephaestus.practices.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspace.spi.TeamAiPermission;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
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
    AssessmentPort assessments;

    @Mock
    ConversationTurnRepository turns;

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

    private void assertRefusedBeforeAnyTeamRead() {
        var anchors = new ConversationAnchors(
                teams,
                audience,
                teamAi,
                teamModel,
                teamItems,
                versions,
                elements,
                assessments,
                turns,
                JsonMapper.builder().build());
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
        verifyNoInteractions(teams, audience, teamItems, versions, elements, assessments, turns);
    }
}
