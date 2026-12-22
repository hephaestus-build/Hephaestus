package de.tum.cit.aet.hephaestus.mentor.scm.gitlab.issuecomment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.inbox.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.delivery.scm.gitlab.workspace.GitLabCommentReplySink;
import de.tum.cit.aet.hephaestus.reviews.events.BotCommandReceivedEvent;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmPullRequestItems;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabWebhookContextResolver;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.dto.GitLabWebhookProject;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.dto.GitLabWebhookUser;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issuecomment.GitLabIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issuecomment.dto.GitLabNoteEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issuecomment.dto.GitLabNoteEventDTO.EmbeddedIssue;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issuecomment.dto.GitLabNoteEventDTO.EmbeddedMergeRequest;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issuecomment.dto.GitLabNoteEventDTO.NoteAttributes;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabMergeRequestReadiness;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequestreview.GitLabReviewReconciler;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequestreviewcomment.GitLabDiffNoteWebhookProcessor;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.io.IOException;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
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
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("unit")
class GitLabNoteMessageHandlerTest extends BaseUnitTest {

    private static final String PROJECT_PATH = "hephaestustest/demo-repository";
    private static final String EVENT_SUBJECT = "gitlab.?connection.7.note";

    @Mock
    private GitLabIssueCommentProcessor issueCommentProcessor;

    @Mock
    private GitLabDiffNoteWebhookProcessor diffNoteProcessor;

    @Mock
    private GitLabMergeRequestReadiness mergeRequestReadiness;

    @Mock
    private GitLabWebhookContextResolver contextResolver;

    @Mock
    private EventPayloadDeserializer deserializer;

    @Mock
    private GitLabUserService userService;

    @Mock
    private GitLabReviewReconciler reviewReconciler;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private ScmPullRequestItems pullRequestItems;

    private TransactionTemplate transactionTemplate;
    private GitLabNoteMessageHandler handler;

    @BeforeEach
    void setUp() {
        transactionTemplate = mock(TransactionTemplate.class);
        lenient()
                .doAnswer(invocation -> {
                    @SuppressWarnings("unchecked")
                    Consumer<TransactionStatus> callback = invocation.getArgument(0);
                    callback.accept(null);
                    return null;
                })
                .when(transactionTemplate)
                .executeWithoutResult(any());

        handler = new GitLabNoteMessageHandler(
                issueCommentProcessor,
                diffNoteProcessor,
                mergeRequestReadiness,
                contextResolver,
                userService,
                reviewReconciler,
                deserializer,
                transactionTemplate,
                eventPublisher,
                pullRequestItems);

        lenient()
                .when(contextResolver.resolve(eq(PROJECT_PATH), any(), any()))
                .thenReturn(ProcessingContext.forWebhook(1L, setupRepository(), "create", IdentityProviderType.GITLAB));
    }

    @Test
    void key_returnsNote() {
        assertThat(handler.key().eventType()).isEqualTo("note");
    }

    @Nested
    class NoteRouting {

        @Test
        void issueNoteUsesTheResolvedIssue() throws IOException {
            GitLabNoteEventDTO event = createIssueNoteEvent("create", false, false, false);

            var parent = new Issue();
            when(issueCommentProcessor.resolveParent(eq(event), any())).thenReturn(parent);
            ProviderEvent msg = mockMessage(event);
            handler.onMessage(msg);

            verify(issueCommentProcessor).processNote(eq(event), eq(parent), any(ProcessingContext.class));
        }

        @Test
        void generalNoteUsesTheResolvedMergeRequest() throws IOException {
            GitLabNoteEventDTO event = createMergeRequestNoteEvent("create", false, false, null);

            var parent = new PullRequest();
            when(issueCommentProcessor.resolveParent(eq(event), any())).thenReturn(parent);
            ProviderEvent msg = mockMessage(event);
            handler.onMessage(msg);

            verify(issueCommentProcessor).processNote(eq(event), eq(parent), any(ProcessingContext.class));
        }

        @Test
        void shouldNotWriteWhenTheParentCannotBeResolved() throws IOException {
            GitLabNoteEventDTO event = createMergeRequestNoteEvent("create", false, false, null);
            ProcessingContext context = new ProcessingContext(
                    1L, null, null, null, Instant.now(), "test", "create", DataSource.WEBHOOK, null);
            when(contextResolver.resolve(eq(PROJECT_PATH), any(), any())).thenReturn(context);

            handler.onMessage(mockMessage(event));

            verify(issueCommentProcessor, never()).processNote(any(), any(), any());
        }

