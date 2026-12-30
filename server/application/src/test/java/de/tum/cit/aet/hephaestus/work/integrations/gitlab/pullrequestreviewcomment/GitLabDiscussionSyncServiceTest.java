package de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreviewcomment;

import static de.tum.cit.aet.hephaestus.work.scm.GraphQlResponseStubValidator.Vendor.GITLAB;
import static de.tum.cit.aet.hephaestus.work.scm.GraphQlResponseStubValidator.assertVendorCouldReturn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.GitLabIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreview.GitLabReviewReconciler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreview.RefusedReviewRetry;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreviewthread.GitLabPullRequestReviewThreadProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.UnstoredNotes;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import reactor.core.publisher.Mono;

/**
 * The review decisions GitLab writes as system notes, read by the discussion sync, with the notes' bodies as GitLab
 * writes them; and the GraphQL page loop, driven through scripted discussion pages, where a write conflicts.
 */
class GitLabDiscussionSyncServiceTest extends BaseUnitTest {

    private final GitLabProjectAdmission projectAdmission = mock(GitLabProjectAdmission.class);

    private static final long PROVIDER_ID = 2L;
    private static final Long SCOPE_ID = 100L;
    private static final String FULL_PATH = "hephaestustest/demo-repository";
    private static final String DOCUMENT = "GetMergeRequestDiscussions";

    private final Deque<ClientGraphQlResponse> scriptedResponses = new ArrayDeque<>();

    @Mock
    private PullRequestRepository pullRequests;

    @Mock
    private HttpGraphQlClient client;

    @Mock
    private GraphQlClient.RequestSpec requestSpec;

    @Mock
    private GitLabGraphQlClientProvider graphQlClientProvider;

    @Mock
    private GitLabGraphQlResponseHandler responseHandler;

    @Mock
    private GitLabPullRequestReviewThreadProcessor threadProcessor;

    @Mock
    private GitLabPullRequestReviewCommentProcessor reviewCommentProcessor;

    @Mock
    private GitLabIssueCommentProcessor issueCommentProcessor;

    @Mock
    private GitLabReviewReconciler reviewReconciler;

    @Mock
    private GitLabSyncProperties gitLabProperties;

    private GitLabDiscussionSyncService service;
    private PullRequest pr;
    private User reviewer;

    @BeforeEach
    void setUp() {
        lenient()
                .when(pullRequests.recordMergeRequestDiscussion(anyLong(), anyLong(), anyBoolean(), any(), any()))
                .thenReturn(1);
        service = new GitLabDiscussionSyncService(
                graphQlClientProvider,
                responseHandler,
                threadProcessor,
                reviewCommentProcessor,
                issueCommentProcessor,
                reviewReconciler,
                gitLabProperties,
                projectAdmission,
                pullRequests);
        pr = new PullRequest();
        pr.setId(343218L);
        pr.setNativeId(343218L);
        pr.setProviderId(PROVIDER_ID);
        reviewer = new User();
        reviewer.setNativeId(90002L);
        reviewer.setLogin("erika.maria.sample");
        lenient()
                .when(issueCommentProcessor.findOrCreateUser(any(), eq(PROVIDER_ID)))
                .thenReturn(reviewer);
        lenient()
                .when(issueCommentProcessor.findOrCreateAuthor(any(), eq(PROVIDER_ID)))
                .thenReturn(reviewer);
    }

    private static Map<String, Object> systemNote(String id, String body, String createdAt) {
        return Map.of(
                "id",
                "gid://gitlab/Note/" + id,
                "body",
                body,
                "system",
                true,
                "createdAt",
                createdAt,
                "author",
                Map.of(
                        "id", "gid://gitlab/User/90002",
                        "username", "erika.maria.sample",
                        "name", "Erika Sample"));
    }

    @Test
    void shouldHandARequestedChangesNoteToTheReconcilerAsAReplayedNote() {
        service.recordReviewDecisionFromSystemNote(
                systemNote("4538627", "requested changes", "2026-04-15T10:23:58.766+02:00"), pr, PROVIDER_ID);

        verify(reviewReconciler)
                .recordSystemNote(
                        eq(pr),
                        eq(reviewer),
                        eq(new GitLabReviewReconciler.SystemNote(
                                "requested changes",
                                Instant.parse("2026-04-15T08:23:58.766Z"),
                                "gid://gitlab/Note/4538627",
                                false)),
                        eq(PROVIDER_ID));
    }

    @Test
    void shouldLogOnlyTheLengthOfATimestampWhenItDoesNotParse() {
        String value = "2026-01-01 https://bot:synthetic-secret@git.example.test/";

        try (var logs = new LogCapture(GitLabDiscussionSyncService.class)) {
            assertThat(GitLabDiscussionSyncService.parseTimestamp(value)).isNull();

            assertThat(logs.messagesAtLeast(Level.WARN))
                    .containsExactly("Could not parse discussion timestamp: length=" + value.length());
        }
    }

