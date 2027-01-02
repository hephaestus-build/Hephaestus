package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors.GitLabUserService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabItemIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabItemWrite;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookLabel;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookUser;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.label.GitLabLabelProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.Approval;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.ApprovalRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestWriter;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.ReviewerRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.GitLabMilestone;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.GitLabMilestoneProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.dto.GitLabMilestoneDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.GitLabDeletedItems;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.dto.GitLabMergeRequestEventDTO;
import de.tum.cit.aet.hephaestus.context.sync.scm.ScmWorkItemIndex;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

@Tag("unit")
class GitLabMergeRequestProcessorTest extends BaseUnitTest {

    private static final long PROVIDER_ID = 2L;
    private static final long PROJECT_ID = 1L;
    private static final long NATIVE_PROJECT_ID = 278964L;
    private static final long NATIVE_ID = 999555L;
    private static final int IID = 5;
    private static final long NATIVE_USER_ID = 12345L;
    private static final long NATIVE_APPROVER_ID = 11111L;
    private static final String HEAD = "a".repeat(40);
    private static final String OTHER_HEAD = "b".repeat(40);
    private static final String VERSION = "2024-01-15T10:00:00Z";
    private static final String LATER = "2024-01-15T14:00:00Z";
    private static final String URL = "https://gitlab.com/gitlab-org/gitlab/-/merge_requests/5";

    @Mock
    private GitLabUserService users;

    @Mock
    private ProviderUserRepository storedUsers;

    @Mock
    private MergeRequestRepository mergeRequests;

    @Mock
    private ApprovalRepository approvals;

    @Mock
    private ReviewerRepository reviewers;

    @Mock
    private GitLabMilestoneProcessor milestones;

    @Mock
    private GitLabIssueRepository issues;

    @Mock
    private ScmWorkItemIndex index;

    @Mock
    private ApplicationEventPublisher events;

    private final List<Approval> approvalRows = new ArrayList<>();
    private GitLabMergeRequestReadiness readiness;
    private GitLabMergeRequestProcessor processor;
    private Project project;

    @BeforeEach
    void setUp() {
        readiness = new GitLabMergeRequestReadiness(
                mergeRequests, approvals, reviewers, users, events, mock(Removals.class));
        var writer = new MergeRequestWriter(mergeRequests);
        ReflectionTestUtils.setField(writer, "entityManager", mock(EntityManager.class));
        processor = new GitLabMergeRequestProcessor(
                users,
                storedUsers,
                mergeRequests,
                writer,
                readiness,
                milestones,
                mock(GitLabLabelProcessor.class),
                issues,
                index,
                events,
                new GitLabItemIdentity(new SimpleMeterRegistry()),
                mock(GitLabDeletedItems.class));
        project = new Project();
        project.setId(PROJECT_ID);
        project.setNativeId(NATIVE_PROJECT_ID);
        project.setServerId(PROVIDER_ID);
        project.setPathWithNamespace("gitlab-org/gitlab");
        lenient().when(mergeRequests.saveAndFlush(any(MergeRequest.class))).thenAnswer(call -> call.getArgument(0));
        lenient().when(approvals.findByMergeRequest_Id(100L)).thenReturn(approvalRows);
        lenient().when(approvals.save(any(Approval.class))).thenAnswer(call -> {
            Approval approval = call.getArgument(0);
            if (approval.getId() == null) {
                approval.setId(501L);
                approvalRows.add(approval);
            }
            return approval;
        });
    }

    @Nested
    class Webhooks {

        @ParameterizedTest
        @CsvSource(
                nullValues = "NULL",
                value = {
                    "open, opened, OPENED",
                    "close, closed, CLOSED",
                    "merge, merged, MERGED",
                    "open, locked, LOCKED",
                    "open, some_unknown_state, OPENED",
                    "open, NULL, OPENED"
                })
        void shouldStoreTheStateGitLabReportsWhenAHookArrives(
                String action, @Nullable String state, MergeRequest.State stored) {
            emptyNumber();

            var result = process(hook(action, state));

            assertThat(result.getState()).isEqualTo(stored);
            assertThat(result.getTitle()).isEqualTo("Add awesome feature");
        }

        /** A webhook sent by someone else stores the author that GitLab names, never the user who acted (#6206). */
        @Test
        void shouldStoreTheAuthorThatGitLabNamesWhenSomeoneElseActs() {
            emptyNumber();
            ProviderUser author = user(4_242L, NATIVE_USER_ID + 1);
            when(users.findOrCreateReportedUser(NATIVE_USER_ID + 1, PROVIDER_ID))
                    .thenReturn(author);

            var result =
                    process(new Hook("close", "closed").by(NATIVE_USER_ID + 1).event());

            assertThat(result.getAuthor()).isSameAs(author);
            verify(users, never()).findOrCreateUser(any(GitLabWebhookUser.class), anyLong());
        }

        /** Ready as well would review the same head twice. */
        @Test
        void shouldReportOnlyACreationWhenAMergeRequestIsOpenedReady() {
            emptyNumber();

            process(hook("open", "opened"));

            assertThat(published()).singleElement().isInstanceOf(ScmDomainEvent.PullRequestCreated.class);
        }

        @Test
        void shouldFillANamedRowAndReportNothingWhenAHookArrives() {
            MergeRequest named = stored();
            named.setTitle(null);
            named.setState(null);

            process(hook("update", "opened"));

            assertThat(named.getTitle()).isEqualTo("Add awesome feature");
            assertThat(named.getState()).isEqualTo(MergeRequest.State.OPENED);
            verifyNoInteractions(events);
        }

        @Test
        void shouldReportAPushWhenTheHeadMovesWithoutAnOldRevision() {
            MergeRequest stored = stored();
            stored.setHeadSha(HEAD);
            stored.setBaseSha("e".repeat(40));
            stored.setApproved(true);
            stored.setDetailedMergeStatus("mergeable");

            process(new Hook("update", "opened").head(OTHER_HEAD).event());

            assertThat(stored.getHeadSha()).isEqualTo(OTHER_HEAD);
            assertThat(stored.getBaseSha()).isNull();
            assertThat(stored.getApproved()).isNull();
            assertThat(stored.getDetailedMergeStatus()).isNull();
            assertThat(published()).hasAtLeastOneElementOfType(ScmDomainEvent.PullRequestSynchronized.class);
        }

