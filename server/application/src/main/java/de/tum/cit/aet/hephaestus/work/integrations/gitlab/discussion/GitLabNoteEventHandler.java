package de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.platform.metrics.ReviewRefusalRecorder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabDeliveries;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.BaseGitLabProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabEventAction;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabWebhookContextResolver;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.GitLabNoteProcessor.NoteData;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.dto.GitLabNoteEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.dto.GitLabNoteEventDTO.NoteAttributes;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.GitLabReviewDecisions;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestReadiness;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabEventHandling;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ReviewCommand;
import de.tum.cit.aet.hephaestus.work.spi.ReviewCommandStored;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** Handles the webhook of a note on an issue or a merge request. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabNoteEventHandler extends GitLabEventHandling<GitLabNoteEventDTO> {
    private static final Logger log = LoggerFactory.getLogger(GitLabNoteEventHandler.class);

    private final GitLabNoteParents parents;
    private final GitLabNoteProcessor notes;
    private final GitLabReviewDecisions decisions;
    private final GitLabMergeRequestReadiness mergeRequestReadiness;
    private final GitLabWebhookContextResolver contextResolver;
    private final GitLabUserService userService;
    private final ApplicationEventPublisher events;
    private final MeterRegistry meters;
    private final GitLabDeliveries deliveries;

    GitLabNoteEventHandler(
            GitLabNoteParents parents,
            GitLabNoteProcessor notes,
            GitLabReviewDecisions decisions,
            GitLabMergeRequestReadiness mergeRequestReadiness,
            GitLabWebhookContextResolver contextResolver,
            GitLabUserService userService,
            ApplicationEventPublisher events,
            MeterRegistry meters,
            GitLabDeliveries deliveries) {
        this.deliveries = deliveries;
        this.parents = parents;
        this.notes = notes;
        this.decisions = decisions;
        this.mergeRequestReadiness = mergeRequestReadiness;
        this.contextResolver = contextResolver;
        this.userService = userService;
        this.events = events;
        this.meters = meters;
    }

    @Override
    public String tool() {
        return "gitlab";
    }

    @Override
    public String eventName() {
        return "note";
    }

    @Override
    protected Class<GitLabNoteEventDTO> payloadType() {
        return GitLabNoteEventDTO.class;
    }

    @Override
    protected void handlePayload(Event delivery, GitLabNoteEventDTO event, EventSteps attempt) {
        writeOnce(attempt, () -> handleEvent(delivery, event, attempt));
        deliveries.note(delivery, event, attempt);
    }

    private void handleEvent(Event delivery, GitLabNoteEventDTO event, EventSteps attempt) {
        var note = event.objectAttributes();
        if (note == null) {
            log.warn("Received note event with missing object_attributes");
            return;
        }
        if (event.project() == null) {
            log.warn("Received note event with missing project data");
            return;
        }
        // A system note is no comment. Three of them say who approved, took an approval back or requested changes.
        if (event.isSystemNote()
                && (!"MergeRequest".equals(event.noteableType()) || !GitLabReviewDecisions.isDecision(note.note()))) {
            return;
        }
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
        ProcessingContext context = contextResolver
                .contextFor(projectPath, action.getValue(), "note")
                .orElse(null);
        if (context == null) return;
        var parent = parents.resolve(event, context);
        if (parent == null) return;
        if (event.isSystemNote()) {
            if (parent instanceof MergeRequest mergeRequest) recordDecision(event, mergeRequest, context);
            return;
        }
        if (event.isInternalNote()) {
            parents.recordInternalNote(parent);
            return;
        }
        var stored = notes.storeDelivered(
                        noteData(note, parent instanceof MergeRequest mr ? reviewedCommit(event, mr) : null),
                        parent,
                        event.user(),
                        context)
                .note();
        // The note can belong to other work, or a later edit may already have removed the command.
        if (stored != null
                && parent instanceof MergeRequest mergeRequest
                && action == GitLabEventAction.CREATE
                && ReviewCommand.matches(note.note())
                && ReviewCommand.matches(stored.getBody())
                && delivery.connectionId() != null) {
            handleCommand(event, context, mergeRequest, projectPath, delivery.connectionId(), attempt);
        }
    }

    private static NoteData noteData(NoteAttributes note, @Nullable String reviewedCommit) {
        return new NoteData(
                note.id(),
                note.note(),
                note.url(),
                note.authorId(),
                BaseGitLabProcessor.parseGitLabTimestamp(note.createdAt()),
                BaseGitLabProcessor.parseGitLabTimestamp(note.updatedAt()),
                discussion(note),
                NotePosition.delivered(note.position()),
                reviewedCommit);
    }

    /** The discussion's global id: a webhook names it without its type. */
    private static @Nullable String discussion(NoteAttributes note) {
        return note.discussionId() == null ? null : "gid://gitlab/Discussion/" + note.discussionId();
    }

    /**
     * The head that the note was written on, or null while the stored merge request is at another head than the event
     * says. The base is stored with the head: with the head of another moment it is no diff.
     */
    private @Nullable String reviewedCommit(GitLabNoteEventDTO event, MergeRequest stored) {
        var note = event.objectAttributes();
        var given = event.mergeRequest();
        if (note == null || given == null || given.lastCommit() == null || !event.isDiffNote()) return null;
        if (!Objects.equals(given.lastCommit().id(), stored.getHeadSha())) {
            // An edit reports the same review again.
            if (event.actionType() == GitLabEventAction.CREATE)
                ReviewRefusalRecorder.record(meters, "submission", "EVENT_HEAD_NOT_STORED");
            return null;
        }
        // GitLab moves the position with the diff, and the row stores the position. Both must name one head.
        return note.originalPosition() instanceof Map<?, ?> original
                        && note.position() instanceof Map<?, ?> position
                        && original.get("head_sha") instanceof String commit
                        && commit.equals(position.get("head_sha"))
                        && commit.matches("[0-9a-f]{40}|[0-9a-f]{64}")
                ? commit
                : null;
    }

    /**
     * Records the decision that a system note names its author for. The {@code merge_request.detailed_merge_status} in
     * the event belongs to the merge request, not to the author: GitLab reports {@code requested_changes} there on
     * every note while anyone's request for changes stands.
     */
    private void recordDecision(GitLabNoteEventDTO event, MergeRequest mergeRequest, ProcessingContext context) {
        var note = Objects.requireNonNull(event.objectAttributes());
        String body = note.note();
        if (body == null) return;
        Instant at = BaseGitLabProcessor.parseGitLabTimestamp(note.createdAt());
        if (at == null) return;
        User author = userService.findOrCreateUser(event.user(), context.providerId());
        if (author == null) return;
        if (decisions.record(mergeRequest, author, body, at, true))
            mergeRequestReadiness.forgetReviewReadiness(mergeRequest);
    }

    private void handleCommand(
            GitLabNoteEventDTO event,
            ProcessingContext context,
            MergeRequest mergeRequest,
            String projectPath,
            long connectionId,
            EventSteps attempt) {
        var note = Objects.requireNonNull(event.objectAttributes());
        if (attempt.isTooLateToRespond()) {
            log.info("Skipped review command: reason=tooLate, workspaceId={}", context.workspaceId());
            return;
        }
        // A command without a named author cannot be authorized downstream.
        var user = event.user();
        if (user == null || user.id() == null) {
            log.warn(
                    "Skipped review command: reason=noAuthor, projectPath={}, iid={}, noteId={}",
                    sanitizeForLog(projectPath),
                    mergeRequest.getIid(),
                    note.id());
            return;
        }
        if (user.username() == null || userService.erased(context.providerId(), user.id())) return;
        events.publishEvent(new ReviewCommandStored(
                IntegrationKind.GITLAB,
                context.workspaceId(),
                connectionId,
                context.providerId(),
                mergeRequest.getId(),
                user.id(),
                note.id(),
                GitLabNoteProcessor.replyAddress(mergeRequest, discussion(note))));
    }
}