    @Test
    void shouldIgnoreASystemNoteThatIsNotAReviewDecision() {
        service.recordReviewDecisionFromSystemNote(
                systemNote("5", "requested review from @jennifer.wagner", "2026-04-15T10:00:00+02:00"),
                pr,
                PROVIDER_ID);

        verifyNoInteractions(reviewReconciler);
    }

    @Test
    void shouldDiscardTheDiscussionsOfAReplacementAtTheSameNumber() {
        GitLabDiscussionSyncService pages = pageDrivenService();
        pr.setNativeId(343217L);
        scriptedResponses.add(discussionPage(List.of(generalDiscussion("a1", "601")), false));

        assertThat(pages.syncDiscussionsForMergeRequest(SCOPE_ID, repository(), 3, pr))
                .isZero();

        verify(issueCommentProcessor, never()).processFromSync(any(), any(), any(), any(), any(), any());
        verify(threadProcessor, never()).applyDiscussionRead(any(), anyInt(), anyLong(), any(), any(), any());
    }

    @Test
    void shouldHandTheTypedConflictToTheMergeRequestSyncWithoutReadingTheNextPageWhenAGeneralNoteWriteConflicts() {
        GitLabDiscussionSyncService pages = pageDrivenService();
        scriptedResponses.add(discussionPage(List.of(generalDiscussion("a1", "601")), true));
        scriptedResponses.add(discussionPage(List.of(generalDiscussion("a2", "602")), false));
        var conflict = new ObjectOptimisticLockingFailureException("private-repository-canary", "private-row-canary");
        when(issueCommentProcessor.processFromSync(any(), any(), any(), any(), any(), any()))
                .thenThrow(conflict);

        assertThatThrownBy(() -> pages.syncDiscussionsForMergeRequest(SCOPE_ID, repository(), 3, pr))
                .isSameAs(conflict);
        assertConflictStoppedTheRead();
    }

    @Test
    void shouldHandTheTypedConflictToTheMergeRequestSyncWithoutReadingTheNextPageWhenADiffThreadWriteConflicts() {
        GitLabDiscussionSyncService pages = pageDrivenService();
        scriptedResponses.add(discussionPage(List.of(diffDiscussion("d1", "701")), true));
        scriptedResponses.add(discussionPage(List.of(diffDiscussion("d2", "702")), false));
        var conflict = new ObjectOptimisticLockingFailureException("private-repository-canary", "private-row-canary");
        when(threadProcessor.findOrCreateThread(any(), any(), any(), any())).thenThrow(conflict);

        assertThatThrownBy(() -> pages.syncDiscussionsForMergeRequest(SCOPE_ID, repository(), 3, pr))
                .isSameAs(conflict);
        assertConflictStoppedTheRead();
    }

    /** An erased resolver resolves the thread as nobody (#6188); another resolver stays. */
    @Test
    void shouldResolveAThreadAsNobodyWhenItsResolverIsErased() {
        var erased = new GitLabUserLookup("gid://gitlab/User/90001", "ab12cde", null, null, null, null, false);
        var other =
                new GitLabUserLookup("gid://gitlab/User/90002", "erika.maria.sample", null, null, null, null, false);
        when(issueCommentProcessor.isErased(any(), eq(PROVIDER_ID)))
                .thenAnswer(call -> erased.equals(call.getArgument(0)));
        Instant requestedAt = Instant.parse("2026-01-31T18:10:00Z");
        Repository repository = new Repository();
        repository.setId(7L);
        repository.setProviderId(PROVIDER_ID);

        service.applyThreadResolutions(
                repository,
                3,
                new GitLabDiscussionSyncService.DiscussionRead(
                        343218L,
                        requestedAt,
                        List.of(
                                new GitLabDiscussionSyncService.ThreadResolution(resolved("a1"), erased, List.of()),
                                new GitLabDiscussionSyncService.ThreadResolution(resolved("a2"), other, List.of()))),
                SCOPE_ID);

        ArgumentCaptor<Supplier<List<GitLabPullRequestReviewThreadProcessor.ThreadData>>> threads =
                ArgumentCaptor.captor();
        verify(threadProcessor)
                .applyDiscussionRead(
                        eq(repository), eq(3), eq(343218L), eq(requestedAt), threads.capture(), eq(SCOPE_ID));
        assertThat(threads.getValue().get())
                .extracting(GitLabPullRequestReviewThreadProcessor.ThreadData::resolvedBy)
                .containsExactly(null, reviewer);
        verify(issueCommentProcessor, never()).findOrCreateUser(eq(erased), any());
    }

