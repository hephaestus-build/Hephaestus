package de.tum.cit.aet.hephaestus.delivery.scm.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.delivery.scm.github.feedback.GitHubCorrectionTestFixture;
import de.tum.cit.aet.hephaestus.delivery.spi.CommentAnchor;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyForm;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.delivery.spi.InlineCommentWriter;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import reactor.core.publisher.Mono;

// GitLab corrections go through its REST notes API and are proven in GitLabLineNoteWriterTest.
class ScmCopyCorrectionTest extends BaseUnitTest {
    @ParameterizedTest
    @CsvSource({"GITHUB,LINE_NOTE", "GITHUB,FILE_NOTE"})
    void shouldEditTheExistingCopyAndPreserveItsPhysicalMarker(IntegrationKind kind, CopyForm form) {
        var client = mock(HttpGraphQlClient.class);
        var writer = writer(kind, client);
        var read = mock(GraphQlClient.RequestSpec.class);
        var write = mock(GraphQlClient.RequestSpec.class);
        when(client.document(anyString()))
                .thenAnswer(call -> ((String) call.getArgument(0)).startsWith("query") ? read : write);
        when(read.variable(anyString(), any())).thenReturn(read);
        when(write.variable(anyString(), any())).thenReturn(write);
        var target = ScmFeedbackFixtures.target(
                new WorkspaceConnectionRef(kind, 1, null, 1L), "owner/repo#42", "a".repeat(40));
        String marker = "<!-- hephaestus-feedback-copy:" + UUID.randomUUID() + " -->";
        var lookedUp = mock(ClientGraphQlResponse.class);
        when(lookedUp.getErrors()).thenReturn(List.of());
        field(
                lookedUp,
                "node",
                Map.of(
                        "__typename",
                        form == CopyForm.FILE_NOTE ? "IssueComment" : "PullRequestReviewComment",
                        "id",
                        "copy-1",
                        "body",
                        form == CopyForm.FILE_NOTE
                                ? ScmFeedbackFixtures.formatter()
                                        .footer(target.item())
                                        .summary(ScmFeedbackFixtures.summary("Original words", marker))
                                : ScmFeedbackFixtures.formatter()
                                                .footer(target.item())
                                                .appendLineNotePrompt("Original words")
                                        + "\n" + marker,
                        "viewerDidAuthor",
                        true));
        when(read.execute()).thenReturn(Mono.just(lookedUp));
        var updated = mock(ClientGraphQlResponse.class);
        when(updated.getErrors()).thenReturn(List.of());
        String result = form == CopyForm.FILE_NOTE
                ? "updateIssueComment.issueComment"
                : "updatePullRequestReviewComment.pullRequestReviewComment";
        field(updated, result + ".id", "copy-1");
        field(updated, result + ".url", "https://example.test/copy-1");
        when(write.execute()).thenReturn(Mono.just(updated));
        var receipt = new CopyReceipt(
                UUID.randomUUID(), CopyDisposition.POSTED, "copy-1", "https://example.test/copy-1", true, form);
        assertThat(writer.retract(target, List.of(receipt))).singleElement().satisfies(update -> {
            assertThat(update.kind()).isEqualTo(CopyUpdateKind.EDITED);
            assertThat(update.externalRef()).isEqualTo(receipt.externalRef());
        });
        var body = ArgumentCaptor.forClass(Object.class);
        verify(write).variable(eq("body"), body.capture());
        assertThat(body.getValue()).isEqualTo("This feedback was withdrawn.\n" + marker);
        var documents = ArgumentCaptor.forClass(String.class);
        Mockito.verify(client, Mockito.times(2)).document(documents.capture());
        assertThat(documents.getAllValues().get(1))
                .contains(form == CopyForm.FILE_NOTE ? "updateIssueComment" : "updatePullRequestReviewComment")
                .doesNotContain("create", "addComment", "addPullRequestReview");
    }

    /** GitHub cannot delete the text of a submitted review, and another person's comment is not ours to delete. */
    @ParameterizedTest
    @CsvSource({
        "IssueComment,true,GONE,deleteIssueComment",
        "PullRequestReviewComment,true,GONE,deletePullRequestReviewComment",
        "PullRequestReview,true,UNSUPPORTED,",
        "IssueComment,false,WRITTEN_BY_ANOTHER_ACCOUNT,"
    })
    void shouldDeleteOnlyAnOwnCommentThatGitHubCanDelete(
            String type, boolean own, CopyUpdateKind expected, @Nullable String mutation) {
        var client = mock(HttpGraphQlClient.class);
        var read = mock(GraphQlClient.RequestSpec.class);
        var write = mock(GraphQlClient.RequestSpec.class);
        when(client.document(anyString()))
                .thenAnswer(call -> ((String) call.getArgument(0)).startsWith("query") ? read : write);
        when(read.variable(anyString(), any())).thenReturn(read);
        var target = ScmFeedbackFixtures.target(
                new WorkspaceConnectionRef(IntegrationKind.GITHUB, 1, null, 1L), "owner/repo#42", "a".repeat(40));
        var note = ScmFeedbackFixtures.workNote(
                new CommentAnchor("src/A.java", 3, 3, CitationSide.NEW), "Original words", "removed-copy");
        var lookedUp = mock(ClientGraphQlResponse.class);
        when(lookedUp.getErrors()).thenReturn(List.of());
        field(
                lookedUp,
                "node",
                Map.of(
                        "__typename",
                        type,
                        "id",
                        "copy-1",
                        "body",
                        "Original words\n" + note.writeMarker(),
                        "viewerDidAuthor",
                        own));
        when(read.execute()).thenReturn(Mono.just(lookedUp));
        if (mutation != null) {
            var deleted = mock(ClientGraphQlResponse.class);
            when(deleted.getErrors()).thenReturn(List.of());
            when(write.variable(anyString(), any())).thenReturn(write);
            when(write.execute()).thenReturn(Mono.just(deleted));
        }
        var receipt = new CopyReceipt(note.copyId(), CopyDisposition.POSTED, "copy-1", null, true, null);

        assertThat(writer(IntegrationKind.GITHUB, client).delete(target, List.of(receipt)))
                .singleElement()
                .satisfies(update -> assertThat(update.kind()).isEqualTo(expected));

        var documents = ArgumentCaptor.forClass(String.class);
        verify(client, Mockito.atLeastOnce()).document(documents.capture());
        assertThat(documents.getAllValues())
                .filteredOn(document -> document.startsWith("mutation"))
                .hasSize(mutation == null ? 0 : 1)
                .allSatisfy(document -> assertThat(document).contains(Objects.requireNonNull(mutation)));
    }

