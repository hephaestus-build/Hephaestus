package de.tum.cit.aet.hephaestus.integration.scm.gitlab.pullrequestreviewcomment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.integration.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabProperties;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.dto.GitLabWebhookUser;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.issuecomment.dto.GitLabNoteEventDTO;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.pullrequestreview.GitLabReviewReconciler;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.pullrequestreviewthread.GitLabPullRequestReviewThreadProcessor;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;

/** The envelope {@code user} of a diff note webhook is who acted; the note and its merge request name their author. */
@Tag("unit")
class GitLabDiffNoteWebhookProcessorTest extends BaseUnitTest {

    private static final long PROVIDER_ID = 2L;
    private static final long REPO_ID = 1L;
    private static final long SCOPE_ID = 3L;
    private static final long NOTE_ID = 4_406_178L;
    private static final int MR_IID = 2;
    private static final long THREAD_ID = 200L;
    private static final String DISCUSSION_ID = "7c831f954579a554aefcbfbd5a50dd77cfeb9521";
    private static final long AUTHOR_NATIVE_ID = 90_001L;
    private static final long EDITOR_NATIVE_ID = 90_002L;
    private static final long PARENT_AUTHOR_NATIVE_ID = 90_003L;

    @Mock
    private GitLabUserService gitLabUserService;

    @Mock
    private UserRepository userRepository;

    @Mock
    private LabelRepository labelRepository;

    @Mock
    private PullRequestRepository pullRequestRepository;

    @Mock
    private GitLabPullRequestReviewThreadProcessor threadProcessor;

    @Mock
    private GitLabPullRequestReviewCommentProcessor reviewCommentProcessor;

    @Mock
    private PullRequestReviewCommentRepository reviewCommentRepository;

    @Mock
    private GitLabReviewReconciler reviewReconciler;

    private GitLabDiffNoteWebhookProcessor processor;
    private IdentityProvider provider;
    private ProcessingContext context;

    @BeforeEach
    void setUp() {
        processor = new GitLabDiffNoteWebhookProcessor(
                gitLabUserService,
                userRepository,
                labelRepository,
                new GitLabProperties(
                        "https://gitlab.lrz.de",
                        Duration.ofSeconds(30),
                        Duration.ofSeconds(60),
                        Duration.ofMillis(200),
                        Duration.ofMinutes(5)),
                pullRequestRepository,
                threadProcessor,
                reviewCommentProcessor,
                reviewCommentRepository,
                reviewReconciler);

        provider = new IdentityProvider();
        provider.setId(PROVIDER_ID);
        provider.setType(IdentityProviderType.GITLAB);
        Repository repository = new Repository();
        repository.setId(REPO_ID);
        repository.setNameWithOwner("hephaestustest/demo-repository");
        repository.setProvider(provider);
        context = ProcessingContext.forWebhook(SCOPE_ID, repository, "update");
    }

    @Test
    void shouldAttributeTheDiffNoteToItsAuthorWhenSomeoneElseEditsIt() {
        PullRequest pullRequest = new PullRequest();
        pullRequest.setId(101L);
        when(pullRequestRepository.findByRepositoryIdAndNumber(REPO_ID, MR_IID)).thenReturn(Optional.of(pullRequest));
        threadExists();
        User author = user(300L, AUTHOR_NATIVE_ID);
        when(userRepository.findByNativeIdAndProviderId(AUTHOR_NATIVE_ID, PROVIDER_ID))
                .thenReturn(Optional.of(author));

        processor.processDiffNote(event(EDITOR_NATIVE_ID, AUTHOR_NATIVE_ID, null), context);

        assertThat(handedOver().author()).isSameAs(author);
        verify(reviewReconciler)
                .findOrCreateCommentedReview(
                        eq(pullRequest),
                        eq(author),
                        eq("gid://gitlab/Discussion/" + DISCUSSION_ID),
                        any(),
                        eq(provider),
                        eq(context));
        verify(gitLabUserService, never()).findOrCreateUser(any(GitLabWebhookUser.class), anyLong());
    }