        @Test
        void shouldRouteAnInlineNoteToTheDiffProcessor() throws IOException {
            GitLabNoteEventDTO event = createMergeRequestNoteEvent("create", false, false, new Object());

            when(issueCommentProcessor.resolveParent(eq(event), any())).thenReturn(new PullRequest());
            ProviderEvent msg = mockMessage(event);
            handler.onMessage(msg);

            verify(diffNoteProcessor).processDiffNote(eq(event), any());
            verify(issueCommentProcessor, never()).processNote(any(), any(), any());
        }

        @Test
        void commitNote_isSkipped() throws IOException {
            GitLabNoteEventDTO event = createCommitNoteEvent();

            ProviderEvent msg = mockMessage(event);
            handler.onMessage(msg);

            verify(issueCommentProcessor, never()).processNote(any(), any(), any());
        }
    }

    @Nested
    class NoteFiltering {

        @Test
        void systemNote_isSkipped() throws IOException {
            GitLabNoteEventDTO event = createIssueNoteEvent("create", true, false, false);

            ProviderEvent msg = mockMessage(event);
            handler.onMessage(msg);

            verify(issueCommentProcessor, never()).processNote(any(), any(), any());
            verify(contextResolver, never()).resolve(any(), any(), any());
        }

        @ParameterizedTest
        @ValueSource(strings = {"approved this merge request", "unapproved this merge request", "requested changes"})
        void shouldRecordAReviewDecisionSystemNoteOnAMergeRequest(String body) throws IOException {
            GitLabNoteEventDTO event = createMergeRequestSystemNote(body);
            Repository repository = setupRepository();
            User author = new User();
            author.setNativeId(90001L);
            author.setLogin("ab12cde");
            PullRequest mergeRequest = new PullRequest();
            mergeRequest.setNativeId(334047L);
            mergeRequest.setProviderId(repository.getProviderId());
            when(userService.findOrCreateUser(any(GitLabWebhookUser.class), eq(1L)))
                    .thenReturn(author);
            when(issueCommentProcessor.resolveParent(eq(event), any())).thenReturn(mergeRequest);

            handler.onMessage(mockMessage(event));

            verify(reviewReconciler)
                    .recordSystemNote(
                            eq(mergeRequest),
                            eq(author),
                            eq(new GitLabReviewReconciler.SystemNote(
                                    body, Instant.parse("2026-01-31T18:03:37Z"), "gid://gitlab/Note/4406174", true)),
                            eq(repository.getProviderId()));
            verify(issueCommentProcessor, never()).processNote(any(), any(), any());
        }

        @Test
        void shouldStillSkipASystemNoteThatIsNotAReviewDecision() throws IOException {
            GitLabNoteEventDTO event = createMergeRequestNoteEvent("create", true, false, null);

            handler.onMessage(mockMessage(event));

            verify(reviewReconciler, never()).recordSystemNote(any(), any(), any(), any());
            verify(issueCommentProcessor, never()).processNote(any(), any(), any());
        }

        @Test
        void internalNote_recordsOnlyItsPresence() throws IOException {
            GitLabNoteEventDTO event = createIssueNoteEvent("create", false, true, false);
            when(issueCommentProcessor.resolveParent(eq(event), any())).thenReturn(new Issue());

            ProviderEvent msg = mockMessage(event);
            handler.onMessage(msg);

            verify(issueCommentProcessor, never()).processNote(any(), any(), any());
            verify(issueCommentProcessor).recordInternalNote(any(), any());
        }

        @Test
        void noteOnConfidentialIssue_isSkipped() throws IOException {
            GitLabNoteEventDTO event = createIssueNoteEvent("create", false, false, true);

            ProviderEvent msg = mockMessage(event);
            handler.onMessage(msg);

            verify(issueCommentProcessor, never()).processNote(any(), any(), any());
            verify(contextResolver, never()).resolve(any(), any(), any());
        }
    }

    @Nested
    class PayloadValidation {

        @Test
        void missingObjectAttributes_skipsProcessing() throws IOException {
            GitLabNoteEventDTO event =
                    new GitLabNoteEventDTO("note", "note", createUser(), createProject(), null, null, null);

            ProviderEvent msg = mockMessage(event);
            handler.onMessage(msg);

            verify(issueCommentProcessor, never()).processNote(any(), any(), any());
        }

        @Test
        void missingProject_skipsProcessing() throws IOException {
            NoteAttributes attrs = createNoteAttributes("Issue", "create", false, false, null);
            GitLabNoteEventDTO event =
                    new GitLabNoteEventDTO("note", "note", createUser(), null, attrs, createEmbeddedIssue(false), null);

            ProviderEvent msg = mockMessage(event);
            handler.onMessage(msg);

            verify(issueCommentProcessor, never()).processNote(any(), any(), any());
        }