    private static GitLabPullRequestReviewThreadProcessor.ThreadData resolved(String discussion) {
        return new GitLabPullRequestReviewThreadProcessor.ThreadData(
                "gid://gitlab/Discussion/" + discussion,
                true,
                null,
                "README.md",
                1,
                null,
                null,
                null,
                null,
                false,
                null,
                null);
    }

    @Test
    void shouldHandTheTypedConflictToTheMergeRequestSyncWhenRecordingTheThreadResolutionsConflicts() {
        GitLabDiscussionSyncService pages = pageDrivenService();
        scriptedResponses.add(discussionPage(List.of(), false));
        var conflict = new ObjectOptimisticLockingFailureException("private-repository-canary", "private-row-canary");
        doThrow(conflict).when(threadProcessor).applyDiscussionRead(any(), anyInt(), anyLong(), any(), any(), any());

        assertThatThrownBy(() -> pages.syncDiscussionsForMergeRequest(SCOPE_ID, repository(), 3, pr))
                .isSameAs(conflict);
        assertThat(scriptedResponses).isEmpty();
    }

    @Test
    void shouldSkipTheNoteAndReadEveryPageWhenAGeneralNoteFailsForAnotherReason() {
        GitLabDiscussionSyncService pages = pageDrivenService();
        scriptedResponses.add(discussionPage(List.of(generalDiscussion("a1", "601")), true));
        scriptedResponses.add(discussionPage(List.of(generalDiscussion("a2", "602")), false));
        when(issueCommentProcessor.processFromSync(any(), any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("ordinary failure"));

        assertThat(pages.syncDiscussionsForMergeRequest(SCOPE_ID, repository(), 3, pr))
                .isZero();
        assertThat(scriptedResponses).isEmpty();
        verify(threadProcessor).applyDiscussionRead(any(), anyInt(), anyLong(), any(), any(), any());
    }

    @Test
    void shouldStoreBothKindsOfNoteWithoutRecoveryWhenVisibilityIsUnknown() {
        var pages = pageDrivenService();
        var general = note("601", null);
        var diff = note("602", diffPosition());
        for (var note : List.of(general, diff)) {
            note.remove("internal");
            note.put("body", "/hephaestus review");
        }
        scriptedResponses.add(discussionPage(List.of(discussion("a1", general), discussion("a2", diff)), false));
        when(threadProcessor.findOrCreateThread(any(), any(), any(), any())).thenReturn(new PullRequestReviewThread());
        pages.syncDiscussionsForMergeRequest(SCOPE_ID, repository(), 3, pr);
        var unknown = new CommentRead("b".repeat(40), false, 1L);
        verify(issueCommentProcessor).processFromSync(any(), any(), any(), any(), any(), eq(unknown));
        verify(reviewCommentProcessor).findOrCreateComment(any(), any(), eq(unknown));
    }

    @Test
    void shouldRecoverOnlyTheCommandReadAtTheStoredHead() {
        var pages = pageDrivenService();
        var first = note("601", null);
        var second = note("602", null);
        first.put("body", "/hephaestus review");
        second.put("body", "/hephaestus review");
        pr.setHeadRefOid("b".repeat(40));
        scriptedResponses.add(discussionPage(List.of(discussion("a1", first)), true));
        scriptedResponses.add(discussionPage(List.of(discussion("a2", second)), false, "c".repeat(40)));
        pages.syncDiscussionsForMergeRequest(SCOPE_ID, repository(), 3, pr);
        var reads = ArgumentCaptor.forClass(CommentRead.class);
        verify(issueCommentProcessor, times(2)).processFromSync(any(), any(), any(), any(), any(), reads.capture());
        var at = Instant.now();
        assertThat(reads.getAllValues())
                .extracting(read -> read.canRecover(601L, "/hephaestus review", at, at, pr.getHeadRefOid()))
                .containsExactly(true, false);
    }

    @Test
    void shouldRecordTheDiscussionAsReadWholeWhenEveryPageAndNoteArrived() {
        GitLabDiscussionSyncService pages = pageDrivenService();
        when(issueCommentProcessor.processFromSync(any(), any(), any(), any(), any(), any()))
                .thenReturn(new IssueComment());
        scriptedResponses.add(discussionPage(List.of(generalDiscussion("a1", "601")), false));

        pages.syncDiscussionsForMergeRequest(SCOPE_ID, repository(), 3, pr);

        verify(pullRequests).recordMergeRequestDiscussion(SCOPE_ID, pr.getId(), true, UnstoredNotes.NONE, null);
    }

    @Test
    void shouldFinishTheReadAndRecordTheRefusedDiffComment() {
        var pages = pageDrivenService();
        scriptedResponses.add(discussionPage(List.of(diffDiscussion("a1", "601")), false));
        when(threadProcessor.findOrCreateThread(any(), any(), any(), any())).thenReturn(new PullRequestReviewThread());
        when(reviewCommentProcessor.findOrCreateComment(any(), any(), any())).thenReturn(null);

        pages.syncDiscussionsForMergeRequest(SCOPE_ID, repository(), 3, pr);

        verify(pullRequests).recordMergeRequestDiscussion(SCOPE_ID, pr.getId(), true, UnstoredNotes.REFUSED, null);
    }

    /**
     * The second attempt can fail too. Every other discussion is stored and the row records the missing notes, then the
     * failure reaches the pass, which must not complete.
     */
    @Test
    void shouldFinishTheReadAndFailWhenTheSecondAttemptOfADiscussionFails() {
        var pages = pageDrivenService();
        var repository = repository();
        scriptedResponses.add(discussionPage(List.of(diffDiscussion("a1", "601")), true));
        scriptedResponses.add(discussionPage(List.of(diffDiscussion("a2", "602")), false));
        when(threadProcessor.findOrCreateThread(any(), any(), any(), any())).thenReturn(new PullRequestReviewThread());
        when(reviewCommentProcessor.findOrCreateComment(any(), any(), any()))
                .thenReturn(new PullRequestReviewComment());
        when(reviewReconciler.findOrCreateCommentedReview(any(), any(), any(), any(), any()))
                .thenThrow(new DataIntegrityViolationException(
                        "insert", new SQLException("ERROR: A GitLab review requires a resolved author", "23514")))
                .thenThrow(new IllegalStateException("ordinary failure"))
                .thenReturn(null);

        assertThatThrownBy(() -> pages.syncDiscussionsForMergeRequest(SCOPE_ID, repository, 3, pr))
                .isInstanceOf(RefusedReviewRetry.Failed.class);

        assertThat(scriptedResponses).isEmpty();
        verify(reviewCommentProcessor).findOrCreateComment(any(), any(), any());
        verify(pullRequests).recordMergeRequestDiscussion(SCOPE_ID, pr.getId(), true, UnstoredNotes.REFUSED, null);
        verify(threadProcessor).applyDiscussionRead(any(), anyInt(), anyLong(), any(), any(), any());
    }

    /**
     * An erased person's new notes are stored nowhere, and neither is the thread of a discussion with no other note. The
     * writer withholds the general note. The read still counts them as read (#6188).
     */
    @Test
    void shouldStoreNoNoteOfAnErasedAuthorAndRecordTheDiscussionAsReadWhole() {
        var pages = pageDrivenService();
        scriptedResponses.add(
                discussionPage(List.of(diffDiscussion("a1", "601"), generalDiscussion("a2", "602")), false));
        when(issueCommentProcessor.skipsNoteOfErasedAuthor(any(GitLabUserLookup.class), eq(PROVIDER_ID)))
                .thenReturn(true);
        when(issueCommentProcessor.isErasedAuthor(any(), eq(PROVIDER_ID))).thenReturn(true);
        when(issueCommentProcessor.isErased(any(), eq(PROVIDER_ID))).thenReturn(true);

        pages.syncDiscussionsForMergeRequest(SCOPE_ID, repository(), 3, pr);

        verify(threadProcessor, never()).findOrCreateThread(any(), any(), any(), any());
        ArgumentCaptor<Supplier<List<GitLabPullRequestReviewThreadProcessor.ThreadData>>> threads =
                ArgumentCaptor.captor();
        verify(threadProcessor).applyDiscussionRead(any(), anyInt(), anyLong(), any(), threads.capture(), any());
        assertThat(threads.getValue().get()).isEmpty();
        verify(reviewCommentProcessor).isStored("gid://gitlab/Note/601", PROVIDER_ID);
        verify(reviewCommentProcessor, never()).findOrCreateComment(any(), any(), any());
        verifyNoInteractions(reviewReconciler);
        verify(issueCommentProcessor, never()).findOrCreateUser(any(), any());
        verify(issueCommentProcessor, never()).findOrCreateAuthor(any(), any());
        verify(pullRequests).recordMergeRequestDiscussion(SCOPE_ID, pr.getId(), true, UnstoredNotes.NONE, null);
    }

    /** A general note that the writer did not store for a live author is missing, so the read is refused. */
    @Test
    void shouldRecordARefusedGeneralNoteWhoseAuthorIsNotErased() {
        var pages = pageDrivenService();
        scriptedResponses.add(discussionPage(List.of(generalDiscussion("a2", "602")), false));

        pages.syncDiscussionsForMergeRequest(SCOPE_ID, repository(), 3, pr);

        verify(issueCommentProcessor)
                .processFromSync(any(), any(), eq(PROVIDER_ID), eq(SCOPE_ID), eq("gid://gitlab/Discussion/a2"), any());
        verify(issueCommentProcessor).isErasedAuthor(any(), eq(PROVIDER_ID));
        verify(pullRequests).recordMergeRequestDiscussion(SCOPE_ID, pr.getId(), true, UnstoredNotes.REFUSED, null);
    }

    /**
     * The writer gets GitLab's author ID, so its last check holds also when an erasure that commits after the filter
     * makes the author resolve to nobody. The withheld note is handled, not missing (#6206).
     */
    @Test
    void shouldHandTheWriterGitLabsAuthorIdAndCountAWithheldNoteAsHandled() {
        var pages = pageDrivenService();
        var note = note("601", diffPosition());
        // GitLab's ID decides also for a profile that names no username.
        note.put("author", Map.of("id", "gid://gitlab/User/90002"));
        scriptedResponses.add(discussionPage(List.of(discussion("a1", note)), false));
        var thread = new PullRequestReviewThread();
        when(threadProcessor.findOrCreateThread(any(), any(), any(), any())).thenReturn(thread);
        when(issueCommentProcessor.isErased(any(GitLabUserLookup.class), eq(PROVIDER_ID)))
                .thenReturn(true);
        when(issueCommentProcessor.erased(PROVIDER_ID, 90002L)).thenReturn(true);

        pages.syncDiscussionsForMergeRequest(SCOPE_ID, repository(), 3, pr);

        ArgumentCaptor<GitLabPullRequestReviewCommentProcessor.CommentContext> context = ArgumentCaptor.captor();
        verify(reviewCommentProcessor).findOrCreateComment(any(), context.capture(), any());
        assertThat(context.getValue().author()).isNull();
        assertThat(context.getValue().authorId()).isEqualTo(90002L);
        // The thread was created before the erasure committed, and no note of it is stored.
        verify(threadProcessor).deleteIfEmpty(thread, pr);
        verify(pullRequests).recordMergeRequestDiscussion(SCOPE_ID, pr.getId(), true, UnstoredNotes.NONE, null);
    }

    /** A thread with one withheld note and one missing note stays, so the next sync stores the missing one in it. */
    @Test
    void shouldKeepTheThreadWhenOneNoteIsWithheldAndAnotherIsMissing() {
        var pages = pageDrivenService();
        var withheld = note("601", diffPosition());
        withheld.put("author", Map.of("id", "gid://gitlab/User/90002"));
        var missing = note("602", null);
        missing.put("author", Map.of("id", "gid://gitlab/User/90003", "username", "author"));
        missing.put("createdAt", "2026-04-16T09:00:00.000+02:00");
        scriptedResponses.add(discussionPage(List.of(discussion("a1", List.of(withheld, missing))), false));
        when(threadProcessor.findOrCreateThread(any(), any(), any(), any())).thenReturn(new PullRequestReviewThread());
        when(issueCommentProcessor.erased(PROVIDER_ID, 90002L)).thenReturn(true);

        pages.syncDiscussionsForMergeRequest(SCOPE_ID, repository(), 3, pr);

        verify(reviewCommentProcessor, times(2)).findOrCreateComment(any(), any(), any());
        verify(threadProcessor, never()).deleteIfEmpty(any(), any());
        verify(pullRequests).recordMergeRequestDiscussion(SCOPE_ID, pr.getId(), true, UnstoredNotes.REFUSED, null);
    }

    /** A thread whose note is missing for another reason stays, so the next sync stores the note in it. */
    @Test
    void shouldKeepTheThreadOfANoteThatIsMissing() {
        var pages = pageDrivenService();
        scriptedResponses.add(discussionPage(List.of(diffDiscussion("a1", "601")), false));
        when(threadProcessor.findOrCreateThread(any(), any(), any(), any())).thenReturn(new PullRequestReviewThread());

        pages.syncDiscussionsForMergeRequest(SCOPE_ID, repository(), 3, pr);

        verify(threadProcessor, never()).deleteIfEmpty(any(), any());
        verify(pullRequests).recordMergeRequestDiscussion(SCOPE_ID, pr.getId(), true, UnstoredNotes.REFUSED, null);
    }

    /**
     * An erased person's note leaves the rest of the discussion: the thread stays, the reply is stored, and the reply
     * starts the review, as on the webhook, where it is the first note that the thread stores (#6206).
     */
    @Test
    void shouldStoreTheOtherNotesOfADiscussionThatAnErasedPersonStarted() {
        var pages = pageDrivenService();
        var erasedRoot = note("601", diffPosition());
        erasedRoot.put("author", Map.of("id", "gid://gitlab/User/90001", "username", "ab12cde"));
        var reply = note("602", null);
        reply.put("createdAt", "2026-04-16T09:00:00.000+02:00");
        scriptedResponses.add(discussionPage(List.of(discussion("a1", List.of(erasedRoot, reply))), false));
        when(threadProcessor.findOrCreateThread(any(), any(), any(), any())).thenReturn(new PullRequestReviewThread());
        when(issueCommentProcessor.skipsNoteOfErasedAuthor(any(GitLabUserLookup.class), eq(PROVIDER_ID)))
                .thenAnswer(call -> isTheErasedPerson(call.getArgument(0)));
        when(issueCommentProcessor.isErased(any(GitLabUserLookup.class), eq(PROVIDER_ID)))
                .thenAnswer(call -> isTheErasedPerson(call.getArgument(0)));
        when(reviewCommentProcessor.findOrCreateComment(any(), any(), any()))
                .thenReturn(new PullRequestReviewComment());

        pages.syncDiscussionsForMergeRequest(SCOPE_ID, repository(), 3, pr);

        ArgumentCaptor<GitLabPullRequestReviewCommentProcessor.DiffNoteData> stored = ArgumentCaptor.captor();
        verify(reviewCommentProcessor).findOrCreateComment(stored.capture(), any(), any());
        assertThat(stored.getValue().noteGlobalId()).isEqualTo("gid://gitlab/Note/602");
        verify(reviewReconciler)
                .findOrCreateCommentedReview(
                        any(),
                        eq(reviewer),
                        argThat(discussion -> discussion.globalId().equals("gid://gitlab/Discussion/a1")),
                        any(),
                        any());
        // The thread sits where the discussion started, at its first note.
        ArgumentCaptor<GitLabPullRequestReviewThreadProcessor.ThreadData> created = ArgumentCaptor.captor();
        verify(threadProcessor).findOrCreateThread(created.capture(), any(), any(), any());
        assertThat(created.getValue().filePath()).isEqualTo("src/App.java");
        assertThat(created.getValue().newLine()).isEqualTo(12);
        assertThat(created.getValue().createdAt()).isEqualTo(Instant.parse("2026-04-15T08:23:58.766Z"));
        ArgumentCaptor<Supplier<List<GitLabPullRequestReviewThreadProcessor.ThreadData>>> threads =
                ArgumentCaptor.captor();
        verify(threadProcessor).applyDiscussionRead(any(), anyInt(), anyLong(), any(), threads.capture(), any());
        assertThat(threads.getValue().get()).hasSize(1);
        verify(pullRequests).recordMergeRequestDiscussion(SCOPE_ID, pr.getId(), true, UnstoredNotes.NONE, null);
    }

    /**
     * A stored note of an erased person keeps its place, so the reply to it stays a reply and starts no review, as on
     * the webhook. The writer withholds the stored note's words (#6206).
     */
    @Test
    void shouldKeepAStoredNoteOfAnErasedPersonAsTheRootThatTheReplyAnswers() {
        var pages = pageDrivenService();
        var erasedRoot = note("601", diffPosition());
        erasedRoot.put("author", Map.of("id", "gid://gitlab/User/90001", "username", "ab12cde"));
        var reply = note("602", null);
        scriptedResponses.add(discussionPage(List.of(discussion("a1", List.of(erasedRoot, reply))), false));
        when(threadProcessor.findOrCreateThread(any(), any(), any(), any())).thenReturn(new PullRequestReviewThread());
        when(issueCommentProcessor.skipsNoteOfErasedAuthor(any(GitLabUserLookup.class), eq(PROVIDER_ID)))
                .thenAnswer(call -> isTheErasedPerson(call.getArgument(0)));
        when(issueCommentProcessor.isErased(any(GitLabUserLookup.class), eq(PROVIDER_ID)))
                .thenAnswer(call -> isTheErasedPerson(call.getArgument(0)));
        when(reviewCommentProcessor.isStored("gid://gitlab/Note/601", PROVIDER_ID))
                .thenReturn(true);
        var withheldRoot = new PullRequestReviewComment();
        when(reviewCommentProcessor.findOrCreateComment(any(), any(), any()))
                .thenReturn(withheldRoot, new PullRequestReviewComment());

        pages.syncDiscussionsForMergeRequest(SCOPE_ID, repository(), 3, pr);

        ArgumentCaptor<GitLabPullRequestReviewCommentProcessor.CommentContext> contexts = ArgumentCaptor.captor();
        verify(reviewCommentProcessor, times(2)).findOrCreateComment(any(), contexts.capture(), any());
        assertThat(contexts.getAllValues().getFirst().authorId()).isEqualTo(90001L);
        assertThat(contexts.getAllValues().getFirst().author()).isNull();
        assertThat(contexts.getAllValues().getLast().inReplyTo()).isSameAs(withheldRoot);
        assertThat(contexts.getAllValues().getLast().review()).isNull();
        verify(reviewReconciler, never()).findOrCreateCommentedReview(any(), any(), any(), any(), any());
        verify(pullRequests).recordMergeRequestDiscussion(SCOPE_ID, pr.getId(), true, UnstoredNotes.NONE, null);
    }

    private static boolean isTheErasedPerson(@Nullable GitLabUserLookup author) {
        return author != null && "gid://gitlab/User/90001".equals(author.globalId());
    }

    @Test
    void shouldFinishTheReadAndRecordAnInternalDiffNoteWithoutStoringIt() {
        var pages = pageDrivenService();
        var hidden = note("601", Map.of("filePath", "src/App.java", "newLine", 12));
        hidden.put("internal", true);
        scriptedResponses.add(discussionPage(List.of(discussion("a1", hidden)), false));
        when(threadProcessor.findOrCreateThread(any(), any(), any(), any())).thenReturn(new PullRequestReviewThread());

        pages.syncDiscussionsForMergeRequest(SCOPE_ID, repository(), 3, pr);

        verifyNoInteractions(reviewCommentProcessor);
        verify(pullRequests).recordMergeRequestDiscussion(SCOPE_ID, pr.getId(), true, UnstoredNotes.INTERNAL, null);
    }

    @Test
    void shouldRecordTheDiscussionAsNotReadWholeWhenAPageNeverArrives() {
        GitLabDiscussionSyncService pages = pageDrivenService();
        when(issueCommentProcessor.processFromSync(any(), any(), any(), any(), any(), any()))
                .thenReturn(new IssueComment());
        scriptedResponses.add(discussionPage(List.of(generalDiscussion("a1", "601")), true));

        pages.syncDiscussionsForMergeRequest(SCOPE_ID, repository(), 3, pr);

        verify(pullRequests).recordMergeRequestDiscussion(SCOPE_ID, pr.getId(), false, null, null);
    }

    @Test
    void shouldRecordTheDiscussionAsNotReadWholeWhenADiscussionHasMoreNotesThanOnePage() {
        GitLabDiscussionSyncService pages = pageDrivenService();
        var cut = Map.<String, Object>of(
                "id",
                "gid://gitlab/Discussion/a1",
                "resolved",
                false,
                "notes",
                Map.of("pageInfo", Map.of("hasNextPage", true), "nodes", List.of(note("601", null))));
        when(issueCommentProcessor.processFromSync(any(), any(), any(), any(), any(), any()))
                .thenReturn(new IssueComment());
        scriptedResponses.add(discussionPage(List.of(cut), false));

        pages.syncDiscussionsForMergeRequest(SCOPE_ID, repository(), 3, pr);

        verify(pullRequests).recordMergeRequestDiscussion(SCOPE_ID, pr.getId(), false, null, null);
    }

    @Test
    void shouldReadEveryPageOfALongDiscussion() {
        GitLabDiscussionSyncService pages = pageDrivenService();
        var first = Map.<String, Object>of(
                "id",
                "gid://gitlab/Discussion/a1",
                "resolved",
                false,
                "notes",
                Map.of(
                        "pageInfo",
                        Map.of("hasNextPage", true, "endCursor", "more"),
                        "nodes",
                        List.of(note("601", null))));
        when(issueCommentProcessor.processFromSync(any(), any(), any(), any(), any(), any()))
                .thenReturn(new IssueComment());
        scriptedResponses.add(discussionPage(List.of(first), false));
        scriptedResponses.add(GraphQlResponses.of(
                Map.of(
                        "note",
                        Map.of(
                                "discussion",
                                Map.of(
                                        "id",
                                        "gid://gitlab/Discussion/a1",
                                        "notes",
                                        Map.of(
                                                "pageInfo",
                                                Map.of("hasNextPage", false),
                                                "nodes",
                                                List.of(note("602", null)))))),
                List.of()));

        assertThat(pages.syncDiscussionsForMergeRequest(SCOPE_ID, repository(), 3, pr))
                .isEqualTo(2);

        verify(requestSpec).variable("note", "gid://gitlab/Note/601");
        verify(requestSpec).variable("after", "more");
        verify(pullRequests).recordMergeRequestDiscussion(SCOPE_ID, pr.getId(), true, UnstoredNotes.NONE, null);
    }

    /** The conflict ended the read on its page: the next page stays unread, no resolution is recorded, and GitLab is not blamed. */
    private void assertConflictStoppedTheRead() {
        assertThat(scriptedResponses).hasSize(1);
        verify(threadProcessor, never()).applyDiscussionRead(any(), anyInt(), anyLong(), any(), any(), any());
    }

    /** The service with the real response handling, reading the pages this test scripts. */
    private GitLabDiscussionSyncService pageDrivenService() {
        lenient().when(graphQlClientProvider.forScope(eq(SCOPE_ID), any())).thenReturn(client);
        lenient()
                .when(graphQlClientProvider.forConnection(eq(SCOPE_ID), any(), any()))
                .thenReturn(client);
        lenient().when(graphQlClientProvider.getRateLimitRemaining(SCOPE_ID)).thenReturn(100);
        lenient().when(client.documentName(anyString())).thenReturn(requestSpec);
        lenient().when(requestSpec.variable(anyString(), any())).thenReturn(requestSpec);
        lenient()
                .when(requestSpec.execute())
                .thenAnswer(
                        invocation -> scriptedResponses.isEmpty() ? Mono.empty() : Mono.just(scriptedResponses.poll()));
        return new GitLabDiscussionSyncService(
                graphQlClientProvider,
                new GitLabGraphQlResponseHandler(new SimpleMeterRegistry()),
                threadProcessor,
                reviewCommentProcessor,
                issueCommentProcessor,
                reviewReconciler,
                new GitLabSyncProperties(Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ZERO),
                projectAdmission,
                pullRequests);
    }

    private Repository repository() {
        Repository repository = new Repository();
        repository.setId(7L);
        repository.setNameWithOwner(FULL_PATH);
        repository.setProviderId(PROVIDER_ID);
        GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, repository, 7L);
        return repository;
    }

