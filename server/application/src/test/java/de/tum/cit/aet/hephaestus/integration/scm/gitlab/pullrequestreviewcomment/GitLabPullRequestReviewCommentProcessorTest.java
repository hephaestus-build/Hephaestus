package de.tum.cit.aet.hephaestus.integration.scm.gitlab.pullrequestreviewcomment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreviewcomment.NoteToWithhold;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.integration.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;

@Tag("unit")
class GitLabPullRequestReviewCommentProcessorTest extends BaseUnitTest {

    private static final long PROVIDER_ID = 2L;
    private static final long PR_ID = 100L;
    private static final long THREAD_ID = 200L;
    private static final long SCOPE_ID = 1L;
    private static final long NOTE_NATIVE_ID = 555666L;
    private static final String NOTE_GLOBAL_ID = "gid://gitlab/DiffNote/" + NOTE_NATIVE_ID;

    @Mock
    private PullRequestReviewCommentRepository commentRepository;

    @Mock
    private PullRequestRepository pullRequestRepository;

    @Mock
    private PullRequestReviewRepository reviewRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private GitLabUserService gitLabUserService;

    private GitLabPullRequestReviewCommentProcessor processor;
    private IdentityProvider provider;
    private PullRequest pr;
    private PullRequestReviewThread thread;

    @BeforeEach
    void setUp() {
        processor = new GitLabPullRequestReviewCommentProcessor(
                commentRepository,
                pullRequestRepository,
                reviewRepository,
                eventPublisher,
                gitLabUserService,
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));

        provider = new IdentityProvider();
        provider.setId(PROVIDER_ID);
        provider.setType(IdentityProviderType.GITLAB);

        pr = new PullRequest();
        pr.setId(PR_ID);
        pr.setProvider(provider);
        Repository repository = new Repository();
        repository.setId(300L);
        repository.setNameWithOwner("group/project");
        pr.setRepository(repository);

