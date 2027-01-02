package de.tum.cit.aet.hephaestus.context.integrations.gitlab.commands.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryReceipt;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGraphQlClient;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.graphql.GraphQlRequest;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.GraphQlTransportException;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpMethod;
import reactor.core.publisher.Mono;

class GitLabSummaryWriterTest extends BaseUnitTest {

    @Mock
    private GitLabCalls.Access graphQl;

    @Mock
    private OutboundEgressGuard egressGuard;

    private final ScriptedGitLabRest rest = new ScriptedGitLabRest();
    private GitLabSummaryWriter channel;

    @BeforeEach
    void setUp() {
        channel = new GitLabSummaryWriter(
                new GitLabNotesApi(egressGuard),
                GitLabCallsFixture.withGraphQlOf(
                        graphQl, GitLabCallsFixture.answeredBy(1L, "https://gitlab.example.com", "glpat-test", rest)),
                egressGuard,
                ScmFeedbackFixtures.resolver(),
                ScmFeedbackFixtures.formatter());
    }

    @Test
    void shouldBlockUpdateMutationWhenRestoreHoldIsEngaged() {
        doThrow(new OutboundEgressSuppressedException("test"))
                .when(egressGuard)
                .requireDeliveryAllowed("gitlab.update-summary");

        assertThatThrownBy(() -> channel.updateSummary(
                        gitlabTarget(),
                        new SummaryReceipt("gid://gitlab/Note/789", null),
                        ScmFeedbackFixtures.summary("body", "marker")))
                .isInstanceOf(OutboundEgressSuppressedException.class);
        verify(graphQl, never()).graphQl(any(), any());
    }

    @Test
    void updateSummaryEscapesSlashCommandsAndMentions() {
        CommentTarget target = gitlabTarget();

        HttpGraphQlClient client = mock(HttpGraphQlClient.class);
        GraphQlClient.RequestSpec spec = mock(GraphQlClient.RequestSpec.class);
        when(graphQl.graphQl(any(), any())).thenReturn(client);
        when(client.documentName(any())).thenReturn(spec);
        when(spec.variable(any(), any())).thenReturn(spec);

        ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
        ClientResponseField idField = mock(ClientResponseField.class);
        when(response.field("updateNote.note.id")).thenReturn(idField);
        ClientResponseField urlField = mock(ClientResponseField.class);
        lenient().when(response.field("updateNote.note.url")).thenReturn(urlField);
        lenient()
                .when(urlField.getValue())
                .thenReturn("https://gitlab.example.com/group/project/-/merge_requests/42#note_987654");
        when(idField.getValue()).thenReturn("gid://gitlab/Note/1");
        ClientResponseField errorsField = mock(ClientResponseField.class);
        lenient().when(response.field("updateNote.errors")).thenReturn(errorsField);
        lenient().when(errorsField.getValue()).thenReturn(List.of());
        when(response.getErrors()).thenReturn(List.of());
        when(spec.execute()).thenReturn(Mono.just(response));

        channel.updateSummary(
                target,
                new SummaryReceipt("gid://gitlab/Note/1", null),
                ScmFeedbackFixtures.summary("/merge now\nrest for @group/sub", "marker"));

        ArgumentCaptor<Object> bodyCaptor = ArgumentCaptor.forClass(Object.class);
        verify(spec).variable(eq("body"), bodyCaptor.capture());
        // GitLab notifies a name added in an edit, so an edited summary mentions no one either.
        assertThat(bodyCaptor.getValue().toString()).contains("\\/merge now").contains("rest for `@group/sub`");
    }

