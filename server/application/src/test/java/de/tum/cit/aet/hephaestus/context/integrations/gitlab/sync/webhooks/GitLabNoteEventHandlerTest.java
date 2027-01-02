package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks;

import static de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt.handle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler.Answer;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewCommandStored;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors.GitLabUserService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabDeliveries;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWebhookContextResolver;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWork;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookUser;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabNoteProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabNoteProcessor.NoteData;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.Note;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.NotePosition;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.dto.GitLabNoteEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.dto.GitLabNoteEventDTO.EmbeddedIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.dto.GitLabNoteEventDTO.EmbeddedMergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.dto.GitLabNoteEventDTO.NoteAttributes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.GitLabReviewDecisions;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestReadiness;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabEventPreparation;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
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
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class GitLabNoteEventHandlerTest extends BaseUnitTest {

    private static final String PROJECT_PATH = "hephaestustest/demo-repository";

    @Mock
    private GitLabNoteParents parents;

    @Mock
    private GitLabNoteProcessor notes;

    @Mock
    private GitLabMergeRequestReadiness mergeRequestReadiness;

    @Mock
    private GitLabWebhookContextResolver contextResolver;

    @Mock
    private GitLabUserService userService;

    @Mock
    private GitLabReviewDecisions decisions;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private GitLabDeliveries deliveries;

    private GitLabNoteEventHandler handler;

    @BeforeEach
    void setUp() {
        handler = new GitLabNoteEventHandler(
                parents,
                notes,
                decisions,
                mergeRequestReadiness,
                contextResolver,
                userService,
                eventPublisher,
                deliveries);
        lenient().when(notes.storeDelivered(any(), any(), any(), any())).thenReturn(stored("Test note body"));

        lenient()
                .when(contextResolver.contextFor(eq(PROJECT_PATH), any(), any()))
                .thenReturn(Optional.of(ProcessingContext.forWebhook(1L, project(), "create")));
    }

    @Test
    void key_returnsNote() {
        assertThat(handler.eventName()).isEqualTo("note");
    }

    @Test
    void retriesRoutingWithoutStoringTheNoteTwiceOrTakingTheRoutingClaim() {
        var steps = mock(EventSteps.class);
        var note = createIssueNoteEvent("create", false, false, false);

        assertThat(handleNote(note, steps)).isEqualTo(new Answer.Done());
        verify(steps).claim("refresh");
        verify(steps, never()).claimEvent();
        verify(deliveries).note(any(), eq(note), eq(steps));
        verifyNoInteractions(contextResolver, parents, notes);
    }

    @Test
    void shouldDecodeAndProcessANoteThroughThePublicHandler() {
        var note = createIssueNoteEvent("create", false, false, false);
        var parent = new GitLabIssue();
        when(parents.resolve(eq(note), any())).thenReturn(parent);

        assertThat(handleNote(note, TestEventAttempt.receivedAt(Instant.EPOCH))).isEqualTo(new Answer.Done());
        assertStoredOn(parent);
    }

    @Test
    void shouldSkipANoteWhenWorkCannotConfirmItsProject() {
        var preparation = mock(GitLabEventPreparation.class);
        var steps = mock(EventSteps.class);
        var delivery = new Event(
                "gitlab",
                "note",
                1L,
                Instant.EPOCH,
                JsonMapper.shared().writeValueAsString(createIssueNoteEvent("create", false, false, false)),
                new Event.Connection() {},
                null);
        when(preparation.prepare(eq(delivery), eq(steps), any())).thenReturn(new Answer.Skipped());
        TestEventAttempt.configure(handler, new PassThroughTransactionTemplate());
        ReflectionTestUtils.invokeMethod(handler, "configurePreparation", preparation);

        assertThat(handler.handle(delivery, steps)).isEqualTo(new Answer.Skipped());
        verifyNoInteractions(steps, contextResolver, parents, notes);
    }

    private Answer handleNote(GitLabNoteEventDTO note, EventSteps steps) {
        var payload = JsonMapper.shared().writeValueAsString(note);
        TestEventAttempt.configure(handler, new PassThroughTransactionTemplate());
        var preparation = mock(GitLabEventPreparation.class);
        var delivery = new Event("gitlab", "note", 1L, Instant.EPOCH, payload, new Event.Connection() {}, null);
        when(preparation.prepare(eq(delivery), eq(steps), any()))
                .thenAnswer(call -> call.<Supplier<Answer>>getArgument(2).get());
        ReflectionTestUtils.invokeMethod(handler, "configurePreparation", preparation);
        return handler.handle(delivery, steps);
    }

    @Nested
    class NoteRouting {

        @Test
        void issueNoteUsesTheResolvedIssue() {
            GitLabNoteEventDTO event = createIssueNoteEvent("create", false, false, false);

            var parent = new GitLabIssue();
            when(parents.resolve(eq(event), any())).thenReturn(parent);
            handle(handler, event);

            assertStoredOn(parent);
        }

        @Test
        void generalNoteUsesTheResolvedMergeRequest() {
            GitLabNoteEventDTO event = createMergeRequestNoteEvent("create", false, false, null);

            var parent = new MergeRequest();
            when(parents.resolve(eq(event), any())).thenReturn(parent);
            handle(handler, event);

            assertStoredOn(parent);
        }

        @Test
        void shouldNotWriteWhenTheParentCannotBeResolved() {
            handle(handler, createMergeRequestNoteEvent("create", false, false, null));

            assertNothingStored();
        }

        @Test
        void shouldKeepThePathButLeaveMissingOrInvalidLinesUnknown() {
            var position = Map.of(
                    "new_path",
                    "src/auth.ts",
                    "new_line",
                    4294967305L,
                    "line_range",
                    Map.of("start", Map.of("old_line", 9.5, "new_line", 0)));
            var event = createMergeRequestNoteEvent("create", false, false, position);
            var parent = new MergeRequest();
            when(parents.resolve(eq(event), any())).thenReturn(parent);

            handle(handler, event);

            assertThat(assertStoredOn(parent).position())
                    .isEqualTo(new NotePosition(null, "src/auth.ts", null, null, null, null, null));
        }

        @Test
        void shouldHandOverThePlaceAndTheDiscussionOfANoteOnALine() {
            var position = Map.of("new_path", "src/auth.ts", "old_path", "src/auth.ts", "new_line", 12);
            GitLabNoteEventDTO event = createMergeRequestNoteEvent("create", false, false, position);
            var parent = new MergeRequest();
            when(parents.resolve(eq(event), any())).thenReturn(parent);

            handle(handler, event);

            NoteData stored = assertStoredOn(parent);
            assertThat(stored.discussionId()).isEqualTo("gid://gitlab/Discussion/abc123def456");
            assertThat(stored.position())
                    .isEqualTo(new NotePosition("src/auth.ts", "src/auth.ts", null, 12, null, null, null));
            // Nothing proves the head that the note was written on.
        }

        @Test
        void commitNote_isSkipped() {
            GitLabNoteEventDTO event = createCommitNoteEvent();

            handle(handler, event);

            assertNothingStored();
        }
    }

    @Nested
    class NoteFiltering {

        @Test
        void systemNote_isSkipped() {
            GitLabNoteEventDTO event = createIssueNoteEvent("create", true, false, false);

            handle(handler, event);

            assertNothingStored();
            verify(contextResolver, never()).contextFor(any(), any(), any());
        }

        @ParameterizedTest
        @ValueSource(strings = {"approved this merge request", "unapproved this merge request", "requested changes"})
        void shouldRecordAReviewDecisionSystemNoteOnAMergeRequest(String body) {
            GitLabNoteEventDTO event = createMergeRequestSystemNote(body);
            ProviderUser author = new ProviderUser();
            author.setNativeId(90001L);
            MergeRequest mergeRequest = new MergeRequest();
            when(userService.findOrCreateUser(any(GitLabWebhookUser.class), eq(1L)))
                    .thenReturn(author);
            when(parents.resolve(eq(event), any())).thenReturn(mergeRequest);
            when(decisions.record(any(), any(), any(), any(), eq(true))).thenReturn(true);

            handle(handler, event);

            verify(decisions).record(mergeRequest, author, body, Instant.parse("2026-01-31T18:03:37Z"), true);
            verify(mergeRequestReadiness).forgetReviewReadiness(mergeRequest);
            assertNothingStored();
        }

        @Test
        void shouldStillSkipASystemNoteThatIsNotAReviewDecision() {
            GitLabNoteEventDTO event = createMergeRequestNoteEvent("create", true, false, null);

            handle(handler, event);

            verifyNoInteractions(decisions, parents);
            assertNothingStored();
        }

        @Test
        void internalNote_recordsOnlyItsPresence() {
            GitLabNoteEventDTO event = createIssueNoteEvent("create", false, true, false);
            var parent = new GitLabIssue();
            when(parents.resolve(eq(event), any())).thenReturn(parent);

            handle(handler, event);

            assertNothingStored();
            verify(parents).recordInternalNote(parent);
        }

        @Test
        void noteOnConfidentialIssue_isSkipped() {
            GitLabNoteEventDTO event = createIssueNoteEvent("create", false, false, true);

            handle(handler, event);

            assertNothingStored();
            verify(contextResolver, never()).contextFor(any(), any(), any());
        }
    }

    @Nested
    class PayloadValidation {

        @Test
        void missingObjectAttributes_skipsProcessing() {
            GitLabNoteEventDTO event =
                    new GitLabNoteEventDTO("note", "note", createUser(), createProject(), null, null, null);

            handle(handler, event);

            assertNothingStored();
        }

        @Test
        void missingProject_skipsProcessing() {
            NoteAttributes attrs = createNoteAttributes("Issue", "create", false, false, null);
            GitLabNoteEventDTO event =
                    new GitLabNoteEventDTO("note", "note", createUser(), null, attrs, createEmbeddedIssue(false), null);

            handle(handler, event);

            assertNothingStored();
        }
    }

    @Nested
    class ContextResolution {

        @Test
        void contextResolverReturnsNull_skipsProcessing() {
            when(contextResolver.contextFor(eq(PROJECT_PATH), any(), any())).thenReturn(Optional.empty());
            GitLabNoteEventDTO event = createIssueNoteEvent("create", false, false, false);

            handle(handler, event);

            assertNothingStored();
        }
    }

    @Nested
    class ReviewCommandNote {

        private final MergeRequest mergeRequest = new MergeRequest();

        /** The parent is a merge request, so only the note can stop a publish. */
        @BeforeEach
        void setUpMergeRequest() {
            mergeRequest.setId(77L);
            mergeRequest.setNativeId(334047L);
            mergeRequest.setIid(2);
            when(parents.resolve(any(), any())).thenReturn(mergeRequest);
        }

        @Test
        void shouldAskForAReviewWhenANewNoteIsExactlyTheCommand() {
            when(notes.storeDelivered(any(), any(), any(), any())).thenReturn(stored("/hephaestus review"));
            TestEventAttempt.handleIn(
                    1L,
                    8L,
                    handler,
                    createMergeRequestNote(" /Hephaestus Review \n"),
                    TestEventAttempt.receivedAt(Instant.now()));

            verify(eventPublisher)
                    .publishEvent(new ReviewCommandStored(
                            IntegrationKind.GITLAB, 1L, 8L, 1L, 77L, 90001L, 4406174L, "abc123def456"));
        }

        @Test
        void shouldStoreTheNoteButNotAskWhenTheDeliveryWaitedTooLong() {
            when(notes.storeDelivered(any(), any(), any(), any())).thenReturn(stored("/hephaestus review"));
            TestEventAttempt.handleIn(
                    1L,
                    8L,
                    handler,
                    createMergeRequestNote("/hephaestus review"),
                    new TestEventAttempt(Instant.now(), new PassThroughTransactionTemplate(), true));

            assertStoredOn(mergeRequest);
            verify(eventPublisher, never()).publishEvent(any(ReviewCommandStored.class));
        }

        /** An erased person's note is stored nowhere, so their command asks for nothing (#6206). */
        @Test
        void shouldNotAskWhenAnErasedPersonSendsTheCommand() {
            when(notes.storeDelivered(any(), any(), any(), any())).thenReturn(stored("/hephaestus review"));
            when(userService.erased(1L, 90001L)).thenReturn(true);

            TestEventAttempt.handleIn(
                    1L,
                    8L,
                    handler,
                    createMergeRequestNote("/hephaestus review"),
                    TestEventAttempt.receivedAt(Instant.now()));

            verify(eventPublisher, never()).publishEvent(any(ReviewCommandStored.class));
        }

        @ParameterizedTest
        @ValueSource(strings = {"/hephaestus review please check the tests", "/hephaestus help", "/hephaestus"})
        void shouldNotAskWhenTheNoteSaysAnythingElse(String body) {
            when(notes.storeDelivered(any(), any(), any(), any())).thenReturn(stored(body));
            TestEventAttempt.handleIn(
                    1L, 8L, handler, createMergeRequestNote(body), TestEventAttempt.receivedAt(Instant.now()));

            verify(eventPublisher, never()).publishEvent(any(ReviewCommandStored.class));
            assertStoredOn(mergeRequest);
        }
    }

    private NoteData assertStoredOn(GitLabWork parent) {
        var data = ArgumentCaptor.forClass(NoteData.class);
        verify(notes).storeDelivered(data.capture(), eq(parent), any(), any());
        assertThat(data.getValue().nativeId()).isEqualTo(4406174L);
        return data.getValue();
    }

    private void assertNothingStored() {
        verify(notes, never()).storeDelivered(any(), any(), any(), any());
    }

    private static GitLabNoteProcessor.Result stored(String body) {
        var note = new Note();
        note.setBody(body);
        return new GitLabNoteProcessor.Result(GitLabNoteProcessor.Outcome.STORED, note);
    }

    private static Project project() {
        var project = new Project();
        project.setId(5L);
        project.setNativeId(246765L);
        project.setServerId(1L);
        project.setPathWithNamespace(PROJECT_PATH);
        return project;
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
                null,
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
                246765L,
                null);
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
}
