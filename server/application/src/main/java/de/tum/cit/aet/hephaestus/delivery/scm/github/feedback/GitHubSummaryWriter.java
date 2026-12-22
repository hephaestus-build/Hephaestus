package de.tum.cit.aet.hephaestus.delivery.scm.github.feedback;

import static de.tum.cit.aet.hephaestus.delivery.scm.github.feedback.GitHubPrNodeIdResolver.GRAPHQL_TIMEOUT;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.GraphQlWrite;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmFeedbackFormatter;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmFeedbackTargetResolver;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDeliveryException;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.delivery.spi.OutboundEgressGateway;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryContent;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryHandle;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryWriter;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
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
public class GitHubSummaryWriter implements SummaryWriter {

    private static final Logger log = LoggerFactory.getLogger(GitHubSummaryWriter.class);

    private final GitHubGraphQlClientProvider gitHubProvider;
    private final GitHubPrNodeIdResolver nodeIds;
    private final OutboundEgressGuard egressGuard;
    private final ScmFeedbackTargetResolver targets;
    private final ScmFeedbackFormatter formatter;

    public GitHubSummaryWriter(
            GitHubGraphQlClientProvider gitHubProvider,
            GitHubPrNodeIdResolver nodeIds,
            OutboundEgressGuard egressGuard,
            ScmFeedbackTargetResolver targets,
            ScmFeedbackFormatter formatter) {
        this.gitHubProvider = gitHubProvider;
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
    static String reviewBody(
            ScmFeedbackTargetResolver targets, FeedbackTarget target, PrCoordinates pr, String summary) {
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
     * <p>Mirrors the GitLab channel's typed outcome: rate-limit / transport / unknown errors are
     * {@code TRANSIENT} (keep the prior summary, do not re-post); a comment that a read shows deleted is
     * {@code GONE} (re-post); a comment that another account wrote and that the current one may not
     * edit is {@code WRITTEN_BY_ANOTHER_ACCOUNT}; only a blank external id — a data bug — throws.
     */
    @Override
    public CopyUpdateReceipt updateSummary(FeedbackTarget target, SummaryHandle existing, SummaryContent content) {
        String externalId = existing.externalRef();
        String subject = targets.subject(target, kind());
        long scopeId = target.integration().workspaceId();
        if (externalId == null || externalId.isBlank()) {
            throw new FeedbackDeliveryException(
                    "Cannot edit a GitHub comment in place. The external comment id is missing.");
        }
        if (gitHubProvider.isRateLimitCritical(scopeId)) {
            return CopyUpdateReceipt.transientFailure(
                    content.copyId(), "The GitHub rate limit is critical for scope " + scopeId);
        }

        ClientGraphQlResponse response;
        // A pull request summary is the body of its feedback review; any other summary is an issue comment.
        boolean review = externalId.startsWith("PRR_");
        try {
            egressGuard.requireDeliveryAllowed("github.update-summary");
            String body = formatter.footer(target.item()).summary(content);
            if (review && target.commandCommentId() != null)
                body = reviewBody(targets, target, parseSubjectExternalId(subject), body);
            var write = new GraphQlWrite(egressGuard);
            var request = gitHubProvider
                    .forWrites(scopeId, write)
                    .documentName(review ? "UpdateFeedbackReview" : "UpdateIssueComment")
                    .variable("id", externalId)
                    .variable("body", body);
            response = write.send(request, GRAPHQL_TIMEOUT);
        } catch (OutboundEgressSuppressedException e) {
            throw e;
        } catch (RuntimeException e) {
            return CopyUpdateReceipt.transientFailure(
                    content.copyId(), "updateIssueComment transport error: " + e.getMessage());
        }

        if (response == null) {
            return CopyUpdateReceipt.transientFailure(
                    content.copyId(), "The updateIssueComment mutation returned no response");
        }
        gitHubProvider.trackRateLimit(scopeId, response);

        // A deleted comment, one that the token cannot see and one that the account may not edit all
        // surface as a top-level GraphQL error.
        if (response.getErrors() != null && !response.getErrors().isEmpty()) {
            List<String> errors = response.getErrors().stream()
                    .map(e -> e.getMessage())
                    .filter(Objects::nonNull)
                    .toList();
            return readRefused(scopeId, subject, externalId, content.copyId(), errors);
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
                new SummaryHandle(
                        commentNodeId,
                        response.field((review
                                                ? "updatePullRequestReview.pullRequestReview"
                                                : "updateIssueComment.issueComment")
                                        + ".url")
                                .getValue()));
    }

    /** Reads why GitHub refused the edit: the comment is gone, or another account wrote it and keeps it. */
    private CopyUpdateReceipt readRefused(
            long scopeId, String subject, String externalId, UUID copyId, List<String> errors) {
        try {
            var read = gitHubProvider
                    .forScope(scopeId)
                    .document("query ReadSummaryAuthor($id:ID!){node(id:$id){__typename"
                            + " ... on PullRequestReview{id viewerDidAuthor viewerCanUpdate}"
                            + " ... on IssueComment{id viewerDidAuthor viewerCanUpdate}}}")
                    .variable("id", externalId)
                    .execute()
                    .block(GRAPHQL_TIMEOUT);
            if (read != null && nodeIds.commentGone(scopeId, subject, read))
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
