package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewCommand;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewCommandStored;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors.GitLabUserService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabDeliveries;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.BaseGitLabProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabEventAction;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWebhookContextResolver;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabNoteProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabNoteProcessor.NoteData;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.NotePosition;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.dto.GitLabNoteEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.dto.GitLabNoteEventDTO.NoteAttributes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.GitLabReviewDecisions;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestReadiness;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabEventHandling;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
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
    private final GitLabDeliveries deliveries;

    GitLabNoteEventHandler(
            GitLabNoteParents parents,
            GitLabNoteProcessor notes,
            GitLabReviewDecisions decisions,
            GitLabMergeRequestReadiness mergeRequestReadiness,
            GitLabWebhookContextResolver contextResolver,
            GitLabUserService userService,
            ApplicationEventPublisher events,
            GitLabDeliveries deliveries) {
        this.deliveries = deliveries;
        this.parents = parents;
        this.notes = notes;
        this.decisions = decisions;
        this.mergeRequestReadiness = mergeRequestReadiness;
        this.contextResolver = contextResolver;
        this.userService = userService;
        this.events = events;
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
        refresh(attempt, () -> handleEvent(delivery, event, attempt));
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
        var stored = notes.storeDelivered(noteData(note), parent, event.user(), context)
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

    private static NoteData noteData(NoteAttributes note) {
        return new NoteData(
                note.id(),
                note.note(),
                note.url(),
                note.authorId(),
                BaseGitLabProcessor.parseGitLabTimestamp(note.createdAt()),
                BaseGitLabProcessor.parseGitLabTimestamp(note.updatedAt()),
                discussion(note),
                NotePosition.delivered(note.position()));
    }

    /** The discussion's global id: a webhook names it without its type. */
    private static @Nullable String discussion(NoteAttributes note) {
        return note.discussionId() == null ? null : "gid://gitlab/Discussion/" + note.discussionId();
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
        ProviderUser author = userService.findOrCreateUser(event.user(), context.serverId());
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
            attempt.unanswered(Unanswered.TOO_LATE);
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
        if (user.username() == null || userService.erased(context.serverId(), user.id())) return;
        events.publishEvent(new ReviewCommandStored(
                IntegrationKind.GITLAB,
                context.workspaceId(),
                connectionId,
                context.serverId(),
                mergeRequest.getId(),
                user.id(),
                note.id(),
                GitLabNoteProcessor.thread(discussion(note))));
    }
}