    @Test
    void shouldWriteAWithdrawnGitHubNoteBackInPlaceWithItsOriginalWords() {
        var client = mock(HttpGraphQlClient.class);
        var writer = writer(IntegrationKind.GITHUB, client);
        var read = mock(GraphQlClient.RequestSpec.class);
        var write = mock(GraphQlClient.RequestSpec.class);
        when(client.document(anyString())).thenReturn(read, write);
        when(read.variable(anyString(), any())).thenReturn(read);
        when(write.variable(anyString(), any())).thenReturn(write);
        var target = ScmFeedbackFixtures.target(
                new WorkspaceConnectionRef(IntegrationKind.GITHUB, 1, null, 1L), "owner/repo#42", "a".repeat(40));
        var note = ScmFeedbackFixtures.workNote(
                new CommentAnchor("src/A.java", 3, 3, CitationSide.NEW), "Original words", "restored-copy");
        UUID copyId = note.copyId();
        String original = ScmFeedbackFixtures.formatter()
                        .footer(target.item())
                        .appendLineNotePrompt(CommentText.of("Original words"))
                + "\n" + note.writeMarker();
        var lookedUp = mock(ClientGraphQlResponse.class);
        when(lookedUp.getErrors()).thenReturn(List.of());
        field(
                lookedUp,
                "node",
                Map.of(
                        "__typename",
                        "PullRequestReviewComment",
                        "id",
                        "copy-1",
                        "body",
                        ScmCommentFormatter.withdrawnCopyBody(original),
                        "viewerDidAuthor",
                        true));
        when(read.execute()).thenReturn(Mono.just(lookedUp));
        var updated = mock(ClientGraphQlResponse.class);
        when(updated.getErrors()).thenReturn(List.of());
        field(updated, "updatePullRequestReviewComment.pullRequestReviewComment.id", "copy-1");
        field(updated, "updatePullRequestReviewComment.pullRequestReviewComment.url", "https://example.test/copy-1");
        when(write.execute()).thenReturn(Mono.just(updated));
        var receipt = new CopyReceipt(copyId, CopyDisposition.POSTED, "copy-1", null, true, CopyForm.LINE_NOTE);

        assertThat(writer.restore(target, List.of(new InlineCommentWriter.RetractedNote(receipt, note))))
                .singleElement()
                .satisfies(update -> assertThat(update.kind()).isEqualTo(CopyUpdateKind.EDITED));
        var body = ArgumentCaptor.forClass(Object.class);
        verify(write).variable(eq("body"), body.capture());
        assertThat(body.getValue()).isEqualTo(original);
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITHUB"})
    void shouldKeepTheCopyUnsettledWhenExistingContentCannotBeRead(IntegrationKind kind) {
        var client = mock(HttpGraphQlClient.class);
        var writer = writer(kind, client);
        var read = mock(GraphQlClient.RequestSpec.class);
        when(client.document(anyString())).thenReturn(read);
        when(read.variable(anyString(), any())).thenReturn(read);
        when(read.execute()).thenReturn(Mono.empty());
        var receipt =
                new CopyReceipt(UUID.randomUUID(), CopyDisposition.POSTED, "copy-1", null, true, CopyForm.LINE_NOTE);
        var target = ScmFeedbackFixtures.target(
                new WorkspaceConnectionRef(kind, 1, null, 1L), "owner/repo#42", "a".repeat(40));
        assertThat(writer.retract(target, List.of(receipt)))
                .singleElement()
                .satisfies(update -> assertThat(update.kind()).isEqualTo(CopyUpdateKind.TRANSIENT));
    }

    private InlineCommentWriter writer(IntegrationKind kind, HttpGraphQlClient client) {
        assertThat(kind).isEqualTo(IntegrationKind.GITHUB);
        return GitHubCorrectionTestFixture.writer(client);
    }

    private static void field(ClientGraphQlResponse response, String path, Object value) {
        var field = mock(ClientResponseField.class);
        when(response.field(path)).thenReturn(field);
        when(field.getValue()).thenReturn(value);
    }
}
