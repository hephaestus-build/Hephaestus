package de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.ReviewDecision;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabMergeRequestProcessor.SyncReviewerData;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabMergeRequestProcessor.SyncUserData;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** The review decision that follows from what GitLab says about approvals and reviewers. */
class GitLabMergeRequestReadinessTest extends BaseUnitTest {

    private static final List<SyncUserData> APPROVED_BY_ONE = List.of(user("approver"));
    private static final SyncReviewerData APPROVER = new SyncReviewerData(user("approver"), "APPROVED");
    private static final SyncReviewerData REQUESTER = new SyncReviewerData(user("requester"), "REQUESTED_CHANGES");

    // GitLab's approved is also true when a project requires no approval and nobody gave one.
    @Test
    void shouldRequireAReviewWhenNobodyApprovedAndNoneIsRequired() {
        assertThat(decision("MERGEABLE", true, List.of(), List.of())).isEqualTo(ReviewDecision.REVIEW_REQUIRED);
    }

    @Test
    void shouldCallAMergeRequestApprovedWhenSomeoneApprovedAndTheRulesAreMet() {
        assertThat(decision("MERGEABLE", true, List.of(APPROVER), APPROVED_BY_ONE))
                .isEqualTo(ReviewDecision.APPROVED);
    }

    @Test
    void shouldRequireAReviewWhileRequiredApprovalsAreMissing() {
        assertThat(decision("NOT_APPROVED", false, List.of(APPROVER), APPROVED_BY_ONE))
                .isEqualTo(ReviewDecision.REVIEW_REQUIRED);
    }

    @Test
    void shouldReportARequestForChangesOverApprovalsThatMeetTheRules() {
        assertThat(decision("REQUESTED_CHANGES", true, List.of(), APPROVED_BY_ONE))
                .as("the project blocks merging on it")
                .isEqualTo(ReviewDecision.CHANGES_REQUESTED);
        assertThat(decision("MERGEABLE", true, List.of(REQUESTER, APPROVER), APPROVED_BY_ONE))
                .as("only the reviewer's state says it")
                .isEqualTo(ReviewDecision.CHANGES_REQUESTED);
    }

    @Test
    void shouldLeaveTheDecisionUnknownWhenAPartWasNotRead() {
        assertThat(decision("MERGEABLE", true, List.of(), null)).as("approvers").isNull();
        assertThat(decision("MERGEABLE", true, null, APPROVED_BY_ONE))
                .as("reviewers")
                .isNull();
        assertThat(decision("MERGEABLE", null, List.of(), APPROVED_BY_ONE))
                .as("approved")
                .isNull();
    }

    @Test
    void shouldLeaveTheDecisionUnknownWhileGitLabIsStillSettling() {
        for (String status : List.of("checking", "APPROVALS_SYNCING")) {
            assertThat(decision(status, true, List.of(REQUESTER), APPROVED_BY_ONE))
                    .as(status)
                    .isNull();
        }
    }

    private static @Nullable ReviewDecision decision(
            String detailedMergeStatus,
            @Nullable Boolean approved,
            @Nullable List<SyncReviewerData> reviewers,
            @Nullable List<SyncUserData> approvers) {
        return GitLabMergeRequestReadiness.reviewDecision(detailedMergeStatus, approved, reviewers, approvers);
    }

    private static SyncUserData user(String username) {
        return new SyncUserData("gid://gitlab/User/900010", username, username, null, null, null, null);
    }
}
