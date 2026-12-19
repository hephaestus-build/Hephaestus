package de.tum.cit.aet.hephaestus.integration.scm.gitlab.feedback;

import static de.tum.cit.aet.hephaestus.integration.scm.gitlab.feedback.GitLabMrResolver.GRAPHQL_TIMEOUT;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.FeedbackDeliveryException;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.SummaryContent;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.SummaryHandle;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.SummaryWriter;
import de.tum.cit.aet.hephaestus.integration.core.egress.OutboundEgressGateway;
import de.tum.cit.aet.hephaestus.integration.core.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.integration.core.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.scm.feedback.ScmFeedbackFormatter;
import de.tum.cit.aet.hephaestus.integration.scm.feedback.ScmFeedbackTargetResolver;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlClientProvider;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@OutboundEgressGateway
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabSummaryWriter implements SummaryWriter {

    private static final Logger log = LoggerFactory.getLogger(GitLabSummaryWriter.class);

    private final GitLabGraphQlClientProvider gitLabProvider;
    private final OutboundEgressGuard egressGuard;
    private final ScmFeedbackTargetResolver targets;
    private final ScmFeedbackFormatter formatter;

    public GitLabSummaryWriter(
            GitLabGraphQlClientProvider gitLabProvider,
            OutboundEgressGuard egressGuard,
            ScmFeedbackTargetResolver targets,
            ScmFeedbackFormatter formatter) {
        this.gitLabProvider = gitLabProvider;
        this.egressGuard = egressGuard;
        this.targets = targets;
        this.formatter = formatter;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    /**
     * Edit an existing MR/issue note in place via the {@code updateNote} mutation. No noteable
     * resolution is needed — the note's own global id ({@code externalId}, e.g. {@code
     * gid://gitlab/Note/123}) addresses it directly. Returns a typed {@link CopyUpdateReceipt}: a
     * confirmed-deleted note is {@code GONE} (caller re-posts); a rate-limit / transport / unknown
     * error is {@code TRANSIENT} (caller keeps the prior summary, does not re-post, so a flaky
     * update never double-posts). Only a blank external id throws {@link
     * FeedbackDeliveryException}.
     */
    @Override
    public CopyUpdateReceipt updateSummary(FeedbackTarget target, SummaryHandle existing, SummaryContent content) {
        String externalId = existing.externalRef();
        targets.subject(target, kind());
        long scopeId = target.integration().workspaceId();
        if (externalId == null || externalId.isBlank()) {
            throw new FeedbackDeliveryException("Cannot edit a GitLab note in place. The external note id is missing.");
        }
        if (gitLabProvider.isRateLimitCritical(scopeId)) {
            return CopyUpdateReceipt.transientFailure(
                    content.copyId(), "The GitLab rate limit is critical for scope " + scopeId);
        }
        ClientGraphQlResponse response;
        try {
            String body = formatter.footer(target.item()).summary(content);
            egressGuard.requireDeliveryAllowed("gitlab.update-summary");
            response = gitLabProvider
                    .forScope(scopeId)
                    .documentName("UpdateNote")
                    .variable("id", externalId)
                    .variable("body", body)
                    .execute()
                    .block(GRAPHQL_TIMEOUT);
        } catch (OutboundEgressSuppressedException e) {
            throw e;
        } catch (RuntimeException e) {
            return CopyUpdateReceipt.transientFailure(
                    content.copyId(), "updateNote transport error: " + e.getMessage());
        }

        if (response == null) {
            return CopyUpdateReceipt.transientFailure(content.copyId(), "The updateNote mutation returned no response");
        }

        // A DELETED note surfaces as a TOP-LEVEL GraphQL error (the global id resolves to nothing),
        // NOT a mutation-payload error — GitLab returns no `updateNote` object at all. Left
        // unchecked, that falls through to the no-id branch below and is mis-read as TRANSIENT, so
        // an orphaned summary never re-posts.
        List<String> topLevelErrors = Objects.requireNonNull(response).getErrors().stream()
                .map(e -> e.getMessage())
                .filter(Objects::nonNull)
                .toList();
        if (!topLevelErrors.isEmpty()) {
            return looksGone(topLevelErrors)
                    ? CopyUpdateReceipt.gone(content.copyId(), "GitLab updateNote (top-level): " + topLevelErrors)
                    : CopyUpdateReceipt.transientFailure(
                            content.copyId(), "GitLab updateNote top-level errors: " + topLevelErrors);
        }

        List<String> mutationErrors =
                Objects.requireNonNull(response).field("updateNote.errors").getValue();
        if (mutationErrors != null && !mutationErrors.isEmpty()) {
            return looksGone(mutationErrors)
                    ? CopyUpdateReceipt.gone(content.copyId(), "GitLab updateNote: " + mutationErrors)
                    : CopyUpdateReceipt.transientFailure(
                            content.copyId(), "GitLab updateNote failed: " + mutationErrors);
        }

        String noteId =
                Objects.requireNonNull(response).field("updateNote.note.id").getValue();
        if (noteId == null) {
            // The mutation neither confirmed gone nor returned an id — treat as transient, don't
            // double-post.
            return CopyUpdateReceipt.transientFailure(content.copyId(), "No note id in updateNote response");
        }
        log.info("Edited GitLab note in place: workspaceId={}, noteId={}", scopeId, noteId);
        return CopyUpdateReceipt.edited(
                content.copyId(),
                new SummaryHandle(noteId, response.field("updateNote.note.url").getValue()));
    }

    // GitLab reports deleted notes through free-text mutation errors.
    private static boolean looksGone(List<String> errors) {
        return errors.stream()
                .filter(Objects::nonNull)
                .map(e -> e.toLowerCase(Locale.ROOT))
                .anyMatch(e -> e.contains("not found")
                        || e.contains("does not exist")
                        || e.contains("could not be found")
                        || e.contains("couldn't be found"));
    }
}
