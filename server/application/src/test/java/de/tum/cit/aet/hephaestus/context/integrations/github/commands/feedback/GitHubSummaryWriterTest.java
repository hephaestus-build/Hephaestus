package de.tum.cit.aet.hephaestus.context.integrations.github.commands.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackDeliveryException;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryReceipt;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGraphQlClient;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import reactor.core.publisher.Mono;

class GitHubSummaryWriterTest extends BaseUnitTest {

    private static final ClientGraphQlResponse UNREADABLE = GraphQlResponses.of(
            Map.of(),
            List.of(GraphQlResponses.error(
                    "Could not resolve to a Repository with the name 'owner/repo'.", "repository")));

    @Mock
    private GitHubCalls gitHub;

    @Mock
    private GitHubCalls.Access access;

    @Mock
    private OutboundEgressGuard egressGuard;

    private GitHubSummaryWriter channel;

    @BeforeEach
    void setUp() {
        lenient().when(gitHub.ofWorkspace(1L, 1L)).thenReturn(access);
        channel = new GitHubSummaryWriter(
                gitHub,
                new GitHubPrNodeIdResolver(),
                egressGuard,
                ScmFeedbackFixtures.resolver(),
                ScmFeedbackFixtures.formatter());
    }

    @Test
    void shouldBlockUpdateMutationWhenRestoreHoldIsEngaged() {
        doThrow(new OutboundEgressSuppressedException("test"))
                .when(egressGuard)
                .requireDeliveryAllowed("github.update-summary");

        assertThatThrownBy(() -> channel.updateSummary(
                        ScmFeedbackFixtures.target(
                                new WorkspaceConnectionRef(IntegrationKind.GITHUB, 1L, null, 1L),
                                "owner/repo#42",
                                null),
                        new SummaryReceipt("IC_comment456", null),
                        ScmFeedbackFixtures.summary("body", "marker")))
                .isInstanceOf(OutboundEgressSuppressedException.class);
        verifyNoInteractions(gitHub);
    }

