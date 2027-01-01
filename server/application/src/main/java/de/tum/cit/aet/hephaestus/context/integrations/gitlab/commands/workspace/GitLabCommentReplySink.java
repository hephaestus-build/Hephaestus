package de.tum.cit.aet.hephaestus.context.integrations.gitlab.commands.workspace;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.GraphQlWrite;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ReplyScan;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.WorkMarkerPages;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.WorkMarkerReader.ReadFailure;
import de.tum.cit.aet.hephaestus.context.commands.spi.OutboundEgressGateway;
import de.tum.cit.aet.hephaestus.context.commands.spi.ScmCommentReplySink;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.commands.feedback.GitLabDiscussionNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * {@link ScmCommentReplySink} for GitLab: a note in the request comment's discussion on the merge request. The
 * reply address is the global id of the merge request, a space, and the global id of the discussion.
 */
@Component
@OutboundEgressGateway
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
public class GitLabCommentReplySink implements ScmCommentReplySink {
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration GRAPHQL_TIMEOUT = Duration.ofSeconds(10);
    private static final Pattern ADDRESS =
            Pattern.compile("(gid://gitlab/MergeRequest/\\d+) (gid://gitlab/Discussion/[0-9a-f]+)");

    private final GitLabCalls gitlab;
    private final OutboundEgressGuard egressGuard;

    public GitLabCommentReplySink(GitLabCalls gitlab, OutboundEgressGuard egressGuard) {
        this.gitlab = gitlab;
        this.egressGuard = egressGuard;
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
    public Target read(
            long workspaceId,
            long connectionId,
            ConnectionPurpose purpose,
            String address,
            String command,
            String marker) {
        var parts = ADDRESS.matcher(address);
        if (!parts.matches()) throw new IllegalArgumentException("Invalid merge request discussion");
        var client = gitlab.ofWorkspace(workspaceId, connectionId, purpose).graphQl(READ_TIMEOUT);
        String subject = parts.group(1);
        String thread = parts.group(2);
        long commandId = Long.parseLong(command);
        var read = new ReplyScan(marker);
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
    public String reply(long workspaceId, long connectionId, Target target, String body) {
        egressGuard.requireDeliveryAllowed("gitlab.answer-request-comment");
        var write = new GraphQlWrite(egressGuard);
        var request = gitlab.ofWorkspace(workspaceId, connectionId)
                .graphQl(GRAPHQL_TIMEOUT, write)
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