    private static Map<String, Object> note(String id, @Nullable Map<String, Object> position) {
        Map<String, Object> note = new HashMap<>(Map.of(
                "id",
                "gid://gitlab/Note/" + id,
                "body",
                "Please add a regression test.",
                "system",
                false,
                "internal",
                false,
                "createdAt",
                "2026-04-15T10:23:58.766+02:00",
                "updatedAt",
                "2026-04-15T10:23:58.766+02:00",
                "author",
                Map.of("id", "gid://gitlab/User/90002", "username", "erika.maria.sample")));
        if (position != null) {
            note.put("position", position);
        }
        return note;
    }

    private static Map<String, Object> discussion(String id, Map<String, Object> note) {
        return Map.of(
                "id",
                "gid://gitlab/Discussion/" + id,
                "resolved",
                false,
                "notes",
                Map.of("pageInfo", Map.of("hasNextPage", false), "nodes", List.of(note)));
    }

    private static Map<String, Object> discussion(String id, List<Map<String, Object>> notes) {
        return Map.of(
                "id",
                "gid://gitlab/Discussion/" + id,
                "resolved",
                false,
                "notes",
                Map.of("pageInfo", Map.of("hasNextPage", false), "nodes", notes));
    }

    private static Map<String, Object> diffPosition() {
        return Map.of(
                "filePath", "src/App.java",
                "newPath", "src/App.java",
                "oldPath", "src/App.java",
                "newLine", 12,
                "positionType", "text",
                "diffRefs",
                        Map.of(
                                "baseSha", "a".repeat(40),
                                "headSha", "b".repeat(40),
                                "startSha", "a".repeat(40)));
    }

