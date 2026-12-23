package de.tum.cit.aet.hephaestus.mentor.scm.gitlab.issuecomment;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabEventType;
import de.tum.cit.aet.hephaestus.delivery.scm.gitlab.workspace.GitLabCommentReplySink;
import de.tum.cit.aet.hephaestus.reviews.events.BotCommandReceivedEvent;
import de.tum.cit.aet.hephaestus.reviews.events.ReviewCommand;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmPullRequestItems;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.BaseGitLabProcessor;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabEventAction;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabWebhookContextResolver;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issuecomment.GitLabIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issuecomment.dto.GitLabNoteEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabMergeRequestReadiness;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequestreview.GitLabReviewReconciler;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequestreviewcomment.GitLabDiffNoteWebhookProcessor;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.user.GitLabUserService;
import java.time.Instant;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** Handles GitLab note webhook events, routing to the appropriate processor by noteable type. */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabNoteEventHandler implements ProviderEventHandler<GitLabNoteEventDTO> {
    private static final EventTypeKey KEY = new EventTypeKey(IntegrationKind.GITLAB, GitLabEventType.NOTE.getValue());

    private static final Logger log = LoggerFactory.getLogger(GitLabNoteEventHandler.class);

    private final GitLabIssueCommentProcessor issueCommentProcessor;
    private final GitLabDiffNoteWebhookProcessor diffNoteProcessor;
    private final GitLabMergeRequestReadiness mergeRequestReadiness;
    private final GitLabWebhookContextResolver contextResolver;
    private final GitLabUserService userService;
    private final GitLabReviewReconciler reviewReconciler;
    private final ApplicationEventPublisher eventPublisher;
    private final ScmPullRequestItems pullRequestItems;

    GitLabNoteEventHandler(
            GitLabIssueCommentProcessor issueCommentProcessor,
            GitLabDiffNoteWebhookProcessor diffNoteProcessor,
            GitLabMergeRequestReadiness mergeRequestReadiness,
            GitLabWebhookContextResolver contextResolver,
            GitLabUserService userService,
            GitLabReviewReconciler reviewReconciler,
            ApplicationEventPublisher eventPublisher,
            ScmPullRequestItems pullRequestItems) {
        this.issueCommentProcessor = issueCommentProcessor;
        this.diffNoteProcessor = diffNoteProcessor;
        this.mergeRequestReadiness = mergeRequestReadiness;
        this.contextResolver = contextResolver;
        this.userService = userService;
        this.reviewReconciler = reviewReconciler;
        this.eventPublisher = eventPublisher;
        this.pullRequestItems = pullRequestItems;
    }

    @Override
    public EventTypeKey key() {
        return KEY;
    }

    @Override
    public Class<GitLabNoteEventDTO> payloadType() {
        return GitLabNoteEventDTO.class;
    }

    @Override
    public void handle(GitLabNoteEventDTO event, EventAttempt attempt) {
        attempt.once(() -> handleEvent(event, attempt));
    }

    private void handleEvent(GitLabNoteEventDTO event, EventAttempt attempt) {
        var note = event.objectAttributes();
        if (note == null) {
            log.warn("Received note event with missing object_attributes");
            return;
        }

        if (event.project() == null) {
            log.warn("Received note event with missing project data");
            return;
        }

        // A system note is not a comment, but the three that record a review decision on a merge
        // request are the only place GitLab says who approved, withdrew an approval or requested
        // changes, and when; the sync reads the same notes, so the record agrees either way.
        if (event.isSystemNote()
                && (!"MergeRequest".equals(event.noteableType())
                        || !GitLabReviewReconciler.isReviewDecision(note.note()))) {
            return;
        }

        // Skip notes on confidential issues
        if (event.isConfidentialIssue()) {
            log.debug("Skipped note on confidential issue: noteId={}", note.id());
            return;
        }

        String projectPath = event.project().pathWithNamespace();
        if (projectPath == null || projectPath.isBlank()) {
            log.warn("Received note event with missing project path");
            return;
        }
        String safeProjectPath = Objects.requireNonNullElse(sanitizeForLog(projectPath), "<unknown>");
        GitLabEventAction action = event.actionType();
        String noteableType = event.noteableType();

        if (!"Issue".equals(noteableType) && !"MergeRequest".equals(noteableType)) return;
        if (!event.isSystemNote() && action == GitLabEventAction.UNKNOWN) {
            log.debug("Skipped note with unknown action: projectPath={}, noteId={}", safeProjectPath, note.id());
            return;
        }

        log.info(
                "Processing note event: projectPath={}, noteableType={}, noteId={}, action={}",
                safeProjectPath,
                noteableType,
                note.id(),
                action);

        ProcessingContext context = contextResolver.resolve(projectPath, action.getValue(), "note");
        if (context == null) {
            return;
        }

        var parent = issueCommentProcessor.resolveParent(event, context);
        if (parent == null) return;
        if (event.isSystemNote()) {
            if (parent instanceof PullRequest pull) recordReviewDecision(event, pull, context);
            return;
        }
        if (event.isInternalNote()) {
            issueCommentProcessor.recordInternalNote(parent, context);
            return;
        }

        // A stored note can belong to another parent, or a later edit may already have removed the command.
        String body;
        if (event.isDiffNote()) {
            var comment = diffNoteProcessor.processDiffNote(event, context);
            if (comment == null) return;
            body = comment.getBody();
        } else {
            var comment = issueCommentProcessor.processNote(event, parent, context);
            if (comment == null) return;
            body = comment.getBody();
        }
        if (parent instanceof PullRequest pull
                && action == GitLabEventAction.CREATE
                && ReviewCommand.matches(note.note())
                && ReviewCommand.matches(body)) {
            handleBotCommand(event, context, pull, safeProjectPath, attempt);
        }
    }

    /**
     * Records the review decision a system note names its author for. A note's embedded
     * {@code merge_request.detailed_merge_status} is the merge request's, not its author's: GitLab reports
     * {@code requested_changes} there on every note while anyone's request for changes stands.
     */
    private void recordReviewDecision(GitLabNoteEventDTO event, PullRequest pullRequest, ProcessingContext context) {
        var note = Objects.requireNonNull(event.objectAttributes());
        String body = note.note();
        if (body == null) return;
        Instant at = BaseGitLabProcessor.parseGitLabTimestamp(note.createdAt());
        if (at == null) return;
        User author = userService.findOrCreateUser(event.user(), Objects.requireNonNull(context.providerId()));
        if (author == null) return;
        // The same GID the GraphQL sync gives the note, so a later sync finds the row this made.
        if (reviewReconciler.recordSystemNote(
                pullRequest,
                author,
                new GitLabReviewReconciler.SystemNote(body, at, "gid://gitlab/Note/" + note.id(), true),
                pullRequest.getProviderId())) {
            mergeRequestReadiness.forgetReviewReadiness(pullRequest);
        }
    }

    private void handleBotCommand(
            GitLabNoteEventDTO event,
            ProcessingContext context,
            PullRequest pull,
            String safeProjectPath,
            EventAttempt attempt) {
        var attrs = Objects.requireNonNull(event.objectAttributes());
        Long scopeId = context.scopeId();
        if (attempt.isTooLateToRespond()) {
            log.info("Skipped review command: reason=tooLate, workspaceId={}", scopeId);
            return;
        }
        // A command without a named author cannot be authorized downstream.
        var user = event.user();
        Long providerId = context.providerId();
        if (user == null || user.id() == null || providerId == null || scopeId == null || attrs.id() == null) {
            log.warn(
                    "Bot command: no identifiable author on the note payload, projectPath={}, mrIid={}, noteId={}",
                    safeProjectPath,
                    pull.getNumber(),
                    attrs.id());
            return;
        }

        // An erased person's note is stored nowhere, so their command publishes nothing either.
        if (BaseGitLabProcessor.skipped(userService.erased(providerId, user.id()))) return;

        log.debug("Review command detected: scopeId={}, mrIid={}, noteId={}", scopeId, pull.getNumber(), attrs.id());

        String username = user.username();
        if (username == null) {
            log.warn(
                    "Bot command: note author has no username, projectPath={}, mrIid={}",
                    safeProjectPath,
                    pull.getNumber());
            return;
        }

        // The scope is the workspace whose connection received the note; only its own item may be reviewed.
        var item = pullRequestItems.find(scopeId, pull.getId()).orElse(null);
        if (item == null) {
            log.warn(
                    "Bot command: the workspace has no item for this merge request, projectPath={}, mrIid={}",
                    safeProjectPath,
                    pull.getNumber());
            return;
        }

        eventPublisher.publishEvent(new BotCommandReceivedEvent(
                IntegrationKind.GITLAB,
                scopeId,
                item.itemId(),
                providerId,
                user.id().longValue(),
                attrs.id(),
                GitLabCommentReplySink.address(pull.getNativeId(), attrs.discussionId())));
    }
}
