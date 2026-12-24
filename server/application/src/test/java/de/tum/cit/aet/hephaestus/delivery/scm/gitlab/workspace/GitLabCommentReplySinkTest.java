package de.tum.cit.aet.hephaestus.delivery.scm.gitlab.workspace;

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
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmFeedbackFormatter;
import de.tum.cit.aet.hephaestus.delivery.spi.ScmCommentReplySink.ForeignAnswerException;
import de.tum.cit.aet.hephaestus.delivery.spi.ScmCommentReplySink.Target;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import reactor.core.publisher.Mono;

class GitLabCommentReplySinkTest extends BaseUnitTest {
    private static final String ADDRESS = "gid://gitlab/MergeRequest/7 gid://gitlab/Discussion/abc123";

    @Mock
    private GitLabCalls calls;

    @Mock
    private GitLabCalls.Access access;

    @Mock
    private OutboundEgressGuard egressGuard;

    private GitLabCommentReplySink sink() {
        return new GitLabCommentReplySink(calls, egressGuard, ScmFeedbackFixtures.formatter());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Note", "DiscussionNote", "DiffNote"})
    void shouldRecognizeTheCommandAndOnlyOurAnswerInTheSameDiscussion(String type) {
        var client = mock(HttpGraphQlClient.class);
        var spec = mock(GraphQlClient.RequestSpec.class);
        var response = mock(ClientGraphQlResponse.class);
        var viewer = mock(ClientResponseField.class);
        var notes = mock(ClientResponseField.class);
        when(calls.ofWorkspace(1L, ConnectionPurpose.STARTED_WRITE)).thenReturn(access);
        when(access.graphQl(any())).thenReturn(client);
        when(client.document(anyString())).thenReturn(spec);
        when(spec.variables(any())).thenReturn(spec);
        when(spec.execute()).thenReturn(Mono.just(response));
        when(response.isValid()).thenReturn(true);
        when(response.getErrors()).thenReturn(List.of());
        when(response.field("currentUser")).thenReturn(viewer);
        when(viewer.getValue()).thenReturn(Map.of("id", "viewer"));
        when(response.field("mergeRequest.notes")).thenReturn(notes);
        var thread = "gid://gitlab/Discussion/abc123";
        when(notes.getValue())
                .thenReturn(Map.of(
                        "pageInfo",
                        Map.of("hasNextPage", false),
                        "nodes",
                        List.of(
                                note(type, "44", thread, "person"),
                                note("DiscussionNote", "45", thread, "viewer"),
                                note("Note", "46", thread, "person"),
                                note("Note", "47", "other", "viewer"))));
        assertThat(sink().read(1L, ConnectionPurpose.STARTED_WRITE, ADDRESS, "44", "marker"))
                .isEqualTo(new Target("gid://gitlab/MergeRequest/7", thread, true, "gid://gitlab/DiscussionNote/45"));
        verifyNoInteractions(egressGuard);
    }

    /** An admin replaced the token of one account with the token of another between the two attempts. */
    @Test
    void shouldNotCallTheAnswerAbsentWhenAnotherAccountPostedIt() {
        var client = mock(HttpGraphQlClient.class);
        var spec = mock(GraphQlClient.RequestSpec.class);
        var response = mock(ClientGraphQlResponse.class);
        var viewer = mock(ClientResponseField.class);
        var notes = mock(ClientResponseField.class);
        when(calls.ofWorkspace(1L, ConnectionPurpose.STARTED_WRITE)).thenReturn(access);
        when(access.graphQl(any())).thenReturn(client);
        when(client.document(anyString())).thenReturn(spec);
        when(spec.variables(any())).thenReturn(spec);
        when(spec.execute()).thenReturn(Mono.just(response));
        when(response.isValid()).thenReturn(true);
        when(response.getErrors()).thenReturn(List.of());
        when(response.field("currentUser")).thenReturn(viewer);
        when(viewer.getValue()).thenReturn(Map.of("id", "viewer"));
        when(response.field("mergeRequest.notes")).thenReturn(notes);
        when(notes.getValue())
                .thenReturn(Map.of(
                        "pageInfo",
                        Map.of("hasNextPage", false),
                        "nodes",
                        List.of(note("Note", "45", "gid://gitlab/Discussion/abc123", "earlier-account"))));

        assertThatThrownBy(() -> sink().read(1L, ConnectionPurpose.STARTED_WRITE, ADDRESS, "44", "marker"))
                .isInstanceOf(ForeignAnswerException.class);
    }

    private static Map<String, Object> note(String type, String id, String thread, String author) {
        return Map.of(
                "id",
                "gid://gitlab/" + type + "/" + id,
                "body",
                "marker",
                "discussion",
                Map.of("id", thread),
                "author",
                Map.of("id", author));
    }

    @Test
    void shouldAddressTheMergeRequestAndTheCommentsDiscussion() {
        assertThat(GitLabCommentReplySink.address(7L, "abc123")).isEqualTo(ADDRESS);
        assertThat(GitLabCommentReplySink.address(null, "abc123")).isNull();
        assertThat(GitLabCommentReplySink.address(7L, null)).isNull();
        assertThat(GitLabCommentReplySink.address(7L, "not a discussion")).isNull();
    }

    @Test
    void shouldAnswerInTheDiscussionInPlainTextWithALinkAndItsMarker() {
        var client = mock(HttpGraphQlClient.class);
        var spec = mock(GraphQlClient.RequestSpec.class);
        var response = mock(ClientGraphQlResponse.class);
        var field = mock(ClientResponseField.class);
        when(calls.ofWorkspace(1L)).thenReturn(access);
        when(access.graphQl(any(), any())).thenReturn(client);
        when(client.documentName("CreateMergeRequestDiscussionReply")).thenReturn(spec);
        when(spec.variable(anyString(), any())).thenReturn(spec);
        when(spec.execute()).thenReturn(Mono.just(response));
        when(response.isValid()).thenReturn(true);
        when(response.getErrors()).thenReturn(List.of());
        when(response.field("createNote.note.id")).thenReturn(field);
        when(field.getValue()).thenReturn("gid://gitlab/Note/9");

        assertThat(sink().reply(
                                1L,
                                42L,
                                new Target("gid://gitlab/MergeRequest/7", "gid://gitlab/Discussion/abc123", true, null),
                                "Nothing changed. Ask @someone",
                                "marker"))
                .isEqualTo("gid://gitlab/Note/9");

        verify(spec).variable("noteableId", "gid://gitlab/MergeRequest/7");
        verify(spec).variable("discussionId", "gid://gitlab/Discussion/abc123");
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
        assertThatThrownBy(
                        () -> sink().read(1L, ConnectionPurpose.STARTED_WRITE, "gid://github/Thread/1", "44", "marker"))
                .isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(calls, egressGuard);
    }

    @Test
    void shouldPostNothingWhileSilentModeIsEngaged() {
        doThrow(new OutboundEgressSuppressedException("test"))
                .when(egressGuard)
                .requireDeliveryAllowed("gitlab.answer-request-comment");

        assertThatThrownBy(() -> sink().reply(
                                1L,
                                42L,
                                new Target("gid://gitlab/MergeRequest/7", "gid://gitlab/Discussion/abc123", true, null),
                                "text",
                                "marker"))
                .isInstanceOf(OutboundEgressSuppressedException.class);

        verifyNoInteractions(calls);
    }
}