        @Test
        void shouldReportAnUpdateAndNoPushWhenTheHeadStays() {
            stored().setHeadSha(HEAD);

            process(new Hook("update", "opened").head(HEAD).event());

            assertThat(published()).singleElement().isInstanceOf(ScmDomainEvent.PullRequestUpdated.class);
        }

        @Test
        void shouldReportAPushThatASyncStoredFirstUnderTheIdentityOfThatSync() {
            MergeRequest stored = stored();
            stored.setHeadSha(OTHER_HEAD);
            stored.setUpdatedAt(Instant.parse(VERSION));
            var push = new Hook("update", "opened").head(OTHER_HEAD).after(HEAD).event();

            process(push);
            process(push);

            assertThat(published())
                    .hasSize(2)
                    .extracting(event -> ScmEventIdentity.of((ScmDomainEvent.PullRequestSynchronized) event))
                    .containsOnly(ScmEventIdentity.push(stored.getId(), HEAD, OTHER_HEAD));
        }

        @Test
        void shouldReportACloseWhenAMergeRequestIsClosed() {
            MergeRequest stored = stored();

            processor.processClosed(hook("close", "closed"), webhook());

            assertThat(stored.getState()).isEqualTo(MergeRequest.State.CLOSED);
            assertThat(published())
                    .anyMatch(event -> event instanceof ScmDomainEvent.PullRequestClosed closed && !closed.wasMerged());
        }

        @Test
        void shouldReportAReopeningWhenAClosedMergeRequestOpens() {
            MergeRequest stored = stored();
            stored.setState(MergeRequest.State.CLOSED);

            processor.processReopened(hook("reopen", "opened"), webhook());

            assertThat(stored.getState()).isEqualTo(MergeRequest.State.OPENED);
            assertThat(published()).hasAtLeastOneElementOfType(ScmDomainEvent.PullRequestReopened.class);
        }

        @Test
        void shouldStoreAMergeWithItsMergerAndLeaveTheOfferForLater() {
            MergeRequest stored = stored();
            ProviderUser merger = user(200L, NATIVE_USER_ID);
            when(users.findOrCreateUser(any(GitLabWebhookUser.class), eq(PROVIDER_ID)))
                    .thenReturn(merger);

            processor.processMerged(
                    new Hook("merge", "merged").mergedBy(NATIVE_USER_ID).event(), webhook());

            assertThat(stored.isMerged()).isTrue();
            assertThat(stored.getMergeUser()).isSameAs(merger);
            assertThat(published())
                    .anyMatch(event -> event instanceof ScmDomainEvent.PullRequestClosed closed && closed.wasMerged())
                    .noneMatch(event -> event instanceof ScmDomainEvent.PullRequestMerged);
        }

        @Test
        void shouldChangeNothingWhenAHookIsOlderThanTheStoredVersion() {
            MergeRequest stored = stored();
            stored.setTitle("A later title");
            stored.setUpdatedAt(Instant.parse("2024-02-01T00:00:00Z"));

            assertThat(process(hook("update", "opened"))).isSameAs(stored);

            assertThat(stored.getTitle()).isEqualTo("A later title");
            verify(mergeRequests, never()).saveAndFlush(any());
            verifyNoInteractions(events);
        }

        @Test
        void shouldSkipAHookWithoutAnIdentity() {
            assertThat(processor.process(
                            new Hook("open", "opened").of(null, null).event(), webhook()))
                    .isNull();
            verifyNoInteractions(mergeRequests, events);
        }

        @Test
        void shouldSkipAConfidentialHook() {
            assertThat(processor.process(
                            new Hook("open", "opened").confidential().event(), webhook()))
                    .isNull();
            verifyNoInteractions(mergeRequests, events);
        }
    }

    /**
     * GitLab sends an approval webhook from the reloaded merge request. The approver can have withdrawn since, so only
     * the list of approvers that the next read takes records an approval.
     */
    @Nested
    class ApprovalWebhooks {
        private MergeRequest stored;

        @BeforeEach
        void setUpReadiness() {
            stored = stored();
            stored.setHeadSha(HEAD);
            stored.setApproved(false);
            stored.setDetailedMergeStatus("not_approved");
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldForgetTheReadinessAndChangeNoApprovalWhenAnApprovalHookArrives(boolean approved) {
            Instant approvedAt = Instant.parse("2026-10-05T12:56:28.794Z");
            Approval standing = approval(stored, NATIVE_APPROVER_ID, approvedAt);
            Approval withdrawn = approval(stored, NATIVE_USER_ID, null);
            withdrawn.setWithdrawnAt(approvedAt);
            stored.setReviewersObservedAt(approvedAt);
            stored.setReviewsReadWhole(true);
            var hook = new Hook(approved ? "approved" : "unapproved", "opened")
                    .at(LATER)
                    .head(HEAD)
                    .event();

            var result = approved
                    ? processor.processApproved(hook, webhook())
                    : processor.processUnapproved(hook, webhook());

            assertThat(result).isSameAs(stored);
            assertThat(stored.getApproved()).isNull();
            assertThat(stored.getDetailedMergeStatus()).isNull();
            assertThat(stored.isReviewsReadWhole()).isFalse();
            assertThat(standing.getApprovedAt()).isEqualTo(approvedAt);
            assertThat(standing.getWithdrawnAt()).isNull();
            assertThat(withdrawn.getWithdrawnAt()).isEqualTo(approvedAt);
            verify(approvals, never()).save(any());
            assertThat(published()).noneMatch(ScmDomainEvent.ReviewSubmitted.class::isInstance);
        }

        @Test
        void shouldForgetTheReadinessWhenTheHookNamesNobody() {
            processor.processApproved(
                    new Hook("approved", "opened").at(LATER).withoutActor().event(), webhook());

            assertThat(stored.getApproved()).isNull();
            verify(approvals, never()).save(any());
        }

        @Test
        void shouldChangeNothingWhenTheHookCameBeforeTheStoredRead() {
            Instant read = Instant.parse("2026-10-05T12:00:00Z");
            stored.setReviewersObservedAt(read);

            processor.processUnapproved(
                    new Hook("unapproved", "opened").at(LATER).head(HEAD).event(),
                    webhook().withObservedAt(read.minusSeconds(1)));

            assertThat(stored.getApproved()).isFalse();
            assertThat(stored.getDetailedMergeStatus()).isEqualTo("not_approved");
        }

        @Test
        void shouldChangeNothingWhenAnOlderHookNamesAnotherHead() {
            stored.setUpdatedAt(Instant.parse(LATER).plusSeconds(1));

            processor.processApproved(
                    new Hook("approved", "opened").at(LATER).head(OTHER_HEAD).event(), webhook());

            assertThat(stored.getApproved()).isFalse();
            assertThat(stored.getDetailedMergeStatus()).isEqualTo("not_approved");
        }
    }