    @Test
    void updateSummaryEditsNoteInPlace() {
        CommentTarget target = gitlabTarget();

        HttpGraphQlClient client = mock(HttpGraphQlClient.class);
        GraphQlClient.RequestSpec spec = mock(GraphQlClient.RequestSpec.class);
        when(graphQl.graphQl(any(), any())).thenReturn(client);
        when(client.documentName(any())).thenReturn(spec);
        when(spec.variable(any(), any())).thenReturn(spec);

        ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
        ClientResponseField idField = mock(ClientResponseField.class);
        when(response.field("updateNote.note.id")).thenReturn(idField);
        ClientResponseField urlField = mock(ClientResponseField.class);
        lenient().when(response.field("updateNote.note.url")).thenReturn(urlField);
        lenient()
                .when(urlField.getValue())
                .thenReturn("https://gitlab.example.com/group/project/-/merge_requests/42#note_987654");
        when(idField.getValue()).thenReturn("gid://gitlab/Note/789");
        ClientResponseField errorsField = mock(ClientResponseField.class);
        lenient().when(response.field("updateNote.errors")).thenReturn(errorsField);
        lenient().when(errorsField.getValue()).thenReturn(List.of());
        when(response.getErrors()).thenReturn(List.of());
        when(spec.execute()).thenReturn(Mono.just(response));

        CopyUpdateReceipt outcome = channel.updateSummary(
                target,
                new SummaryReceipt("gid://gitlab/Note/789", null),
                ScmFeedbackFixtures.summary("updated body", "marker"));

        assertThat(outcome.kind()).isEqualTo(CopyUpdateKind.EDITED);
        assertNotNull(outcome.externalRef());
        assertThat(outcome.externalRef()).isEqualTo("gid://gitlab/Note/789");
        assertThat(outcome.externalUrl())
                .isEqualTo("https://gitlab.example.com/group/project/-/merge_requests/42#note_987654");
        verify(spec).variable(eq("id"), eq("gid://gitlab/Note/789"));
        String expectedBody = ScmFeedbackFixtures.formatter()
                .footer(target.item())
                .summary(ScmFeedbackFixtures.summary("updated body", "marker"));
        verify(spec).variable(eq("body"), eq(expectedBody));
    }

    @Test
    void updateSummaryReturnsTransientOnGenericError() {
        CommentTarget target = gitlabTarget();
        stubMutationErrors(List.of("something went wrong"));

        CopyUpdateReceipt outcome = channel.updateSummary(
                target, new SummaryReceipt("gid://gitlab/Note/1", null), ScmFeedbackFixtures.summary("body", "marker"));

        assertThat(outcome.kind()).isEqualTo(CopyUpdateKind.TRANSIENT);
    }

    @Test
    void shouldKeepTheSummaryWhenGitLabLimitsTheEdit() {
        CommentTarget target = gitlabTarget();
        when(graphQl.graphQl(any(), any()))
                .thenReturn(ScriptedGraphQlClient.of(request -> Mono.error(new GraphQlTransportException(
                        "limited", new ProviderReply.ThrottleException(Instant.EPOCH), mock(GraphQlRequest.class)))));

        CopyUpdateReceipt outcome = channel.updateSummary(
                target, new SummaryReceipt("gid://gitlab/Note/1", null), ScmFeedbackFixtures.summary("body", "marker"));

        assertThat(outcome.kind()).isEqualTo(CopyUpdateKind.LIMITED);
    }

