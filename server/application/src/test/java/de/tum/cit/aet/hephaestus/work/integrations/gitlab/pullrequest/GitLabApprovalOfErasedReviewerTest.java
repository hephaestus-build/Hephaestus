package de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestProcessor.SyncUserData;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestDiffBase;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;

/**
 * A GitLab approval of an erased reviewer has no author, and an approval's key truncates both ids. So approvals are
 * matched and withdrawn by the stored approver, an author-less row is no one's approval and is left alone, and date
 * recovery leaves erased approvers out on both sides (#6209).
 */
class GitLabApprovalOfErasedReviewerTest extends BaseUnitTest {
    private static final long PROVIDER_ID = 2L;
    private static final long MR = 999555L;
    private static final long PROJECT = 273327L;
    private static final String HEAD = "a".repeat(40);
    private static final Instant VERSION = Instant.parse("2026-10-01T14:43:40.080Z");
    private static final Instant APPROVED = Instant.parse("2026-10-01T14:11:19.087Z");
    private static final Instant LATER = Instant.parse("2026-10-01T15:00:00Z");

    @Mock
    private PullRequestRepository pullRequests;

    @Mock
    private PullRequestReviewRepository reviews;

    @Mock
    private GitLabApprovalRepository approvals;

    @Mock
    private GitLabUserService users;

    @Mock
    private ApplicationEventPublisher events;

    @Mock
    private Removals removals;

    @Mock
    private PullRequestDiffBase diffBases;

    private GitLabMergeRequestReadiness readiness;
    private IdentityProvider gitLab;
    private PullRequest pr;

    @BeforeEach
    void setUp() {
        readiness =
                new GitLabMergeRequestReadiness(pullRequests, reviews, approvals, users, events, diffBases, removals);
        gitLab = new IdentityProvider();
        gitLab.setId(PROVIDER_ID);
        gitLab.setType(IdentityProviderType.GITLAB);
        gitLab.setServerUrl("https://gitlab.com");
        var repository = new Repository();
        repository.setId(10L);
        repository.setNativeId(PROJECT);
        repository.setProviderId(Objects.requireNonNull(gitLab.getId()));
        pr = new PullRequest();
        pr.setId(20L);
        pr.setProviderId(PROVIDER_ID);
        pr.setNativeId(MR);
        pr.setNumber(5);
        pr.setTitle("Add awesome feature");
        pr.setBody("Why this change is needed");
        pr.setState(Issue.State.OPEN);
        pr.setRepository(repository);
        pr.setHtmlUrl("https://gitlab.com/group/project/-/merge_requests/5");
        pr.setReviews(new HashSet<>());
    }

    @Test
    void shouldLeaveAnAuthorlessApprovalAloneWhenALiveApproversKeyCollidesWithIt() {
        // The authorless row has the same packed key as the live approver.
        var ghost = approval(GitLabMergeRequestReadiness.generateApprovalNativeId(MR, 42L), null, LATER);
        var live = user(4_294_967_338L);
        resolve(live);

        readiness.reconcileApprovals(List.of(listed(live)), pr, PROVIDER_ID, null, null);

        assertThat(ghost.getState()).isEqualTo(PullRequestReview.State.APPROVED);
        assertThat(ghost.getSubmittedAt()).isEqualTo(LATER);
        assertThat(pr.getReviews()).hasSize(2).contains(ghost);
        verify(reviews, never()).save(any());
    }

    @Test
    void shouldWriteNoApprovalForAnErasedApproverThatGitLabStillLists() {
        var gone = user(8L);
        var anonymous = approval(-31L, null, LATER);
        erased(8L);

        readiness.reconcileApprovals(List.of(listed(gone)), pr, PROVIDER_ID, null, null);

        assertThat(pr.getReviews()).containsExactly(anonymous);
        assertThat(anonymous.getState()).isEqualTo(PullRequestReview.State.APPROVED);
        verify(reviews, never()).save(any());
        verifyNoInteractions(users, events);
    }

    @Test
    void shouldKeepAnApprovalWhileAnAdmittedErasureStillLeavesItsAuthorOnTheRow() {
        var approver = user(8L);
        var held = approval(GitLabMergeRequestReadiness.generateApprovalNativeId(MR, 8L), approver, LATER);
        erased(8L);

        var context = ProcessingContext.forSync(PROVIDER_ID, PROVIDER_ID, IdentityProviderType.GITLAB);
        readiness.reconcileApprovals(List.of(listed(approver)), pr, PROVIDER_ID, context, null);
        readiness.reconcileApprovals(List.of(), pr, PROVIDER_ID, context, null);

        assertThat(pr.getReviews()).containsExactly(held);
        assertThat(held.getState()).isEqualTo(PullRequestReview.State.APPROVED);
        assertThat(held.isDismissed()).isFalse();
        assertThat(held.getSubmittedAt()).isEqualTo(LATER);
        verifyNoInteractions(reviews, users, events);
    }

    @Test
    void shouldWithdrawAnApprovalByItsStoredApproverAndLeaveAnAuthorlessOneAlone() {
        var a = user(7L);
        var b = user(8L);
        var withdrawn = approval(GitLabMergeRequestReadiness.generateApprovalNativeId(MR, 7L), a, LATER);
        var erased = approval(-31L, null, LATER);
        resolve(b);

        readiness.reconcileApprovals(List.of(listed(b)), pr, PROVIDER_ID, null, null);

        assertThat(withdrawn.getState()).isEqualTo(PullRequestReview.State.DISMISSED);
        assertThat(withdrawn.isDismissed()).isTrue();
        assertThat(erased.getState()).isEqualTo(PullRequestReview.State.APPROVED);
        assertThat(erased.isDismissed()).isFalse();
        assertThat(pr.getReviews())
                .filteredOn(review -> {
                    User author = review.getAuthor();
                    return author != null && b.getNativeId().equals(author.getNativeId());
                })
                .singleElement()
                .satisfies(review -> assertThat(review.getState()).isEqualTo(PullRequestReview.State.APPROVED));
    }