    /** GitLab can create an item at the number of a deleted one, whose row Hephaestus still holds (#6210). */
    @Nested
    class NumberHeldByAnotherMergeRequest {

        private MergeRequest another(String updatedAt) {
            MergeRequest other = row();
            other.setNativeId(NATIVE_ID + 1);
            other.setTitle("The deleted merge request");
            other.setHeadSha("c".repeat(40));
            other.setUpdatedAt(Instant.parse(updatedAt));
            return other;
        }

        private void assertUntouched(MergeRequest other) {
            assertThat(other.getTitle()).isEqualTo("The deleted merge request");
            assertThat(other.getState()).isEqualTo(MergeRequest.State.OPENED);
            assertThat(other.getHeadSha()).isEqualTo("c".repeat(40));
            verify(mergeRequests, never()).saveAndFlush(any());
            verifyNoInteractions(events, users);
        }

        @ParameterizedTest
        @CsvSource({
            "open, opened",
            "update, opened",
            "close, closed",
            "reopen, opened",
            "merge, merged",
            "approved, opened",
            "unapproved, opened"
        })
        void shouldRefuseAHookWithAnEqualDate(String action, String state) {
            MergeRequest other = another(VERSION);
            when(mergeRequests.lock(PROJECT_ID, IID)).thenReturn(Optional.of(other));
            var event = hook(action, state);

            MergeRequest result = switch (action) {
                case "close" -> processor.processClosed(event, webhook());
                case "reopen" -> processor.processReopened(event, webhook());
                case "merge" -> processor.processMerged(event, webhook());
                case "approved" -> processor.processApproved(event, webhook());
                case "unapproved" -> processor.processUnapproved(event, webhook());
                default -> processor.process(event, webhook());
            };

            assertThat(result).isNull();
            assertUntouched(other);
        }

        @ParameterizedTest
        @ValueSource(strings = {"2024-01-15T09:00:00Z", "2024-01-15T10:00:00Z", "2024-01-15T11:00:00Z"})
        void shouldRefuseASyncReadOfAnyVersion(String storedVersion) {
            MergeRequest other = another(storedVersion);
            when(mergeRequests.lock(PROJECT_ID, IID)).thenReturn(Optional.of(other));

            assertThat(processor.processFromSync(page().data(), sync()))
                    .isInstanceOf(GitLabItemWrite.HeldByAnother.class);

            assertUntouched(other);
        }

        @Test
        void shouldRefuseBothWaysWhenAnotherMergeRequestTookTheEmptyNumberFirst() {
            MergeRequest other = another(VERSION);
            when(mergeRequests.lock(PROJECT_ID, IID))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(other))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(other));

            assertThat(processor.process(hook("open", "opened"), webhook())).isNull();
            assertThat(processor.processFromSync(page().data(), sync()))
                    .isInstanceOf(GitLabItemWrite.HeldByAnother.class);

            assertUntouched(other);
        }

