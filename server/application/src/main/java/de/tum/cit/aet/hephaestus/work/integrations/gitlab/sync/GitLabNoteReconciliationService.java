package de.tum.cit.aet.hephaestus.work.integrations.gitlab.sync;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabDeletedIssues;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.common.RepeatedOutage;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.NoteIdProjection;
import de.tum.cit.aet.hephaestus.work.scm.domain.deleteditem.DeletedItemKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.deleteditem.DeletedItems;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.DeletedComments;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Pageable;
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
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
public class GitLabNoteReconciliationService {
    private final GitLabOrganizationLinkService organizationLinks;
    private final GitLabProjectAdmission admission;
    private final DeletedItems deletedItems;
    private final DeletedComments deletedComments;
    private final IssueRepository issues;
    private final IssueCommentRepository comments;
    private final PullRequestReviewCommentRepository diffComments;
    private final PullRequestReviewThreadRepository threads;
    private final GitLabNoteClient notes;
    private final TransactionTemplate transactions;
    private final ApplicationEventPublisher events;

    private final Clock clock;

    public GitLabNoteReconciliationService(
            IssueRepository issues,
            IssueCommentRepository comments,
            PullRequestReviewCommentRepository diffComments,
            PullRequestReviewThreadRepository threads,
            GitLabNoteClient notes,
            TransactionTemplate transactions,
            GitLabOrganizationLinkService organizationLinks,
            ApplicationEventPublisher events,
            Clock clock,
            GitLabProjectAdmission admission,
            DeletedItems deletedItems,
            DeletedComments deletedComments) {
        this.deletedComments = deletedComments;
        this.clock = clock;
        this.admission = admission;
        this.deletedItems = deletedItems;
        this.organizationLinks = organizationLinks;
        this.events = events;
        this.issues = issues;
        this.comments = comments;
        this.diffComments = diffComments;
        this.threads = threads;
        this.notes = notes;
        this.transactions = transactions;
    }

    /** {@code unverified} counts the parents whose notes could not be checked; the next reconciliation checks them. */
    public record Outcome(int removed, boolean skipped, int unverified) {}

    public Outcome reconcileRepository(long workspaceId, Repository repository, @Nullable SyncExecutionHandle handle) {
        return admission
                .capture(workspaceId, repository)
                .map(read ->
                        reconcileRepository(workspaceId, repository, new GitLabSyncReports.Cancellation(handle), read))
                .orElseGet(() -> new Outcome(0, false, 0));
    }

