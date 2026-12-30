package de.tum.cit.aet.hephaestus.delivery.scm.github.feedback;

import static de.tum.cit.aet.hephaestus.delivery.scm.github.feedback.GitHubPrNodeIdResolver.GRAPHQL_TIMEOUT;

import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateReceipt;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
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
        List<CopyUpdateReceipt> outcomes = new ArrayList<>();
        GitHubCalls.Access access = null;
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
                        .document(
                                "query ReadPracticeCopy($id:ID!){node(id:$id){__typename ... on PullRequestReviewComment{id body viewerDidAuthor} ... on IssueComment{id body viewerDidAuthor}}}")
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
                        || !("IssueComment".equals(type) || "PullRequestReviewComment".equals(type))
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

    static CopyUpdateReceipt unverified(CopyReceipt copy) {
        return new CopyUpdateReceipt(
                copy.copyId(),
                CopyUpdateKind.UNSUPPORTED,
                copy.externalRef(),
                copy.externalUrl(),
                "Existing copy authority could not be verified");
    }
}
