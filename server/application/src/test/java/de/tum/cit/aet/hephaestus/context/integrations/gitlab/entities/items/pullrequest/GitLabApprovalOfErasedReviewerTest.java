package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmWorkItemIndex;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.ReviewDecision;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors.GitLabUserService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabItemIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.label.GitLabLabelProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.Approval;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.ApprovalRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.GitLabGeneralWords;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestWriter;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.ReviewerRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.GitLabMilestoneProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.GitLabDeletedItems;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

class GitLabApprovalOfErasedReviewerTest extends BaseUnitTest {
    private static final long PROVIDER_ID = 2L;
    private static final long MR = 999555L;
    private static final long PROJECT = 273327L;
    private static final String HEAD = "a".repeat(40);
    private static final Instant VERSION = Instant.parse("2026-10-01T14:43:40.080Z");
    private static final Instant APPROVED = Instant.parse("2026-10-01T14:11:19.087Z");
    private static final Instant LATER = Instant.parse("2026-10-01T15:00:00Z");

    @Mock
    private MergeRequestRepository pullRequests;

    @Mock
    private ReviewerRepository reviewers;

    @Mock
    private ApprovalRepository approvals;

    @Mock
    private GitLabUserService users;

    @Mock
    private ApplicationEventPublisher events;

    @Mock
    private Removals removals;

    private GitLabMergeRequestReadiness readiness;
    private IdentityProvider gitLab;
    private MergeRequest pr;

    @BeforeEach
    void setUp() {
        readiness = new GitLabMergeRequestReadiness(pullRequests, approvals, reviewers, users, events, removals);
        gitLab = new IdentityProvider();
        gitLab.setId(PROVIDER_ID);
        gitLab.setType(IdentityProviderType.GITLAB);
        gitLab.setServerUrl("https://gitlab.com");
        var repository = new Project();
        repository.setId(10L);
        repository.setNativeId(PROJECT);
        repository.setServerId(Objects.requireNonNull(gitLab.getId()));
        pr = new MergeRequest();
        pr.setId(20L);
        pr.setServerId(PROVIDER_ID);
        pr.setNativeId(MR);
        pr.setIid(5);
        pr.setTitle("Add awesome feature");
        pr.setDescription("Why this change is needed");
        pr.setState(MergeRequest.State.OPENED);
        pr.setProject(repository);
        pr.setWebUrl("https://gitlab.com/group/project/-/merge_requests/5");
        lenient().when(approvals.findByMergeRequest_Id(pr.getId())).thenReturn(rows);
    }

    @Test
    void shouldStoreTheMergeRequestWithoutAnErasedReviewerAndApprover() {
        var gone = listed(user(8L));
        erased(8L);
        when(users.isErased(gone, PROVIDER_ID)).thenReturn(true);
        var project = pr.getProject();
        project.setPathWithNamespace("group/project");
        pr.setTitle(null);
        when(pullRequests.lock(project.getId(), 5)).thenReturn(Optional.empty()).thenReturn(Optional.of(pr));
        when(pullRequests.insertIfAbsent(PROVIDER_ID, MR, project.getId(), 5)).thenReturn(1);
        when(pullRequests.saveAndFlush(pr)).thenReturn(pr);
        var writer = new MergeRequestWriter(pullRequests);
        ReflectionTestUtils.setField(writer, "entityManager", mock(EntityManager.class));
        var processor = new GitLabMergeRequestProcessor(
                users,
                mock(ProviderUserRepository.class),
                pullRequests,
                writer,
                readiness,
                mock(GitLabMilestoneProcessor.class),
                mock(GitLabLabelProcessor.class),
                mock(GitLabIssueRepository.class),
                mock(ScmWorkItemIndex.class),
                events,
                mock(GitLabItemIdentity.class),
                mock(GitLabDeletedItems.class));
        var data = mock(GitLabMergeRequestProcessor.SyncMergeRequestData.class);
        when(data.globalId()).thenReturn("gid://gitlab/MergeRequest/" + MR);
        when(data.iid()).thenReturn("5");
        when(data.title()).thenReturn("Add tests");
        when(data.state()).thenReturn("opened");
        when(data.updatedAt()).thenReturn(VERSION.toString());
        when(data.diffHeadSha()).thenReturn(HEAD);
        when(data.headPipeline()).thenReturn(GitLabHeadPipeline.NOT_CAPTURED);
        when(data.syncReviewers())
                .thenReturn(List.of(new GitLabMergeRequestProcessor.SyncReviewerData(gone, "REQUESTED_CHANGES")));
        // GitLab names one reason of several, and here it is not the request for changes.
        when(data.detailedMergeStatus()).thenReturn("CONFLICT");
        when(data.syncApprovers()).thenReturn(List.of(gone));
        when(data.approved()).thenReturn(true);

        var result = processor.processFromSync(data, ProcessingContext.forSync(1L, project));

        assertThat(result.item()).isSameAs(pr);
        assertThat(pr.getTitle()).isEqualTo("Add tests");
        assertThat(pr.getApproved())
                .as("GitLab counts the approval, and Hephaestus names nobody")
                .isTrue();
        assertThat(GitLabGeneralWords.reviewDecision(
                        pr.getDetailedMergeStatus(), pr.isChangesRequested(), pr.getApproved()))
                .as("a request for changes stands, also over an approval, when nobody may name who made it")
                .isEqualTo(ReviewDecision.CHANGES_REQUESTED);
        verify(pullRequests, atLeastOnce()).saveAndFlush(pr);
        verify(users, never()).findOrCreateUser(gone, PROVIDER_ID);
        verify(reviewers, never()).save(any());
        verify(approvals, never()).save(any());
    }