        @Test
        void nonNoteSubject_rejected() throws IOException {
            ProviderEvent msg = mock(ProviderEvent.class);
            when(msg.subject()).thenReturn("gitlab.org.proj.issue");

            handler.onMessage(msg);

            verify(deserializer, never()).deserialize(any(), any());
            verify(issueCommentProcessor, never()).processNote(any(), any(), any());
        }
    }

    @Nested
    class ContextResolution {

        @Test
        void contextResolverReturnsNull_skipsProcessing() throws IOException {
            when(contextResolver.resolve(eq(PROJECT_PATH), any(), any())).thenReturn(null);
            GitLabNoteEventDTO event = createIssueNoteEvent("create", false, false, false);

            ProviderEvent msg = mockMessage(event);
            handler.onMessage(msg);

            verify(issueCommentProcessor, never()).processNote(any(), any(), any());
        }
    }

    @Nested
    class ReviewCommandNote {

        /** The merge request has a workspace item, so only the grammar can stop a publish. */
        @BeforeEach
        void workspaceItem() {
            PullRequest pullRequest = new PullRequest();
            pullRequest.setId(77L);
            pullRequest.setNativeId(334047L);
            pullRequest.setNumber(2);
            when(issueCommentProcessor.resolveParent(any(), any())).thenReturn(pullRequest);
            lenient()
                    .when(pullRequestItems.find(1L, 77L))
                    .thenReturn(Optional.of(new ItemRef(1L, 88L, new ItemKind("scm.pull_request"), 77L, null, null)));
        }

        @Test
        void shouldAskForAReviewWhenANewNoteIsExactlyTheCommand() throws IOException {
            var comment = new IssueComment();
            comment.setBody("/hephaestus review");
            when(issueCommentProcessor.processNote(any(), any(), any())).thenReturn(comment);
            handler.onMessage(mockMessage(createMergeRequestNote(" /Hephaestus Review \n")));

            var published = ArgumentCaptor.forClass(BotCommandReceivedEvent.class);
            verify(eventPublisher).publishEvent(published.capture());
            assertThat(published.getValue())
                    .isEqualTo(new BotCommandReceivedEvent(
                            IntegrationKind.GITLAB,
                            1L,
                            88L,
                            1L,
                            90001L,
                            4406174L,
                            GitLabCommentReplySink.address(334047L, "abc123def456")));
        }

        /** An erased person's note is stored nowhere, so their command asks for nothing (#6206). */
        @Test
        void shouldNotAskWhenAnErasedPersonSendsTheCommand() throws IOException {
            var comment = new IssueComment();
            comment.setBody("/hephaestus review");
            when(issueCommentProcessor.processNote(any(), any(), any())).thenReturn(comment);
            when(userService.erased(1L, 90001L)).thenReturn(true);

            handler.onMessage(mockMessage(createMergeRequestNote("/hephaestus review")));

            verify(eventPublisher, never()).publishEvent(any(BotCommandReceivedEvent.class));
        }

        @ParameterizedTest
        @ValueSource(strings = {"/hephaestus review please check the tests", "/hephaestus help", "/hephaestus"})
        void shouldNotAskWhenTheNoteSaysAnythingElse(String body) throws IOException {
            var comment = new IssueComment();
            comment.setBody(body);
            when(issueCommentProcessor.processNote(any(), any(), any())).thenReturn(comment);
            handler.onMessage(mockMessage(createMergeRequestNote(body)));

            verify(eventPublisher, never()).publishEvent(any(BotCommandReceivedEvent.class));
            verify(issueCommentProcessor).processNote(any(), any(), any());
        }
    }

    private Repository setupRepository() {
        Repository repo = new Repository();
        repo.setId(-246765L);
        repo.setNativeId(246765L);
        repo.setNameWithOwner(PROJECT_PATH);
        IdentityProvider provider = new IdentityProvider();
        provider.setId(1L);
        repo.setProviderId(Objects.requireNonNull(provider.getId()));
        return repo;
    }

    private GitLabNoteEventDTO createIssueNoteEvent(
            String action, boolean system, boolean internal, boolean confidentialIssue) {
        NoteAttributes attrs = createNoteAttributes("Issue", action, system, internal, null);
        return new GitLabNoteEventDTO(
                "note",
                internal ? "confidential_note" : "note",
                createUser(),
                createProject(),
                attrs,
                createEmbeddedIssue(confidentialIssue),
                null);
    }