    @Test
    void shouldStoreTheMergeRequestAuthorWhenADiffNoteCreatesAMergeRequestStub() {
        when(pullRequestRepository.findByRepositoryIdAndNumber(REPO_ID, MR_IID)).thenReturn(Optional.empty());
        when(pullRequestRepository.save(any(PullRequest.class))).thenAnswer(invocation -> {
            PullRequest pullRequest = invocation.getArgument(0);
            pullRequest.setId(101L);
            return pullRequest;
        });
        threadExists();
        User commenter = user(300L, AUTHOR_NATIVE_ID);
        when(gitLabUserService.findOrCreateUser(any(GitLabWebhookUser.class), anyLong()))
                .thenReturn(commenter);
        User parentAuthor = user(400L, PARENT_AUTHOR_NATIVE_ID);
        when(userRepository.findByNativeIdAndProviderId(PARENT_AUTHOR_NATIVE_ID, PROVIDER_ID))
                .thenReturn(Optional.of(parentAuthor));

        processor.processDiffNote(event(AUTHOR_NATIVE_ID, AUTHOR_NATIVE_ID, PARENT_AUTHOR_NATIVE_ID), context);

        ArgumentCaptor<PullRequest> stub = ArgumentCaptor.forClass(PullRequest.class);
        verify(pullRequestRepository).save(stub.capture());
        assertThat(stub.getValue().getAuthor()).isSameAs(parentAuthor);
        assertThat(stub.getValue().getBody()).isEqualTo("This MR implements OAuth2 authentication.");
        assertThat(handedOver().author()).isSameAs(commenter);
    }

    /** A stub stores nobody as its author when the payload names none: the commenter never stands in (#6206). */
    @Test
    void shouldStoreNobodyAsTheStubAuthorWhenThePayloadNamesNone() {
        when(pullRequestRepository.findByRepositoryIdAndNumber(REPO_ID, MR_IID)).thenReturn(Optional.empty());
        when(pullRequestRepository.save(any(PullRequest.class))).thenAnswer(invocation -> {
            PullRequest pullRequest = invocation.getArgument(0);
            pullRequest.setId(101L);
            return pullRequest;
        });
        threadExists();
        when(gitLabUserService.findOrCreateUser(any(GitLabWebhookUser.class), anyLong()))
                .thenReturn(user(300L, AUTHOR_NATIVE_ID));

        processor.processDiffNote(event(AUTHOR_NATIVE_ID, AUTHOR_NATIVE_ID, null), context);

        ArgumentCaptor<PullRequest> stub = ArgumentCaptor.forClass(PullRequest.class);
        verify(pullRequestRepository).save(stub.capture());
        assertThat(stub.getValue().getAuthor()).isNull();
    }

    @Test
    void shouldHandOverNoAuthorWhenTheDiffNoteNamesNone() {
        PullRequest pullRequest = new PullRequest();
        pullRequest.setId(101L);
        when(pullRequestRepository.findByRepositoryIdAndNumber(REPO_ID, MR_IID)).thenReturn(Optional.of(pullRequest));
        threadExists();

        processor.processDiffNote(event(EDITOR_NATIVE_ID, null, null), context);

        assertThat(handedOver().author()).isNull();
        verify(gitLabUserService, never()).findOrCreateUser(any(GitLabWebhookUser.class), anyLong());
        verify(gitLabUserService, never()).findOrCreateReportedUser(anyLong(), anyLong());
    }

    /**
     * A reply whose thread stores no earlier note, as an erased person's note is stored nowhere, starts the review, as
     * on the sync (#6206).
     */
    @Test
    void shouldStartTheReviewWithTheFirstNoteThatTheThreadStores() {
        PullRequest pullRequest = new PullRequest();
        pullRequest.setId(101L);
        when(pullRequestRepository.findByRepositoryIdAndNumber(REPO_ID, MR_IID)).thenReturn(Optional.of(pullRequest));
        threadExists();
        User author = user(300L, AUTHOR_NATIVE_ID);
        when(gitLabUserService.findOrCreateUser(any(GitLabWebhookUser.class), anyLong()))
                .thenReturn(author);
        PullRequestReview review = new PullRequestReview();
        when(reviewReconciler.findOrCreateCommentedReview(any(), eq(author), any(), any(), any(), any()))
                .thenReturn(review);

        processor.processDiffNote(event(AUTHOR_NATIVE_ID, AUTHOR_NATIVE_ID, null), context);

        assertThat(handedOver().review()).isSameAs(review);
        assertThat(handedOver().inReplyTo()).isNull();
        assertThat(handedOver().authorId()).isEqualTo(AUTHOR_NATIVE_ID);
    }