    public Outcome reconcileRepository(
            long workspaceId,
            Repository repository,
            GitLabSyncReports.Cancellation cancellation,
            GitLabProjectAdmission.ProjectRead read) {
        if (!admission.current(read)) return new Outcome(0, false, 0);
        if (!organizationLinks.mayWriteRepository(workspaceId, repository)) return new Outcome(0, true, 0);
        int removed = 0;
        boolean skipped = false;
        int unverified = 0;
        var outage = new RepeatedOutage();
        // Note deletion need not update its parent; inspect all stored live parents.
        // A parent inserted during the traversal waits for the next pass.
        for (long id : RepeatedOutage.inRandomOrder(issues.findLiveNoteParentIds(repository.getId()))) {
            // A cancel leaves parents unread, so the pass is not complete.
            if (cancellation.stopsHere()) {
                skipped = true;
                break;
            }
            Issue parent = issues.findLiveNoteParent(repository.getId(), id).orElse(null);
            if (parent == null) continue;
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
    private static void reportUnverified(long workspaceId, Repository repository, int unverified) {
        if (unverified == 0) return;
        log.warn(
                "GitLab note reconciliation incomplete, notes that could not be verified stay:"
                        + " workspaceId={}, repositoryId={}, parentsUnverified={}",
                workspaceId,
                repository.getId(),
                unverified);
    }

    public Outcome reconcileParent(
            long workspaceId, Repository repository, Issue parent, @Nullable SyncExecutionHandle handle) {
        return admission
                .capture(workspaceId, repository)
                .map(read -> reconcileParent(
                        workspaceId, repository, parent, new GitLabSyncReports.Cancellation(handle), read))
                .orElseGet(() -> new Outcome(0, false, 0));
    }

    public Outcome reconcileParent(
            long workspaceId,
            Repository repository,
            Issue parent,
            GitLabSyncReports.Cancellation cancellation,
            GitLabProjectAdmission.ProjectRead read) {
        return reconcileParent(workspaceId, repository, parent, cancellation, read, new RepeatedOutage());
    }

    private Outcome reconcileParent(
            long workspaceId,
            Repository repository,
            Issue parent,
            GitLabSyncReports.Cancellation cancellation,
            GitLabProjectAdmission.ProjectRead start,
            RepeatedOutage outage) {
        if (parent.getRepository() == null
                || !parent.getRepository().getId().equals(repository.getId())
                || !organizationLinks.mayWriteRepository(workspaceId, repository)) return new Outcome(0, true, 0);
        // Snapshot candidates before network reads so concurrent inserts cannot be deleted.
        Instant settled = clock.instant().minus(GitLabDeletedIssues.REPLICA_LAG);
        var localComments = comments.findNoteIdsByParentId(parent.getId(), settled);
        var localDiff = parent instanceof PullRequest
                ? diffComments.findNoteIdsByParentId(parent.getId(), settled)
                : List.<NoteIdProjection>of();
        var localThreads = parent instanceof PullRequest
                ? threads.findRecentIdsByPullRequestId(parent.getId(), Pageable.unpaged())
                : List.<Long>of();
        if (localComments.isEmpty() && localDiff.isEmpty() && localThreads.isEmpty()) return new Outcome(0, false, 0);
        try {
            // The pass can last longer than the token that it began with.
            var read = admission.renewed(start);
            Set<Long> upstream = notes.listNotes(read, repository.getNameWithOwner(), parent, cancellation);
            outage.answered();
            if (!admission.current(read)) return new Outcome(0, false, 0);
            if (cancellation.stopsHere()) return new Outcome(0, true, 0);
            if (upstream == null) return new Outcome(0, true, 1);
            var staleComments = localComments.stream()
                    .filter(c -> !upstream.contains(c.getNativeId()))
                    .toList();
            var staleDiff = localDiff.stream()
                    .filter(c -> !upstream.contains(c.getNativeId()))
                    .toList();
            // Offset pages can shift after a deletion plus an insertion without changing X-Total.
            // A direct 404 proves each candidate is absent, rather than just missed by pagination.
            var missingNativeIds = Stream.concat(staleComments.stream(), staleDiff.stream())
                    .map(NoteIdProjection::getNativeId)
                    .distinct()
                    .toList();
            // A parent with nothing to delete does not pay for the parent reads.
            if (missingNativeIds.isEmpty()
                    && (localThreads.isEmpty() || !threads.existsEmptyByParentId(parent.getId())))
                return new Outcome(0, false, 0);
            // The first parent read ends the pass over a replaced parent before a request for each of its notes.
            // The second covers the note reads: the number can change hands until the last of them.
            if (!notes.confirmParent(read, parent, cancellation)
                    || !notes.confirmMissingNotes(
                            read,
                            repository.getNameWithOwner(),
                            parent.getNumber(),
                            parent instanceof PullRequest,
                            missingNativeIds,
                            cancellation)
                    || !notes.confirmParent(read, parent, cancellation)) {
                boolean unverified = admission.current(read) && !cancellation.stopsHere();
                return new Outcome(0, admission.current(read), unverified ? 1 : 0);
            }
            if (!admission.current(read)) return new Outcome(0, false, 0);
            if (cancellation.stopsHere()) return new Outcome(0, true, 0);
            // The direct 404 holds even if the mirror write stops. Its admission binds only one workspace.
            if (!missingNativeIds.isEmpty()) {
                var refs = missingNativeIds.stream()
                        .flatMap(id -> Stream.of(
                                id.toString(),
                                "gid://gitlab/Note/" + id,
                                "gid://gitlab/DiffNote/" + id,
                                "gid://gitlab/DiscussionNote/" + id))
                        .toList();
                transactions.executeWithoutResult(status -> {
                    // A project check binds this transaction to one workspace. The same note can have receipts in
                    // several.
                    if (admission.held(read.connection())) {
                        deletedComments.mark(
                                repository.getId(), IdentityProviderType.GITLAB, parent.getId(), false, refs);
                    }
                });
            }
            Integer removed = transactions.execute(status -> {
                if (cancellation.stopsHere()
                        || !admission.hold(read)
                        || !organizationLinks.mayWriteRepository(workspaceId, repository)) return 0;
                deletedItems.add(repository.getId(), DeletedItemKind.NOTE, missingNativeIds);
                int count = 0;
                if (!staleComments.isEmpty())
                    count += comments.deleteReconciled(
                            parent.getId(),
                            staleComments.stream().map(NoteIdProjection::getId).toList());
                if (!staleDiff.isEmpty()) {
                    var ids = staleDiff.stream().map(NoteIdProjection::getId).toList();
                    threads.clearDeletedRoots(parent.getId(), ids);
                    diffComments.clearDeletedReplies(parent.getId(), ids);
                    count += diffComments.deleteReconciled(parent.getId(), ids);
                }
                if (!localThreads.isEmpty()) threads.deleteEmptyReconciled(parent.getId(), localThreads);
                if (count > 0) {
                    for (var note : staleComments)
                        events.publishEvent(new ScmDomainEvent.CommentDeleted(
                                note.getId(),
                                parent.getId(),
                                note.getNativeId().toString(),
                                EventContext.forSync(
                                        workspaceId,
                                        Objects.requireNonNull(RepositoryRef.from(repository)),
                                        IdentityProviderType.GITLAB,
                                        clock.instant())));
                    for (var note : staleDiff)
                        events.publishEvent(new ScmDomainEvent.ReviewCommentDeleted(
                                note.getId(),
                                parent.getId(),
                                note.getNativeId().toString(),
                                EventContext.forSync(
                                        workspaceId,
                                        Objects.requireNonNull(RepositoryRef.from(repository)),
                                        IdentityProviderType.GITLAB,
                                        clock.instant())));
                }
                return count;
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
