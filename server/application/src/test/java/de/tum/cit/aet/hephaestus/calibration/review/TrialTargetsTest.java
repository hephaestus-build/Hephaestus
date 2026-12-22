package de.tum.cit.aet.hephaestus.calibration.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentItemDescriptor;
import de.tum.cit.aet.hephaestus.work.framework.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.FileItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestReviewItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.RepositoryItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.work.spi.TeamItems;
import de.tum.cit.aet.hephaestus.work.submission.adapter.TeamBoardDescriptor;
import de.tum.cit.aet.hephaestus.workspaces.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamAiPermission;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Which work an admin may try a practice on, for each provider, and what the team's own rules refuse (ADR 0118). */
@Tag("unit")
class TrialTargetsTest {
    private static final long WORKSPACE = 1;
    private static final long ADMIN = 3;
    private static final long SOURCE = 9;
    private static final UUID TEAM = UUID.randomUUID();

    private final TeamItems teams = mock(TeamItems.class);
    private final ContentAudienceGuard audience = mock(ContentAudienceGuard.class);
    private final TeamAiPermission teamWorkRule = mock(TeamAiPermission.class);
    private final TrialTargets targets = new TrialTargets(
            new ItemDescriptorRegistry(List.of(
                    new PullRequestItemDescriptor(),
                    new PullRequestReviewItemDescriptor(),
                    new IssueItemDescriptor(),
                    new RepositoryItemDescriptor(),
                    new FileItemDescriptor(),
                    new DocumentItemDescriptor(),
                    new ThreadItemDescriptor(),
                    new TeamBoardDescriptor())),
            teams,
            audience,
            mock(SubmittedVersions.class),
            mock(TeamAiReviewCheck.class),
            teamWorkRule);

    @BeforeEach
    void permitTheTeamsWork() {
        when(teamWorkRule.permitsTeamWork(WORKSPACE)).thenReturn(true);
        when(teams.teamOf(WORKSPACE, SOURCE)).thenReturn(Optional.of(TEAM));
        when(audience.mayReadTeam(WORKSPACE, TEAM, ADMIN)).thenReturn(true);
        when(teams.newestAvailableVersion(WORKSPACE, SOURCE)).thenReturn(Optional.of(UUID.randomUUID()));
    }

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource({
        "GitHub and GitLab, scm.pull_request, false",
        "GitHub and GitLab, scm.pull_request_review, false",
        "GitHub and GitLab, scm.issue, false",
        "Figma, team.board, true",
    })
    void shouldAcceptEveryKindThatDeclaresATrial(String provider, String kind, boolean submittedVersion) {
        assertThat(target(kind)).as(provider).isEqualTo(submittedVersion);
    }

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource({
        "GitHub and GitLab, scm.repository",
        "GitHub and GitLab, scm.file",
        "Outline, docs.document",
        "Slack, chat.thread",
        "A new provider with a familiar prefix, scm.discussion",
        "A new kind of team work, team.model",
        "A new provider, tracker.ticket",
    })
    void shouldRefuseEveryKindThatDeclaresNoTrial(String provider, String kind) {
        assertThat(refusal(kind)).as(provider).isEqualTo(ReviewRefusal.TRIAL_KIND_UNREADABLE.label());
        verifyNoInteractions(teams, audience, teamWorkRule);
    }

    @Test
    void shouldRefuseATeamsWorkWhileTheTeamRulePermitsNoModel() {
        when(teamWorkRule.permitsTeamWork(WORKSPACE)).thenReturn(false);

        assertThat(refusal("team.board")).isEqualTo(ReviewRefusal.TEAM_AI_NOT_PERMITTED.label());
    }

    @Test
    void shouldAnswerATeamsWorkAsUnknownToAnAdminOutsideTheTeam() {
        when(audience.mayReadTeam(WORKSPACE, TEAM, ADMIN)).thenReturn(false);

        assertThatThrownBy(() -> target("team.board")).isInstanceOf(EntityNotFoundException.class);
    }

    private boolean target(String kind) {
        return targets.target(
                WORKSPACE,
                ADMIN,
                new ItemRef(WORKSPACE, 42, new ItemKind(kind), SOURCE, null, null),
                null,
                ReviewRequest.builder());
    }

    private @Nullable Object refusal(String kind) {
        var rejected = catchThrowableOfType(ReviewRequestRejected.class, () -> target(kind));
        return Objects.requireNonNull(rejected.getBody().getProperties()).get("label");
    }
}
