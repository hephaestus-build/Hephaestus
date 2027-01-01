package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs;

import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.RepeatedOutage;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.DeletedComments;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabCommentReferences;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWork;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.DiscussionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabNoteRemoval;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.NoteRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabDeletedIssues;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectWriteAccess;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Per-parent deletion proof. REST lists every MR note, including DiffNote, without the nested
 * GraphQL discussion-note cap. A missing count/header, changing count, duplicate, cancellation,
 * page cap, or any failed call leaves that parent's mirror untouched. So does a number that no longer
 * holds the stored parent: every note read selects by number, and GitLab can give a number to another item.
 */
@Service
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
public class GitLabNoteReconciliationService {
    private final GitLabProjectWriteAccess access;
    private final GitLabProjectAdmission admission;
    private final DeletedComments deletedComments;
    private final GitLabIssueRepository issues;
    private final MergeRequestRepository mergeRequests;
    private final NoteRepository storedNotes;
    private final DiscussionRepository discussions;
    private final GitLabNoteClient notes;
    private final GitLabNoteRemoval removal;
    private final TransactionTemplate transactions;
    private final Clock clock;

    /** {@code unverified} counts the parents whose notes could not be checked; the next reconciliation checks them. */
    public record Outcome(int removed, boolean skipped, int unverified) {}

    public Outcome reconcileRepository(long workspaceId, Project repository, @Nullable SyncExecutionHandle handle) {
        return admission
                .capture(workspaceId, repository)
                .map(read ->
                        reconcileRepository(workspaceId, repository, new GitLabSyncReports.Cancellation(handle), read))
                .orElseGet(() -> new Outcome(0, false, 0));
    }

    public Outcome reconcileRepository(
            long workspaceId,
            Project repository,
            GitLabSyncReports.Cancellation cancellation,
            GitLabProjectAdmission.ProjectRead read) {
        if (!admission.current(read)) return new Outcome(0, false, 0);
        if (!access.mayWrite(workspaceId, repository)) return new Outcome(0, true, 0);
        int removed = 0;
        boolean skipped = false;
        int unverified = 0;
        var outage = new RepeatedOutage();
        // Note deletion need not update its parent; inspect all stored live parents.
        // A parent inserted during the traversal waits for the next pass.
        List<GitLabWork> parents = Stream.<GitLabWork>concat(
                        issues.findLive(repository.getId()).stream(),
                        mergeRequests.findLive(repository.getId()).stream())
                .toList();
        for (GitLabWork parent : RepeatedOutage.inRandomOrder(parents)) {
            // A cancel leaves parents unread, so the pass is not complete.
            if (cancellation.stopsHere()) {
                skipped = true;
                break;
            }
            Outcome outcome = reconcileParent(workspaceId, repository, parent, cancellation, read, outage);
            removed += outcome.removed();
            skipped |= outcome.skipped();
            unverified += outcome.unverified();
            if (outage.endsThePass()) {
                log.warn(
                        "Stopped GitLab note reconciliation: reason=twoFailedReadsInARow, workspaceId={}, repositoryId={}",
                        workspaceId,
                        repository.getId());
                skipped = true;
                break;
            }
        }
        reportUnverified(workspaceId, repository, unverified);
        return new Outcome(removed, skipped, unverified);
    }

    /**
     * One record per repository pass. An unreachable instance fails every parent, and a record per parent then floods
     * the log. The next reconciliation checks every parent again, and refuses again while another item holds its number.
     */
    private static void reportUnverified(long workspaceId, Project repository, int unverified) {
        if (unverified == 0) return;
        log.warn(
                "GitLab note reconciliation incomplete, notes that could not be verified stay:"
                        + " workspaceId={}, repositoryId={}, parentsUnverified={}",
                workspaceId,
                repository.getId(),
                unverified);
    }

    public Outcome reconcileParent(
            long workspaceId, Project repository, GitLabWork parent, @Nullable SyncExecutionHandle handle) {
        return admission
                .capture(workspaceId, repository)
                .map(read -> reconcileParent(
                        workspaceId, repository, parent, new GitLabSyncReports.Cancellation(handle), read))
                .orElseGet(() -> new Outcome(0, false, 0));
    }

    public Outcome reconcileParent(
            long workspaceId,
            Project repository,
            GitLabWork parent,
            GitLabSyncReports.Cancellation cancellation,
            GitLabProjectAdmission.ProjectRead read) {
        return reconcileParent(workspaceId, repository, parent, cancellation, read, new RepeatedOutage());
    }

