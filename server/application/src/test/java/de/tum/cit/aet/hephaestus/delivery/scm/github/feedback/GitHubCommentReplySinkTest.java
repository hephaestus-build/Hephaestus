package de.tum.cit.aet.hephaestus.delivery.scm.github.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.provider.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmFeedbackFormatter;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDeliveryException;
import de.tum.cit.aet.hephaestus.delivery.spi.ScmCommentReplySink.ForeignAnswerException;
import de.tum.cit.aet.hephaestus.delivery.spi.ScmCommentReplySink.Target;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import reactor.core.publisher.Mono;

class GitHubCommentReplySinkTest extends BaseUnitTest {
    private static final String ADDRESS = GitHubCommentReplySink.address("acme/widgets", 7);

    @Mock
    private GitHubCalls gitHub;

    @Mock
    private GitHubCalls.Access access;

    @Mock
    private GitHubPrNodeIdResolver pullRequestNodes;

    @Mock
    private OutboundEgressGuard egressGuard;

    private GitHubCommentReplySink sink() {
        return new GitHubCommentReplySink(gitHub, pullRequestNodes, egressGuard, ScmFeedbackFixtures.formatter());
    }

    @Test
    void shouldFindOurReplyOnALaterPageAndIgnoreACopiedMarker() {
        var client = mock(HttpGraphQlClient.class);
        var spec = mock(GraphQlClient.RequestSpec.class);
        var response = mock(ClientGraphQlResponse.class);
        var field = mock(ClientResponseField.class);
        when(pullRequestNodes.resolve(1L, ConnectionPurpose.STARTED_WRITE, "acme", "widgets", 7))
                .thenReturn("PR_node");
        when(gitHub.ofWorkspace(1L, ConnectionPurpose.STARTED_WRITE)).thenReturn(access);
        when(access.graphQl(any())).thenReturn(client);
        when(client.document(anyString())).thenReturn(spec);
        when(spec.variables(any())).thenReturn(spec);
        when(spec.execute()).thenReturn(Mono.just(response));
        when(response.isValid()).thenReturn(true);
        when(response.getErrors()).thenReturn(List.of());
        when(response.field("node.comments")).thenReturn(field);
        when(field.getValue())
                .thenReturn(
                        Map.of(
                                "pageInfo",
                                Map.of("hasNextPage", true, "endCursor", "next"),
                                "nodes",
                                List.of(Map.of(
                                        "id",
                                        "command",
                                        "fullDatabaseId",
                                        "5000000000",
                                        "body",
                                        "marker",
                                        "viewerDidAuthor",
                                        false))),
                        Map.of(
                                "pageInfo",
                                Map.of("hasNextPage", false),
                                "nodes",
                                List.of(Map.of(
                                        "id",
                                        "reply",
                                        "fullDatabaseId",
                                        77,
                                        "body",
                                        "answer\nmarker",
                                        "viewerDidAuthor",
                                        true))));
        assertThat(sink().read(1L, ConnectionPurpose.STARTED_WRITE, ADDRESS, "5000000000", "marker"))
                .isEqualTo(new Target("PR_node", null, true, "reply"));
        verify(spec).variable("after", "next");
        verifyNoInteractions(egressGuard);
    }

    /** An admin replaced the token of one account with the token of another between the two attempts. */
    @Test
    void shouldNotCallTheAnswerAbsentWhenAnotherAccountPostedIt() {
        var client = mock(HttpGraphQlClient.class);
        var spec = mock(GraphQlClient.RequestSpec.class);
        var response = mock(ClientGraphQlResponse.class);
        var field = mock(ClientResponseField.class);
        when(pullRequestNodes.resolve(1L, ConnectionPurpose.STARTED_WRITE, "acme", "widgets", 7))
                .thenReturn("PR_node");
        when(gitHub.ofWorkspace(1L, ConnectionPurpose.STARTED_WRITE)).thenReturn(access);
        when(access.graphQl(any())).thenReturn(client);
        when(client.document(anyString())).thenReturn(spec);
        when(spec.variables(any())).thenReturn(spec);
        when(spec.execute()).thenReturn(Mono.just(response));
        when(response.isValid()).thenReturn(true);
        when(response.getErrors()).thenReturn(List.of());
        when(response.field("node.comments")).thenReturn(field);
        when(field.getValue())
                .thenReturn(Map.of(
                        "pageInfo",
                        Map.of("hasNextPage", false),
                        "nodes",
                        List.of(
                                comment("command", 44, "/review", false),
                                comment("reply", 77, "answer\nmarker", false))));

        assertThatThrownBy(() -> sink().read(1L, ConnectionPurpose.STARTED_WRITE, ADDRESS, "44", "marker"))
                .isInstanceOf(ForeignAnswerException.class);
    }

    private static Map<String, Object> comment(String id, long databaseId, String body, boolean own) {
        return Map.of("id", id, "fullDatabaseId", databaseId, "body", body, "viewerDidAuthor", own);
    }

    @Test
    void shouldAnswerOnThePullRequestInPlainTextWithALinkAndItsMarker() {
        var client = mock(HttpGraphQlClient.class);
        var spec = mock(GraphQlClient.RequestSpec.class);
        var response = mock(ClientGraphQlResponse.class);
        var field = mock(ClientResponseField.class);
        when(gitHub.ofWorkspace(1L)).thenReturn(access);
        when(access.graphQl(any(), any())).thenReturn(client);
        when(client.documentName("AddPullRequestComment")).thenReturn(spec);
        when(spec.variable(anyString(), any())).thenReturn(spec);
        when(spec.execute()).thenReturn(Mono.just(response));
        when(response.isValid()).thenReturn(true);
        when(response.getErrors()).thenReturn(List.of());
        when(response.field("addComment.commentEdge.node.id")).thenReturn(field);
        when(field.getValue()).thenReturn("IC_node");

        assertThat(sink().reply(
                                1L,
                                42L,
                                new Target("PR_node", null, true, null),
                                "Nothing changed. Ask @someone",
                                "marker"))
                .isEqualTo("IC_node");

        verify(spec).variable("subjectId", "PR_node");
        var body = ArgumentCaptor.forClass(Object.class);
        verify(spec).variable(eq("body"), body.capture());
        assertThat((String) body.getValue())
                .startsWith("Nothing changed.")
                // Posted text: a name never notifies anyone.
                .contains("`@someone`")
                .contains("/feedback/42")
                .endsWith(ScmFeedbackFormatter.REQUEST_ANSWER_MARKER + "\nmarker");
    }

    @Test
    void shouldPostNothingForAnAddressItCannotRead() {
        assertThatThrownBy(() -> sink().read(
                                1L,
                                ConnectionPurpose.STARTED_WRITE,
                                "gid://gitlab/MergeRequest/7 gid://gitlab/Discussion/abc",
                                "44",
                                "marker"))
                .isInstanceOf(FeedbackDeliveryException.class);

        verifyNoInteractions(gitHub, pullRequestNodes, egressGuard);
    }

    @Test
    void shouldPostNothingWhileSilentModeIsEngaged() {
        doThrow(new OutboundEgressSuppressedException("test"))
                .when(egressGuard)
                .requireDeliveryAllowed("github.answer-request-comment");

        assertThatThrownBy(() -> sink().reply(1L, 42L, new Target("PR_node", null, true, null), "text", "marker"))
                .isInstanceOf(OutboundEgressSuppressedException.class);

        verifyNoInteractions(gitHub, pullRequestNodes);
    }
}
