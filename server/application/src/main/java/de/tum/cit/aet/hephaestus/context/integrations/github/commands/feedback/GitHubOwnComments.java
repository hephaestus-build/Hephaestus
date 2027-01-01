package de.tum.cit.aet.hephaestus.context.integrations.github.commands.feedback;

import static de.tum.cit.aet.hephaestus.context.integrations.github.commands.feedback.GitHubPrNodeIdResolver.GRAPHQL_TIMEOUT;

import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmCommentFormatter;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlResponse;

/** Reads each recorded comment before a write on it, and lets the write reach only a comment of this account. */
@RequiredArgsConstructor
final class GitHubOwnComments {
    private final GitHubCalls gitHub;
    private final GitHubPrNodeIdResolver prNodeIdResolver;

    /** The write on one comment that this account wrote, after its type and text were read. */
    @FunctionalInterface
    interface Correction {
        CopyUpdateReceipt apply(GitHubCalls.Access access, CopyReceipt copy, String type, String original);
    }

    List<CopyUpdateReceipt> correct(
            WorkspaceConnectionRef source, String subject, List<CopyReceipt> copies, Correction correction) {
        return correct(source, subject, copies, null, null, correction);
    }

    /** The same for comments that must be on this item. The text of a submitted review counts as a comment here. */
    List<CopyUpdateReceipt> correctOnItem(
            WorkspaceConnectionRef source, String subject, List<CopyReceipt> copies, Correction correction) {
        var client = gitHub.ofWorkspace(source.workspaceId(), source.connectionId());
        return correct(source, subject, copies, prNodeIdResolver.resolveSubject(client, subject), client, correction);
    }

    @Nullable
    CopyReceipt confirm(WorkspaceConnectionRef source, String subject, CopyReceipt copy, String marker) {
        try {
            var client = gitHub.ofWorkspace(source.workspaceId(), source.connectionId());
            String item = prNodeIdResolver.resolveSubject(client, subject);
            var read = correct(
                    source,
                    subject,
                    List.of(copy),
                    item,
                    client,
                    (access, address, type, body) -> ScmCommentFormatter.carries(body, marker)
                            ? new CopyUpdateReceipt(
                                    address.copyId(),
                                    CopyUpdateKind.EDITED,
                                    address.externalRef(),
                                    address.externalUrl(),
                                    null)
                            : unverified(address));
            return read.getFirst().kind() == CopyUpdateKind.EDITED ? copy : null;
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private List<CopyUpdateReceipt> correct(
            WorkspaceConnectionRef source,
            String subject,
            List<CopyReceipt> copies,
            @Nullable String item,
            GitHubCalls.@Nullable Access existingAccess,
            Correction correction) {
        var access = existingAccess;
        List<CopyUpdateReceipt> outcomes = new ArrayList<>();
        for (CopyReceipt copy : copies) {
            String externalRef = copy.externalRef();
            if (externalRef == null || externalRef.isBlank()) {
                outcomes.add(
                        CopyUpdateReceipt.transientFailure(copy.copyId(), "Copy has no recorded provider reference"));
                continue;
            }
            try {
                if (access == null) access = gitHub.ofWorkspace(source.workspaceId(), source.connectionId());
                ClientGraphQlResponse read = access.graphQl(GRAPHQL_TIMEOUT)
                        .document("""
                                query ReadPracticeCopy($id:ID!){node(id:$id){__typename
                                  ... on PullRequestReviewComment{id body viewerDidAuthor pullRequest{id}}
                                  ... on PullRequestReview{id body viewerDidAuthor state pullRequest{id}}
                                  ... on IssueComment{id body viewerDidAuthor issue{id} commentPullRequest:pullRequest{id}}
                                }}
                                """)
                        .variable("id", externalRef)
                        .execute()
                        .block();
                if (read != null && prNodeIdResolver.commentGone(access, subject, read)) {
                    outcomes.add(CopyUpdateReceipt.gone(copy.copyId(), "The provider copy no longer exists"));
                    continue;
                }
                Object node = read == null || !read.getErrors().isEmpty()
                        ? null
                        : read.field("node").getValue();
                if (node == null) {
                    outcomes.add(CopyUpdateReceipt.transientFailure(copy.copyId(), "Existing copy could not be read"));
                    continue;
                }
                if (!(node instanceof Map<?, ?> note)
                        || !externalRef.equals(note.get("id"))
                        || !(note.get("__typename") instanceof String type)
                        || !("IssueComment".equals(type)
                                || "PullRequestReviewComment".equals(type)
                                || (item != null
                                        && "PullRequestReview".equals(type)
                                        && "COMMENTED".equals(note.get("state"))))
                        || (item != null && !onItem(note, item))
                        || !(note.get("body") instanceof String original)
                        || !(note.get("viewerDidAuthor") instanceof Boolean own)) {
                    outcomes.add(unverified(copy));
                    continue;
                }
                if (!own) {
                    outcomes.add(CopyUpdateReceipt.writtenByAnotherAccount(copy.copyId()));
                    continue;
                }
                outcomes.add(correction.apply(access, copy, type, original));
            } catch (OutboundEgressSuppressedException e) {
                throw e;
            } catch (RuntimeException e) {
                outcomes.add(CopyUpdateReceipt.failed(copy.copyId(), e, "Provider correction failed"));
            }
        }
        return List.copyOf(outcomes);
    }

    private static boolean onItem(Map<?, ?> note, String item) {
        return (note.get("pullRequest") instanceof Map<?, ?> pull && item.equals(pull.get("id")))
                || (note.get("commentPullRequest") instanceof Map<?, ?> commentPull
                        && item.equals(commentPull.get("id")))
                || (note.get("issue") instanceof Map<?, ?> issue && item.equals(issue.get("id")));
    }

    static CopyUpdateReceipt unverified(CopyReceipt copy) {
        return new CopyUpdateReceipt(
                copy.copyId(),
                CopyUpdateKind.UNSUPPORTED,
                copy.externalRef(),
                copy.externalUrl(),
                "Existing copy authority could not be verified");
    }
}
