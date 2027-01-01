package de.tum.cit.aet.hephaestus.context.integrations.github.commands.feedback;

import static de.tum.cit.aet.hephaestus.context.integrations.github.commands.feedback.GitHubPrNodeIdResolver.GRAPHQL_TIMEOUT;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.GraphQlWrite;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmCommentFormatter;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmCommentTargetResolver;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackDeliveryException;
import de.tum.cit.aet.hephaestus.context.commands.spi.OutboundEgressGateway;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryComment;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryCommentWriter;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryReceipt;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

@Component
@ConditionalOnServerRole
@OutboundEgressGateway
public class GitHubSummaryWriter implements SummaryCommentWriter {

    private static final Logger log = LoggerFactory.getLogger(GitHubSummaryWriter.class);

    private final GitHubCalls gitHub;
    private final GitHubPrNodeIdResolver nodeIds;
    private final OutboundEgressGuard egressGuard;
    private final ScmCommentTargetResolver targets;
    private final ScmCommentFormatter formatter;

    public GitHubSummaryWriter(
            GitHubCalls gitHub,
            GitHubPrNodeIdResolver nodeIds,
            OutboundEgressGuard egressGuard,
            ScmCommentTargetResolver targets,
            ScmCommentFormatter formatter) {
        this.gitHub = gitHub;
        this.nodeIds = nodeIds;
        this.egressGuard = egressGuard;
        this.targets = targets;
        this.formatter = formatter;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    // A GitHub conversation has no nested replies. Link to the command even when the reader opens the review by email.
    static String reviewBody(ScmCommentTargetResolver targets, CommentTarget target, PrCoordinates pr, String summary) {
        Long comment = target.commandCommentId();
        if (comment == null) return summary;
        var link = UriComponentsBuilder.fromUriString(targets.serverUrl(target, IntegrationKind.GITHUB))
                .pathSegment("{owner}", "{repo}", "pull", Integer.toString(pr.number()))
                .fragment("issuecomment-" + comment)
                .encode()
                .buildAndExpand(pr.owner(), pr.name())
                .toUriString();
        return "In reply to [the review request](" + link + ")\n\n" + summary;
    }

    /**
     * Edit an already-posted summary comment in place via the {@code updateIssueComment} mutation
     * (ADR 0021 re-review UX). GitHub addresses both PR-level and issue comments as {@code
     * IssueComment}s, so the same mutation edits either, and the comment's own node id ({@code
     * externalId}) addresses it directly.
     *
     * <p>Mirrors the GitLab channel's typed outcome: a refusal for a rate limit is {@code LIMITED} (the
     * comment is as it was, edit it later); transport / unknown errors are {@code TRANSIENT} (keep the
     * prior summary, do not re-post); a comment that a read shows deleted is
     * {@code GONE} (re-post); a comment that another account wrote and that the current one may not
     * edit is {@code WRITTEN_BY_ANOTHER_ACCOUNT}; only a blank external id — a data bug — throws.
     */
    @Override
    public CopyUpdateReceipt updateSummary(CommentTarget target, SummaryReceipt existing, SummaryComment content) {
        String externalId = existing.externalRef();
        String subject = targets.subject(target, kind());
        long scopeId = target.integration().workspaceId();
        if (externalId == null || externalId.isBlank()) {
            throw new FeedbackDeliveryException(
                    "Cannot edit a GitHub comment in place. The external comment id is missing.");
        }

        GitHubCalls.Access access;
        ClientGraphQlResponse response;
        // A pull request summary is the body of its feedback review; any other summary is an issue comment.
        boolean review = externalId.startsWith("PRR_");
        try {
            egressGuard.requireDeliveryAllowed("github.update-summary");
            String body = formatter.footer(target.item()).summary(content);
            if (review && target.commandCommentId() != null)
                body = reviewBody(targets, target, parseSubjectExternalId(subject), body);
            var write = new GraphQlWrite(egressGuard);
            access = gitHub.ofWorkspace(scopeId, target.integration().connectionId());
            var request = access.graphQl(GRAPHQL_TIMEOUT, write)
                    .documentName(review ? "UpdateFeedbackReview" : "UpdateIssueComment")
                    .variable("id", externalId)
                    .variable("body", body);
            response = write.send(request);
        } catch (OutboundEgressSuppressedException e) {
            throw e;
        } catch (RuntimeException e) {
            return CopyUpdateReceipt.failed(
                    content.copyId(), e, "updateIssueComment transport error: " + e.getMessage());
        }

        if (response == null) {
            return CopyUpdateReceipt.transientFailure(
                    content.copyId(), "The updateIssueComment mutation returned no response");
        }

        // A deleted comment, one that the token cannot see and one that the account may not edit all
        // surface as a top-level GraphQL error.
        if (response.getErrors() != null && !response.getErrors().isEmpty()) {
            List<String> errors = response.getErrors().stream()
                    .map(e -> e.getMessage())
                    .filter(Objects::nonNull)
                    .toList();
            return readRefused(access, subject, externalId, content.copyId(), errors);
        }

        String commentNodeId = response.field(
                        (review ? "updatePullRequestReview.pullRequestReview" : "updateIssueComment.issueComment")
                                + ".id")
                .getValue();
        if (commentNodeId == null) {
            // Neither confirmed gone nor returned an id — transient, don't double-post.
            return CopyUpdateReceipt.transientFailure(content.copyId(), "No comment id in updateIssueComment response");
        }
        log.info("Edited GitHub comment in place: workspaceId={}, commentId={}", scopeId, commentNodeId);
        return CopyUpdateReceipt.edited(
                content.copyId(),
                new SummaryReceipt(
                        commentNodeId,
                        response.field((review
                                                ? "updatePullRequestReview.pullRequestReview"
                                                : "updateIssueComment.issueComment")
                                        + ".url")
                                .getValue()));
    }

    /** Reads why GitHub refused the edit: the comment is gone, or another account wrote it and keeps it. */
    private CopyUpdateReceipt readRefused(
            GitHubCalls.Access access, String subject, String externalId, UUID copyId, List<String> errors) {
        try {
            var read = access.graphQl(GRAPHQL_TIMEOUT)
                    .document("query ReadSummaryAuthor($id:ID!){node(id:$id){__typename"
                            + " ... on PullRequestReview{id viewerDidAuthor viewerCanUpdate}"
                            + " ... on IssueComment{id viewerDidAuthor viewerCanUpdate}}}")
                    .variable("id", externalId)
                    .execute()
                    .block();
            if (read != null && nodeIds.commentGone(access, subject, read))
                return CopyUpdateReceipt.gone(copyId, "The summary no longer exists");
            if (read != null
                    && read.getErrors().isEmpty()
                    && read.field("node").getValue() instanceof Map<?, ?> comment
                    && externalId.equals(comment.get("id"))
                    && Boolean.FALSE.equals(comment.get("viewerDidAuthor"))
                    && Boolean.FALSE.equals(comment.get("viewerCanUpdate")))
                return CopyUpdateReceipt.writtenByAnotherAccount(copyId);
        } catch (RuntimeException unreadable) {
            return CopyUpdateReceipt.transientFailure(copyId, "The refused summary edit could not be checked");
        }
        return CopyUpdateReceipt.transientFailure(copyId, "GitHub updateIssueComment failed: " + errors);
    }

    static boolean isIssueSubject(String subjectExternalId) {
        return subjectExternalId != null && subjectExternalId.matches(".+/issues/\\d+");
    }

    static IssueCoordinates parseIssueSubjectExternalId(String subjectExternalId) {
        if (subjectExternalId == null || !subjectExternalId.matches(".+/issues/\\d+")) {
            throw new FeedbackDeliveryException(
                    "Invalid GitHub issue subjectExternalId (expected owner/repo/issues/number): " + subjectExternalId);
        }
        int marker = subjectExternalId.lastIndexOf("/issues/");
        String repoFullName = subjectExternalId.substring(0, marker);
        int number = Integer.parseInt(subjectExternalId.substring(marker + "/issues/".length()));
        String[] parts = repoFullName.split("/", 2);
        if (parts.length != 2) {
            throw new FeedbackDeliveryException(
                    "Invalid GitHub issue subjectExternalId (expected owner/repo/issues/number): " + subjectExternalId);
        }
        return new IssueCoordinates(parts[0], parts[1], number);
    }

    record IssueCoordinates(String owner, String name, int number) {}

    static PrCoordinates parseSubjectExternalId(String subjectExternalId) {
        if (subjectExternalId == null || subjectExternalId.isBlank()) {
            throw new FeedbackDeliveryException("subjectExternalId is required for GitHub PR feedback");
        }
        int hashIdx = subjectExternalId.lastIndexOf('#');
        if (hashIdx <= 0 || hashIdx == subjectExternalId.length() - 1) {
            throw new FeedbackDeliveryException(
                    "Invalid GitHub PR subjectExternalId (expected owner/repo#number): " + subjectExternalId);
        }
        String repoFullName = subjectExternalId.substring(0, hashIdx);
        String numberPart = subjectExternalId.substring(hashIdx + 1);
        String[] parts = repoFullName.split("/", 2);
        if (parts.length != 2) {
            throw new FeedbackDeliveryException(
                    "Invalid GitHub PR subjectExternalId (expected owner/repo#number): " + subjectExternalId);
        }
        int number;
        try {
            number = Integer.parseInt(numberPart);
        } catch (NumberFormatException e) {
            throw new FeedbackDeliveryException(
                    "Invalid GitHub PR subjectExternalId. The number must be an integer: " + subjectExternalId, e);
        }
        return new PrCoordinates(parts[0], parts[1], number);
    }

    record PrCoordinates(String owner, String name, int number) {}
}
