package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks;

import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors.GitLabUserService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.BaseGitLabProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabItemIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWork;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.UnstoredNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabNoteProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.dto.GitLabNoteEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.dto.GitLabNoteEventDTO.EmbeddedIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.dto.GitLabNoteEventDTO.EmbeddedMergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.GitLabDeletedItem;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.GitLabDeletedItems;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Finds the issue or merge request of a note webhook, and stores the first facts of one that has no row yet. */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
class GitLabNoteParents extends BaseGitLabProcessor {
    private static final Logger log = LoggerFactory.getLogger(GitLabNoteParents.class);

    private final GitLabIssueRepository issues;
    private final MergeRequestRepository mergeRequests;
    private final GitLabNoteProcessor notes;
    private final GitLabItemIdentity identity;
    private final GitLabDeletedItems deletedItems;

    GitLabNoteParents(
            GitLabUserService gitLabUserService,
            ProviderUserRepository userRepository,
            GitLabIssueRepository issues,
            MergeRequestRepository mergeRequests,
            GitLabNoteProcessor notes,
            GitLabItemIdentity identity,
            GitLabDeletedItems deletedItems) {
        super(gitLabUserService, userRepository);
        this.issues = issues;
        this.mergeRequests = mergeRequests;
        this.notes = notes;
        this.identity = identity;
        this.deletedItems = deletedItems;
    }

    /**
     * The note's parent, with its row locked until the handler finished every effect of the note. Only a public note
     * can store a parent before the parent's own webhook arrives. A note never restores a deleted parent.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public @Nullable GitLabWork resolve(GitLabNoteEventDTO event, ProcessingContext context) {
        var project = context.project();
        if (!event.namesParentIn(project.getNativeId())) {
            log.warn("Skipped GitLab note: reason=unverifiedParent");
            return null;
        }
        long projectId = project.getId();
        long serverId = project.getServerId();
        var mergeRequest = event.mergeRequest();
        var note = Objects.requireNonNull(event.objectAttributes());
        int iid = mergeRequest != null
                ? mergeRequest.iid()
                : Objects.requireNonNull(event.issue()).iid();
        long nativeId = Objects.requireNonNull(note.noteableId());
        Optional<? extends GitLabWork> stored =
                mergeRequest != null ? mergeRequests.lock(projectId, iid) : issues.lock(projectId, iid);
        GitLabWork parent = stored.orElse(null);
        if (parent != null) {
            var path = mergeRequest != null
                    ? GitLabItemIdentity.Path.MERGE_REQUEST_WEBHOOK
                    : GitLabItemIdentity.Path.ISSUE_WEBHOOK;
            if (identity.refuses(path, projectId, iid, parent.getNativeId(), nativeId)) return null;
        }
        if (notes.belongsToAnother(note.id(), serverId, parent)) return null;
        // A system note is not stored, so it has no parent to make either.
        boolean stores = !event.isSystemNote() && !event.isInternalNote();
        if (stores && notes.isDeleted(project, note.id())) {
            log.debug("Skipped GitLab note: reason=deletedOnGitLab, noteId={}", note.id());
            return null;
        }
        if (parent != null) return parent;
        if (!stores || skipsNoteOfErasedAuthor(note.authorId(), serverId)) return null;
        if (deletedItems.contains(
                projectId,
                mergeRequest != null ? GitLabDeletedItem.Kind.MERGE_REQUEST : GitLabDeletedItem.Kind.ISSUE,
                nativeId)) {
            log.debug("Skipped GitLab note: reason=parentDeletedOnGitLab, noteId={}", note.id());
            return null;
        }
        // The row can stand at another address, or GitLab deleted the item. Only a sync gives the number of a deleted
        // item to another one. A concurrent insert instead rolls the delivery back, and the inbox tries it again.
        boolean held = mergeRequest != null
                ? mergeRequests.findByServerIdAndNativeId(serverId, nativeId).isPresent()
                        || mergeRequests.existsByProject_IdAndIid(projectId, iid)
                : issues.findByServerIdAndNativeId(serverId, nativeId).isPresent()
                        || issues.existsByProject_IdAndIid(projectId, iid);
        if (held) {
            log.warn("Skipped GitLab note: reason=parentAtAnotherAddress, projectId={}, iid={}", projectId, iid);
            return null;
        }
        return mergeRequest != null
                ? firstFacts(mergeRequest, event, context)
                : firstFacts(Objects.requireNonNull(event.issue()), event, context);
    }

    /** Keeps only the fact that the discussion has a note that readers of feedback cannot see. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordInternalNote(GitLabWork parent) {
        if (parent instanceof MergeRequest) mergeRequests.recordUnstoredNote(parent.getId(), UnstoredNotes.INTERNAL);
        else issues.recordUnstoredNote(parent.getId(), UnstoredNotes.INTERNAL);
    }

    private GitLabIssue firstFacts(EmbeddedIssue given, GitLabNoteEventDTO event, ProcessingContext context) {
        var issue = new GitLabIssue();
        issue.setServerId(context.serverId());
        issue.setNativeId(given.id());
        issue.setProject(context.project());
        issue.setIid(given.iid());
        issue.setTitle(Objects.requireNonNullElse(sanitize(given.title()), ""));
        issue.setDescription(sanitize(given.description()));
        issue.setState(GitLabIssue.State.of(given.state()));
        issue.setStateObservedAt(context.observedAt());
        issue.setWebUrl(given.url());
        issue.setAuthor(findAuthor(given.authorId(), event.user(), context.serverId()));
        issue.setCreatedAt(parseGitLabTimestamp(given.createdAt()));
        issue.setUpdatedAt(parseGitLabTimestamp(given.updatedAt()));
        issue.setLastSyncAt(context.observedAt());
        GitLabIssue saved = issues.save(issue);
        log.info("Stored an issue from its note: issueId={}, iid={}", saved.getId(), saved.getIid());
        return saved;
    }

    private MergeRequest firstFacts(EmbeddedMergeRequest given, GitLabNoteEventDTO event, ProcessingContext context) {
        var state = MergeRequest.State.of(given.state());
        var mergeRequest = new MergeRequest();
        mergeRequest.setServerId(context.serverId());
        mergeRequest.setNativeId(given.id());
        mergeRequest.setProject(context.project());
        mergeRequest.setIid(given.iid());
        mergeRequest.setTitle(Objects.requireNonNullElse(sanitize(given.title()), ""));
        mergeRequest.setDescription(sanitize(given.description()));
        mergeRequest.setState(state);
        mergeRequest.setStateObservedAt(context.observedAt());
        mergeRequest.setWebUrl(given.url());
        mergeRequest.setAuthor(findAuthor(given.authorId(), event.user(), context.serverId()));
        mergeRequest.setDraft(given.draft());
        mergeRequest.setSourceBranch(given.sourceBranch());
        mergeRequest.setTargetBranch(given.targetBranch());
        mergeRequest.setCreatedAt(parseGitLabTimestamp(given.createdAt()));
        // The note can be newer than the opening, but it carries no head to version the open work.
        if (!state.isOpen()) mergeRequest.setUpdatedAt(parseGitLabTimestamp(given.updatedAt()));
        mergeRequest.setLastSyncAt(context.observedAt());
        MergeRequest saved = mergeRequests.save(mergeRequest);
        log.info("Stored a merge request from its note: mergeRequestId={}, iid={}", saved.getId(), saved.getIid());
        return saved;
    }
}
