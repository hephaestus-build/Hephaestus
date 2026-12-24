package de.tum.cit.aet.hephaestus.workspaces;

import static de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.WorkspacePurgeAdmission;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.workspaces.audit.WorkspaceAuditSnapshots;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.exception.WorkspaceLifecycleViolationException;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderResourceCleanup;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeGuard;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class WorkspaceLifecycleService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceLifecycleService.class);

    private final ConfigAuditPort configAudit;
    private final WorkspaceRepository workspaceRepository;

    /** Absent under webhook profile (server.enabled=false). */

    // Repositories for workspace-scoped data cleanup
    private final MembershipRepository workspaceMembershipRepository;

    private final WorkspaceStoppedRepositories stoppedRepositories;

    private final WorkspaceSlugService slugs;

    private final List<WorkspacePurgeGuard> purgeGuards;
    private final List<WorkspacePurgeContributor> purgeContributors;
    private final WorkspaceResumption resumption;

    /** Empty in a role without provider resource cleanup. */
    private final List<WorkspaceProviderResourceCleanup> providerResourceCleanups;

    private final TransactionTemplate transactions;
    private final WorkspacePurgeTransaction purgeTransaction;

    private final PrivacyJournal journal;
    private final WorkspacePurgeAdmission sweepAdmission;

    public WorkspaceLifecycleService(
            WorkspaceRepository workspaceRepository,
            MembershipRepository workspaceMembershipRepository,
            WorkspaceStoppedRepositories stoppedRepositories,
            WorkspaceSlugService slugs,
            List<WorkspacePurgeGuard> purgeGuards,
            List<WorkspacePurgeContributor> purgeContributors,
            WorkspaceResumption resumption,
            List<WorkspaceProviderResourceCleanup> providerResourceCleanups,
            PlatformTransactionManager transactionManager,
            ConfigAuditPort configAudit,
            PrivacyJournal journal,
            WorkspacePurgeAdmission sweepAdmission) {
        this.sweepAdmission = sweepAdmission;
        this.journal = journal;
        this.configAudit = configAudit;
        this.workspaceRepository = workspaceRepository;
        this.workspaceMembershipRepository = workspaceMembershipRepository;
        this.stoppedRepositories = stoppedRepositories;
        this.slugs = slugs;
        this.purgeGuards = purgeGuards;
        this.purgeContributors = purgeContributors;
        this.resumption = resumption;
        this.providerResourceCleanups = providerResourceCleanups;
        this.transactions = new TransactionTemplate(transactionManager);
        this.purgeTransaction = new WorkspacePurgeTransaction(transactions);
    }

    /**
     * Suspend a workspace, preventing new sync cycles and making it read-only. Idempotent: calling
     * suspend on an already suspended workspace is a no-op.
     *
     * @param workspaceSlug the workspace slug
     * @return the suspended workspace
     * @throws EntityNotFoundException if workspace does not exist
     * @throws WorkspaceLifecycleViolationException if workspace is already purged
     */
    @Transactional
    public Workspace suspendWorkspace(String workspaceSlug) {
        return suspendWorkspaceInTransaction(workspaceSlug);
    }

    private Workspace suspendWorkspaceInTransaction(String workspaceSlug) {
        Workspace workspace = workspaceRepository
                .findByWorkspaceSlugForUpdate(workspaceSlug)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceSlug));

        WorkspaceStatus previous = workspace.getStatus();
        if (workspace.suspend()) {
            workspace = workspaceRepository.save(workspace);
            recordStatusChange(workspace, previous, WorkspaceStatus.SUSPENDED);
            log.info("Suspended workspace: workspaceId={}", workspace.getId());
        }

        return workspace;
    }

    /**
     * Resume a suspended workspace, making it active again. Idempotent: calling resume on an
     * already active workspace is a no-op.
     *
     * @param workspaceSlug the workspace slug
     * @return the resumed workspace
     * @throws EntityNotFoundException if workspace does not exist
     * @throws WorkspaceLifecycleViolationException if workspace is purged (cannot resume purged)
     */
    @Transactional
    public Workspace resumeWorkspace(String workspaceSlug) {
        return resumeWorkspaceInTransaction(workspaceSlug);
    }

    private Workspace resumeWorkspaceInTransaction(String workspaceSlug) {
        Workspace workspace = workspaceRepository
                .findByWorkspaceSlugForUpdate(workspaceSlug)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceSlug));

        WorkspaceStatus previous = workspace.getStatus();
        if (resumption.resume(workspace)) {
            workspace = workspaceRepository.save(workspace);
            recordStatusChange(workspace, previous, WorkspaceStatus.ACTIVE);
            log.info("Resumed workspace: workspaceId={}", workspace.getId());
        }

        return workspace;
    }

    /** Purges an idle workspace. Repeated calls after a successful purge are no-ops. */
    @Transactional
    public Workspace purgeWorkspace(String workspaceSlug) {
        return purgeWorkspaceInTransaction(workspaceSlug);
    }

    private Workspace purgeWorkspaceInTransaction(String workspaceSlug) {
        Workspace workspace = workspaceRepository
                .findByWorkspaceSlugForUpdate(workspaceSlug)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceSlug));

        if (workspace.getStatus() == WorkspaceStatus.PURGED) {
            var target = Map.<String, Object>of("workspaceId", workspace.getId());
            journal.confirmPending(PrivacyJournalKind.CONNECTION_ERASED, target);
            journal.confirmPending(PrivacyJournalKind.WORKSPACE_PURGED, target);
            log.debug("Skipped workspace purge: reason=alreadyPurged, workspaceId={}", workspace.getId());
            return workspace;
        }

        Long workspaceId = workspace.getId();
        purgeGuards.forEach(guard -> guard.verifyQuiescent(workspaceId));
        return purge(workspace);
    }

    /**
     * Purges again a workspace that a database restore brought back. The quiescence guards protect against live
     * writers; erasure recovery runs with background work off and before the server takes requests, so no writer runs,
     * and the restored in-flight rows that the guards would wait for are deleted with the rest.
     *
     * @return whether it purged: false when the restore has no such workspace or it is purged already
     */
    @Transactional
    public boolean purgeAgain(long workspaceId) {
        var workspace = workspaceRepository.findByIdForUpdate(workspaceId).orElse(null);
        if (workspace == null || workspace.getStatus() == WorkspaceStatus.PURGED) return false;
        purge(workspace);
        return true;
    }

    private Workspace purge(Workspace workspace) {
        // Read first: the deletion below can end a connection, and the pause of its provider ends with it.
        WorkspaceStatus previousStatus = workspace.getStatus();
        Long workspaceId = workspace.getId();
        deleteWorkspaceData(workspaceId);

        // Bulk deletion would leave these managed children queued for a second orphan-removal
        // delete.
        workspace.getRepositoriesToMonitor().clear();

        slugs.forgetEarlier(workspaceId);
        // Not a purge contributor: the erasure of an account runs those in a transaction that is bound to the person.
        stoppedRepositories.erase(workspaceId);
        workspace.setOrganizationId(null);
        // The row survives the purge, and an admin's words may name people.
        workspace.setSupportResources(null);

        workspace.setUsersSyncedAt(null);
        workspace.setTeamsSyncedAt(null);
        workspace.setMembersSyncedAt(null);
        workspace.setSubIssuesSyncedAt(null);
        workspace.setIssueTypesSyncedAt(null);
        workspace.setIssueDependenciesSyncedAt(null);

        workspace.markPurged();
        Workspace purged = workspaceRepository.save(workspace);
        recordStatusChange(purged, previousStatus, WorkspaceStatus.PURGED);
        journal.record(PrivacyJournalKind.WORKSPACE_PURGED, Map.of("workspaceId", workspaceId));

        // An erasure recovery manifest lists the purges after its recovery point (backup-restore.mdx), so only a
        // committed purge is recorded.
        TransactionCallbacks.afterCommit(() -> log.atInfo()
                .addKeyValue("event.name", "workspace.purged")
                .addKeyValue(StructuredLogKeys.WORKSPACE_ID, workspaceId)
                .log("Purged workspace"));
        return purged;
    }

    /**
     * Ends the account's personal space, in the transaction of the account's erasure. The cleanup owners of a workspace
     * purge remove what lives in the space, with the space's configuration trail, then the space itself goes. Its address
     * stays reserved only as a keyed token, so the database keeps no plaintext of it, and a new personal space never
     * draws it ({@link WorkspaceSlugService#isReserved}).
     *
     * <p>No purge guard runs: the erasure has already closed admission, as the account is {@code DELETING} and its
     * tokens are revoked. The row lock makes a writer that still names the space wait, then fail on its absence. The
     * conversation copy store deletes the space's physical sandboxes before this step and keeps custody of a failed
     * deletion; a sandbox row that is still here goes with the purge, and the reaper deletes its claim. A repeated call
     * finds no space and does nothing.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void erasePersonalSpace(long accountId) {
        var space = workspaceRepository.lockPersonalSpace(accountId).orElse(null);
        if (space == null) return;
        // Suspended here too, for a path that skipped suspendPersonalSpaceForErasure, such as a restore's recovery.
        workspaceRepository.suspendPersonalSpace(space.getId());
        deleteWorkspaceData(space.getId());
        // Its trail would hold the space's row: config_audit_event's workspace key has no delete action.
        configAudit.erasePersonalSpaceTrail(space.getId());
        workspaceRepository.deletePersonalSpace(space.getId());
        slugs.retire(space.getSlug());
    }

    /**
     * Closes a personal space before its erasure removes anything (ADR 0126): the space is {@code SUSPENDED}, so no
     * request enters it and no queued run is claimed, and no new sandbox starts between the deletion of the space's
     * sandboxes and {@link #erasePersonalSpace}. It writes no status-change audit row: the teardown deletes the space's
     * trail, and a row written now would only be deleted with it.
     * A repeated call changes nothing.
     */
    @Transactional
    public void suspendPersonalSpaceForErasure(long workspaceId) {
        workspaceRepository.suspendPersonalSpace(workspaceId);
    }

    /** Runs every cleanup owner in its order, then removes the memberships, which the owners' rows may reference. */
    private void deleteWorkspaceData(long workspaceId) {
        sweepAdmission.admitWorkspacePurge(workspaceId);
        purgeOrder(purgeContributors).forEach(contributor -> contributor.deleteWorkspaceData(workspaceId));
        workspaceMembershipRepository.deleteAllByWorkspaceId(workspaceId);
    }

    /**
     * The cleanup owners in the order that a purge runs them: by {@link WorkspacePurgeContributor#getOrder()}, and equal
     * values in their injected order.
     */
    static List<WorkspacePurgeContributor> purgeOrder(List<WorkspacePurgeContributor> contributors) {
        return contributors.stream()
                .sorted(Comparator.comparingInt(WorkspacePurgeContributor::getOrder))
                .toList();
    }

    /**
     * The owner's workspace removal: {@link #removeAtProviders}, then the purge. The workspace carries the request
     * from the first step on, so {@link #finishStoppedDeletion} ends a removal that failed or whose server stopped in
     * between. A first request that is refused at the start changes nothing. A repeated one cannot be refused, because the
     * job goes on in any case.
     *
     * @return whether the workspace is purged: false when a step after the first request failed, so that the job goes on
     *     with it
     */
    public boolean purgeWorkspace(WorkspaceContext workspaceContext) {
        String slug = requireSlug(workspaceContext);
        Workspace found = Objects.requireNonNull(transactions.execute(status -> {
            var workspace = workspaceRepository
                    .findByWorkspaceSlug(slug)
                    .orElseThrow(() -> new EntityNotFoundException("Workspace", slug));
            // Here too, because a guard can end the next transaction before it confirms the request.
            if (workspace.getDeletionRequestedAt() != null)
                journal.confirmPending(
                        PrivacyJournalKind.WORKSPACE_DELETION_REQUESTED, Map.of("workspaceId", workspace.getId()));
            return workspace;
        }));
        long workspaceId = found.getId();
        boolean requested = found.getDeletionRequestedAt() != null;
        try {
            boolean started = startRemoval(workspaceId, () -> true, this::requestDeletion);
            requested |= started;
            if (started) removeAtProviders(workspaceId, () -> true);
            purgeTransaction.execute(workspaceId, status -> purgeWorkspaceInTransaction(slug));
            return true;
        } catch (RuntimeException failure) {
            if (!requested) throw failure;
            log.warn(
                    "Workspace deletion did not end, the job goes on with it: workspaceId={}, errorType={}",
                    workspaceId,
                    failure.getClass().getName(),
                    failure);
            return false;
        }
    }

    private void requestDeletion(Workspace workspace) {
        var target = Map.<String, Object>of("workspaceId", workspace.getId());
        var before = WorkspaceAuditSnapshots.DeletionSnapshot.of(workspace);
        if (!workspace.requestDeletion(Instant.now())) {
            journal.confirmPending(PrivacyJournalKind.WORKSPACE_DELETION_REQUESTED, target);
            return;
        }
        // The later steps can run without the owner, in the job or in a recovery: these two keep the request.
        configAudit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_STATUS,
                workspace.getId(),
                workspace.getId(),
                before,
                WorkspaceAuditSnapshots.DeletionSnapshot.of(workspace)));
        journal.record(PrivacyJournalKind.WORKSPACE_DELETION_REQUESTED, target);
    }

    /**
     * Finishes an owner's deletion that started before {@code time} and did not end. A new installation does not stop
     * it: the owner asked for the deletion, and only the closing of a workspace ends with a new installation.
     *
     * @return whether it erased the workspace
     */
    public boolean finishStoppedDeletion(long workspaceId, Instant time) {
        return eraseWhile(workspaceId, workspace -> workspace.deletionStartedBefore(time));
    }

    /**
     * Erases a closed workspace whose erasure date has passed, as {@link #purgeWorkspace(WorkspaceContext)} does. A new
     * installation that reopened the workspace meanwhile keeps it.
     *
     * @return whether it erased the workspace
     */
    public boolean eraseClosedWorkspace(long workspaceId, Instant now) {
        return eraseWhile(workspaceId, workspace -> workspace.dueForErasure(now));
    }

    /** Erases the workspace if {@code due} holds before each removal at a provider and again under the workspace lock. */
    private boolean eraseWhile(long workspaceId, Predicate<Workspace> due) {
        BooleanSupplier stillDue = () -> Boolean.TRUE.equals(transactions.execute(
                status -> workspaceRepository.findById(workspaceId).filter(due).isPresent()));
        if (!stillDue.getAsBoolean()) return false;
        // A reinstall or the owner's cancellation can come while the providers answer: each removal asks again.
        if (startRemoval(workspaceId, stillDue, workspace -> {})) removeAtProviders(workspaceId, stillDue);
        return purgeTransaction.execute(workspaceId, status -> {
            var workspace = workspaceRepository.findByIdForUpdate(workspaceId).orElse(null);
            if (workspace == null || !due.test(workspace)) return false;
            purgeGuards.forEach(guard -> guard.verifyQuiescent(workspaceId));
            purge(workspace);
            return true;
        });
    }

    /**
     * The first step of a workspace removal: it is refused while work still runs, and it does nothing for a purged
     * workspace.
     *
     * <p>An owner's deletion holds the workspace suspended until the purge ({@link Workspace#requestDeletion}). The erasure
     * of a closed workspace adds no pause, because its closing already holds it and a new installation must be able to
     * reopen it.
     *
     * @return whether the removal goes on
     */
    private boolean startRemoval(long workspaceId, BooleanSupplier stillRemoving, Consumer<Workspace> onStart) {
        return Boolean.TRUE.equals(transactions.execute(status -> workspaceRepository
                .findByIdForUpdate(workspaceId)
                .filter(workspace -> workspace.getStatus() != WorkspaceStatus.PURGED && stillRemoving.getAsBoolean())
                .map(workspace -> {
                    purgeGuards.forEach(guard -> guard.verifyQuiescent(workspaceId));
                    onStart.accept(workspace);
                    workspaceRepository.save(workspace);
                    return true;
                })
                .orElse(false)));
    }

    /**
     * The provider half of a workspace removal. Provider calls cannot run inside the purge's transaction, and the purge
     * erases the credentials they need, so a caller runs this first, with no transaction open: the connections
     * disconnect and send their removals at a provider, each in its own transaction. A purge without it, from inside a
     * caller's transaction ({@link #purgeWorkspace(String)}), leaves each removal recorded for authorization instead.
     */
    private void removeAtProviders(long workspaceId, BooleanSupplier stillRemoving) {
        providerResourceCleanups.forEach(removal -> removal.removeBeforePurge(workspaceId, stillRemoving));
    }

    /**
     * Get the current status of a workspace.
     *
     * @param workspaceSlug the workspace slug
     * @return the workspace status
     * @throws EntityNotFoundException if workspace does not exist
     */
    public WorkspaceStatus getWorkspaceStatus(String workspaceSlug) {
        Workspace workspace = workspaceRepository
                .findByWorkspaceSlug(workspaceSlug)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceSlug));
        return workspace.getStatus();
    }

    public WorkspaceStatus getWorkspaceStatus(WorkspaceContext workspaceContext) {
        return getWorkspaceStatus(requireSlug(workspaceContext));
    }

    /**
     * Update the lifecycle status for the workspace.
     *
     * <p>{@code PURGED} is rejected here: purge is owner-only and irreversible, and routing it
     * through the admin-level status endpoint would bypass the owner requirement.
     */
    @Transactional
    public Workspace updateStatus(String workspaceSlug, WorkspaceStatus targetStatus) {
        return updateStatusInTransaction(workspaceSlug, targetStatus);
    }

    private Workspace updateStatusInTransaction(String workspaceSlug, WorkspaceStatus targetStatus) {
        return switch (targetStatus) {
            case ACTIVE -> resumeWorkspaceInTransaction(workspaceSlug);
            case SUSPENDED -> suspendWorkspaceInTransaction(workspaceSlug);
            case PURGED ->
                throw new WorkspaceLifecycleViolationException(
                        "You cannot purge a workspace with the status endpoint. Use DELETE"
                                + " /workspaces/{workspaceSlug}. This request needs the OWNER"
                                + " role.");
        };
    }

    /**
     * An owner confirms that the closed workspace may be erased {@link Workspace#ERASURE_GRACE} from now, unless the app
     * is installed again first. A repeated confirmation keeps the first date.
     *
     * @throws WorkspaceLifecycleViolationException if the workspace is not closed, or an owner's deletion runs
     */
    @Transactional
    public Workspace scheduleErasure(WorkspaceContext workspaceContext) {
        return changeErasure(workspaceContext, workspace -> workspace.scheduleErasure(Instant.now()));
    }

    /**
     * An owner keeps the closed workspace: its erasure date goes. Without a date, nothing changes.
     *
     * @throws WorkspaceLifecycleViolationException if an owner's deletion runs
     */
    @Transactional
    public Workspace cancelErasure(WorkspaceContext workspaceContext) {
        return changeErasure(workspaceContext, Workspace::cancelErasure);
    }

    private Workspace changeErasure(WorkspaceContext workspaceContext, Predicate<Workspace> change) {
        String slug = requireSlug(workspaceContext);
        Workspace workspace = workspaceRepository
                .findByWorkspaceSlugForUpdate(slug)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", slug));
        Instant previous = workspace.getEraseAfter();
        if (!change.test(workspace)) return workspace;
        Workspace saved = workspaceRepository.save(workspace);
        configAudit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_STATUS,
                saved.getId(),
                saved.getId(),
                new WorkspaceAuditSnapshots.ErasureSnapshot(previous),
                new WorkspaceAuditSnapshots.ErasureSnapshot(saved.getEraseAfter())));
        log.info(
                "Changed erasure date of closed workspace: workspaceId={}, eraseAfter={}",
                saved.getId(),
                saved.getEraseAfter());
        return saved;
    }

    @Transactional
    public Workspace updateStatus(WorkspaceContext workspaceContext, WorkspaceStatus targetStatus) {
        return updateStatusInTransaction(requireSlug(workspaceContext), targetStatus);
    }

    private String requireSlug(WorkspaceContext workspaceContext) {
        if (workspaceContext == null) {
            throw new EntityNotFoundException("Workspace", "context");
        }

        String slug = workspaceContext.slug();
        if (slug == null || slug.isBlank()) {
            throw new EntityNotFoundException("Workspace", "context");
        }

        return slug;
    }

    private void recordStatusChange(Workspace workspace, WorkspaceStatus from, WorkspaceStatus to) {
        configAudit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_STATUS,
                workspace.getId(),
                workspace.getId(),
                new WorkspaceAuditSnapshots.StatusSnapshot(from == null ? null : from.name()),
                new WorkspaceAuditSnapshots.StatusSnapshot(to == null ? null : to.name())));
    }
}