        thread = new PullRequestReviewThread();
        thread.setId(THREAD_ID);
        thread.setProvider(provider);
    }

    // resolvePath (static helper)

    @Nested
    class ResolvePath {

        @Test
        void shouldPreferNewPathWhenAvailable() {
            var data = buildDiffNoteData("new/path.ts", "old/path.ts", "ignored.ts", 10, null, null, null, null);
            assertThat(GitLabPullRequestReviewCommentProcessor.resolvePath(data))
                    .isEqualTo("new/path.ts");
        }

        @Test
        void shouldFallBackToOldPathWhenNewPathIsBlank() {
            var data = buildDiffNoteData(null, "old/path.ts", "ignored.ts", null, 5, null, null, null);
            assertThat(GitLabPullRequestReviewCommentProcessor.resolvePath(data))
                    .isEqualTo("old/path.ts");
        }

        @Test
        void shouldFallBackToFilePathWhenNewAndOldPathAreNull() {
            var data = buildDiffNoteData(null, null, "resolved/path.ts", 10, null, null, null, null);
            assertThat(GitLabPullRequestReviewCommentProcessor.resolvePath(data))
                    .isEqualTo("resolved/path.ts");
        }

        @Test
        void shouldReturnEmptyStringWhenNoPathIsAvailable() {
            var data = buildDiffNoteData(null, null, null, 10, null, null, null, null);
            assertThat(GitLabPullRequestReviewCommentProcessor.resolvePath(data))
                    .isEmpty();
        }
    }

    // deriveSide (static helper)

    @Nested
    class DeriveSide {

        @Test
        void shouldReturnRightWhenNewLineIsPresent() {
            assertThat(GitLabPullRequestReviewCommentProcessor.deriveSide(42, null))
                    .isEqualTo(PullRequestReviewComment.Side.RIGHT);
        }

        @Test
        void shouldReturnLeftWhenOnlyOldLineIsPresent() {
            assertThat(GitLabPullRequestReviewCommentProcessor.deriveSide(null, 7))
                    .isEqualTo(PullRequestReviewComment.Side.LEFT);
        }

        @Test
        void shouldDefaultToRightWhenNeitherLineIsPresent() {
            assertThat(GitLabPullRequestReviewCommentProcessor.deriveSide(null, null))
                    .isEqualTo(PullRequestReviewComment.Side.RIGHT);
        }
    }

    // buildDiffHunkStub (static helper)

    @Nested
    class BuildDiffHunkStub {

        @Test
        void shouldBuildSingleLineStubWhenNewLineIsPresent() {
            assertThat(GitLabPullRequestReviewCommentProcessor.buildDiffHunkStub(null, 42))
                    .isEqualTo("@@ -0,1 +42,1 @@");
        }

        @Test
        void shouldBuildSingleLineStubWhenOldLineIsPresent() {
            assertThat(GitLabPullRequestReviewCommentProcessor.buildDiffHunkStub(7, null))
                    .isEqualTo("@@ -7,1 +0,1 @@");
        }

        @Test
        void shouldReturnNullWhenBothLinesAreNull() {
            assertThat(GitLabPullRequestReviewCommentProcessor.buildDiffHunkStub(null, null))
                    .isNull();
        }

        @Test
        void shouldReturnNullWhenBothLinesAreZero() {
            assertThat(GitLabPullRequestReviewCommentProcessor.buildDiffHunkStub(0, 0))
                    .isNull();
        }
    }

    // findOrCreateComment — new comment creation

    @Nested
    class CreateComment {

        @Test
        void shouldPopulateAllPositionMetadataWhenCreatingComment() {
            when(commentRepository.findForUpdateByNativeIdAndProviderId(NOTE_NATIVE_ID, PROVIDER_ID))
                    .thenReturn(Optional.empty());
            when(pullRequestRepository.findById(PR_ID)).thenReturn(Optional.of(pr));
            when(commentRepository.save(any(PullRequestReviewComment.class)))
                    .thenAnswer(inv -> inv.getArgument(0, PullRequestReviewComment.class));

            var data = buildDiffNoteData(
                    "src/Foo.ts", "src/Foo.ts", "src/Foo.ts", 42, null, "head-sha", "base-sha", "start-sha");
            var context = new GitLabPullRequestReviewCommentProcessor.CommentContext(
                    thread, pr, null, provider, null, null, SCOPE_ID, true, null);

            PullRequestReviewComment saved = processor.findOrCreateComment(data, context);

            assertThat(saved).isNotNull();
            assertThat(saved.getPath()).isEqualTo("src/Foo.ts");
            assertThat(saved.getLine()).isEqualTo(42);
            assertThat(saved.getOriginalLine()).isZero();
            assertThat(saved.getSide()).isEqualTo(PullRequestReviewComment.Side.RIGHT);
            assertThat(saved.getStartSide()).isEqualTo(PullRequestReviewComment.Side.RIGHT);
            assertThat(saved.getCommitId()).isEqualTo("head-sha");
            assertThat(saved.getOriginalCommitId()).isEqualTo("base-sha");
            assertThat(saved.getDiffHunk()).isEqualTo("@@ -0,1 +42,1 @@");
        }

        @Test
        void shouldKeepTheOldLineAsTheLineWhenTheNoteSitsOnARemovedLine() {
            when(commentRepository.findForUpdateByNativeIdAndProviderId(NOTE_NATIVE_ID, PROVIDER_ID))
                    .thenReturn(Optional.empty());
            when(pullRequestRepository.findById(PR_ID)).thenReturn(Optional.of(pr));
            when(commentRepository.save(any(PullRequestReviewComment.class)))
                    .thenAnswer(inv -> inv.getArgument(0, PullRequestReviewComment.class));

            // A deletion: GitLab gives old_line only, and the note is anchored on the base side.
            var data =
                    buildDiffNoteData("src/Foo.ts", "src/Foo.ts", "src/Foo.ts", null, 17, "head-sha", "base-sha", null);
            var context = new GitLabPullRequestReviewCommentProcessor.CommentContext(
                    thread, pr, null, provider, null, null, SCOPE_ID, true, null);

            PullRequestReviewComment saved = processor.findOrCreateComment(data, context);

            assertThat(saved).isNotNull();
            assertThat(saved.getLine()).isEqualTo(17);
            assertThat(saved.getOriginalLine()).isEqualTo(17);
            assertThat(saved.getSide()).isEqualTo(PullRequestReviewComment.Side.LEFT);
        }

        @Test
        void shouldFallBackToStartShaWhenBaseShaIsNull() {
            when(commentRepository.findForUpdateByNativeIdAndProviderId(NOTE_NATIVE_ID, PROVIDER_ID))
                    .thenReturn(Optional.empty());
            when(pullRequestRepository.findById(PR_ID)).thenReturn(Optional.of(pr));
            when(commentRepository.save(any(PullRequestReviewComment.class)))
                    .thenAnswer(inv -> inv.getArgument(0, PullRequestReviewComment.class));

            var data = buildDiffNoteData("src/Foo.ts", "src/Foo.ts", null, 42, null, "head-sha", null, "start-sha");
            var context = new GitLabPullRequestReviewCommentProcessor.CommentContext(
                    thread, pr, null, provider, null, null, SCOPE_ID, true, null);

            PullRequestReviewComment saved = processor.findOrCreateComment(data, context);

            assertThat(saved).isNotNull();
            assertThat(saved.getOriginalCommitId()).isEqualTo("start-sha");
        }

        @Test
        void shouldAttachInReplyToWhenReplyContextIsProvided() {
            when(commentRepository.findForUpdateByNativeIdAndProviderId(NOTE_NATIVE_ID, PROVIDER_ID))
                    .thenReturn(Optional.empty());
            when(pullRequestRepository.findById(PR_ID)).thenReturn(Optional.of(pr));
            when(commentRepository.save(any(PullRequestReviewComment.class)))
                    .thenAnswer(inv -> inv.getArgument(0, PullRequestReviewComment.class));

            PullRequestReviewComment parent = new PullRequestReviewComment();
            parent.setId(999L);

            var data = buildDiffNoteData("src/Foo.ts", null, null, 42, null, "head-sha", "base-sha", null);
            var context = new GitLabPullRequestReviewCommentProcessor.CommentContext(
                    thread, pr, null, provider, parent, null, SCOPE_ID, true, null);

            PullRequestReviewComment saved = processor.findOrCreateComment(data, context);

            assertThat(saved).isNotNull();
            assertThat(saved.getInReplyTo()).isSameAs(parent);
        }

        @Test
        void shouldLinkReviewWhenReviewContextIsProvided() {
            when(commentRepository.findForUpdateByNativeIdAndProviderId(NOTE_NATIVE_ID, PROVIDER_ID))
                    .thenReturn(Optional.empty());
            when(pullRequestRepository.findById(PR_ID)).thenReturn(Optional.of(pr));
            when(commentRepository.save(any(PullRequestReviewComment.class)))
                    .thenAnswer(inv -> inv.getArgument(0, PullRequestReviewComment.class));

            PullRequestReview review = new PullRequestReview();
            review.setId(777L);
            review.setComments(new HashSet<>());
            when(reviewRepository.findById(777L)).thenReturn(Optional.of(review));

            var data = buildDiffNoteData("src/Foo.ts", null, null, 42, null, "head-sha", "base-sha", null);
            var context = new GitLabPullRequestReviewCommentProcessor.CommentContext(
                    thread, pr, null, provider, null, review, SCOPE_ID, true, null);

            PullRequestReviewComment saved = processor.findOrCreateComment(data, context);

            assertThat(saved).isNotNull();
            assertThat(saved.getReview()).isSameAs(review);
            assertThat(review.getComments()).contains(saved);
        }

        @Test
        void shouldPublishReviewCommentCreatedEventWhenNewCommentIsPersisted() {
            when(commentRepository.findForUpdateByNativeIdAndProviderId(NOTE_NATIVE_ID, PROVIDER_ID))
                    .thenReturn(Optional.empty());
            when(pullRequestRepository.findById(PR_ID)).thenReturn(Optional.of(pr));
            when(commentRepository.save(any(PullRequestReviewComment.class)))
                    .thenAnswer(inv -> inv.getArgument(0, PullRequestReviewComment.class));

            var data = buildDiffNoteData("src/Foo.ts", null, null, 42, null, "head-sha", "base-sha", null);
            var context = new GitLabPullRequestReviewCommentProcessor.CommentContext(
                    thread, pr, null, provider, null, null, SCOPE_ID, true, null);
            processor.findOrCreateComment(data, context);

            ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
            verify(eventPublisher).publishEvent(captor.capture());
            assertThat(captor.getValue()).isInstanceOf(ScmDomainEvent.ReviewCommentCreated.class);
        }

        @Test
        void shouldSkipWhenNoteGlobalIdCannotBeParsed() {
            var data = new GitLabPullRequestReviewCommentProcessor.DiffNoteData(
                    "not-a-gid", "body", "https://example", "p", 1, null, null, null, null, null, null, null, null);
            var context = new GitLabPullRequestReviewCommentProcessor.CommentContext(
                    thread, pr, null, provider, null, null, SCOPE_ID, true, null);

            PullRequestReviewComment saved = processor.findOrCreateComment(data, context);

            assertThat(saved).isNull();
            verify(commentRepository, never()).save(any());
            verify(eventPublisher, never()).publishEvent(any());
        }

        @Test
        void shouldNotMoveADiffNoteStoredUnderAnotherMergeRequest() {
            PullRequest other = new PullRequest();
            other.setId(PR_ID + 1);
            PullRequestReviewComment stored = new PullRequestReviewComment();
            stored.setPullRequest(other);
            when(commentRepository.findForUpdateByNativeIdAndProviderId(NOTE_NATIVE_ID, PROVIDER_ID))
                    .thenReturn(Optional.of(stored));

            var data = buildDiffNoteData("src/Foo.ts", null, null, 42, null, "head-sha", "base-sha", null);
            var context = new GitLabPullRequestReviewCommentProcessor.CommentContext(
                    thread, pr, null, provider, null, null, SCOPE_ID, true, null);

            assertThat(processor.findOrCreateComment(data, context)).isNull();
            assertThat(stored.getPullRequest()).isSameAs(other);
            verify(commentRepository, never()).save(any());
        }
    }

    @Test
    void shouldCorrectReplyParentFromAuthoritativeDiscussionRead() {
        var stored = new PullRequestReviewComment();
        stored.setPullRequest(pr);
        stored.setThread(thread);
        var root = new PullRequestReviewComment();
        root.setId(77L);
        when(commentRepository.findForUpdateByNativeIdAndProviderId(NOTE_NATIVE_ID, PROVIDER_ID))
                .thenReturn(Optional.of(stored));
        when(pullRequestRepository.findById(PR_ID)).thenReturn(Optional.of(pr));
        when(commentRepository.save(any(PullRequestReviewComment.class)))
                .thenAnswer(inv -> inv.getArgument(0, PullRequestReviewComment.class));
        var data = buildDiffNoteData("src/Foo.ts", null, null, 42, null, "head-sha", "base-sha", null);
        var authoritative = new GitLabPullRequestReviewCommentProcessor.CommentContext(
                thread, pr, null, provider, root, null, SCOPE_ID, true, null);

        assertThat(processor.findOrCreateComment(data, authoritative)).isSameAs(stored);
        assertThat(stored.getInReplyTo()).isSameAs(root);
        var webhook = new GitLabPullRequestReviewCommentProcessor.CommentContext(
                thread, pr, null, provider, null, null, SCOPE_ID, false, null);
        processor.findOrCreateComment(data, webhook);
        assertThat(stored.getInReplyTo()).isSameAs(root);
    }

    /** A diff note stored with no author, or under its editor, takes GitLab's author on the next sync (#6206). */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldTakeGitLabsAuthorOnTheNextSync(boolean storedUnderTheEditor) {
        var stored = new PullRequestReviewComment();
        stored.setPullRequest(pr);
        stored.setThread(thread);
        stored.setBody("body");
        if (storedUnderTheEditor) stored.setAuthor(user(301L));
        when(commentRepository.findForUpdateByNativeIdAndProviderId(NOTE_NATIVE_ID, PROVIDER_ID))
                .thenReturn(Optional.of(stored));
        when(pullRequestRepository.findById(PR_ID)).thenReturn(Optional.of(pr));
        when(commentRepository.save(any(PullRequestReviewComment.class)))
                .thenAnswer(inv -> inv.getArgument(0, PullRequestReviewComment.class));
        User author = user(300L);
        var sync = new GitLabPullRequestReviewCommentProcessor.CommentContext(
                thread, pr, author, provider, null, null, SCOPE_ID, true, null);

        processor.findOrCreateComment(
                buildDiffNoteData("src/Foo.ts", null, null, 42, null, "head-sha", "base-sha", null), sync);

        assertThat(stored.getAuthor()).isSameAs(author);
        verify(commentRepository).save(stored);
    }

    @Test
    void shouldKeepTheStoredAuthorWhenASyncNamesNone() {
        var stored = storedNote();
        User author = user(300L);
        stored.setAuthor(author);

        processor.findOrCreateComment(
                buildDiffNoteData("src/Foo.ts", null, null, 42, null, "head-sha", "base-sha", null),
                new GitLabPullRequestReviewCommentProcessor.CommentContext(
                        thread, pr, null, provider, null, null, SCOPE_ID, true, null));

        assertThat(stored.getAuthor()).isSameAs(author);
    }

    /**
     * An erasure that commits after the caller's check still stops the write: the processor checks GitLab's author ID
     * again, also when the author resolved to nobody (#6206).
     */
    @Test
    void shouldWriteNothingWhenTheAuthorIsErasedBeforeTheSave() {
        when(gitLabUserService.erased(PROVIDER_ID, 9_001L)).thenReturn(true);

        assertThat(processor.findOrCreateComment(
                        buildDiffNoteData("src/Foo.ts", null, null, 42, null, "head-sha", "base-sha", null),
                        new GitLabPullRequestReviewCommentProcessor.CommentContext(
                                thread, pr, null, provider, null, null, SCOPE_ID, true, 9_001L)))
                .isNull();

        verify(commentRepository).findNoteToWithhold(NOTE_NATIVE_ID, PROVIDER_ID);
        verify(commentRepository, never()).withhold(anyLong());
        verify(commentRepository, never()).save(any());
        verify(eventPublisher, never()).publishEvent(any());
    }

    /**
     * A note that an earlier release stored under its editor loses its words, author and review when GitLab names an
     * erased author, as their erasure could not find it. The editor's emptied review goes, and the row keeps its place
     * in the thread (#6206).
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldWithholdAStoredNoteWhenGitLabNamesAnErasedAuthor(boolean onAReview) {
        when(gitLabUserService.erased(PROVIDER_ID, 9_001L)).thenReturn(true);
        when(commentRepository.findNoteToWithhold(NOTE_NATIVE_ID, PROVIDER_ID))
                .thenReturn(Optional.of(noteToWithhold(onAReview ? 500L : null)));
        when(pullRequestRepository.findById(PR_ID)).thenReturn(Optional.of(pr));
        if (onAReview) when(reviewRepository.deleteEmptyCommented(500L)).thenReturn(1);
        var row = new PullRequestReviewComment();
        row.setId(40L);
        row.setPullRequest(pr);
        when(commentRepository.findByNativeIdAndProviderId(NOTE_NATIVE_ID, PROVIDER_ID))
                .thenReturn(Optional.of(row));

        assertThat(processor.findOrCreateComment(
                        buildDiffNoteData("src/Foo.ts", null, null, 42, null, "head-sha", "base-sha", null),
                        new GitLabPullRequestReviewCommentProcessor.CommentContext(
                                thread, pr, null, provider, null, null, SCOPE_ID, true, 9_001L)))
                .isSameAs(row);

        verify(commentRepository).withhold(40L);
        verify(commentRepository, never()).save(any());
        verify(reviewRepository, onAReview ? times(1) : never()).deleteEmptyCommented(500L);
        verify(eventPublisher, onAReview ? times(1) : never())
                .publishEvent(argThat((Object event) ->
                        event instanceof ScmDomainEvent.ReviewDeleted deleted && deleted.reviewId() == 500L));
        verify(eventPublisher)
                .publishEvent(argThat((Object event) -> event instanceof ScmDomainEvent.ReviewCommentAuthorCorrected c
                        && c.commentId() == 40L
                        && c.authorId() == null));
    }

    /** Instance-wide note ids cannot make the withheld row of another merge request a note of this one. */
    @Test
    void shouldNotHandOverTheWithheldRowOfAnotherMergeRequest() {
        when(gitLabUserService.erased(PROVIDER_ID, 9_001L)).thenReturn(true);
        PullRequest other = new PullRequest();
        other.setId(PR_ID + 1);
        var row = new PullRequestReviewComment();
        row.setPullRequest(other);
        when(commentRepository.findByNativeIdAndProviderId(NOTE_NATIVE_ID, PROVIDER_ID))
                .thenReturn(Optional.of(row));

        assertThat(processor.findOrCreateComment(
                        buildDiffNoteData("src/Foo.ts", null, null, 42, null, "head-sha", "base-sha", null),
                        new GitLabPullRequestReviewCommentProcessor.CommentContext(
                                thread, pr, null, provider, null, null, SCOPE_ID, true, 9_001L)))
                .isNull();
    }

    /**
     * A note that an earlier release stored under its editor leaves the editor's synthetic review when it takes its
     * author: it joins the author's review, or none for a reply, and the editor's review goes when it is empty.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldMoveACorrectedNoteOffTheEditorsReview(boolean reply) {
        var stored = storedNote();
        stored.setAuthor(user(301L));
        var editorsReview = review(500L);
        editorsReview.addComment(stored);
        PullRequestReview authorsReview = null;
        if (!reply) {
            authorsReview = review(501L);
            when(reviewRepository.findById(501L)).thenReturn(Optional.of(authorsReview));
        }
        User author = user(300L);
        when(reviewRepository.deleteEmptyCommented(500L)).thenReturn(1);

        processor.findOrCreateComment(
                buildDiffNoteData("src/Foo.ts", null, null, 42, null, "head-sha", "base-sha", null),
                new GitLabPullRequestReviewCommentProcessor.CommentContext(
                        thread, pr, author, provider, null, authorsReview, SCOPE_ID, true, null));

        assertThat(stored.getAuthor()).isSameAs(author);
        assertThat(stored.getReview()).isSameAs(authorsReview);
        verify(reviewRepository).deleteEmptyCommented(500L);
        verify(eventPublisher)
                .publishEvent(argThat((Object event) ->
                        event instanceof ScmDomainEvent.ReviewDeleted deleted && deleted.reviewId() == 500L));
        verify(eventPublisher)
                .publishEvent(argThat((Object event) -> event instanceof ScmDomainEvent.ReviewCommentAuthorCorrected c
                        && Objects.equals(c.authorId(), 300L)));
    }

    @Test
    void shouldKeepTheReviewWhenTheAuthorStays() {
        var stored = storedNote();
        User author = user(300L);
        stored.setAuthor(author);
        var authorsReview = review(501L);
        authorsReview.addComment(stored);
        when(reviewRepository.findById(501L)).thenReturn(Optional.of(authorsReview));

        processor.findOrCreateComment(
                buildDiffNoteData("src/Foo.ts", null, null, 42, null, "head-sha", "base-sha", null),
                new GitLabPullRequestReviewCommentProcessor.CommentContext(
                        thread, pr, author, provider, null, authorsReview, SCOPE_ID, true, null));

        assertThat(stored.getReview()).isSameAs(authorsReview);
        verify(reviewRepository, never()).deleteEmptyCommented(anyLong());
        verify(eventPublisher, never()).publishEvent(any(ScmDomainEvent.ReviewCommentAuthorCorrected.class));
    }

    // Helpers

    /** A stored diff note of this merge request, which the processor saves as it is. */
    private PullRequestReviewComment storedNote() {
        var stored = new PullRequestReviewComment();
        stored.setPullRequest(pr);
        stored.setThread(thread);
        stored.setBody("old body");
        when(commentRepository.findForUpdateByNativeIdAndProviderId(NOTE_NATIVE_ID, PROVIDER_ID))
                .thenReturn(Optional.of(stored));
        when(pullRequestRepository.findById(PR_ID)).thenReturn(Optional.of(pr));
        when(commentRepository.save(any(PullRequestReviewComment.class)))
                .thenAnswer(inv -> inv.getArgument(0, PullRequestReviewComment.class));
        return stored;
    }

    private static NoteToWithhold noteToWithhold(@Nullable Long reviewId) {
        return new NoteToWithhold() {
            @Override
            public long getId() {
                return 40L;
            }

            @Override
            public long getPullRequestId() {
                return PR_ID;
            }

            @Override
            public @Nullable Long getReviewId() {
                return reviewId;
            }
        };
    }

    private static PullRequestReview review(long id) {
        var review = new PullRequestReview();
        review.setId(id);
        review.setState(PullRequestReview.State.COMMENTED);
        return review;
    }

    private static User user(long id) {
        User user = new User();
        user.setId(id);
        return user;
    }

    private static GitLabPullRequestReviewCommentProcessor.DiffNoteData buildDiffNoteData(
            @Nullable String newPath,
            @Nullable String oldPath,
            @Nullable String filePath,
            @Nullable Integer newLine,
            @Nullable Integer oldLine,
            @Nullable String headSha,
            @Nullable String baseSha,
            @Nullable String startSha) {
        return new GitLabPullRequestReviewCommentProcessor.DiffNoteData(
                NOTE_GLOBAL_ID,
                "body",
                "https://example.com/note",
                filePath,
                newLine,
                oldLine,
                newPath,
                oldPath,
                headSha,
                baseSha,
                startSha,
                Instant.parse("2024-01-15T10:00:00Z"),
                Instant.parse("2024-01-15T10:00:00Z"));
    }
}
