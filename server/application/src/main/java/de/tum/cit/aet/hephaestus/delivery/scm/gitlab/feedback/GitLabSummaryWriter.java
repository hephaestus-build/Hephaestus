package de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback;

import static de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback.GitLabMrResolver.GRAPHQL_TIMEOUT;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.delivery.egress.GraphQlWrite;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGateway;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmFeedbackFormatter;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmFeedbackTargetResolver;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDeliveryException;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryContent;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryHandle;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryWriter;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabTokenService;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
@ConditionalOnServerRole
@OutboundEgressGateway
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabSummaryWriter implements SummaryWriter {

    private static final Logger log = LoggerFactory.getLogger(GitLabSummaryWriter.class);

    private final GitLabGraphQlClientProvider gitLabProvider;
    private final GitLabNotesApi http;
    private final GitLabTokenService tokenService;
    private final OutboundEgressGuard egressGuard;
    private final ScmFeedbackTargetResolver targets;
    private final ScmFeedbackFormatter formatter;

    public GitLabSummaryWriter(
            GitLabGraphQlClientProvider gitLabProvider,
            GitLabNotesApi http,
            GitLabTokenService tokenService,
            OutboundEgressGuard egressGuard,
            ScmFeedbackTargetResolver targets,
            ScmFeedbackFormatter formatter) {
        this.gitLabProvider = gitLabProvider;
        this.http = http;
        this.tokenService = tokenService;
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
     * note that a read shows deleted is {@code GONE} (caller re-posts); a note that another account
     * wrote and that the current one may not edit is {@code WRITTEN_BY_ANOTHER_ACCOUNT}; a
     * rate-limit / transport / unknown error is {@code TRANSIENT} (caller keeps the prior summary,
     * does not re-post, so a flaky update never double-posts). Only a blank external id throws
     * {@link FeedbackDeliveryException}.
     */
    @Override
    public CopyUpdateReceipt updateSummary(FeedbackTarget target, SummaryHandle existing, SummaryContent content) {
        String externalId = existing.externalRef();
        String subject = targets.subject(target, kind());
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
            var write = new GraphQlWrite(egressGuard);
            var request = gitLabProvider
                    .forWrites(scopeId, write)
                    .documentName("UpdateNote")
                    .variable("id", externalId)
                    .variable("body", body);
            response = write.send(request, GRAPHQL_TIMEOUT);
        } catch (OutboundEgressSuppressedException e) {
            throw e;
        } catch (RuntimeException e) {
            return CopyUpdateReceipt.transientFailure(
                    content.copyId(), "updateNote transport error: " + e.getMessage());
        }

        if (response == null) {
            return CopyUpdateReceipt.transientFailure(content.copyId(), "The updateNote mutation returned no response");
        }

        // A deleted note, and a note that the account may not edit, surface as a TOP-LEVEL GraphQL
        // error with one shared message, NOT as a mutation-payload error: GitLab returns no
        // `updateNote` object at all.
        List<String> topLevelErrors = Objects.requireNonNull(response).getErrors().stream()
                .map(e -> e.getMessage())
                .filter(Objects::nonNull)
                .toList();
        if (!topLevelErrors.isEmpty()) {
            return absentOrRefused(topLevelErrors)
                    ? readRefused(scopeId, subject, externalId, content.copyId())
                    : CopyUpdateReceipt.transientFailure(
                            content.copyId(), "GitLab updateNote top-level errors: " + topLevelErrors);
        }

        List<String> mutationErrors =
                Objects.requireNonNull(response).field("updateNote.errors").getValue();
        if (mutationErrors != null && !mutationErrors.isEmpty()) {
            return absentOrRefused(mutationErrors)
                    ? readRefused(scopeId, subject, externalId, content.copyId())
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

    /** Reads why GitLab refused the edit. Only a read tells a deleted note from one that the account may not edit. */
    private CopyUpdateReceipt readRefused(long scopeId, String subject, String externalId, UUID copyId) {
        var ref = GitLabDiscussionNotes.NOTE_REF.matcher(externalId);
        if (!ref.matches()) return CopyUpdateReceipt.transientFailure(copyId, "The summary has no GitLab note id");
        long noteId = Long.parseLong(ref.group(2));
        try {
            String server = tokenService.resolveServerUrl(scopeId);
            boolean issue = GitLabMrResolver.isIssueSubject(subject);
            var item = issue
                    ? GitLabMrResolver.parseIssueSubjectExternalId(subject)
                    : GitLabMrResolver.parseSubjectExternalId(subject);
            String itemApi = issue
                    ? GitLabDiffVersionReader.issueApi(server, item)
                    : GitLabDiffVersionReader.mergeRequestApi(server, item);
            var read = http.exchange(
                    scopeId, HttpMethod.GET, http.authorized(scopeId, URI.create(itemApi + "/notes/" + noteId)), null);
            if (GitLabNotesApi.notFound(read))
                return http.readable(scopeId, http.authorized(scopeId, URI.create(itemApi)), item.iid())
                        ? CopyUpdateReceipt.gone(copyId, "The summary no longer exists")
                        : CopyUpdateReceipt.transientFailure(copyId, "The merge request or issue could not be read");
            JsonNode note = read.status() == 200 ? read.json() : null;
            if (note == null) return CopyUpdateReceipt.transientFailure(copyId, "The summary could not be read");
            long account = http.currentUser(
                    scopeId, http.authorized(scopeId, URI.create(server.replaceAll("/+$", "") + "/api/v4/user")));
            return GitLabDiscussionNotes.writtenByAnother(note, noteId, ref.group(1), account)
                    ? CopyUpdateReceipt.writtenByAnotherAccount(copyId)
                    : CopyUpdateReceipt.transientFailure(copyId, "GitLab refused to edit the summary");
        } catch (RuntimeException unreadable) {
            return CopyUpdateReceipt.transientFailure(copyId, "The refused summary edit could not be checked");
        }
    }

    // GitLab has one free text for a note that is gone and for a note that the account may not edit.
    private static boolean absentOrRefused(List<String> errors) {
        return errors.stream()
                .filter(Objects::nonNull)
                .map(e -> e.toLowerCase(Locale.ROOT))
                .anyMatch(e -> e.contains("not found")
                        || e.contains("does not exist")
                        || e.contains("could not be found")
                        || e.contains("couldn't be found"));
    }
}
