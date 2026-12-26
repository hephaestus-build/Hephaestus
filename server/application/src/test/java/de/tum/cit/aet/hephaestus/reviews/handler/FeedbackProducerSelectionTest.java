package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.reviews.handler.FeedbackProducerSelection.TeamHold;
import de.tum.cit.aet.hephaestus.reviews.job.FeedbackProducerReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewProducerPin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewHandoff;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedTeamReviewHandoff;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamFeedbackPort;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamResults;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.TeamItems;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamAiPermission;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

/** The selector's decision table (RV1-DESIGN.md S1, S2, S7, S8, S8c, S9 to S12) with the pin and the intake mocked. */
@Tag("unit")
class FeedbackProducerSelectionTest {
    private static final ItemRef PULL_REQUEST = new ItemRef(1, 2, new ItemKind("scm.pull_request"), 20L, null, null);
    private static final ItemRef ISSUE = new ItemRef(1, 2, new ItemKind("scm.issue"), 20L, null, null);
    private static final ItemRef PULL_REQUEST_REVIEW =
            new ItemRef(1, 2, new ItemKind("scm.pull_request_review"), 20L, null, null);
    private static final ItemRef DOCUMENT = new ItemRef(1, 2, new ItemKind("docs.document"), 20L, null, null);
    private static final long AUTHOR = 42;
    private static final long REVIEWER = 43;
    private static final ItemRef TEAM_ITEM = new ItemRef(1, 3, new ItemKind("team.board"), 30L, null, null);
    private static final long TEAM_SOURCE = 30L;
    private static final UUID TEAM = UUID.randomUUID();