    private static Map<String, Object> generalDiscussion(String id, String noteId) {
        return discussion(id, note(noteId, null));
    }

    private static Map<String, Object> diffDiscussion(String id, String noteId) {
        return discussion(
                id,
                note(
                        noteId,
                        Map.of(
                                "filePath", "src/App.java",
                                "newPath", "src/App.java",
                                "oldPath", "src/App.java",
                                "newLine", 12,
                                "positionType", "text",
                                "diffRefs",
                                        Map.of(
                                                "baseSha", "a".repeat(40),
                                                "headSha", "b".repeat(40),
                                                "startSha", "a".repeat(40)))));
    }

    /** One page of merge request !3's discussions. */
    private static ClientGraphQlResponse discussionPage(List<Map<String, Object>> nodes, boolean hasNextPage) {
        return discussionPage(nodes, hasNextPage, "b".repeat(40));
    }

    private static ClientGraphQlResponse discussionPage(
            List<Map<String, Object>> nodes, boolean hasNextPage, String head) {
        assertVendorCouldReturn(GITLAB, DOCUMENT, "project.mergeRequest.discussions.nodes", nodes);
        Map<String, @Nullable Object> pageInfo = new HashMap<>();
        pageInfo.put("hasNextPage", hasNextPage);
        pageInfo.put("endCursor", hasNextPage ? "next-page" : null);
        return GraphQlResponses.of(
                Map.of(
                        "project",
                        Map.of(
                                "mergeRequest",
                                Map.of(
                                        "id",
                                        "gid://gitlab/MergeRequest/343218",
                                        "diffHeadSha",
                                        head,
                                        "discussions",
                                        Map.of("nodes", nodes, "pageInfo", pageInfo)))),
                List.of());
    }
}
