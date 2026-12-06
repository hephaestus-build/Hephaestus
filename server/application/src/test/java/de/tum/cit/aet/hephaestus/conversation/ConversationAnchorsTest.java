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