    private final FeedbackProducerProperties properties = new FeedbackProducerProperties();
    private final ReviewProducerPin pins = mock(ReviewProducerPin.class);
    private final ReviewJobAssignments assignments = mock(ReviewJobAssignments.class);
    private final SealedReviewHandoff intake = mock(SealedReviewHandoff.class);
    private final ReviewSnapshotQuery reviews = mock(ReviewSnapshotQuery.class);
    private final WorkspaceLocks workspaces = mock(WorkspaceLocks.class);
    private final TeamItems teamItems = mock(TeamItems.class);
    private final SealedTeamReviewHandoff teams = mock(SealedTeamReviewHandoff.class);
    private final TeamFeedbackPort teamFeedback = mock(TeamFeedbackPort.class);
    private final TeamAiPermission teamAi = mock(TeamAiPermission.class);
    private final TeamResults teamResults = mock(TeamResults.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final ReviewJob job = RuntimeReviewTestData.job();

    @BeforeEach
    void open() {
        properties.setAllowMentorBeforeAdviceErasure(true);
        properties.setMentorWorkspaceIds(Set.of(job.getWorkspaceId()));
        when(pins.pinned(anyLong(), any())).thenReturn(Optional.empty());
        when(intake.admit(any())).thenReturn(new SealedReviewHandoff.Outcome.Admitted(UUID.randomUUID()));
        when(intake.admitWorkPlace(any()))
                .thenReturn(new SealedReviewHandoff.WorkPlaceAdmission.Admitted(UUID.randomUUID()));
        when(teamAi.permitsTeamWork(anyLong())).thenReturn(true);
    }

    @Test
    void shouldSealOnlyTheObservationsOfAnItemKindThatLegacyNeverComposesForEvenWithTheGateClosed() {
        var closed = new FeedbackProducerProperties();
        var teamItem = new ItemRef(1, 2, new ItemKind("submission.figma_frame"), 20L, null, null);
        assigned(assignment(AUTHOR, AboutRole.AUTHOR));

        var choice = selection(closed).choose(job, review(teamItem, ReviewOrigin.REQUEST), "d", TeamHold.NONE);

        assertThat(choice).isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.TEAM_MENTORING_OFF));
        verify(pins).pin(job.getWorkspaceId(), job.getReviewId(), FeedbackProducer.OBSERVATIONS);
        verify(intake, never()).admit(any());
        verify(teamFeedback, never()).withheld(anyLong(), any(), any());
    }

    /** ADR 0160, amendment of 2026-12-14, item 3: the one person whom the review concerns gets it, privately. */
    @Test
    void shouldGiveAnIssueToItsAuthorsMentorAndAPullRequestReviewToTheReviewers() {
        assigned(assignment(AUTHOR, AboutRole.AUTHOR), assignment(null, null));
        assertThat(choose(review(ISSUE, ReviewOrigin.REQUEST)))
                .as("an issue")
                .isEqualTo(choice(FeedbackProducer.MENTOR, FeedbackProducerReason.OWNER_BOUND));
        assigned(assignment(REVIEWER, AboutRole.REVIEWER));
        assertThat(choose(review(PULL_REQUEST_REVIEW, ReviewOrigin.EVENT)))
                .as("a pull request review")
                .isEqualTo(choice(FeedbackProducer.MENTOR, FeedbackProducerReason.OWNER_BOUND));

        verify(intake).admit(argThat(review -> review.accountId() == AUTHOR));
        verify(intake).admit(argThat(review -> review.accountId() == REVIEWER));
        verify(intake, never()).admitWorkPlace(any());
        verify(pins, times(2)).pin(job.getWorkspaceId(), job.getReviewId(), FeedbackProducer.MENTOR);
    }

    /** Neither takes a comment, so without its one qualifying person such a review has nobody to write to. */
    @Test
    void shouldKeepOnlyTheObservationsOfAnIssueOrAPullRequestReviewWithoutItsOnePerson() {
        assigned(assignment(null, AboutRole.AUTHOR));
        assertThat(choose(review(ISSUE, ReviewOrigin.REQUEST)))
                .isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.NO_LINKED_AUTHOR));
        assigned(assignment(REVIEWER, AboutRole.REVIEWER), assignment(REVIEWER + 1, AboutRole.REVIEWER));
        assertThat(choose(review(PULL_REQUEST_REVIEW, ReviewOrigin.EVENT)))
                .isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.SEVERAL_AUTHORS));
        verify(intake, never()).admit(any());

        assigned(assignment(REVIEWER, AboutRole.REVIEWER));
        for (var refusal : SealedReviewHandoff.Refusal.values()) {
            when(intake.admit(any())).thenReturn(new SealedReviewHandoff.Outcome.Refused(refusal));
            assertThat(choose(review(PULL_REQUEST_REVIEW, ReviewOrigin.EVENT)))
                    .as(refusal.name())
                    .isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.valueOf(refusal.name())));
        }
        verify(intake, never()).admitWorkPlace(any());
    }

    /**
     * ADR 0160, amendment of 2026-12-14: such work gets only its observations, whatever the producer settings say: with
     * the gate closed, and with the gate open and the workspace selected, where the mentor's intake would be reached.
     */
    @Test
    void shouldSealOnlyTheObservationsOfWorkThatTakesNoFeedbackWhateverTheGateSays() {
        assigned(assignment(AUTHOR, AboutRole.AUTHOR));
        for (var selection : List.of(selection(new FeedbackProducerProperties()), selection(properties))) {
            for (var kind : List.of("scm.file", "scm.repository", "docs.document", "chat.thread")) {
                var item = new ItemRef(1, 2, new ItemKind(kind), 20L, null, null);
                assertThat(selection.choose(job, review(item, ReviewOrigin.REQUEST), "d", TeamHold.NONE))
                        .as(kind)
                        .isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.NO_FEEDBACK_ROUTE));
            }
            for (var item : List.of(PULL_REQUEST, ISSUE, DOCUMENT))
                assertThat(selection.choose(job, review(item, ReviewOrigin.BACKFILL), "d", TeamHold.NONE))
                        .as("a backfill of %s", item.kind())
                        .isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.BACKFILL));
        }

        verify(pins, times(14)).pin(job.getWorkspaceId(), job.getReviewId(), FeedbackProducer.OBSERVATIONS);
        verify(intake, never()).admit(any());
        verify(intake, never()).admitWorkPlace(any());
        verify(teamFeedback, never()).withheld(anyLong(), any(), any());
    }

    @Test
    void shouldStayLegacyForAnIssueWhenTheGateIsClosedByDefault() {
        var closed = new FeedbackProducerProperties();
        assigned(assignment(AUTHOR, AboutRole.AUTHOR));

        var choice = selection(closed).choose(job, review(ISSUE, ReviewOrigin.REQUEST), "d", TeamHold.NONE);

        assertThat(choice).isEqualTo(choice(FeedbackProducer.LEGACY, FeedbackProducerReason.GATE_CLOSED));
        verify(pins).pin(job.getWorkspaceId(), job.getReviewId(), FeedbackProducer.LEGACY);
        verify(intake, never()).admit(any());
    }

    @Test
    void shouldHoldNoTeamForAnIssueReview() {
        // An issue never has a team audience, so this guards the early return before the workspace lock.
        facts(ISSUE, ReviewOrigin.REQUEST, null);

        assertThat(hold()).isEqualTo(TeamHold.NONE);
        verify(workspaces, never()).holdActive(anyLong());
        verify(teams, never()).lockMembers(anyLong(), any());
    }

    @Test
    void shouldStayLegacyWhenTheGateIsClosedByDefault() {
        var closed = new FeedbackProducerProperties();
        closed.setMentorWorkspaceIds(Set.of(job.getWorkspaceId()));
        assigned(assignment(AUTHOR, AboutRole.AUTHOR));

        var choice = selection(closed).choose(job, review(PULL_REQUEST, ReviewOrigin.REQUEST), "d", TeamHold.NONE);

        assertThat(choice).isEqualTo(choice(FeedbackProducer.LEGACY, FeedbackProducerReason.GATE_CLOSED));
        verify(pins).pin(job.getWorkspaceId(), job.getReviewId(), FeedbackProducer.LEGACY);
        verify(intake, never()).admit(any());
    }

    @Test
    void shouldStayLegacyForAWorkspaceThatDoesNotSelectTheMentor() {
        properties.setMentorWorkspaceIds(Set.of(job.getWorkspaceId() + 1));
        assigned(assignment(AUTHOR, AboutRole.AUTHOR));

        assertThat(choose(review(PULL_REQUEST, ReviewOrigin.REQUEST)))
                .isEqualTo(choice(FeedbackProducer.LEGACY, FeedbackProducerReason.NOT_SELECTED));
    }

    @Test
    void shouldTakeThePinOfAnEarlierSealAndChooseNothing() {
        when(pins.pinned(job.getWorkspaceId(), job.getReviewId())).thenReturn(Optional.of(FeedbackProducer.MENTOR));
        properties.setAllowMentorBeforeAdviceErasure(false);

        assertThat(choose(review(PULL_REQUEST, ReviewOrigin.REQUEST)))
                .isEqualTo(choice(FeedbackProducer.MENTOR, FeedbackProducerReason.INHERITED));
        verify(pins, never()).pin(anyLong(), any(), any());
        verify(intake, never()).admit(any());
    }

    @Test
    void shouldKeepEveryRouteWithoutACutoverOnLegacy() {
        assigned(assignment(AUTHOR, AboutRole.AUTHOR), assignment(7L, AboutRole.ASSIGNEE));
        assertThat(choose(review(ISSUE, ReviewOrigin.REQUEST)))
                .as("a practice about an assignee keeps its private page")
                .isEqualTo(choice(FeedbackProducer.LEGACY, FeedbackProducerReason.UNSUPPORTED_ROUTE));
        assigned(assignment(AUTHOR, AboutRole.AUTHOR), assignment(7L, AboutRole.MERGER));
        assertThat(choose(review(PULL_REQUEST, ReviewOrigin.REQUEST)))
                .as("a practice about who merged keeps its private page")
                .isEqualTo(choice(FeedbackProducer.LEGACY, FeedbackProducerReason.UNSUPPORTED_ROUTE));
        verify(intake, never()).admit(any());
    }

    @Test
    void shouldGoToTheWorkPlaceWithoutOneLinkedAuthor() {
        assigned(assignment(null, AboutRole.AUTHOR), assignment(null, null));
        assertThat(choose(review(PULL_REQUEST, ReviewOrigin.REQUEST)))
                .isEqualTo(choice(FeedbackProducer.WORK_PLACE, FeedbackProducerReason.NO_LINKED_AUTHOR));
        assigned(assignment(AUTHOR, AboutRole.AUTHOR), assignment(AUTHOR + 1, AboutRole.AUTHOR));
        assertThat(choose(review(PULL_REQUEST, ReviewOrigin.REQUEST)))
                .isEqualTo(choice(FeedbackProducer.WORK_PLACE, FeedbackProducerReason.SEVERAL_AUTHORS));
        verify(intake, never()).admit(any());
        // Each seal writes the reference for the reviewed item's work place, with no account.
        verify(intake, times(2))
                .admitWorkPlace(argThat(review -> review.workPlaceId() == PULL_REQUEST.itemId()
                        && review.workspaceId() == job.getWorkspaceId()
                        && review.reviewId().equals(job.getReviewId())
                        && review.jobId().equals(job.getId())
                        && review.admissionDigest().equals("d")));
    }

    @Test
    void shouldRecordTheStopReasonWhenTheWorkPlacesInboxRefusesTheReference() {
        assigned(assignment(null, AboutRole.AUTHOR));
        when(intake.admitWorkPlace(any())).thenReturn(new SealedReviewHandoff.WorkPlaceAdmission.Mismatched());

        assertThat(choose(review(PULL_REQUEST, ReviewOrigin.REQUEST)))
                .isEqualTo(choice(FeedbackProducer.WORK_PLACE, FeedbackProducerReason.EVENT_MISMATCH));
        verify(pins).pin(job.getWorkspaceId(), job.getReviewId(), FeedbackProducer.WORK_PLACE);
    }

    @Test
    void shouldTreatAPracticeWithNoRoleAsARouteWithACutover() {
        // A result with no role has no private destination on LEGACY either: the page and the conversation need a role.
        assigned(assignment(null, null));
        assertThat(choose(review(PULL_REQUEST, ReviewOrigin.REQUEST)))
                .isEqualTo(choice(FeedbackProducer.WORK_PLACE, FeedbackProducerReason.NO_LINKED_AUTHOR));
        verify(intake, never()).admit(any());
    }

    @Test
    void shouldGoToTheMentorForTheOneLinkedAuthorThatTheIntakeAdmits() {
        assigned(assignment(AUTHOR, AboutRole.AUTHOR), assignment(null, null));

        assertThat(choose(review(PULL_REQUEST, ReviewOrigin.REQUEST)))
                .isEqualTo(choice(FeedbackProducer.MENTOR, FeedbackProducerReason.OWNER_BOUND));
        verify(intake)
                .admit(argThat(review -> review.accountId() == AUTHOR
                        && review.reviewId().equals(job.getReviewId())
                        && review.jobId().equals(job.getId())
                        && review.admissionDigest().equals("d")));
        verify(pins).pin(job.getWorkspaceId(), job.getReviewId(), FeedbackProducer.MENTOR);
    }

    @Test
    void shouldAnnounceEachSealOnceWithItsProducerAndReasonAndTheIdsOfItsReviewOnly() {
        assigned(assignment(AUTHOR, AboutRole.AUTHOR));

        choose(review(PULL_REQUEST, ReviewOrigin.REQUEST));

        assertThat(announced())
                .singleElement()
                .isEqualTo(new ReviewProducerChosen(
                        job.getId(),
                        job.getReviewId(),
                        job.getWorkspaceId(),
                        FeedbackProducer.MENTOR,
                        FeedbackProducerReason.OWNER_BOUND));
    }

    @Test
    void shouldAnnounceALaterSealOfAPinnedReviewAndAnEndedVersionByTheProducerThatTheyTake() {
        when(pins.pinned(job.getWorkspaceId(), job.getReviewId())).thenReturn(Optional.of(FeedbackProducer.MENTOR));

        choose(review(PULL_REQUEST, ReviewOrigin.REQUEST));
        selection(properties).observationsOnly(job, TeamHold.NONE);

        assertThat(announced())
                .extracting(ReviewProducerChosen::producer, ReviewProducerChosen::reason)
                .containsExactly(
                        tuple(FeedbackProducer.MENTOR, FeedbackProducerReason.INHERITED),
                        tuple(FeedbackProducer.MENTOR, FeedbackProducerReason.INHERITED));

        when(pins.pinned(job.getWorkspaceId(), job.getReviewId())).thenReturn(Optional.empty());
        selection(properties).observationsOnly(job, TeamHold.NONE);

        assertThat(announced())
                .last()
                .extracting(ReviewProducerChosen::producer, ReviewProducerChosen::reason)
                .containsExactly(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.TEAM_MENTORING_OFF);
    }

    @Test
    void shouldGoToTheWorkPlaceWithTheReasonOfEachRefusal() {
        assigned(assignment(AUTHOR, AboutRole.AUTHOR));
        for (var refusal : SealedReviewHandoff.Refusal.values()) {
            when(intake.admit(any())).thenReturn(new SealedReviewHandoff.Outcome.Refused(refusal));
            assertThat(choose(review(PULL_REQUEST, ReviewOrigin.REQUEST)))
                    .as(refusal.name())
                    .isEqualTo(choice(FeedbackProducer.WORK_PLACE, FeedbackProducerReason.valueOf(refusal.name())));
        }
        // An event of the review for another owner would refuse the work place's reference too, so none is written.
        verify(intake, times(SealedReviewHandoff.Refusal.values().length - 1)).admitWorkPlace(any());
    }

    // The team rule (RV1-DESIGN.md T2 to T8, T14 to T16, with the 11-30 amendment: the workspace's team AI rule
    // decides, never a member's AI choice). The locks and the rows are proved in TeamSealIntegrationTest.

    @Test
    void shouldLockNoTeamForAPinnedReviewOrAReviewOfOtherWork() {
        teamReview(ReviewOrigin.REQUEST, true);
        when(pins.pinned(job.getWorkspaceId(), job.getReviewId())).thenReturn(Optional.of(FeedbackProducer.TEAM));
        assertThat(hold()).as("T4: a pinned review").isEqualTo(TeamHold.NONE);

        when(pins.pinned(anyLong(), any())).thenReturn(Optional.empty());
        facts(PULL_REQUEST, ReviewOrigin.REQUEST, TEAM);
        assertThat(hold()).as("T13: a person's pull request").isEqualTo(TeamHold.NONE);
        verify(teams, never()).lockMembers(anyLong(), any());
        // The seal loads the review entity only under its lock.
        verify(reviews, never()).find(anyLong(), any());
    }

    @Test
    void shouldRefuseTeamWorkBeforeAnyLockInTheOrderOfTheRule() {
        teamReview(ReviewOrigin.REQUEST, false);
        assertThat(hold())
                .as("T2: an inactive workspace")
                .isEqualTo(new TeamHold.Refused(FeedbackProducerReason.TEAM_MENTORING_OFF, true));
        teamReview(ReviewOrigin.REQUEST, true);
        facts(TEAM_ITEM, ReviewOrigin.REQUEST, null);
        assertThat(hold())
                .as("T14: no team reads the review")
                .isEqualTo(new TeamHold.Refused(FeedbackProducerReason.NOT_TEAM_AUDIENCE, false));
        teamReview(ReviewOrigin.EVENT, true);
        assertThat(hold())
                .as("T8: nobody requested the review")
                .isEqualTo(new TeamHold.Refused(FeedbackProducerReason.NOT_REQUESTED, true));
        teamReview(ReviewOrigin.REQUEST, true);
        when(teamAi.permitsTeamWork(job.getWorkspaceId())).thenReturn(false);
        assertThat(hold())
                .as("T5: the team mentor, the workspace's rule for team AI, is off")
                .isEqualTo(new TeamHold.Refused(FeedbackProducerReason.TEAM_AI_NOT_PERMITTED, true));
        verify(teams, never()).lockMembers(anyLong(), any());
    }

    @Test
    void shouldLockTheMembersOfTheTeamThatReadsARequestedReviewOnce() {
        teamReview(ReviewOrigin.REQUEST, true);
        var members = List.of(AUTHOR, AUTHOR + 1);
        when(teams.lockMembers(job.getWorkspaceId(), TEAM)).thenReturn(members);

        assertThat(hold()).isEqualTo(new TeamHold.Locked(TEAM, members));
        verify(teams).lockMembers(job.getWorkspaceId(), TEAM);
        verify(teamAi).permitsTeamWork(job.getWorkspaceId());
    }

    @Test
    void shouldGiveTheTeamMentorARequestedReviewOfTheTeamsOwnWork() {
        when(teamItems.teamOf(job.getWorkspaceId(), TEAM_SOURCE)).thenReturn(Optional.of(TEAM));
        when(teams.admitTeam(any())).thenReturn(new SealedTeamReviewHandoff.TeamAdmission.Admitted(UUID.randomUUID()));

        assertThat(chooseTeam(locked(2)))
                .as("T3")
                .isEqualTo(choice(FeedbackProducer.TEAM, FeedbackProducerReason.TEAM_BOUND));
        verify(teams)
                .admitTeam(argThat(admission -> admission.teamId().equals(TEAM)
                        && admission.reviewId().equals(job.getReviewId())
                        && admission.jobId().equals(job.getId())
                        && admission.admissionDigest().equals("d")));
        verify(pins).pin(job.getWorkspaceId(), job.getReviewId(), FeedbackProducer.TEAM);
        verify(teamFeedback, never()).withheld(anyLong(), any(), any());
        verify(intake, never()).admit(any());
    }

    @Test
    void shouldRecordForTheTeamWhyItGetsOnlyTheObservations() {
        when(teamItems.teamOf(job.getWorkspaceId(), TEAM_SOURCE)).thenReturn(Optional.of(TEAM));
        assertWithheld(
                new TeamHold.Refused(FeedbackProducerReason.TEAM_AI_NOT_PERMITTED, true),
                FeedbackProducerReason.TEAM_AI_NOT_PERMITTED); // T5
        assertWithheld(new TeamHold.Locked(TEAM, List.of()), FeedbackProducerReason.NO_CURRENT_TEAM); // T7
        assertWithheld(
                new TeamHold.Refused(FeedbackProducerReason.TEAM_MENTORING_OFF, true),
                FeedbackProducerReason.TEAM_MENTORING_OFF); // T2
        assertWithheld(
                new TeamHold.Refused(FeedbackProducerReason.NOT_REQUESTED, true),
                FeedbackProducerReason.NOT_REQUESTED); // T8
        when(teamItems.teamOf(job.getWorkspaceId(), TEAM_SOURCE)).thenReturn(Optional.of(UUID.randomUUID()));
        assertWithheld(locked(2), FeedbackProducerReason.NO_CURRENT_TEAM); // T7: the work is another team's
        when(teamItems.teamOf(job.getWorkspaceId(), TEAM_SOURCE)).thenReturn(Optional.empty());
        assertWithheld(locked(2), FeedbackProducerReason.NO_CURRENT_TEAM); // T7: the work is removed
        verify(teams, never()).admitTeam(any());
    }

    @Test
    void shouldRecordNothingForATeamThatDoesNotReadTheReview() {
        assertThat(chooseTeam(new TeamHold.Refused(FeedbackProducerReason.NOT_TEAM_AUDIENCE, false)))
                .as("T14")
                .isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.NOT_TEAM_AUDIENCE));
        verify(teamFeedback, never()).withheld(anyLong(), any(), any());
    }

    @Test
    void shouldRecordNothingAndCallNothingForATeamReviewThatIsPinned() {
        when(pins.pinned(job.getWorkspaceId(), job.getReviewId())).thenReturn(Optional.of(FeedbackProducer.TEAM));

        assertThat(chooseTeam(locked(2)))
                .as("T4")
                .isEqualTo(choice(FeedbackProducer.TEAM, FeedbackProducerReason.INHERITED));
        verify(pins, never()).pin(anyLong(), any(), any());
        verify(teams, never()).admitTeam(any());
        verify(teamFeedback, never()).withheld(anyLong(), any(), any());
    }

    @Test
    void shouldNotBindTheTeamWhenTheReviewHasAnotherEvent() {
        when(teamItems.teamOf(job.getWorkspaceId(), TEAM_SOURCE)).thenReturn(Optional.of(TEAM));
        when(teams.admitTeam(any())).thenReturn(new SealedTeamReviewHandoff.TeamAdmission.Mismatched());

        assertWithheld(locked(2), FeedbackProducerReason.EVENT_MISMATCH);
    }

    @Test
    void shouldRecordNothingForTheTeamWhenTheSubmittedVersionEnded() {
        assertThat(selection(properties).observationsOnly(job, locked(2)))
                .as("T15")
                .isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.NO_CURRENT_TEAM));
        assertThat(selection(properties)
                        .observationsOnly(job, new TeamHold.Refused(FeedbackProducerReason.NOT_REQUESTED, true)))
                .isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.NOT_REQUESTED));
        verify(teamFeedback, never()).withheld(anyLong(), any(), any());
    }

    @Test
    void shouldFailTheSealWhenTheTeamRecordIsRefused() {
        when(teamItems.teamOf(job.getWorkspaceId(), TEAM_SOURCE)).thenReturn(Optional.of(TEAM));
        doThrow(new IllegalStateException("refused")).when(teamFeedback).withheld(anyLong(), any(), any());

        assertThatThrownBy(() -> chooseTeam(locked(1)))
                .as("T16: a refusal is a defect, and the seal's transaction rolls back")
                .isInstanceOf(IllegalStateException.class);
        // The record's rule reads the pin, so the pin comes first.
        var order = inOrder(pins, teamFeedback);
        order.verify(pins).pin(job.getWorkspaceId(), job.getReviewId(), FeedbackProducer.OBSERVATIONS);
        order.verify(teamFeedback).withheld(anyLong(), any(), any());
    }

    private void assertWithheld(TeamHold hold, FeedbackProducerReason reason) {
        assertThat(chooseTeam(hold)).as(reason.name()).isEqualTo(choice(FeedbackProducer.OBSERVATIONS, reason));
        verify(teamFeedback).withheld(job.getWorkspaceId(), job.getReviewId(), reason);
        clearInvocations(teamFeedback);
    }

    private FeedbackProducerSelection.Choice chooseTeam(TeamHold hold) {
        return selection(properties).choose(job, review(TEAM_ITEM, ReviewOrigin.REQUEST), "d", hold);
    }

    private TeamHold hold() {
        return selection(properties).holdTeam(job.getWorkspaceId(), job.getReviewId());
    }

    private static TeamHold locked(int members) {
        var accounts = new ArrayList<Long>();
        for (int index = 0; index < members; index++) accounts.add(AUTHOR + index);
        return new TeamHold.Locked(TEAM, accounts);
    }

    private void facts(ItemRef item, ReviewOrigin origin, @Nullable UUID team) {
        when(reviews.audienceFacts(job.getWorkspaceId(), job.getReviewId()))
                .thenReturn(Optional.of(new ReviewSnapshotQuery.AudienceFacts(ReviewKind.ITEM, origin, item, team)));
    }

    @Test
    void shouldLinkTheResultsOfASealToTheTeamThatReadsTheReview() {
        var result = UUID.randomUUID();
        workOf(TEAM, Optional.of(TEAM));

        selection(properties)
                .linkTeamResults(
                        job, new AdmissionReceipt(List.of(result), List.of()), new TeamHold.Locked(TEAM, List.of()));

        verify(teamResults).link(job.getWorkspaceId(), TEAM, List.of(result));
    }

    @Test
    void shouldLinkTheResultsOfATeamReviewWhoseSealHoldsNoTeam() {
        var result = UUID.randomUUID();
        workOf(TEAM, Optional.of(TEAM));

        selection(properties).linkTeamResults(job, new AdmissionReceipt(List.of(result), List.of()), TeamHold.NONE);

        verify(teamResults).link(job.getWorkspaceId(), TEAM, List.of(result));
    }

    @Test
    void shouldLinkNothingForAReviewWithoutATeamAudience() {
        when(reviews.audienceTeamId(job.getWorkspaceId(), job.getReviewId())).thenReturn(Optional.empty());

        selection(properties)
                .linkTeamResults(job, new AdmissionReceipt(List.of(UUID.randomUUID()), List.of()), TeamHold.NONE);

        verifyNoInteractions(teamResults);
    }

    @Test
    void shouldLinkNothingWhenTheWorkNowBelongsToAnotherTeamOrToNone() {
        workOf(TEAM, Optional.of(UUID.randomUUID()));
        selection(properties)
                .linkTeamResults(job, new AdmissionReceipt(List.of(UUID.randomUUID()), List.of()), TeamHold.NONE);
        workOf(TEAM, Optional.empty());
        selection(properties)
                .linkTeamResults(job, new AdmissionReceipt(List.of(UUID.randomUUID()), List.of()), TeamHold.NONE);

        verifyNoInteractions(teamResults);
    }

    @Test
    void shouldFailTheSealThatHoldsAnotherTeamThanTheReviewsAudience() {
        workOf(TEAM, Optional.of(TEAM));

        assertThatThrownBy(() -> selection(properties)
                        .linkTeamResults(
                                job,
                                new AdmissionReceipt(List.of(UUID.randomUUID()), List.of()),
                                new TeamHold.Locked(UUID.randomUUID(), List.of())))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(teamResults);
    }

    /** The review's audience, and the team that the review's work belongs to. */
    private void workOf(UUID audience, Optional<UUID> itemTeam) {
        when(reviews.audienceTeamId(job.getWorkspaceId(), job.getReviewId())).thenReturn(Optional.of(audience));
        when(reviews.find(job.getWorkspaceId(), job.getReviewId()))
                .thenReturn(Optional.of(review(TEAM_ITEM, ReviewOrigin.REQUEST)));
        when(teamItems.teamOf(job.getWorkspaceId(), TEAM_SOURCE)).thenReturn(itemTeam);
    }

    private void teamReview(ReviewOrigin origin, boolean activeWorkspace) {
        facts(TEAM_ITEM, origin, TEAM);
        when(workspaces.holdActive(job.getWorkspaceId())).thenReturn(activeWorkspace);
    }

    private List<ReviewProducerChosen> announced() {
        var captor = ArgumentCaptor.forClass(Object.class);
        verify(events, atLeast(0)).publishEvent(captor.capture());
        return captor.getAllValues().stream()
                .filter(ReviewProducerChosen.class::isInstance)
                .map(ReviewProducerChosen.class::cast)
                .toList();
    }

    private FeedbackProducerSelection.Choice choose(ReviewSnapshot review) {
        return selection(properties).choose(job, review, "d", TeamHold.NONE);
    }

    private FeedbackProducerSelection selection(FeedbackProducerProperties settings) {
        return new FeedbackProducerSelection(
                settings,
                pins,
                assignments,
                intake,
                events,
                reviews,
                workspaces,
                teamItems,
                teams,
                teamFeedback,
                teamAi,
                teamResults);
    }

    private void assigned(ReviewAssignmentSnapshot... assigned) {
        when(assignments.load(job)).thenReturn(Arrays.asList(assigned));
    }

    private static FeedbackProducerSelection.Choice choice(FeedbackProducer producer, FeedbackProducerReason reason) {
        return new FeedbackProducerSelection.Choice(producer, reason);
    }

    private static ReviewAssignmentSnapshot assignment(@Nullable Long developer, @Nullable AboutRole about) {
        var base = RuntimeReviewTestData.assignment(1L, null);
        var practice = base.practice();
        return new ReviewAssignmentSnapshot(
                base.id(),
                PULL_REQUEST,
                base.version(),
                developer,
                base.practiceSlug(),
                new PinnedPractice(
                        practice.practiceId(),
                        practice.practiceVersionId(),
                        DefinitionTestFixtures.withAbout(practice.definition(), about),
                        practice.reviewDigest(),
                        practice.method(),
                        PracticeLevel.ITEM));
    }

    private static ReviewSnapshot review(ItemRef item, ReviewOrigin origin) {
        return new ReviewSnapshot(RuntimeReviewTestData.REVIEW, 1, item, ReviewKind.ITEM, null, origin, 1, List.of());
    }
}