        @Test
        void shouldGiveNoStoredVersionToAHookAboutAnotherMergeRequest() {
            lenient().when(mergeRequests.lock(PROJECT_ID, IID)).thenReturn(Optional.of(another(VERSION)));

            assertThat(processor.storedVersion(project, IID, NATIVE_ID)).isEmpty();
            assertThat(processor.storedVersion(project, IID, NATIVE_ID + 1)).isPresent();
        }
    }

    @Nested
    class Sync {

        /** No earlier row exists, so a backfill must not read as many new transitions. */
        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldReportOnlyACreationWhenTheSyncFirstSeesAMergeRequest(boolean draft) {
            emptyNumber();
            var read = page();
            read.draft = draft;

            MergeRequest result = read(read);

            assertThat(result.getState()).isEqualTo(MergeRequest.State.OPENED);
            assertThat(result.getDraft()).isEqualTo(draft);
            assertThat(published()).singleElement().isInstanceOf(ScmDomainEvent.PullRequestCreated.class);
        }

        @Test
        void shouldReportAnUpdateWhenTheMergeRequestIsKnown() {
            stored();

            read(page());

            assertThat(published())
                    .hasAtLeastOneElementOfType(ScmDomainEvent.PullRequestUpdated.class)
                    .noneMatch(event -> event instanceof ScmDomainEvent.PullRequestCreated);
        }

        @Test
        void shouldFillANamedRowAndReportNothing() {
            MergeRequest named = stored();
            named.setTitle(null);
            ProviderUser approver = user(300L, NATIVE_APPROVER_ID);
            // The read also looks up the author.
            lenient()
                    .when(users.findOrCreateUser(lookup(NATIVE_APPROVER_ID), PROVIDER_ID))
                    .thenReturn(approver);
            var read = page();
            read.approvers = List.of(lookup(NATIVE_APPROVER_ID));

            read(read);

            assertThat(named.getTitle()).isEqualTo("Add awesome feature");
            assertThat(approvalRows)
                    .singleElement()
                    .satisfies(row -> assertThat(row.getUser()).isSameAs(approver));
            verifyNoInteractions(events);
        }

        @Test
        void shouldStoreTheHeadPipelineAndTheClosingIssuesThatGitLabNames() {
            MergeRequest row = emptyNumber();
            GitLabIssue closed = issue(81L, 41);
            GitLabIssue moved = issue(82L, 43);
            when(issues.findByServerIdAndNativeIdIn(PROVIDER_ID, List.of(81L, 82L)))
                    .thenReturn(List.of(closed, moved));
            var read = page();
            read.pipeline = GitLabHeadPipeline.reported("FAILED", "d".repeat(40));
            read.closing = List.of(
                    new GitLabClosingIssueClient.IssueRef(81, NATIVE_PROJECT_ID, 41),
                    new GitLabClosingIssueClient.IssueRef(82, NATIVE_PROJECT_ID, 42));

            read(read);

            assertThat(row.getHeadPipelineStatus()).isEqualTo("failed");
            assertThat(row.getHeadPipelineSha()).isEqualTo("d".repeat(40));
            verify(index)
                    .closes(anyLong(), anyLong(), anyLong(), any(), eq("closesIssues"), eq(List.of(closed.getId())));
            // The one that is not stored counts, so the list does not look whole.
            assertThat(row.currentClosingIssuesListed()).isEqualTo(2);
            row.setDescription("Other words.");
            assertThat(row.currentClosingIssuesListed()).isNull();
        }

        @Test
        void shouldKeepTheClosingIssuesAndThePipelineWhenTheReadDidNotCaptureThem() {
            MergeRequest row = emptyNumber();

            read(page());

            verifyNoInteractions(index);
            assertThat(row.currentClosingIssuesListed()).isNull();
            assertThat(row.getHeadPipelineSha()).isNull();
            assertThat(row.getHeadPipelineObservedAt()).isNull();
        }

        @Test
        void shouldStoreThatTheHeadHasNoPipelineWhenGitLabSaysSo() {
            MergeRequest row = emptyNumber();
            var read = page();
            read.pipeline = GitLabHeadPipeline.NO_PIPELINE;

            read(read);

            assertThat(row.getHeadPipelineSha()).isEqualTo(HEAD);
            assertThat(row.getHeadPipelineStatus()).isNull();
        }

        @Test
        void shouldStoreGitLabsWordForTheMergeStatusInLowerCase() {
            MergeRequest row = emptyNumber();
            var read = page();
            read.mergeStatus = "CI_MUST_PASS";

            read(read);

            assertThat(row.getDetailedMergeStatus()).isEqualTo("ci_must_pass");
        }

        @Test
        void shouldLinkTheMilestoneOfTheAnswer() {
            MergeRequest row = emptyNumber();
            var named = new GitLabMilestoneDTO(7003L, 3, "Sprint", null, "active", null, null, null, false, null, null);
            var milestone = new GitLabMilestone();
            when(milestones.findOrCreate(named, project)).thenReturn(milestone);
            var read = page();
            read.milestone = named;

            read(read);

            assertThat(row.getMilestone()).isSameAs(milestone);
        }

        @ParameterizedTest
        @CsvSource({"invalid-id, 5", "gid://gitlab/MergeRequest/999555, not-a-number"})
        void shouldSkipTheMergeRequestWhenItsGlobalIdOrIidIsMalformed(String globalId, String iid) {
            var read = page();
            read.globalId = globalId;
            read.iid = iid;

            assertThat(processor.processFromSync(read.data(), sync())).isInstanceOf(GitLabItemWrite.Skipped.class);
            verifyNoInteractions(mergeRequests);
        }

        @Test
        void shouldMakeTheApprovalsThoseThatGitLabLists() {
            MergeRequest row = stored();
            Approval gone = approval(row, 99_999L, Instant.parse(VERSION));
            // The read also looks up the author.
            lenient()
                    .when(users.findOrCreateUser(lookup(NATIVE_APPROVER_ID), PROVIDER_ID))
                    .thenReturn(user(300L, NATIVE_APPROVER_ID));
            var read = page();
            read.approvers = List.of(lookup(NATIVE_APPROVER_ID));
            read.reviewers = List.of();

            read(read);

            assertThat(row.isReviewsReadWhole()).isTrue();
            assertThat(row.getReviewersObservedAt()).isNotNull();
            assertThat(gone.getWithdrawnAt()).isNotNull();
            assertThat(approvalRows)
                    .filteredOn(approval -> approval.getWithdrawnAt() == null)
                    .singleElement()
                    .satisfies(approval ->
                            assertThat(approval.getUser().getNativeId()).isEqualTo(NATIVE_APPROVER_ID));
            assertThat(published()).noneMatch(ScmDomainEvent.ReviewSubmitted.class::isInstance);
        }

        /** The list of an open merge request gives no date. */
        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void shouldKeepNoDateThatTheReadOfAnOpenMergeRequestCannotHaveGiven(boolean withdrawn) {
            Instant noted = Instant.parse("2026-10-05T12:56:28.794Z");
            Approval approval = approval(stored(), NATIVE_APPROVER_ID, noted);
            if (withdrawn) approval.setWithdrawnAt(noted);
            // The read also looks up the author.
            lenient()
                    .when(users.findOrCreateUser(lookup(NATIVE_APPROVER_ID), PROVIDER_ID))
                    .thenReturn(approval.getUser());
            var read = page();
            read.approvers = List.of(lookup(NATIVE_APPROVER_ID));

            read(read);

            assertThat(approval.getWithdrawnAt()).isNull();
            assertThat(approval.getApprovedAt()).isNull();
        }

        @Test
        void shouldRequireBothListsAtTheStoredTimeAndEveryReviewerState() {
            MergeRequest row = stored();
            Instant at = Instant.now().plusSeconds(60);
            var read = page();
            read.approvers = List.of();
            read.reviewers = List.of();
            read(read, at);
            assertThat(row.isReviewsReadWhole()).isTrue();

            read.reviewers = null;
            read(read, at.minusSeconds(1));
            assertThat(row.isReviewsReadWhole()).isTrue();
            read(read, at.plusSeconds(1));
            assertThat(row.isReviewsReadWhole()).isFalse();

            read.reviewers =
                    List.of(new GitLabMergeRequestProcessor.SyncReviewerData(lookup(NATIVE_APPROVER_ID), null));
            when(users.findOrCreateUser(any(GitLabUserLookup.class), eq(PROVIDER_ID)))
                    .thenAnswer(call -> lookup(NATIVE_APPROVER_ID).equals(call.getArgument(0))
                            ? user(300L, NATIVE_APPROVER_ID)
                            : user(200L, NATIVE_USER_ID));
            read(read, at.plusSeconds(2));
            verify(users).findOrCreateUser(lookup(NATIVE_APPROVER_ID), PROVIDER_ID);
            assertThat(row.isReviewsReadWhole()).isFalse();
        }

        @Test
        void shouldKeepWhatTheLatestPageSaidOfOneVersion() {
            MergeRequest row = stored();
            Instant later = Instant.now().plusSeconds(60);
            read(status("not_approved", "FAILED"), later);

            read(status("mergeable", "SUCCESS"), later.minusSeconds(3));
            assertThat(row.getDetailedMergeStatus()).isEqualTo("not_approved");
            assertThat(row.getHeadPipelineStatus()).isEqualTo("failed");

            read(status("mergeable", "SUCCESS"), later.plusSeconds(3));
            assertThat(row.getDetailedMergeStatus()).isEqualTo("mergeable");
            assertThat(row.getHeadPipelineStatus()).isEqualTo("success");
        }

        /** What belongs to a head has no place beside a head that the page did not read. */
        @Test
        void shouldStoreNoReadinessNoApprovalAndNoBaseWhenThePageLostItsHead() {
            MergeRequest row = stored();
            read(status("mergeable", "SUCCESS"), Instant.now());
            var lost = page();
            lost.head = null;
            lost.base = "b".repeat(40);
            lost.updatedAt = LATER;
            lost.mergeStatus = "not_approved";
            lost.pipeline = GitLabHeadPipeline.NO_PIPELINE;
            lost.approvers = List.of(lookup(NATIVE_APPROVER_ID));

            read(lost);

            assertThat(row.getUpdatedAt()).isEqualTo(Instant.parse(LATER));
            assertThat(row.getHeadSha()).isEqualTo(HEAD);
            assertThat(row.getBaseSha()).isNull();
            assertThat(row.getDetailedMergeStatus()).isEqualTo("mergeable");
            assertThat(row.getHeadPipelineStatus()).isEqualTo("success");
            assertThat(approvalRows).isEmpty();
        }

        @Test
        void shouldChangeNothingWhenThePageLostTheVersion() {
            MergeRequest row = stored();
            read(status("mergeable", "SUCCESS"), Instant.now());
            var lost = status("not_approved", "FAILED");
            lost.updatedAt = null;
            lost.head = OTHER_HEAD;
            lost.approvers = List.of(lookup(NATIVE_APPROVER_ID));

            read(lost);

            assertThat(row.getHeadSha()).isEqualTo(HEAD);
            assertThat(row.getDetailedMergeStatus()).isEqualTo("mergeable");
            assertThat(approvalRows).isEmpty();
        }

        @Test
        void shouldStoreTheBaseOnlyOfTheLatestReadAndOnlyBesideItsHead() {
            MergeRequest row = stored();
            Instant at = Instant.now().plusSeconds(60);

            read(paired(HEAD, "a"), at);
            assertThat(row.getBaseSha()).isEqualTo("a".repeat(40));

            read(paired(HEAD, "c"), at.minusSeconds(1));
            assertThat(row.getBaseSha()).as("an earlier read").isEqualTo("a".repeat(40));

            read(paired(HEAD, "c"), at.plusSeconds(1));
            assertThat(row.getBaseSha()).isEqualTo("c".repeat(40));

            read(paired(null, "d"), at.plusSeconds(2));
            assertThat(row.getBaseSha()).as("a base without its head").isEqualTo("c".repeat(40));

            read(paired(OTHER_HEAD, null), at.plusSeconds(3));
            assertThat(row.getHeadSha()).isEqualTo(OTHER_HEAD);
            assertThat(row.getBaseSha()).as("the base of the previous head").isNull();

            read(paired(HEAD, "e"), at.plusSeconds(2));
            assertThat(row.getHeadSha())
                    .as("an earlier read of the same version")
                    .isEqualTo(OTHER_HEAD);
            assertThat(row.getBaseSha()).isNull();
        }

        /** GraphQL dates to the second what a webhook dates to the millisecond. */
        @ParameterizedTest
        @CsvSource({
            "2024-01-15T10:00:00Z, main, true",
            "2024-01-15T09:59:59Z, main, false",
            "2024-01-15T10:00:00Z, another-target, false"
        })
        void shouldFillOnlyAMissingBaseFromAReadOfTheSameSecond(String updatedAt, String target, boolean filled) {
            MergeRequest row = stored();
            row.setHeadSha(HEAD);
            row.setTargetBranch("main");
            Instant version = Instant.parse(VERSION).plusMillis(450);
            row.setUpdatedAt(version);
            var older = paired(HEAD, "b");
            older.updatedAt = updatedAt;
            older.target = target;
            older.title = "An earlier title";

            read(older);

            assertThat(row.getBaseSha()).isEqualTo(filled ? "b".repeat(40) : null);
            assertThat(row.getTitle()).isEqualTo("Add awesome feature");
            assertThat(row.getUpdatedAt()).isEqualTo(version);
            assertThat(row.getReviewersObservedAt()).isNull();
        }

        private static MergeRequestPage status(String mergeStatus, String pipeline) {
            var read = page();
            read.mergeStatus = mergeStatus;
            read.pipeline = GitLabHeadPipeline.reported(pipeline, HEAD);
            return read;
        }

        private static MergeRequestPage paired(@Nullable String head, @Nullable String base) {
            var read = page();
            read.head = head;
            read.base = base == null ? null : base.repeat(40);
            return read;
        }

        private void read(MergeRequestPage read, Instant requestedAt) {
            processor.processFromSync(read.data(), sync().withObservedAt(requestedAt));
        }

        private MergeRequest read(MergeRequestPage read) {
            return Objects.requireNonNull(
                    processor.processFromSync(read.data(), sync()).item());
        }
    }

    /** The read that follows a webhook. */
    @Nested
    class Readiness {
        private final Instant readAt = Instant.parse("2026-10-05T12:00:00Z");
        private MergeRequest stored;
        private Approval approval;

        @BeforeEach
        void setUpApprovedMergeRequest() {
            stored = stored();
            stored.setHeadSha(HEAD);
            stored.setUpdatedAt(Instant.parse(VERSION));
            approval = approval(stored, NATIVE_APPROVER_ID, null);
            lenient()
                    .when(users.findOrCreateUser(lookup(NATIVE_APPROVER_ID), PROVIDER_ID))
                    .thenReturn(approval.getUser());
        }

        @Test
        void shouldStoreTheAnswerOfTheLatestReadInEachOrder() {
            var failed = GitLabHeadPipeline.reported("FAILED", HEAD);
            assertThat(read(readAt, false, "not_approved", failed, null)).isTrue();

            read(readAt.minusSeconds(1), true, "mergeable", GitLabHeadPipeline.NO_PIPELINE, null);
            assertThat(stored.getApproved()).isFalse();
            assertThat(stored.getDetailedMergeStatus()).isEqualTo("not_approved");
            assertThat(stored.getHeadPipelineStatus()).isEqualTo("failed");

            read(
                    readAt.plusSeconds(1),
                    true,
                    "mergeable",
                    GitLabHeadPipeline.NO_PIPELINE,
                    List.of(lookup(NATIVE_APPROVER_ID)));
            assertThat(stored.getApproved()).isTrue();
            assertThat(stored.getDetailedMergeStatus()).isEqualTo("mergeable");
            assertThat(stored.getHeadPipelineSha()).isEqualTo(HEAD);
            assertThat(stored.getHeadPipelineStatus()).isNull();
        }

        @Test
        void shouldWithdrawAnApprovalThatGitLabNoLongerListsAndRenewItLater() {
            read(readAt, false, "not_approved", GitLabHeadPipeline.NOT_CAPTURED, List.of());

            assertThat(stored.isReviewsReadWhole()).isTrue();
            assertThat(approval.getWithdrawnAt()).isEqualTo(readAt);
            assertThat(published()).isEmpty();

            read(
                    readAt.plusSeconds(1),
                    true,
                    "mergeable",
                    GitLabHeadPipeline.NOT_CAPTURED,
                    List.of(lookup(NATIVE_APPROVER_ID)));

            assertThat(approval.getWithdrawnAt()).isNull();
            assertThat(published()).isEmpty();
        }

        /** GitLab calls a project without approval rules approved while nobody approved. */
        @Test
        void shouldNotCallItApprovedWhenNobodyApproved() {
            read(readAt, true, "mergeable", GitLabHeadPipeline.NOT_CAPTURED, List.of());

            assertThat(stored.getApproved()).isFalse();
        }

        @ParameterizedTest
        @ValueSource(strings = {"checking", "approvals_syncing"})
        void shouldConfirmNothingWhileGitLabStillSettlesTheMergeRequest(String status) {
            read(readAt, true, status, GitLabHeadPipeline.NOT_CAPTURED, List.of());
            assertThat(stored.isReviewsReadWhole()).isFalse();

            assertThat(approval.getWithdrawnAt()).isNull();
            assertThat(stored.getApproved()).isNull();
        }

        @Test
        void shouldKeepTheApprovalsWhenTheApproversWereNotRead() {
            read(readAt, true, "mergeable", GitLabHeadPipeline.NOT_CAPTURED, null);

            assertThat(stored.getApproved()).isNull();
            assertThat(approval.getWithdrawnAt()).isNull();
            verifyNoInteractions(events);
        }

        @Test
        void shouldStoreNothingAboutAnotherHead() {
            assertThat(readiness.applyReadiness(
                            project,
                            IID,
                            facts(
                                    "opened",
                                    OTHER_HEAD,
                                    Instant.parse(VERSION),
                                    true,
                                    "mergeable",
                                    GitLabHeadPipeline.NO_PIPELINE,
                                    List.of(),
                                    null,
                                    null),
                            readAt,
                            sync()))
                    .isFalse();

            assertThat(stored.getApproved()).isNull();
            assertThat(stored.getHeadPipelineSha()).isNull();
            assertThat(approval.getWithdrawnAt()).isNull();
        }

        /** GraphQL dates to the second, so the read may describe the version before the webhook's. */
        @Test
        void shouldStoreNothingWhenTheReadCannotShowThatItIsNotOlderThanTheWebhook() {
            stored.setUpdatedAt(Instant.parse(VERSION).plusMillis(80));

            assertThat(read(readAt, true, "mergeable", GitLabHeadPipeline.NOT_CAPTURED, List.of()))
                    .isFalse();

            assertThat(stored.getApproved()).isNull();
            assertThat(approval.getWithdrawnAt()).isNull();
        }

        private boolean read(
                Instant requestedAt,
                boolean approved,
                String status,
                GitLabHeadPipeline pipeline,
                @Nullable List<GitLabUserLookup> approvers) {
            return readiness.applyReadiness(
                    project,
                    IID,
                    facts("opened", HEAD, Instant.parse(VERSION), approved, status, pipeline, approvers, null, null),
                    requestedAt,
                    sync());
        }
    }

    @Nested
    class ApprovalDatesOfAMergedMergeRequest {
        private final Instant version = Instant.parse("2026-10-01T14:43:40.080Z");
        private final Instant readAt = Instant.parse("2026-10-01T17:33:52Z");
        private final Instant approvedAt = Instant.parse("2026-10-01T14:11:19.087Z");
        private MergeRequest merged;
        private Approval approval;

        @BeforeEach
        void setUpMerge() {
            merged = stored();
            merged.setState(MergeRequest.State.MERGED);
            merged.setHeadSha(HEAD);
            merged.setUpdatedAt(version);
            merged.setDescription("Why this change is needed");
            approval = approval(merged, NATIVE_APPROVER_ID, null);
            lenient()
                    .when(users.findOrCreateUser(lookup(NATIVE_APPROVER_ID), PROVIDER_ID))
                    .thenReturn(approval.getUser());
        }

        @Test
        void shouldCorrectTheDateOfAStandingApprovalWithoutReportingAnother() {
            approval.setApprovedAt(version);
            assertThat(read(snapshot(approvedAt), readAt)).isTrue();
            assertThat(approval.getApprovedAt()).isEqualTo(approvedAt);

            assertThat(read(null, readAt.plusSeconds(1))).isTrue();
            assertThat(approval.getApprovedAt())
                    .as("a read without dates keeps the date")
                    .isEqualTo(approvedAt);

            assertThat(read(snapshot(null), readAt.plusSeconds(2))).isTrue();
            assertThat(approval.getApprovedAt())
                    .as("GitLab says that it has no date")
                    .isNull();
            verifyNoInteractions(events);
        }

        @Test
        void shouldNotCarryTheDateOfAWithdrawnApprovalIntoItsRenewal() {
            approval.setApprovedAt(approvedAt);
            approval.setWithdrawnAt(approvedAt);

            assertThat(read(null, readAt)).isTrue();

            assertThat(approval.getApprovedAt()).isNull();
            assertThat(approval.getWithdrawnAt()).isNull();
        }

        @Test
        void shouldNotReplaceADateFromAnOldAnswerOrAnotherHead() {
            approval.setApprovedAt(approvedAt);
            Instant older = version.minusSeconds(1);

            assertThat(apply(facts(snapshot(version), OTHER_HEAD, version, null), readAt))
                    .isFalse();
            assertThat(apply(facts(snapshot(version, older), HEAD, older, null), readAt))
                    .isFalse();
            read(null, readAt);
            read(snapshot(version), readAt.minusSeconds(1));

            assertThat(approval.getApprovedAt()).isEqualTo(approvedAt);
        }

        /** GraphQL dates to the second what a webhook dates to the millisecond. */
        @Test
        void shouldRecoverOnlyTheDateWhenTheReadIsOlderByLessThanASecond() {
            merged.setApproved(false);
            merged.setDetailedMergeStatus("not_approved");
            Instant seconds = version.truncatedTo(ChronoUnit.SECONDS);

            assertThat(apply(facts(snapshot(approvedAt), HEAD, seconds, null), readAt))
                    .isTrue();
            assertThat(approval.getApprovedAt()).isEqualTo(approvedAt);
            assertThat(merged.getApproved()).isFalse();
            assertThat(merged.getDetailedMergeStatus()).isEqualTo("not_approved");
            assertThat(merged.getReviewersObservedAt()).isEqualTo(readAt);

            assertThat(apply(facts(snapshot(version), HEAD, seconds, null), readAt.minusSeconds(1)))
                    .isFalse();
            assertThat(approval.getApprovedAt()).isEqualTo(approvedAt);

            assertThat(read(snapshot(approvedAt), readAt.plusSeconds(1))).isTrue();
            assertThat(merged.getApproved()).isTrue();
            assertThat(merged.getDetailedMergeStatus()).isEqualTo("mergeable");
            verifyNoInteractions(events);
        }

        @ParameterizedTest
        @ValueSource(strings = {"metadata", "version", "title", "body", "missingBody", "people", "withdrawn"})
        void shouldGiveNoDateWhenTheAnswerDoesNotDescribeTheStoredMergeRequest(String mismatch) {
            var rows = new GitLabApprovalClient.Snapshot(
                    "metadata".equals(mismatch) ? null : NATIVE_ID,
                    IID,
                    NATIVE_PROJECT_ID,
                    "merged",
                    "version".equals(mismatch) ? version.minusSeconds(1) : version,
                    "title".equals(mismatch) ? "Another title" : merged.getTitle(),
                    "missingBody".equals(mismatch)
                            ? null
                            : "body".equals(mismatch) ? "Another reason" : merged.getDescription(),
                    List.of(new GitLabApprovalClient.Approval(
                            new GitLabApprovalClient.Approver(
                                    "people".equals(mismatch) ? NATIVE_APPROVER_ID + 1 : NATIVE_APPROVER_ID),
                            approvedAt)));
            if ("withdrawn".equals(mismatch)) approval.setWithdrawnAt(version);

            assertThat(apply(facts(rows, HEAD, version.truncatedTo(ChronoUnit.SECONDS), null), readAt))
                    .isFalse();

            assertThat(approval.getApprovedAt()).isNull();
            assertThat(merged.getReviewersObservedAt()).isNull();
        }

        @Test
        void shouldStoreTheBaseThatGitLabPairedWithTheStoredHeadAndKeepItFromAnEarlierRead() {
            merged.setBaseSha("e".repeat(40));

            assertThat(apply(facts(null, HEAD, version, pair(HEAD, "c")), readAt))
                    .isTrue();
            assertThat(merged.getBaseSha()).isEqualTo("c".repeat(40));

            apply(facts(null, HEAD, version, pair(HEAD, "d")), readAt.minusSeconds(1));
            assertThat(merged.getBaseSha()).isEqualTo("c".repeat(40));
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldKeepTheStoredBaseWithoutAPairForTheStoredHead(boolean absent) {
            merged.setBaseSha("e".repeat(40));

            assertThat(apply(facts(null, HEAD, version, absent ? null : pair(OTHER_HEAD, "c")), readAt))
                    .isTrue();

            assertThat(merged.getBaseSha()).isEqualTo("e".repeat(40));
        }

        @ParameterizedTest
        @ValueSource(strings = {"project", "head", "version"})
        void shouldNotStoreAPairWhenTheReadDoesNotDescribeTheStoredMergeRequest(String mismatch) {
            merged.setBaseSha("e".repeat(40));
            String head = "head".equals(mismatch) ? OTHER_HEAD : HEAD;
            if ("project".equals(mismatch)) project.setNativeId(NATIVE_PROJECT_ID + 1);

            assertThat(apply(
                            facts(
                                    null,
                                    head,
                                    "version".equals(mismatch) ? version.minusSeconds(1) : version,
                                    pair(head, "c")),
                            readAt))
                    .isFalse();

            assertThat(merged.getBaseSha()).isEqualTo("e".repeat(40));
        }

        private static GitLabMergeRequestReadinessReader.DiffRefs pair(String head, String base) {
            return new GitLabMergeRequestReadinessReader.DiffRefs(head, base.repeat(40));
        }

        private boolean read(GitLabApprovalClient.@Nullable Snapshot rows, Instant requestedAt) {
            return apply(facts(rows, HEAD, version, null), requestedAt);
        }

        private boolean apply(GitLabMergeRequestReadinessReader.Facts facts, Instant requestedAt) {
            return readiness.applyReadiness(project, IID, facts, requestedAt, sync());
        }

        private GitLabMergeRequestReadinessReader.Facts facts(
                GitLabApprovalClient.@Nullable Snapshot rows,
                String head,
                Instant updatedAt,
                GitLabMergeRequestReadinessReader.@Nullable DiffRefs pair) {
            return GitLabMergeRequestProcessorTest.facts(
                    "merged",
                    head,
                    updatedAt,
                    true,
                    "mergeable",
                    GitLabHeadPipeline.NOT_CAPTURED,
                    List.of(lookup(NATIVE_APPROVER_ID)),
                    rows,
                    pair);
        }

        private GitLabApprovalClient.Snapshot snapshot(@Nullable Instant date) {
            return snapshot(date, version);
        }

        private GitLabApprovalClient.Snapshot snapshot(@Nullable Instant date, Instant updatedAt) {
            return new GitLabApprovalClient.Snapshot(
                    NATIVE_ID,
                    IID,
                    NATIVE_PROJECT_ID,
                    "merged",
                    updatedAt,
                    merged.getTitle(),
                    merged.getDescription(),
                    List.of(new GitLabApprovalClient.Approval(
                            new GitLabApprovalClient.Approver(NATIVE_APPROVER_ID), date)));
        }
    }

    private MergeRequest process(GitLabMergeRequestEventDTO event) {
        return Objects.requireNonNull(processor.process(event, webhook()));
    }

    private ProcessingContext webhook() {
        return ProcessingContext.forWebhook(1L, project, "open");
    }

    private ProcessingContext sync() {
        return ProcessingContext.forSync(1L, project);
    }

    private List<Object> published() {
        return mockingDetails(events).getInvocations().stream()
                .<Object>map(call -> call.getArgument(0))
                .toList();
    }

    private MergeRequest row() {
        var row = new MergeRequest();
        row.setId(100L);
        row.setServerId(PROVIDER_ID);
        row.setNativeId(NATIVE_ID);
        row.setProject(project);
        row.setIid(IID);
        row.setTitle("Add awesome feature");
        row.setState(MergeRequest.State.OPENED);
        row.setWebUrl(URL);
        return row;
    }

    /** The number holds this merge request. */
    private MergeRequest stored() {
        MergeRequest row = row();
        when(mergeRequests.lock(PROJECT_ID, IID)).thenReturn(Optional.of(row));
        return row;
    }

    /** Nothing has the number, so the write inserts the row that is returned here. */
    private MergeRequest emptyNumber() {
        MergeRequest row = row();
        row.setTitle(null);
        row.setState(null);
        when(mergeRequests.insertIfAbsent(PROVIDER_ID, NATIVE_ID, PROJECT_ID, IID))
                .thenReturn(1);
        when(mergeRequests.lock(PROJECT_ID, IID)).thenReturn(Optional.empty()).thenReturn(Optional.of(row));
        return row;
    }

    private GitLabIssue issue(long nativeId, int iid) {
        var issue = new GitLabIssue();
        issue.setId(nativeId + 9_000);
        issue.setServerId(PROVIDER_ID);
        issue.setNativeId(nativeId);
        issue.setIid(iid);
        issue.setProject(project);
        return issue;
    }

    private Approval approval(MergeRequest mergeRequest, long nativeUserId, @Nullable Instant approvedAt) {
        var approval = new Approval();
        approval.setId(nativeUserId + 1);
        approval.setMergeRequest(mergeRequest);
        approval.setUser(user(nativeUserId + 2, nativeUserId));
        approval.setApprovedAt(approvedAt);
        approvalRows.add(approval);
        return approval;
    }

    private static ProviderUser user(long id, long nativeId) {
        var user = new ProviderUser();
        user.setId(id);
        user.setServerId(PROVIDER_ID);
        user.setNativeId(nativeId);
        user.setLogin("user" + nativeId);
        user.setType(ProviderUser.Type.USER);
        return user;
    }

    private static GitLabUserLookup lookup(long nativeId) {
        return new GitLabUserLookup("gid://gitlab/User/" + nativeId, "user" + nativeId, null, null, null, null, false);
    }

    /** What GitLab says about the merge request in the read that follows a webhook. */
    private static GitLabMergeRequestReadinessReader.Facts facts(
            String state,
            String head,
            Instant updatedAt,
            boolean approved,
            String mergeStatus,
            GitLabHeadPipeline pipeline,
            @Nullable List<GitLabUserLookup> approvers,
            GitLabApprovalClient.@Nullable Snapshot rows,
            GitLabMergeRequestReadinessReader.@Nullable DiffRefs pair) {
        return new GitLabMergeRequestReadinessReader.Facts(
                NATIVE_PROJECT_ID,
                NATIVE_ID,
                state,
                updatedAt,
                head,
                approved,
                mergeStatus,
                approved,
                pipeline,
                List.of(),
                approvers,
                GitLabMergeRequestReadinessReader.Merge.UNKNOWN,
                rows,
                pair);
    }

    private static GitLabMergeRequestEventDTO hook(String action, @Nullable String state) {
        return new Hook(action, state).event();
    }

    /** A webhook of the merge request, as GitLab sends it. */
    private static final class Hook {
        private final String action;
        private final @Nullable String state;
        private @Nullable Long id = NATIVE_ID;
        private @Nullable Integer iid = IID;
        private long author = NATIVE_USER_ID;
        private @Nullable Long merger;
        private @Nullable String head;
        private @Nullable String oldrev;
        private String updatedAt = VERSION;
        private String eventType = "merge_request";
        private @Nullable GitLabWebhookUser actor =
                new GitLabWebhookUser(NATIVE_USER_ID, "testuser", "Test User", null, null);

        private Hook(String action, @Nullable String state) {
            this.action = action;
            this.state = state;
        }

        private Hook of(@Nullable Long id, @Nullable Integer iid) {
            this.id = id;
            this.iid = iid;
            return this;
        }

        private Hook by(long author) {
            this.author = author;
            return this;
        }

        private Hook mergedBy(long merger) {
            this.merger = merger;
            return this;
        }

        private Hook head(String head) {
            this.head = head;
            return this;
        }

        private Hook after(String oldrev) {
            this.oldrev = oldrev;
            return this;
        }

        private Hook at(String updatedAt) {
            this.updatedAt = updatedAt;
            return this;
        }

        private Hook confidential() {
            eventType = "confidential_merge_request";
            return this;
        }

        private Hook withoutActor() {
            actor = null;
            return this;
        }

        private GitLabMergeRequestEventDTO event() {
            var attributes = new GitLabMergeRequestEventDTO.ObjectAttributes(
                    id,
                    iid,
                    "Add awesome feature",
                    "This MR adds an awesome feature",
                    state,
                    action,
                    "feature/awesome-feature",
                    "main",
                    false,
                    author,
                    merger,
                    null,
                    VERSION,
                    updatedAt,
                    null,
                    merger == null ? null : updatedAt,
                    URL,
                    head == null ? null : new GitLabMergeRequestEventDTO.LastCommit(head, "Fix", "Fix"),
                    null,
                    oldrev,
                    null,
                    null);
            return new GitLabMergeRequestEventDTO(
                    "merge_request",
                    eventType,
                    actor,
                    new GitLabWebhookProject(
                            NATIVE_PROJECT_ID, "gitlab", "https://gitlab.com/gitlab-org/gitlab", "gitlab-org/gitlab"),
                    attributes,
                    List.of(new GitLabWebhookLabel(101L, "feature", "#0075ca")),
                    null,
                    null,
                    null);
        }
    }

    private static MergeRequestPage page() {
        return new MergeRequestPage(NATIVE_ID, IID, NATIVE_USER_ID);
    }
}
