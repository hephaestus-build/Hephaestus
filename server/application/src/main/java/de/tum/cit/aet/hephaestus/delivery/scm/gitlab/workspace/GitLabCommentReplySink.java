package de.tum.cit.aet.hephaestus.delivery.scm.gitlab.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.GraphQlWrite;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ReplyRead;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmFeedbackFormatter;
import de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback.GitLabDiscussionNotes;
import de.tum.cit.aet.hephaestus.delivery.spi.OutboundEgressGateway;
import de.tum.cit.aet.hephaestus.delivery.spi.ScmCommentReplySink;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.spi.WorkMarkerPages;
import de.tum.cit.aet.hephaestus.work.scm.spi.WorkMarkerReader.ReadFailure;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.stereotype.Component;

/** {@link ScmCommentReplySink} for GitLab: a note in the request comment's discussion on the merge request. */
@Component
@OutboundEgressGateway
@ConditionalOnBean(GitLabGraphQlClientProvider.class)
public class GitLabCommentReplySink implements ScmCommentReplySink {
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration GRAPHQL_TIMEOUT = Duration.ofSeconds(10);
    private static final Pattern ADDRESS =
            Pattern.compile("(gid://gitlab/MergeRequest/\\d+) (gid://gitlab/Discussion/[0-9a-f]+)");

    private final GitLabCalls calls;
    private final GitLabGraphQlClientProvider gitLab;
    private final OutboundEgressGuard egressGuard;
    private final ScmFeedbackFormatter formatter;

    public GitLabCommentReplySink(
            GitLabCalls calls,
            GitLabGraphQlClientProvider gitLab,
            OutboundEgressGuard egressGuard,
            ScmFeedbackFormatter formatter) {
        this.calls = calls;
        this.gitLab = gitLab;
        this.egressGuard = egressGuard;
        this.formatter = formatter;
    }

    /** The reply address of a note in a merge request's discussion, or null without both. */
    public static @Nullable String address(@Nullable Long mergeRequestId, @Nullable String discussionId) {
        if (mergeRequestId == null || discussionId == null || discussionId.isBlank()) return null;
        String address = "gid://gitlab/MergeRequest/" + mergeRequestId + " gid://gitlab/Discussion/" + discussionId;
        return ADDRESS.matcher(address).matches() ? address : null;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    private static final String NOTES = """
            query CommandReplies($id: MergeRequestID!, $after: String) {
                currentUser { id }
                mergeRequest(id: $id) {
                    notes(first: 100, after: $after) {
                        pageInfo { hasNextPage endCursor }
                        nodes { id body discussion { id } author { id } }
                    }
                }
            }
            """;

    @Override
    public Target read(long workspaceId, String address, String command, String marker) {
        var parts = ADDRESS.matcher(address);
        if (!parts.matches()) throw new IllegalArgumentException("Invalid merge request discussion");
        var client = gitLab.forScope(workspaceId, READ_TIMEOUT);
        String subject = parts.group(1);
        String thread = parts.group(2);
        long commandId = Long.parseLong(command);
        var read = new ReplyRead(marker);
        WorkMarkerPages.pages(
                after -> {
                    var response = WorkMarkerPages.request(client, NOTES, Map.of("id", subject), "after", after);
                    var viewer = WorkMarkerPages.string(WorkMarkerPages.graphField(response, "currentUser"), "id");
                    var page = WorkMarkerPages.graphField(response, "mergeRequest.notes");
                    if (!(page.get("nodes") instanceof List<?> notes)) throw new ReadFailure("incomplete-page");
                    for (var value : notes) {
                        if (!(value instanceof Map<?, ?> note)) throw new ReadFailure("incomplete-page");
                        if (!thread.equals(WorkMarkerPages.string(WorkMarkerPages.field(note, "discussion"), "id")))
                            continue;
                        String id = WorkMarkerPages.string(note, "id");
                        var author = note.get("author") instanceof Map<?, ?> user ? user.get("id") : null;
                        read.accept(
                                GitLabDiscussionNotes.identifies(id, commandId),
                                id,
                                WorkMarkerPages.body(note),
                                author == null ? null : viewer.equals(author));
                    }
                    return page;
                },
                "hasNextPage",
                "endCursor",
                ignored -> {});
        return read.target(subject, thread);
    }

    @Override
    public String reply(long workspaceId, long itemId, Target target, String text, String marker) {
        String body = formatter.requestAnswer(workspaceId, itemId, text) + "\n" + marker;
        egressGuard.requireDeliveryAllowed("gitlab.answer-request-comment");
        var write = new GraphQlWrite(egressGuard);
        var request = gitLab.forWrites(calls.ofWorkspace(workspaceId), GRAPHQL_TIMEOUT, write)
                .documentName("CreateMergeRequestDiscussionReply")
                .variable("noteableId", target.subject())
                .variable("discussionId", Objects.requireNonNull(target.thread()))
                .variable("body", body);
        var response = write.send(request);
        if (response == null
                || !response.isValid()
                || !response.getErrors().isEmpty()
                || !(response.field("createNote.note.id").getValue() instanceof String id)
                || id.isBlank()) throw new ReadFailure("missing-reply-receipt");
        return id;
    }
}