    private GitLabNoteEventDTO createMergeRequestNoteEvent(
            String action, boolean system, boolean internal, @Nullable Object position) {
        NoteAttributes attrs = createNoteAttributes("MergeRequest", action, system, internal, position);
        return new GitLabNoteEventDTO(
                "note", "note", createUser(), createProject(), attrs, null, createEmbeddedMergeRequest());
    }

    private GitLabNoteEventDTO createMergeRequestSystemNote(String body) {
        NoteAttributes attrs = new NoteAttributes(
                4406174L,
                body,
                "MergeRequest",
                true,
                false,
                null,
                "create",
                "https://gitlab.lrz.de/hephaestustest/demo-repository/-/merge_requests/2#note_4406174",
                "2026-01-31 19:03:37 +0100",
                "2026-01-31 19:03:37 +0100",
                "abc123def456",
                null,
                90001L,
                334047L,
                246765L);
        return new GitLabNoteEventDTO(
                "note", "note", createUser(), createProject(), attrs, null, createEmbeddedMergeRequest());
    }

    private GitLabNoteEventDTO createMergeRequestNote(String body) {
        NoteAttributes attrs = new NoteAttributes(
                4406174L,
                body,
                "MergeRequest",
                false,
                false,
                null,
                "create",
                "https://gitlab.lrz.de/hephaestustest/demo-repository/-/merge_requests/2#note_4406174",
                "2026-01-31 19:03:37 +0100",
                "2026-01-31 19:03:37 +0100",
                "abc123def456",
                null,
                90001L,
                334047L,
                246765L);
        return new GitLabNoteEventDTO(
                "note", "note", createUser(), createProject(), attrs, null, createEmbeddedMergeRequest());
    }

    private GitLabNoteEventDTO createCommitNoteEvent() {
        NoteAttributes attrs = createNoteAttributes("Commit", "create", false, false, null);
        return new GitLabNoteEventDTO("note", "note", createUser(), createProject(), attrs, null, null);
    }

    private NoteAttributes createNoteAttributes(
            String noteableType, String action, boolean system, boolean internal, @Nullable Object position) {
        return new NoteAttributes(
                4406174L,
                "Test note body",
                noteableType,
                system,
                internal,
                position,
                action,
                "https://gitlab.lrz.de/hephaestustest/demo-repository/-/issues/5#note_4406174",
                "2026-01-31 19:03:37 +0100",
                "2026-01-31 19:03:37 +0100",
                "abc123def456",
                null,
                90001L,
                "Issue".equals(noteableType) ? 422296L : 334047L,
                246765L);
    }

    private EmbeddedIssue createEmbeddedIssue(boolean confidential) {
        return new EmbeddedIssue(
                422296L,
                5,
                "Feature: Add user authentication",
                "Implement OAuth2 authentication flow",
                "opened",
                confidential,
                "https://gitlab.lrz.de/hephaestustest/demo-repository/-/issues/5",
                "2026-01-31 19:03:35 +0100",
                "2026-01-31 19:03:35 +0100",
                90001L,
                246765L);
    }

    private EmbeddedMergeRequest createEmbeddedMergeRequest() {
        return new EmbeddedMergeRequest(
                334047L,
                2,
                "Implement OAuth authentication",
                "This MR implements OAuth2 authentication.\n\nCloses #5",
                "opened",
                false,
                "feature/oauth",
                "main",
                "https://gitlab.lrz.de/hephaestustest/demo-repository/-/merge_requests/2",
                "2026-01-31 19:03:54 +0100",
                "2026-01-31 19:03:56 +0100",
                null,
                90001L,
                246765L);
    }

    private GitLabWebhookUser createUser() {
        return new GitLabWebhookUser(
                90001L,
                "ab12cde",
                "Muster, Max (Erika)",
                "https://gitlab.lrz.de/uploads/-/system/user/avatar/90001/avatar.png",
                null);
    }

    private GitLabWebhookProject createProject() {
        return new GitLabWebhookProject(
                246765L, "demo-repository", "https://gitlab.lrz.de/hephaestustest/demo-repository", PROJECT_PATH);
    }

    private ProviderEvent mockMessage(GitLabNoteEventDTO event) throws IOException {
        ProviderEvent msg = mock(ProviderEvent.class);
        when(msg.subject()).thenReturn(EVENT_SUBJECT);
        when(deserializer.deserialize(msg, GitLabNoteEventDTO.class)).thenReturn(event);
        return msg;
    }
}