    @Test
    void shouldWithdrawAnApprovalWhoseKeyALiveApproverWithEqualLowBitsShares() {
        var a = user(7L);
        var b = user(4_294_967_303L); // 2^32 + 7: the same packed key as user 7
        var withdrawn = approval(GitLabMergeRequestReadiness.generateApprovalNativeId(MR, 7L), a, LATER);
        resolve(b);

        readiness.reconcileApprovals(List.of(listed(b)), pr, PROVIDER_ID, null, null);

        assertThat(withdrawn.getState()).isEqualTo(PullRequestReview.State.DISMISSED);
        assertThat(pr.getReviews()).hasSize(2).contains(withdrawn);
        verify(reviews).save(withdrawn);
    }

    @Test
    void shouldDateALiveApproverWhenAnotherApproversErasureRuns() {
        merged();
        var a = user(7L);
        var b = user(8L);
        var live = approval(GitLabMergeRequestReadiness.generateApprovalNativeId(MR, 7L), a, null);
        var refused = approval(GitLabMergeRequestReadiness.generateApprovalNativeId(MR, 8L), b, null);
        erased(8L);

        boolean dated = readiness.recoverStandingApprovalDates(
                pr, HEAD, List.of(listed(a), listed(b)), snapshot(7L, 8L), LATER);

        assertThat(dated).isTrue();
        assertThat(live.getSubmittedAt()).isEqualTo(APPROVED);
        assertThat(refused.getSubmittedAt()).isNull();
    }

    @Test
    void shouldDateALiveApproverBesideAnErasedApproversAuthorlessRow() {
        merged();
        var a = user(7L);
        var b = user(8L);
        var live = approval(1234L, a, null); // Another row held the packed key.
        var erased = approval(-31L, null, null);
        erased(8L);

        boolean dated = readiness.recoverStandingApprovalDates(
                pr, HEAD, List.of(listed(a), listed(b)), snapshot(7L, 8L), LATER);

        assertThat(dated).isTrue();
        assertThat(live.getSubmittedAt()).isEqualTo(APPROVED);
        assertThat(erased.getSubmittedAt()).isNull();
    }

    @Test
    void shouldDateNothingWhenTheProviderListsDisagree() {
        merged();
        var a = user(7L);
        var b = user(8L);
        var live = approval(GitLabMergeRequestReadiness.generateApprovalNativeId(MR, 7L), a, null);

        // The REST snapshot names only A, GraphQL names A and B: the whole answer is unverified.
        boolean dated =
                readiness.recoverStandingApprovalDates(pr, HEAD, List.of(listed(a), listed(b)), snapshot(7L), LATER);

        assertThat(dated).isFalse();
        assertThat(live.getSubmittedAt()).isNull();
    }

    /** Only {@code nativeId} is erased; every other GitLab user reads as active. */
    private void erased(long nativeId) {
        when(removals.isRemoved(eq(PROVIDER_ID), anyString(), isNull()))
                .thenAnswer(call -> Long.toString(nativeId).equals(call.getArgument(1)));
    }

    private void merged() {
        pr.setState(Issue.State.MERGED);
        pr.setHeadRefOid(HEAD);
        pr.setUpdatedAt(VERSION);
    }

    private GitLabApprovalClient.Snapshot snapshot(long... approvers) {
        var approvals = new ArrayList<GitLabApprovalClient.Approval>();
        for (long approver : approvers)
            approvals.add(new GitLabApprovalClient.Approval(new GitLabApprovalClient.Approver(approver), APPROVED));
        return new GitLabApprovalClient.Snapshot(
                MR, 5, PROJECT, "merged", VERSION, pr.getTitle(), pr.getBody(), List.copyOf(approvals));
    }

    private User user(long nativeId) {
        var user = new User();
        user.setId(nativeId + 1000);
        user.setNativeId(nativeId);
        user.setLogin("user" + nativeId);
        user.setProviderId(Objects.requireNonNull(gitLab.getId()));
        return user;
    }

    private static SyncUserData listed(User user) {
        return new SyncUserData(
                "gid://gitlab/User/" + user.getNativeId(), user.getLogin(), null, null, null, null, false);
    }

    private void resolve(User user) {
        when(approvals.insertApproval(
                        eq(PROVIDER_ID), anyLong(), eq(pr.getId()), eq(user.getId()), anyString(), isNull()))
                .thenAnswer(call -> {
                    long key = call.getArgument(1);
                    if (pr.getReviews().stream().anyMatch(review -> review.getNativeId() == key))
                        return Optional.empty();
                    return Optional.of(approval(key, user, null));
                });
        when(users.findOrCreateUser(
                        argThat((GitLabUserLookup lookup) -> lookup != null
                                && ("gid://gitlab/User/" + user.getNativeId()).equals(lookup.globalId())),
                        eq(PROVIDER_ID)))
                .thenReturn(user);
    }

    private long nextId = 500;

    private PullRequestReview approval(long nativeId, @Nullable User author, @Nullable Instant submittedAt) {
        var review = new PullRequestReview();
        review.setId(nextId++);
        review.setNativeId(nativeId);
        review.setProviderId(Objects.requireNonNull(gitLab.getId()));
        review.setState(PullRequestReview.State.APPROVED);
        review.setAuthor(author);
        review.setSubmittedAt(submittedAt);
        review.setPullRequest(pr);
        pr.getReviews().add(review);
        return review;
    }
}
