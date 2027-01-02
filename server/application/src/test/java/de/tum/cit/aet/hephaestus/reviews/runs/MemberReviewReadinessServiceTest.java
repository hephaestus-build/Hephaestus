package de.tum.cit.aet.hephaestus.reviews.runs;

import static de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowFixtures.about;
import static de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowFixtures.onItem;
import static de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowFixtures.requiring;
import static de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowFixtures.workflow;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestReviewItemDescriptor;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MembershipReviewSelection;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.reviews.requests.WorkspaceReviewScope;
import de.tum.cit.aet.hephaestus.reviews.requests.dto.ReviewReadinessBlocker;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowFixtures;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowInUse;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowsInUse;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MemberReviewReadinessServiceTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final long ACCOUNT = 10L;

    private final WorkspaceRepository workspaces = mock(WorkspaceRepository.class);
    private final List<WorkflowInUse> stored = new ArrayList<>();
    private final WorkflowsInUse workflows = WorkflowFixtures.inUse(stored);
    private final PracticeReviewCoverageService coverage = mock(PracticeReviewCoverageService.class);
    private final MembershipReviewSelection selection = mock(MembershipReviewSelection.class);
    private final MemberReviewAiReadiness ai = mock(MemberReviewAiReadiness.class);
    // The registered descriptors: readiness reads the same offered events and roles as the gate.
    private final ItemDescriptorRegistry items = new ItemDescriptorRegistry(
            List.of(new PullRequestItemDescriptor(), new PullRequestReviewItemDescriptor(), new IssueItemDescriptor()));
    private final MemberReviewReadinessService service = new MemberReviewReadinessService(
            WorkspacePortFixtures.queries(workspaces),
            new ReviewGate(workflows, items, ReviewSwitchFixtures.on()),
            coverage,
            selection,
            ai,
            workflows,
            items);
    private final Workspace workspace = new Workspace();

    @BeforeEach
    void setUp() {
        workspace.setId(WORKSPACE);
        workspace.resume();
        workspace.getFeatures().setPracticesEnabled(true);
        workspace.getFeatures().setPracticeReviewEventEnabled(true);
        workspace.getFeatures().setPracticeReviewRequestEnabled(true);
        lenient().when(workspaces.findById(WORKSPACE)).thenReturn(Optional.of(workspace));
        lenient().when(coverage.scope(any())).thenReturn(WorkspaceReviewScope.ALL);
        lenient().when(selection.eligibleAccountIds(anyLong(), anyCollection())).thenReturn(Set.of(ACCOUNT));
        lenient().when(ai.practiceReviewRefusal(WORKSPACE, ACCOUNT)).thenReturn(Optional.empty());
        stored.add(workflow("code", "opened"));
    }

    @Test
    void shouldReportNoBlockerWhenEveryRuleAdmitsTheMember() {
        assertThat(blocker()).isNull();
    }

    @Test
    void shouldReportTheInactiveWorkspaceFirstWhenEveryRuleRefuses() {
        workspace.suspend();
        workspace.getFeatures().setPracticesEnabled(false);
        refuseEveryMemberRule(ReviewAiRefusal.NO_AI);

        assertThat(blocker()).isEqualTo(ReviewReadinessBlocker.WORKSPACE_INACTIVE);
    }

    @Test
    void shouldReportReviewsOffWhenPracticesAreDisabled() {
        workspace.getFeatures().setPracticesEnabled(false);
        refuseEveryMemberRule(ReviewAiRefusal.NO_AI);

        assertThat(blocker()).isEqualTo(ReviewReadinessBlocker.REVIEWS_OFF);
    }

    @Test
    void shouldReportReviewsOffWhenNeitherActivityNorRequestsStartAReview() {
        workspace.getFeatures().setPracticeReviewEventEnabled(false);
        workspace.getFeatures().setPracticeReviewRequestEnabled(false);

        assertThat(blocker()).isEqualTo(ReviewReadinessBlocker.REVIEWS_OFF);
    }

    @Test
    void shouldReportOnRequestOnlyWhenOnlyRequestsStartAReview() {
        workspace.getFeatures().setPracticeReviewEventEnabled(false);

        assertThat(blocker()).isEqualTo(ReviewReadinessBlocker.ON_REQUEST_ONLY);
    }

    @Test
    void shouldReportTheMembersNoAiBeforeOnRequestOnlyBecauseARequestWouldBeRefusedToo() {
        workspace.getFeatures().setPracticeReviewEventEnabled(false);
        refuseEveryMemberRule(ReviewAiRefusal.NO_AI);

        assertThat(blocker()).isEqualTo(ReviewReadinessBlocker.NO_AI);
    }

    @Test
    void shouldReportOutsideReviewScopeBeforeTheModelWhenTheRolloutLeavesTheMemberOut() {
        refuseEveryMemberRule(ReviewAiRefusal.UNAVAILABLE);

        assertThat(blocker()).isEqualTo(ReviewReadinessBlocker.OUTSIDE_REVIEW_SCOPE);
    }

    @Test
    void shouldLeaveRepositoryCoverageToThePieceOfWorkWhenTheRolloutSelectsNoRepository() {
        // Work without a repository, such as a Slack thread or an Outline document, stays reviewable.
        lenient()
                .when(coverage.scope(any()))
                .thenReturn(
                        new WorkspaceReviewScope(ReviewScopeMode.SELECTED, ReviewScopeMode.ALL, List.of(), List.of()));

        assertThat(blocker()).isNull();
    }

    @Test
    void shouldReportNotEligibleWhenEveryoneIsInScopeButSelectionCannotTakeTheMember() {
        lenient().when(selection.eligibleAccountIds(anyLong(), anyCollection())).thenReturn(Set.of());
        lenient()
                .when(ai.practiceReviewRefusal(WORKSPACE, ACCOUNT))
                .thenReturn(Optional.of(ReviewAiRefusal.UNAVAILABLE));

        assertThat(blocker()).isEqualTo(ReviewReadinessBlocker.NOT_ELIGIBLE);
    }

    @Test
    void shouldReportTheMembersOwnReasonWhenEligibilityLeavesOutAnErasedOrNoAiMember() {
        lenient().when(selection.eligibleAccountIds(anyLong(), anyCollection())).thenReturn(Set.of());

        lenient()
                .when(ai.practiceReviewRefusal(WORKSPACE, ACCOUNT))
                .thenReturn(Optional.of(ReviewAiRefusal.PERSON_ERASED));
        assertThat(blocker()).isEqualTo(ReviewReadinessBlocker.PERSON_ERASED);

        lenient().when(ai.practiceReviewRefusal(WORKSPACE, ACCOUNT)).thenReturn(Optional.of(ReviewAiRefusal.NO_AI));
        assertThat(blocker()).isEqualTo(ReviewReadinessBlocker.NO_AI);
    }

    @Test
    void shouldReportNoModelBeforeNoPracticeWhenNoModelServesTheMember() {
        stored.clear();
        lenient()
                .when(ai.practiceReviewRefusal(WORKSPACE, ACCOUNT))
                .thenReturn(Optional.of(ReviewAiRefusal.UNAVAILABLE));

        assertThat(blocker()).isEqualTo(ReviewReadinessBlocker.NO_MODEL);
    }

    @Test
    void shouldReportTheMissingInHouseModelOnlyToAMemberWhomTheReviewScopeAdmits() {
        lenient()
                .when(ai.practiceReviewRefusal(WORKSPACE, ACCOUNT))
                .thenReturn(Optional.of(ReviewAiRefusal.IN_HOUSE_ONLY));
        assertThat(blocker()).isEqualTo(ReviewReadinessBlocker.NO_IN_HOUSE_MODEL);

        refuseEveryMemberRule(ReviewAiRefusal.IN_HOUSE_ONLY);
        assertThat(blocker()).isEqualTo(ReviewReadinessBlocker.OUTSIDE_REVIEW_SCOPE);
    }

    @Test
    void shouldReportNoPracticeWhenNoWorkflowAsksAboutAPerson() {
        stored.clear();
        stored.add(about(workflow("words", "opened")));
        stored.add(onItem(workflow("nowhere", "opened"), "dashboard"));

        var readiness = service.readiness(WORKSPACE, ACCOUNT);

        assertThat(readiness.blocker()).isEqualTo(ReviewReadinessBlocker.NO_PRACTICE);
        assertThat(readiness.events()).isEmpty();
    }

    @Test
    void shouldListTheSortedDistinctEventsOfOnlyTheWorkflowsThatAskAboutAPerson() {
        stored.clear();
        stored.add(workflow("first", "new_version", "opened"));
        stored.add(workflow("second", "ready_for_review", "opened"));
        // About nobody, without a part that the tool has, or at an event that the tool does not give.
        stored.add(about(workflow("words", "merged")));
        stored.add(requiring(workflow("unreadable", "closed"), "transcript"));
        stored.add(workflow("never", "submitted"));

        assertThat(service.readiness(WORKSPACE, ACCOUNT).events())
                .containsExactly("change.new_version", "change.opened", "change.ready_for_review");
    }

    private @Nullable ReviewReadinessBlocker blocker() {
        return service.readiness(WORKSPACE, ACCOUNT).blocker();
    }

    /** The rollout leaves the member out, eligibility drops them, and the AI rule refuses them. */
    private void refuseEveryMemberRule(ReviewAiRefusal reason) {
        lenient()
                .when(coverage.scope(any()))
                .thenReturn(
                        new WorkspaceReviewScope(ReviewScopeMode.ALL, ReviewScopeMode.SELECTED, List.of(), List.of()));
        lenient().when(selection.eligibleAccountIds(anyLong(), anyCollection())).thenReturn(Set.of());
        lenient().when(ai.practiceReviewRefusal(WORKSPACE, ACCOUNT)).thenReturn(Optional.of(reason));
    }
}