    private Outcome reconcileParent(
            long workspaceId,
            Project repository,
            GitLabWork parent,
            GitLabSyncReports.Cancellation cancellation,
            GitLabProjectAdmission.ProjectRead start,
            RepeatedOutage outage) {
        if (!parent.getProject().getId().equals(repository.getId()) || !access.mayWrite(workspaceId, repository))
            return new Outcome(0, true, 0);
        // Snapshot candidates before network reads so concurrent inserts cannot be deleted.
        Instant settled = clock.instant().minus(GitLabDeletedIssues.REPLICA_LAG);
        var local = storedNotes.findListed(parent.getId(), settled);
        var localDiscussions = discussions.findIds(parent.getId());
        var receipts = GitLabCommentReferences.noteIds(deletedComments.present(workspaceId, parent.getId()));
        if (local.isEmpty() && localDiscussions.isEmpty() && receipts.isEmpty()) return new Outcome(0, false, 0);
        try {
            // The pass can last longer than the token that it began with.
            var read = admission.renewed(start);
            Set<Long> upstream = notes.listNotes(read, repository.getPathWithNamespace(), parent, cancellation);
            outage.answered();
            if (!admission.current(read)) return new Outcome(0, false, 0);
            if (cancellation.stopsHere()) return new Outcome(0, true, 0);
            if (upstream == null) return new Outcome(0, true, 1);
            var stale = local.stream()
                    .filter(note -> !upstream.contains(note.getNativeId()))
                    .toList();
            // Offset pages can shift after a deletion plus an insertion without changing X-Total.
            // A direct 404 proves each candidate is absent, rather than just missed by pagination.
            // Another workspace may have removed the shared row before this sync started.
            var missingReceipts = receipts.stream()
                    .filter(id -> !upstream.contains(id))
                    .sorted()
                    .toList();
            var missingNativeIds = Stream.concat(
                            stale.stream().map(NoteRepository.Listed::getNativeId), missingReceipts.stream())
                    .distinct()
                    .toList();
            // A parent with nothing to delete does not pay for the parent reads.
            if (missingNativeIds.isEmpty()
                    && (localDiscussions.isEmpty()
                            || discussions.findEmpty(parent.getId()).isEmpty())) return new Outcome(0, false, 0);
            // The first parent read ends the pass over a replaced parent before a request for each of its notes.
            // The second covers the note reads: the number can change hands until the last of them.
            if (!notes.confirmParent(read, parent, cancellation)
                    || !notes.confirmMissingNotes(
                            read,
                            repository.getPathWithNamespace(),
                            parent.getIid(),
                            parent instanceof MergeRequest,
                            missingNativeIds,
                            cancellation)
                    || !notes.confirmParent(read, parent, cancellation)) {
                boolean unverified = admission.current(read) && !cancellation.stopsHere();
                return new Outcome(0, admission.current(read), unverified ? 1 : 0);
            }
            if (!admission.current(read)) return new Outcome(0, false, 0);
            if (cancellation.stopsHere()) return new Outcome(0, true, 0);
            // The direct 404 holds even if the mirror write stops. Its admission binds only one workspace.
            if (!missingReceipts.isEmpty()) {
                var refs = missingReceipts.stream().map(id -> "note:" + id).toList();
                admission.runWrite(read, () -> deletedComments.mark(workspaceId, parent.getId(), refs));
            }
            if (stale.isEmpty() && localDiscussions.isEmpty()) return new Outcome(0, false, 0);
            Integer removed = transactions.execute(status -> {
                if (cancellation.stopsHere() || !admission.hold(read) || !access.mayWrite(workspaceId, repository))
                    return 0;
                return removal.remove(parent, stale, localDiscussions, workspaceId, clock.instant());
            });
            // A cancel can also stop the removal itself, and the notes of this parent then stay.
            return new Outcome(Objects.requireNonNull(removed), cancellation.stopsHere(), 0);
        } catch (SyncRunLostException lost) {
            throw lost;
        } catch (RuntimeException e) {
            outage.failed(e);
            if (!admission.current(start)) return new Outcome(0, false, 0);
            log.debug(
                    "GitLab note reconciliation failed for parent: workspaceId={}, parentId={}, error={}",
                    workspaceId,
                    parent.getId(),
                    e.getClass().getSimpleName());
            return new Outcome(0, true, 1);
        }
    }
}
