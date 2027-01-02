package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks;

import static de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt.handle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabDeliveries;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWebhookContextResolver;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookLabel;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookUser;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabDiscussionSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabClosingIssueClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabHeadPipeline;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestReadiness;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestReadinessReader;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.dto.GitLabMergeRequestEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("unit")
class GitLabMergeRequestEventHandlerTest extends BaseUnitTest {

    private static final String PROJECT_PATH = "gitlab-org/gitlab";

    @Mock
    private GitLabMergeRequestProcessor mergeRequestProcessor;

    @Mock
    private GitLabMergeRequestReadiness readiness;

    @Mock
    private GitLabWebhookContextResolver contextResolver;

    @Mock
    private GitLabClosingIssueClient closingIssueClient;

    @Mock
    private GitLabMergeRequestReadinessReader readinessReader;

    @Mock
    private GitLabDiscussionSyncService discussionSyncService;

    @Mock
    private GitLabDeliveries deliveries;

    private TransactionTemplate transactionTemplate;
    private GitLabMergeRequestEventHandler handler;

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
        lenient().when(transactionTemplate.execute(any())).thenAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(mock(TransactionStatus.class));
        });

        handler = new GitLabMergeRequestEventHandler(
                mergeRequestProcessor,
                readiness,
                contextResolver,
                closingIssueClient,
                readinessReader,
                discussionSyncService,
                transactionTemplate,
                deliveries);

        var originalRead = new GitLabProjectAdmission.ProjectRead(
                new GitLabProjectAdmission.ConnectionRead(
                        new ConnectionFencingToken(1L, IntegrationKind.GITLAB, 0L, 0L),
                        1L,
                        1L,
                        "https://gitlab.example",
                        "org",
                        Map.of()),
                1L,
                278964L,
                1L);
        lenient().when(contextResolver.capture(any(ProcessingContext.class))).thenReturn(Optional.of(originalRead));
        lenient()
                .when(contextResolver.mayStillWrite(any(ProcessingContext.class), any()))
                .thenReturn(true);
        lenient()
                .when(mergeRequestProcessor.storedVersion(any(), anyInt(), anyLong()))
                .thenReturn(Optional.of(new GitLabMergeRequestProcessor.StoredVersion(999555L, "abc123", null)));

        // Default: context resolver returns a valid context
        lenient()
                .when(contextResolver.contextFor(eq(PROJECT_PATH), any(), any()))
                .thenReturn(Optional.of(ProcessingContext.forWebhook(1L, setupRepository(), "open")));
    }

    @Test
    void key_returnsMergeRequest() {
        assertThat(handler.eventName()).isEqualTo("merge_request");
    }

    @Nested
    class ActionRouting {

        @Test
        void openAction_routesToProcess() {
            GitLabMergeRequestEventDTO event = createEvent("open", "opened", false);
            setupRepository();

            handle(handler, event);

            verify(mergeRequestProcessor).process(eq(event), any(ProcessingContext.class));
            verify(mergeRequestProcessor, never()).processClosed(any(), any());
            verify(mergeRequestProcessor, never()).processReopened(any(), any());
            verify(mergeRequestProcessor, never()).processMerged(any(), any());
            verify(mergeRequestProcessor, never()).processApproved(any(), any());
            verify(mergeRequestProcessor, never()).processUnapproved(any(), any());
        }

        @Test
        void shouldDateTheEventByWhenTheInboxStoredItWhenItArrivesThroughTheStream() {
            GitLabMergeRequestEventDTO event = createEvent("update", "opened", false);
            setupRepository();
            ZonedDateTime storedAt = ZonedDateTime.parse("2026-01-31T18:05:00Z");

            TestEventAttempt.handle(handler, event, TestEventAttempt.receivedAt(storedAt.toInstant()));

            verify(mergeRequestProcessor)
                    .process(eq(event), argThat(context -> storedAt.toInstant().equals(context.observedAt())));
        }

        @Test
        void updateAction_routesToProcess() {
            GitLabMergeRequestEventDTO event = createEvent("update", "opened", false);
            setupRepository();

            handle(handler, event);

            verify(mergeRequestProcessor).process(eq(event), any(ProcessingContext.class));
        }

        @Test
        void shouldReadTheIssuesAnUpdatedMergeRequestClosesAfterStoringTheEvent() {
            // The event stores updated_at, the moment the sync later compares against, so the links
            // it would read for this change are read here instead.
            GitLabMergeRequestEventDTO event = createEvent("update", "opened", false);
            setupRepository();
            var references = List.of(
                    new GitLabClosingIssueClient.IssueRef(1, 278964, 41),
                    new GitLabClosingIssueClient.IssueRef(2, 278964, 42));
            when(closingIssueClient.closesIssues(1L, 278964L, 5)).thenReturn(references);

            handle(handler, event);

            var context = ArgumentCaptor.forClass(ProcessingContext.class);
            verify(mergeRequestProcessor)
                    .replaceClosingIssues(anyLong(), any(), eq(5), eq(references), any(), context.capture());
            assertThat(context.getValue().isSync()).isFalse();
        }

        @Test
        void shouldLeaveTheLinksAloneWhenTheRouteCouldNotBeRead() {
            GitLabMergeRequestEventDTO event = createEvent("open", "opened", false);
            setupRepository();
            when(closingIssueClient.closesIssues(1L, 278964L, 5)).thenReturn(null);

            handle(handler, event);

            verify(mergeRequestProcessor, never())
                    .replaceClosingIssues(anyLong(), any(), anyInt(), any(), any(), any());
        }

        @Test
        void shouldNotReadTheLinksForAnApprovalEvent() {
            GitLabMergeRequestEventDTO event = createEvent("approved", "opened", false);
            setupRepository();

            handle(handler, event);

            verify(closingIssueClient, never()).closesIssues(any(), anyLong(), anyInt());
        }

        @Test
        void capturesTheOpeningHeadAfterItsDiffBaseIsStored() {
            var event = createEvent("open", "opened", false);
            var facts = facts();
            when(readinessReader.read(eq(1L), anyString(), eq(5))).thenReturn(facts);

            handle(handler, event);

            var order = inOrder(readiness, deliveries);
            order.verify(readiness).applyReadiness(any(), eq(5), eq(facts), any(), any());
            order.verify(deliveries).merge(any(), eq(event), any(), any());
        }

        @Test
        void shouldRecordWhatGitLabSaysAboutTheMergeRequestAfterAnApproval() {
            GitLabMergeRequestEventDTO event = createEvent("approved", "opened", false);
            setupRepository();
            GitLabMergeRequestReadinessReader.Facts facts = facts();
            when(readinessReader.read(eq(1L), anyString(), eq(5))).thenReturn(facts);

            handle(handler, event);

            verify(readiness).applyReadiness(any(), eq(5), eq(facts), any(), any());
        }

        @Test
        void shouldRecordWhoMergedTheMergeRequestAfterItsMergeHook() {
            GitLabMergeRequestEventDTO event = createEvent("merge", "merged", false);
            setupRepository();
            GitLabMergeRequestReadinessReader.Facts facts = facts();
            when(readinessReader.read(eq(1L), anyString(), eq(5))).thenReturn(facts);

            handle(handler, event);

            InOrder order = inOrder(readinessReader, readiness, mergeRequestProcessor);
            order.verify(readinessReader).read(eq(1L), anyString(), eq(5));
            order.verify(readiness).applyTerminalFacts(any(), eq(5), eq(facts));
            order.verify(readiness).applyReadiness(any(), eq(5), eq(facts), any(), any());
            order.verify(mergeRequestProcessor).offerMerge(any(), eq(5), any());
            verify(closingIssueClient, never()).closesIssues(any(), anyLong(), anyInt());
        }

        @Test
        void shouldStillOfferTheMergeWhenGitLabCouldNotBeRead() {
            GitLabMergeRequestEventDTO event = createEvent("merge", "merged", false);
            setupRepository();
            when(readinessReader.read(eq(1L), anyString(), eq(5))).thenReturn(null);

            handle(handler, event);

            verify(readiness, never()).applyTerminalFacts(any(), anyInt(), any());
            verify(mergeRequestProcessor).offerMerge(any(), eq(5), any());
        }

        @Test
        void shouldOfferNoMergeOnceTheDeliveryMayNoLongerWrite() {
            GitLabMergeRequestEventDTO event = createEvent("merge", "merged", false);
            setupRepository();
            when(readinessReader.read(eq(1L), anyString(), eq(5))).thenReturn(facts());
            when(contextResolver.mayStillWrite(any(ProcessingContext.class), any()))
                    .thenReturn(false);

            handle(handler, event);

            verify(readiness, never()).applyTerminalFacts(any(), anyInt(), any());
            verify(mergeRequestProcessor, never()).offerMerge(any(), anyInt(), any());
        }

        @Test
        void shouldRecordNothingWhenGitLabCouldNotBeRead() {
            GitLabMergeRequestEventDTO event = createEvent("update", "opened", false);
            setupRepository();
            when(readinessReader.read(eq(1L), anyString(), eq(5))).thenReturn(null);

            handle(handler, event);

            verify(readiness, never()).applyReadiness(any(), anyInt(), any(), any(), any());
        }

        @Test
        void shouldRecordNothingOnceTheDeliveryMayNoLongerWrite() {
            GitLabMergeRequestEventDTO event = createEvent("update", "opened", false);
            setupRepository();
            when(readinessReader.read(eq(1L), anyString(), eq(5))).thenReturn(facts());
            when(closingIssueClient.closesIssues(1L, 278964L, 5))
                    .thenReturn(List.of(new GitLabClosingIssueClient.IssueRef(1, 278964, 41)));
            when(contextResolver.mayStillWrite(any(ProcessingContext.class), any()))
                    .thenReturn(false);

            handle(handler, event);

            verify(readiness, never()).applyReadiness(any(), anyInt(), any(), any(), any());
            verify(mergeRequestProcessor, never())
                    .replaceClosingIssues(anyLong(), any(), anyInt(), any(), any(), any());
        }

        @ParameterizedTest
        @CsvSource({"update, opened", "merge, merged", "approved, opened"})
        void shouldReadAndWriteNothingAfterAHookWhoseNumberHoldsAnotherMergeRequest(String action, String state) {
            // The processor refused the webhook: the row at its number is another merge request's (#6210).
            GitLabMergeRequestEventDTO event = createEvent(action, state, false);
            setupRepository();
            when(mergeRequestProcessor.storedVersion(any(), eq(5), eq(999555L))).thenReturn(Optional.empty());

            handle(handler, event);

            verifyNoInteractions(readinessReader, closingIssueClient, discussionSyncService, readiness);
            verify(mergeRequestProcessor, never()).offerMerge(any(), anyInt(), any());
            verify(mergeRequestProcessor, never())
                    .replaceClosingIssues(anyLong(), any(), anyInt(), any(), any(), any());
        }

        @Test
        void shouldNotOfferTheReplacementWhenTheNumberChangesHandsDuringTheRead() {
            var event = createEvent("merge", "merged", false);
            setupRepository();
            when(mergeRequestProcessor.storedVersion(any(), eq(5), eq(999555L)))
                    .thenReturn(Optional.of(new GitLabMergeRequestProcessor.StoredVersion(999555L, "abc123", null)))
                    .thenReturn(Optional.empty());
            when(readinessReader.read(eq(1L), anyString(), eq(5))).thenReturn(facts());

            handle(handler, event);

            verify(readinessReader).read(eq(1L), anyString(), eq(5));
            verifyNoInteractions(readiness);
            verify(mergeRequestProcessor, never()).offerMerge(any(), anyInt(), any());
        }

        @Test
        void shouldNotReadTheMergeRequestAfterItClosed() {
            GitLabMergeRequestEventDTO event = createEvent("close", "closed", false);
            setupRepository();

            handle(handler, event);

            verify(readinessReader, never()).read(any(), anyString(), anyInt());
        }

        private GitLabMergeRequestReadinessReader.Facts facts() {
            return new GitLabMergeRequestReadinessReader.Facts(
                    278964L,
                    1L,
                    "opened",
                    Instant.parse("2026-09-30T10:00:00Z"),
                    "abc123",
                    true,
                    "MERGEABLE",
                    true,
                    GitLabHeadPipeline.NO_PIPELINE,
                    List.of(),
                    List.of(),
                    GitLabMergeRequestReadinessReader.Merge.UNKNOWN,
                    null);
        }

        static Stream<Arguments> lifecycleActions() {
            BiConsumer<GitLabMergeRequestProcessor, GitLabMergeRequestEventDTO> closed =
                    (processor, event) -> processor.processClosed(eq(event), any(ProcessingContext.class));
            BiConsumer<GitLabMergeRequestProcessor, GitLabMergeRequestEventDTO> reopened =
                    (processor, event) -> processor.processReopened(eq(event), any(ProcessingContext.class));
            BiConsumer<GitLabMergeRequestProcessor, GitLabMergeRequestEventDTO> merged =
                    (processor, event) -> processor.processMerged(eq(event), any(ProcessingContext.class));
            BiConsumer<GitLabMergeRequestProcessor, GitLabMergeRequestEventDTO> approved =
                    (processor, event) -> processor.processApproved(eq(event), any(ProcessingContext.class));
            BiConsumer<GitLabMergeRequestProcessor, GitLabMergeRequestEventDTO> unapproved =
                    (processor, event) -> processor.processUnapproved(eq(event), any(ProcessingContext.class));
            return Stream.of(
                    arguments("close", "closed", closed),
                    arguments("reopen", "opened", reopened),
                    arguments("merge", "merged", merged),
                    arguments("approved", "opened", approved),
                    arguments("approval", "opened", approved),
                    arguments("unapproved", "opened", unapproved),
                    arguments("unapproval", "opened", unapproved));
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("lifecycleActions")
        void shouldHandALifecycleActionToItsOwnStepWhenTheHookArrives(
                String action,
                String state,
                BiConsumer<GitLabMergeRequestProcessor, GitLabMergeRequestEventDTO> expectedStep) {
            GitLabMergeRequestEventDTO event = createEvent(action, state, false);
            setupRepository();

            handle(handler, event);

            expectedStep.accept(verify(mergeRequestProcessor), event);
            verify(mergeRequestProcessor, never()).process(any(), any());
        }

        @Test
        void unknownAction_skipsProcessing() {
            GitLabMergeRequestEventDTO event = createEvent("unknown_action", "opened", false);
            setupRepository();

            handle(handler, event);

            verify(mergeRequestProcessor, never()).process(any(), any());
            verify(mergeRequestProcessor, never()).processClosed(any(), any());
            verify(mergeRequestProcessor, never()).processReopened(any(), any());
            verify(mergeRequestProcessor, never()).processMerged(any(), any());
            verify(mergeRequestProcessor, never()).processApproved(any(), any());
            verify(mergeRequestProcessor, never()).processUnapproved(any(), any());
        }
    }

    @Nested
    class ConfidentialMergeRequests {

        @Test
        void confidentialMergeRequest_skipsProcessing() {
            var attrs = new GitLabMergeRequestEventDTO.ObjectAttributes(
                    999555L,
                    5,
                    "Secret MR",
                    "Confidential desc",
                    "opened",
                    "open",
                    "feature/secret",
                    "main",
                    false,
                    12345L,
                    null,
                    null,
                    "2024-01-15T10:00:00Z",
                    "2024-01-15T10:00:00Z",
                    null,
                    null,
                    "https://gitlab.com/gitlab-org/gitlab/-/merge_requests/5",
                    null,
                    null,
                    null,
                    null,
                    null);
            GitLabMergeRequestEventDTO event = new GitLabMergeRequestEventDTO(
                    "merge_request",
                    "confidential_merge_request",
                    createUser(),
                    createProject(),
                    attrs,
                    null,
                    null,
                    null,
                    null);

            handle(handler, event);

            verify(mergeRequestProcessor, never()).process(any(), any());
            verify(mergeRequestProcessor, never()).processClosed(any(), any());
            verify(mergeRequestProcessor, never()).processReopened(any(), any());
            verify(mergeRequestProcessor, never()).processMerged(any(), any());
            verify(mergeRequestProcessor, never()).processApproved(any(), any());
            verify(mergeRequestProcessor, never()).processUnapproved(any(), any());
        }
    }

    @Nested
    class PayloadValidation {

        @Test
        void missingObjectAttributes_skipsProcessing() {
            GitLabMergeRequestEventDTO event = new GitLabMergeRequestEventDTO(
                    "merge_request", "merge_request", createUser(), createProject(), null, null, null, null, null);

            handle(handler, event);

            verify(mergeRequestProcessor, never()).process(any(), any());
        }

        @Test
        void missingProject_skipsProcessing() {
            var attrs = new GitLabMergeRequestEventDTO.ObjectAttributes(
                    999555L,
                    5,
                    "Title",
                    "desc",
                    "opened",
                    "open",
                    "feature/branch",
                    "main",
                    false,
                    12345L,
                    null,
                    null,
                    "2024-01-15T10:00:00Z",
                    "2024-01-15T10:00:00Z",
                    null,
                    null,
                    "https://example.com",
                    null,
                    null,
                    null,
                    null,
                    null);
            GitLabMergeRequestEventDTO event = new GitLabMergeRequestEventDTO(
                    "merge_request", "merge_request", createUser(), null, attrs, null, null, null, null);

            handle(handler, event);

            verify(mergeRequestProcessor, never()).process(any(), any());
        }
    }

    @Nested
    class ContextResolution {

        @Test
        void contextResolverReturnsEmpty_skipsProcessing() {
            when(contextResolver.contextFor(eq(PROJECT_PATH), any(), any())).thenReturn(Optional.empty());
            GitLabMergeRequestEventDTO event = createEvent("open", "opened", false);

            handle(handler, event);

            verify(mergeRequestProcessor, never()).process(any(), any());
        }
    }

    private Project setupRepository() {
        Project repo = new Project();
        repo.setId(1L);
        repo.setNativeId(278964L);
        repo.setServerId(1L);
        repo.setPathWithNamespace(PROJECT_PATH);
        return repo;
    }

    private GitLabMergeRequestEventDTO createEvent(String action, String state, boolean confidential) {
        var attrs = new GitLabMergeRequestEventDTO.ObjectAttributes(
                999555L,
                5,
                "Add awesome feature",
                "This MR adds an awesome feature",
                state,
                action,
                "feature/awesome-feature",
                "main",
                false,
                12345L,
                null,
                null,
                "2024-01-15T10:00:00Z",
                "2024-01-15T10:00:00Z",
                null,
                null,
                "https://gitlab.com/gitlab-org/gitlab/-/merge_requests/5",
                null,
                null,
                null,
                null,
                null);
        return new GitLabMergeRequestEventDTO(
                "merge_request",
                confidential ? "confidential_merge_request" : "merge_request",
                createUser(),
                createProject(),
                attrs,
                List.of(new GitLabWebhookLabel(101L, "feature", "#0075ca")),
                null,
                null,
                null);
    }

    private GitLabWebhookUser createUser() {
        return new GitLabWebhookUser(
                12345L,
                "testuser",
                "Test User",
                "https://gitlab.com/uploads/-/system/user/avatar/12345/avatar.png",
                null);
    }

    private GitLabWebhookProject createProject() {
        return new GitLabWebhookProject(278964L, "gitlab", "https://gitlab.com/gitlab-org/gitlab", PROJECT_PATH);
    }
}