    @Test
    void shouldEndARequestForChangesOnlyWhenGitLabSaysThatNoReviewerMakesOne() {
        pr.setChangesRequested(true);
        when(users.isErased(any(), eq(PROVIDER_ID))).thenReturn(true);
        var gone = listed(user(8L));

        // GitLab before 18.6 gives no state.
        readiness.updateSyncReviewers(
                List.of(new GitLabMergeRequestProcessor.SyncReviewerData(gone, null)), pr, context());
        assertThat(pr.isChangesRequested()).isTrue();

        readiness.updateSyncReviewers(
                List.of(new GitLabMergeRequestProcessor.SyncReviewerData(gone, "APPROVED")), pr, context());
        assertThat(pr.isChangesRequested()).isFalse();
    }

    private ProcessingContext context() {
        return ProcessingContext.forSync(1L, pr.getProject());
    }

    @Test
    void shouldWriteNoApprovalForAnErasedApproverThatGitLabStillLists() {
        var gone = user(8L);
        erased(8L);

        readiness.reconcileApprovals(List.of(listed(gone)), pr, null, null);

        verify(approvals, never()).save(any());
        verifyNoInteractions(users, events);
    }

    @Test
    void shouldKeepAnApprovalWhileAnAdmittedErasureStillLeavesItsAuthorOnTheRow() {
        var approver = user(8L);
        var held = approval(approver, LATER);
        erased(8L);

        var context = ProcessingContext.forSync(1L, pr.getProject());
        readiness.reconcileApprovals(List.of(listed(approver)), pr, context, null);
        readiness.reconcileApprovals(List.of(), pr, context, null);

        assertThat(held.getWithdrawnAt()).isNull();
        assertThat(held.getApprovedAt()).isEqualTo(LATER);
        verify(approvals, never()).save(any());
        verifyNoInteractions(users, events);
    }

    @Test
    void shouldWithdrawOnlyTheMissingApproversApproval() {
        var gone = approval(user(7L), LATER);
        var live = user(4_294_967_303L);
        var held = approval(live, LATER);
        when(users.findOrCreateUser(listed(live), PROVIDER_ID)).thenReturn(live);

        readiness.reconcileApprovals(List.of(listed(live)), pr, null, null);

        assertThat(gone.getWithdrawnAt()).isNotNull();
        assertThat(held.getWithdrawnAt()).isNull();
    }

    @Test
    void shouldDateALiveApproverWhenAnotherApproversErasureRuns() {
        merged();
        var a = user(7L);
        var b = user(8L);
        var live = approval(a, null);
        var refused = approval(b, null);
        erased(8L);

        boolean dated = readiness.recoverStandingApprovalDates(
                pr, HEAD, List.of(listed(a), listed(b)), snapshot(7L, 8L), LATER);

        assertThat(dated).isTrue();
        assertThat(live.getApprovedAt()).isEqualTo(APPROVED);
        assertThat(refused.getApprovedAt()).isNull();
    }

    @Test
    void shouldDateALiveApproverAfterTheErasedApproversRowIsGone() {
        merged();
        var a = user(7L);
        var b = user(8L);
        var live = approval(a, null);
        erased(8L);

        boolean dated = readiness.recoverStandingApprovalDates(
                pr, HEAD, List.of(listed(a), listed(b)), snapshot(7L, 8L), LATER);

        assertThat(dated).isTrue();
        assertThat(live.getApprovedAt()).isEqualTo(APPROVED);
    }

    @Test
    void shouldDateNothingWhenTheProviderListsDisagree() {
        merged();
        var a = user(7L);
        var b = user(8L);
        var live = approval(a, null);

        // The REST snapshot names only A, GraphQL names A and B: the whole answer is unverified.
        boolean dated =
                readiness.recoverStandingApprovalDates(pr, HEAD, List.of(listed(a), listed(b)), snapshot(7L), LATER);

        assertThat(dated).isFalse();
        assertThat(live.getApprovedAt()).isNull();
    }

    /** Only {@code nativeId} is erased; every other GitLab user reads as active. */
    private void erased(long nativeId) {
        when(removals.isRemoved(eq(PROVIDER_ID), anyString(), isNull()))
                .thenAnswer(call -> Long.toString(nativeId).equals(call.getArgument(1)));
    }

    private void merged() {
        pr.setState(MergeRequest.State.MERGED);
        pr.setHeadSha(HEAD);
        pr.setUpdatedAt(VERSION);
    }

    private GitLabApprovalClient.Snapshot snapshot(long... approvers) {
        var approvals = new ArrayList<GitLabApprovalClient.Approval>();
        for (long approver : approvers)
            approvals.add(new GitLabApprovalClient.Approval(new GitLabApprovalClient.Approver(approver), APPROVED));
        return new GitLabApprovalClient.Snapshot(
                MR, 5, PROJECT, "merged", VERSION, pr.getTitle(), pr.getDescription(), List.copyOf(approvals));
    }

    private ProviderUser user(long nativeId) {
        var user = new ProviderUser();
        user.setId(nativeId + 1000);
        user.setNativeId(nativeId);
        user.setLogin("user" + nativeId);
        user.setServerId(Objects.requireNonNull(gitLab.getId()));
        return user;
    }

    private static GitLabUserLookup listed(ProviderUser user) {
        return new GitLabUserLookup(
                "gid://gitlab/User/" + user.getNativeId(), user.getLogin(), null, null, null, null, false);
    }

    private long nextId = 500;

    private final List<Approval> rows = new ArrayList<>();

    private Approval approval(ProviderUser author, @Nullable Instant submittedAt) {
        var approval = new Approval();
        approval.setId(nextId++);
        approval.setUser(author);
        approval.setApprovedAt(submittedAt);
        approval.setMergeRequest(pr);
        rows.add(approval);
        return approval;
    }
}