    @Test
    void updateSummary_editsInPlace_returnsEdited() {
        CommentTarget target = ScmFeedbackFixtures.target(
                new WorkspaceConnectionRef(IntegrationKind.GITHUB, 1L, null, 1L), "owner/repo#42", null);

        HttpGraphQlClient client = mock(HttpGraphQlClient.class);
        GraphQlClient.RequestSpec spec = mock(GraphQlClient.RequestSpec.class);
        when(access.graphQl(any(), any())).thenReturn(client);
        when(client.documentName(any())).thenReturn(spec);
        when(spec.variable(any(), any())).thenReturn(spec);
        ClientGraphQlResponse response = mockGraphQlResponse("updateIssueComment.issueComment.id", "IC_edited");
        when(spec.execute()).thenReturn(Mono.just(response));

        var outcome = channel.updateSummary(
                target,
                new SummaryReceipt("IC_prior", null),
                ScmFeedbackFixtures.summary("new body for @alice", "marker"));

        assertThat(outcome.kind()).isEqualTo(CopyUpdateKind.EDITED);
        assertNotNull(outcome.externalRef());
        assertThat(outcome.externalRef()).isEqualTo("IC_edited");
        assertThat(outcome.externalUrl()).isEqualTo("https://github.com/owner/repo/pull/42#issuecomment-987654");
        verify(spec).variable("id", "IC_prior");
        // An edit that adds a name notifies that person, so the edited body mentions no one either.
        String expectedBody = ScmFeedbackFixtures.formatter()
                .footer(target.item())
                .summary(ScmFeedbackFixtures.summary("new body for @alice", "marker"));
        verify(spec).variable("body", expectedBody);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void updateSummary_reviewSummary_editsTheReviewBodyInPlace(boolean command) {
        CommentTarget target = ScmFeedbackFixtures.target(
                new WorkspaceConnectionRef(IntegrationKind.GITHUB, 1L, null, 1L), "owner/repo#42", null);

        HttpGraphQlClient client = mock(HttpGraphQlClient.class);
        GraphQlClient.RequestSpec spec = mock(GraphQlClient.RequestSpec.class);
        when(access.graphQl(any(), any())).thenReturn(client);
        when(client.documentName("UpdateFeedbackReview")).thenReturn(spec);
        when(spec.variable(any(), any())).thenReturn(spec);
        ClientGraphQlResponse response =
                mockGraphQlResponse("updatePullRequestReview.pullRequestReview.id", "PRR_prior");
        when(spec.execute()).thenReturn(Mono.just(response));

        var reply = command
                ? new CommentTarget(target.item(), target.integration(), target.version(), 87L, target.place())
                : target;
        var summary = ScmFeedbackFixtures.summary("corrected", "marker");
        var outcome = channel.updateSummary(reply, new SummaryReceipt("PRR_prior", null), summary);

        String link = command
                ? "In reply to [the review request](https://github.com/owner/repo/pull/42#issuecomment-87)\n\n"
                : "";
        String expectedBody =
                link + ScmFeedbackFixtures.formatter().footer(target.item()).summary(summary);
        verify(spec).variable("body", expectedBody);

        assertThat(outcome.kind()).isEqualTo(CopyUpdateKind.EDITED);
        assertThat(outcome.externalRef()).isEqualTo("PRR_prior");
        verify(client, never()).documentName("UpdateIssueComment");
    }

    @Test
    void updateSummary_blankExternalId_throws() {
        CommentTarget target = ScmFeedbackFixtures.target(
                new WorkspaceConnectionRef(IntegrationKind.GITHUB, 1L, null, 1L), "owner/repo#42", null);
        assertThatThrownBy(() -> channel.updateSummary(
                        target, new SummaryReceipt("  ", null), ScmFeedbackFixtures.summary("body", "marker")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Summary reference is blank");
    }

    @Test
    void updateSummary_limited_changesNothing() {
        CommentTarget target = ScmFeedbackFixtures.target(
                new WorkspaceConnectionRef(IntegrationKind.GITHUB, 1L, null, 1L), "owner/repo#42", null);
        when(access.graphQl(any(), any()))
                .thenReturn(ScriptedGraphQlClient.of(request -> Mono.error(
                        new ProviderReply.ThrottleException(Instant.now().plusSeconds(60)))));

        var outcome = channel.updateSummary(
                target, new SummaryReceipt("IC_prior", null), ScmFeedbackFixtures.summary("body", "marker"));

        assertThat(outcome.kind()).isEqualTo(CopyUpdateKind.LIMITED);
    }

    /** GitHub gives this one answer for a deleted comment and for one in a repository that the token cannot see. */
    @ParameterizedTest
    @CsvSource({
        "owner/repo#42, true, GONE",
        "owner/repo/issues/42, true, GONE",
        "owner/repo#42, false, TRANSIENT",
        "owner/repo/issues/42, false, TRANSIENT"
    })
    void shouldReportASummaryGoneOnlyWhileItsPullRequestOrIssueIsReadable(
            String subject, boolean readable, CopyUpdateKind expected) {
        boolean issue = subject.contains("/issues/");
        var client = ScriptedGraphQlClient.of(request -> {
            if (!request.document().equals(issue ? "GetIssueNodeId" : "GetPullRequestNodeId"))
                return Mono.just(GraphQlResponses.of(
                        Map.of(),
                        List.of(GraphQlResponses.error(
                                "Could not resolve to a node with the global id of 'IC_prior'", "node"))));
            return Mono.just(
                    readable
                            ? GraphQlResponses.of(
                                    Map.of("repository", Map.of(issue ? "issue" : "pullRequest", Map.of("id", "N_42"))),
                                    List.of())
                            : UNREADABLE);
        });
        when(access.graphQl(any())).thenReturn(client);
        when(access.graphQl(any(), any())).thenReturn(client);

        var outcome = channel.updateSummary(
                ScmFeedbackFixtures.target(
                        new WorkspaceConnectionRef(IntegrationKind.GITHUB, 1L, null, 1L), subject, null),
                new SummaryReceipt("IC_prior", null),
                ScmFeedbackFixtures.summary("body", "marker"));

        assertThat(outcome.kind()).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PRR_prior", "IC_prior"})
    void shouldNameAnotherAccountWhenGitHubKeepsItsSummaryFromTheCurrentOne(String summary) {
        assertThat(refusedEdit(summary, comment(summary, false, false)))
                .isEqualTo(CopyUpdateKind.WRITTEN_BY_ANOTHER_ACCOUNT);
    }

    @Test
    void shouldNameNoAccountWhenTheReadDoesNotProveIt() {
        String summary = "PRR_prior";
        List<Map<String, Object>> answers = List.of(
                comment(summary, true, false),
                comment(summary, false, true),
                comment("PRR_other", false, false),
                Map.of("node", Map.of("id", summary, "viewerCanUpdate", false)),
                Map.of());
        for (var answer : answers) assertThat(refusedEdit(summary, answer)).isEqualTo(CopyUpdateKind.TRANSIENT);
        assertThat(refusedEdit(summary, null)).isEqualTo(CopyUpdateKind.TRANSIENT);
    }

    private static Map<String, Object> comment(String id, boolean own, boolean editable) {
        return Map.of("node", Map.of("id", id, "viewerDidAuthor", own, "viewerCanUpdate", editable));
    }

    /** The outcome of an edit that GitHub refuses, when the read of the comment then answers {@code read}. */
    private CopyUpdateKind refusedEdit(String summary, @Nullable Map<String, Object> read) {
        var client = ScriptedGraphQlClient.of(request -> {
            if (request.document().equals("GetPullRequestNodeId")) return Mono.just(UNREADABLE);
            assertThat(request.text("id")).isEqualTo(summary);
            if (!request.document().contains("query ReadSummaryAuthor("))
                return Mono.just(GraphQlResponses.of(
                        Map.of(), List.of(GraphQlResponses.error("The account cannot update this comment", "update"))));
            return read == null
                    ? Mono.error(new IllegalStateException("GitHub did not answer"))
                    : Mono.just(GraphQlResponses.of(read, List.of()));
        });
        when(access.graphQl(any())).thenReturn(client);
        when(access.graphQl(any(), any())).thenReturn(client);
        return channel.updateSummary(
                        ScmFeedbackFixtures.target(
                                new WorkspaceConnectionRef(IntegrationKind.GITHUB, 1L, null, 1L),
                                "owner/repo#42",
                                null),
                        new SummaryReceipt(summary, null),
                        ScmFeedbackFixtures.summary("body", "marker"))
                .kind();
    }

    @Test
    void parseIssueSubjectExternalId_rejectsSubjectWithoutNumber() {
        assertThatThrownBy(() -> GitHubSummaryWriter.parseIssueSubjectExternalId("owner/issues/x"))
                .isInstanceOf(FeedbackDeliveryException.class)
                .hasMessageContaining("Invalid GitHub issue subjectExternalId");
    }

    @SuppressWarnings("unchecked")
    private ClientGraphQlResponse mockGraphQlResponse(String fieldPath, @Nullable String value) {
        ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
        ClientResponseField field = mock(ClientResponseField.class);
        when(response.field(fieldPath)).thenReturn(field);
        when(field.getValue()).thenReturn(value);
        ClientResponseField urlField = mock(ClientResponseField.class);
        lenient().when(response.field(fieldPath.replace(".id", ".url"))).thenReturn(urlField);
        lenient().when(urlField.getValue()).thenReturn("https://github.com/owner/repo/pull/42#issuecomment-987654");
        lenient().when(response.getErrors()).thenReturn(List.of());
        return response;
    }

    @Test
    void blankNativeSummaryIdCannotAcknowledgeDelivery() {
        assertThatThrownBy(() -> new SummaryReceipt(" ", null)).isInstanceOf(IllegalArgumentException.class);
    }
}