    @Test
    void updateSummaryThrowsOnBlankExternalId() {
        CommentTarget target = gitlabTarget();
        assertThatThrownBy(() -> channel.updateSummary(
                        target, new SummaryReceipt("  ", null), ScmFeedbackFixtures.summary("body", "marker")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Summary reference is blank");
    }

    private void stubMutationErrors(List<String> errors) {
        HttpGraphQlClient client = mock(HttpGraphQlClient.class);
        GraphQlClient.RequestSpec spec = mock(GraphQlClient.RequestSpec.class);
        when(graphQl.graphQl(any(), any())).thenReturn(client);
        when(client.documentName(any())).thenReturn(spec);
        when(spec.variable(any(), any())).thenReturn(spec);
        ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
        when(response.getErrors()).thenReturn(List.of());
        ClientResponseField errorsField = mock(ClientResponseField.class);
        when(response.field("updateNote.errors")).thenReturn(errorsField);
        when(errorsField.getValue()).thenReturn(errors);
        when(spec.execute()).thenReturn(Mono.just(response));
    }

    /** GitLab's one answer for a deleted note and for a note that the account may not edit. */
    private static final String ABSENT_OR_REFUSED = "The resource that you are attempting to access does not exist or"
            + " you don't have permission to perform this action";

    private static final String API = "/api/v4/projects/group%2Fproject/merge_requests/42";
    private static final Map<String, Object> NOTE_ABSENT = Map.of("message", "404 Not found");

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldReportASummaryGoneOnlyAfterAReadShowsItAbsentAndTheMergeRequestReadable(boolean topLevel) {
        refuse(topLevel);
        rest.answer(404, NOTE_ABSENT);
        rest.answer(200, Map.of("iid", 42));

        assertThat(update(gitlabTarget())).isEqualTo(CopyUpdateKind.GONE);
        assertThat(rest.calls())
                .extracting(ScriptedGitLabRest.Call::method, ScriptedGitLabRest.Call::path)
                .containsExactly(tuple(HttpMethod.GET, API + "/notes/4825166"), tuple(HttpMethod.GET, API));
    }

    @Test
    void shouldReadTheIssueOfARefusedIssueSummary() {
        refuse(true);
        rest.answer(404, NOTE_ABSENT);
        rest.answer(200, Map.of("iid", 7));

        assertThat(update(ScmFeedbackFixtures.target(
                        new WorkspaceConnectionRef(IntegrationKind.GITLAB, 1L, null, 5L), "group/project#7", null)))
                .isEqualTo(CopyUpdateKind.GONE);
        String issue = "/api/v4/projects/group%2Fproject/issues/7";
        assertThat(rest.calls())
                .extracting(ScriptedGitLabRest.Call::path)
                .containsExactly(issue + "/notes/4825166", issue);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldNameAnotherAccountWhenGitLabKeepsItsSummaryFromTheCurrentOne(boolean topLevel) {
        refuse(topLevel);
        rest.answer(200, note(2));
        rest.answer(200, Map.of("id", 1));

        assertThat(update(gitlabTarget())).isEqualTo(CopyUpdateKind.WRITTEN_BY_ANOTHER_ACCOUNT);
    }

    @Test
    void shouldClaimNothingWhenTheReadDoesNotProveWhyTheEditWasRefused() {
        refuse(true);
        rest.answer(404, NOTE_ABSENT);
        rest.answer(404, NOTE_ABSENT);
        assertThat(update(gitlabTarget()))
                .as("the merge request is not readable")
                .isEqualTo(CopyUpdateKind.TRANSIENT);

        rest.answer(404, Map.of("message", "404 Project Not Found"));
        assertThat(update(gitlabTarget())).as("the project is not readable").isEqualTo(CopyUpdateKind.TRANSIENT);

        rest.answer(200, note(1));
        rest.answer(200, Map.of("id", 1));
        assertThat(update(gitlabTarget())).as("the current account wrote it").isEqualTo(CopyUpdateKind.TRANSIENT);

        rest.answer(200, note(2));
        rest.answer(503, Map.of());
        assertThat(update(gitlabTarget())).as("the account is unknown").isEqualTo(CopyUpdateKind.TRANSIENT);

        rest.fail(new IllegalStateException("GitLab did not answer"));
        assertThat(update(gitlabTarget())).as("the note was not read").isEqualTo(CopyUpdateKind.TRANSIENT);
        assertThat(rest.calls()).extracting(ScriptedGitLabRest.Call::method).containsOnly(HttpMethod.GET);
    }

    private static Map<String, @Nullable Object> note(long author) {
        var note = new HashMap<String, @Nullable Object>();
        note.put("id", 4825166);
        note.put("type", null);
        note.put("system", false);
        note.put("author", Map.of("id", author));
        return note;
    }

    private void refuse(boolean topLevel) {
        var client = ScriptedGraphQlClient.of(request -> Mono.just(
                topLevel
                        ? GraphQlResponses.of(
                                Map.of(), List.of(GraphQlResponses.error(ABSENT_OR_REFUSED, "updateNote")))
                        : GraphQlResponses.of(
                                Map.of("updateNote", Map.of("errors", List.of(ABSENT_OR_REFUSED))), List.of())));
        when(graphQl.graphQl(any(), any())).thenReturn(client);
    }

    private CopyUpdateKind update(CommentTarget target) {
        return channel.updateSummary(
                        target,
                        new SummaryReceipt("gid://gitlab/Note/4825166", null),
                        ScmFeedbackFixtures.summary("body", "marker"))
                .kind();
    }

    private static final CommentTarget MR_TARGET = ScmFeedbackFixtures.target(
            new WorkspaceConnectionRef(IntegrationKind.GITLAB, 1L, null, 5L), "group/project!42", null);

    @Test
    void blankNativeSummaryIdCannotAcknowledgeDelivery() {
        assertThatThrownBy(() -> new SummaryReceipt(" ", null)).isInstanceOf(IllegalArgumentException.class);
    }

    private static CommentTarget gitlabTarget() {
        return MR_TARGET;
    }
}