    /**
     * An erased person's new diff note is stored nowhere, and neither is its thread or merge request (#6188). A stored
     * one of the hook's merge request is withheld (#6206); with no stored merge request, nothing is.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldWriteNothingForADiffNoteOfAnErasedAuthor(boolean mergeRequestStored) {
        when(gitLabUserService.erased(PROVIDER_ID, AUTHOR_NATIVE_ID)).thenReturn(true);
        PullRequest pullRequest = new PullRequest();
        pullRequest.setId(101L);
        when(pullRequestRepository.findByRepositoryIdAndNumber(REPO_ID, MR_IID))
                .thenReturn(mergeRequestStored ? Optional.of(pullRequest) : Optional.empty());

        assertThat(processor.processDiffNote(
                        event(EDITOR_NATIVE_ID, AUTHOR_NATIVE_ID, PARENT_AUTHOR_NATIVE_ID), context))
                .isNull();

        verify(reviewCommentProcessor, mergeRequestStored ? times(1) : never())
                .withholdErasedNote(NOTE_ID, PROVIDER_ID, pullRequest, SCOPE_ID);
        verify(reviewCommentProcessor, never()).findOrCreateComment(any(), any());
        verify(pullRequestRepository, never()).save(any());
        verifyNoInteractions(threadProcessor, reviewReconciler);
    }

    /** The writer's last check gets GitLab's author ID, also when that author resolves to nobody (#6206). */
    @Test
    void shouldHandTheWriterGitLabsAuthorIdWhenTheAuthorResolvesToNobody() {
        PullRequest pullRequest = new PullRequest();
        pullRequest.setId(101L);
        when(pullRequestRepository.findByRepositoryIdAndNumber(REPO_ID, MR_IID)).thenReturn(Optional.of(pullRequest));
        threadExists();

        processor.processDiffNote(event(EDITOR_NATIVE_ID, AUTHOR_NATIVE_ID, null), context);

        assertThat(handedOver().author()).isNull();
        assertThat(handedOver().authorId()).isEqualTo(AUTHOR_NATIVE_ID);
        // The writer stored nothing, so the thread that this hook found or created goes when it is empty.
        verify(threadProcessor).deleteIfEmpty(any(PullRequestReviewThread.class), eq(pullRequest));
    }

    private void threadExists() {
        PullRequestReviewThread thread = new PullRequestReviewThread();
        thread.setId(THREAD_ID);
        when(threadProcessor.findOrCreateWebhookThread(any(), any(), eq(provider)))
                .thenReturn(thread);
        when(reviewCommentRepository.findFirstByThreadIdOrderByCreatedAtAsc(THREAD_ID))
                .thenReturn(Optional.empty());
    }

    /** What the processor asked the review comment writer to store. */
    private GitLabPullRequestReviewCommentProcessor.CommentContext handedOver() {
        ArgumentCaptor<GitLabPullRequestReviewCommentProcessor.CommentContext> captured =
                ArgumentCaptor.forClass(GitLabPullRequestReviewCommentProcessor.CommentContext.class);
        verify(reviewCommentProcessor).findOrCreateComment(any(), captured.capture());
        return captured.getValue();
    }

    private static User user(long id, long nativeId) {
        User user = new User();
        user.setId(id);
        user.setNativeId(nativeId);
        return user;
    }

    private static GitLabNoteEventDTO event(long actorId, @Nullable Long noteAuthorId, @Nullable Long parentAuthorId) {
        var note = new GitLabNoteEventDTO.NoteAttributes(
                NOTE_ID,
                "Consider adding error handling here.",
                "MergeRequest",
                false,
                false,
                Map.of("new_path", "src/auth.ts", "old_path", "src/auth.ts", "new_line", 12),
                "update",
                "https://gitlab.lrz.de/hephaestustest/demo-repository/-/merge_requests/2#note_" + NOTE_ID,
                "2026-01-31 19:03:56 +0100",
                "2026-02-01 10:00:00 +0100",
                DISCUSSION_ID,
                "DiffNote",
                noteAuthorId);
        var mergeRequest = new GitLabNoteEventDTO.EmbeddedMergeRequest(
                334_047L,
                MR_IID,
                "Implement OAuth authentication",
                "This MR implements OAuth2 authentication.",
                "opened",
                false,
                "feature/oauth",
                "main",
                "https://gitlab.lrz.de/hephaestustest/demo-repository/-/merge_requests/2",
                "2026-01-31 19:03:54 +0100",
                "2026-01-31 19:03:56 +0100",
                null,
                parentAuthorId);
        return new GitLabNoteEventDTO(
                "note",
                "note",
                new GitLabWebhookUser(actorId, "actor" + actorId, "Actor", null, null),
                null,
                note,
                null,
                mergeRequest);
    }
}
