package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace.WorkspaceStatus;

import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.audit.WorkspaceAuditSnapshots;
import de.tum.cit.aet.hephaestus.organizations.workspaces.audit.WorkspaceAuditSnapshots.StatusSnapshot;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.UnsettledComments;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceBoundPurge;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceProviderResourceCleanup;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeGuard;
import de.tum.cit.aet.hephaestus.organizations.workspaces.exception.InsufficientWorkspacePermissionsException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.exception.WorkspaceLifecycleViolationException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspacePurgeBlockedException;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.audit.spi.PersonalSpaceAuditErasure;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.time.Instant;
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
import org.springframework.util.ClassUtils;

@Service
@OwnerScope.StoredOwnerOperation
public class WorkspaceLifecycleService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceLifecycleService.class);

    private final AuditLog configAudit;
    private final PersonalSpaceAuditErasure auditErasure;
    private final WorkspaceRepository workspaceRepository;
    private final MembershipRepository memberships;

    private final WorkspaceDataPurge dataPurge;

    private final WorkspaceSlugService slugs;

    private final List<WorkspacePurgeGuard> purgeGuards;
    private final List<UnsettledComments> unsettledComments;
    private final List<WorkspaceBoundPurge> boundPurges;
    private final WorkspaceTransitions transitions;

    /** Empty in a role without provider resource cleanup. */
    private final List<WorkspaceProviderResourceCleanup> providerResourceCleanups;

    private final TransactionTemplate transactions;
    private final WorkspacePurgeTransaction purgeTransaction;

    private final PrivacyJournal journal;
    private final PersonalSpaceErasureScope personalSpaces;

    public WorkspaceLifecycleService(
            WorkspaceRepository workspaceRepository,
            MembershipRepository memberships,
            WorkspaceDataPurge dataPurge,
            WorkspaceSlugService slugs,
            List<WorkspacePurgeGuard> purgeGuards,
            List<UnsettledComments> unsettledComments,
            List<WorkspaceBoundPurge> boundPurges,
            WorkspaceTransitions transitions,
            List<WorkspaceProviderResourceCleanup> providerResourceCleanups,
            PlatformTransactionManager transactionManager,
            AuditLog configAudit,
            PersonalSpaceAuditErasure auditErasure,
            PrivacyJournal journal,
            PersonalSpaceErasureScope personalSpaces) {
        this.journal = journal;
        this.personalSpaces = personalSpaces;
        this.configAudit = configAudit;
        this.auditErasure = auditErasure;
        this.workspaceRepository = workspaceRepository;
        this.memberships = memberships;
        this.dataPurge = dataPurge;
        this.slugs = slugs;
        this.purgeGuards = purgeGuards;
        this.unsettledComments = unsettledComments;
        this.boundPurges = boundPurges;
        this.transitions = transitions;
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
                .map(transitions::current)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceSlug));

        WorkspaceStatus previous = workspace.getStatus();
        if (transitions.suspend(workspace)) {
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
                .map(transitions::current)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceSlug));

        WorkspaceStatus previous = workspace.getStatus();
        if (transitions.resume(workspace)) {
            workspace = workspaceRepository.save(workspace);
            recordStatusChange(workspace, previous, WorkspaceStatus.ACTIVE);
            log.info("Resumed workspace: workspaceId={}", workspace.getId());
        }

        return workspace;
    }

    /** Purges an idle workspace. Repeated calls after a successful purge are no-ops. */
    public Workspace purgeWorkspace(String workspaceSlug) {
        long workspaceId = workspaceRepository
                .findByWorkspaceSlug(workspaceSlug)
                .map(Workspace::getId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceSlug));
        return OrganizationJobs.workspace(workspaceId)
                .call(() -> Objects.requireNonNull(
                        transactions.execute(status -> purgeWorkspaceInTransaction(workspaceSlug))));
    }

    private Workspace purgeWorkspaceInTransaction(String workspaceSlug) {
        Workspace workspace = workspaceRepository
                .findByWorkspaceSlugForUpdate(workspaceSlug)
                .map(transitions::current)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceSlug));

        if (workspace.getStatus() == WorkspaceStatus.PURGED) {
            var target = Map.<String, Object>of("workspaceId", workspace.getId());
            journal.confirmPending(PrivacyJournalKind.CONNECTION_ERASED, target);
            journal.confirmPending(PrivacyJournalKind.WORKSPACE_PURGED, target);
            log.debug("Skipped workspace purge: reason=alreadyPurged, workspaceId={}", workspace.getId());
            return workspace;
        }

        requireReadyForPurge(workspace.getId());
        return purge(workspace);
    }

    private void requireReadyForPurge(long workspaceId) {
        for (var guard : purgeGuards) {
            var reason = guard.reasonToWait(workspaceId);
            if (reason.isPresent()) {
                log.info(
                        "Blocked workspace purge: workspaceId={}, guard={}",
                        workspaceId,
                        ClassUtils.getUserClass(guard).getSimpleName());
                throw new WorkspacePurgeBlockedException(reason.get());
            }
        }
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
        var workspace = workspaceRepository
                .findByIdForUpdate(workspaceId)
                .map(transitions::current)
                .orElse(null);
        if (workspace == null || workspace.getStatus() == WorkspaceStatus.PURGED) return false;
        purge(workspace);
        return true;
    }

    private Workspace purge(Workspace locked) {
        WorkspaceStatus previousStatus = locked.getStatus();
        Long workspaceId = locked.getId();
        int unsettled = unsettledComments.stream()
                .mapToInt(comments -> comments.count(workspaceId))
                .sum();
        dataPurge.delete(workspaceId);
        // A contributor can clear the persistence context and change this row. Saving the instance from before would
        // then restore what the purge erased, such as the login of a person.
        Workspace workspace = workspaceRepository.findByIdForUpdate(workspaceId).orElseThrow();

        slugs.forgetEarlier(workspaceId);
        boundPurges.forEach(purge -> purge.deleteBoundRows(workspaceId));
        workspace.forgetMemberConnections();
        // The row survives the purge, and an admin's words may name people.
        workspace.setSupportResources(null);

        workspace.setMembersSyncedAt(null);

        transitions.markPurged(workspace);
        Workspace purged = workspaceRepository.save(workspace);
        recordStatusChange(
                purged,
                previousStatus,
                new StatusSnapshot(WorkspaceStatus.PURGED.name(), unsettled == 0 ? null : unsettled));
        journal.record(PrivacyJournalKind.WORKSPACE_PURGED, Map.of("workspaceId", workspaceId));

        // An erasure recovery manifest lists the purges after its recovery point (backup-restore.mdx), so only a
        // committed purge is recorded.
        TransactionCallbacks.afterCommit(() -> log.atInfo()
                .addKeyValue("event.name", "workspace.purged")
                .addKeyValue(StructuredLogKeys.WORKSPACE_ID, workspaceId)
                .addKeyValue("workspace.unsettled_comments", unsettled)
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
        transitions.suspendPersonalSpace(space.getId());
        workspaceRepository.flush();
        personalSpaces.inErasedPersonalSpace(accountId, space.getId(), () -> {
            dataPurge.delete(space.getId());
            // Its trail would hold the space's row: config_audit_event's workspace key has no delete action.
            auditErasure.erasePersonalSpaceTrail(space.getId());
            workspaceRepository.deletePersonalSpace(space.getId());
        });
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
        transitions.suspendPersonalSpace(workspaceId);
    }

    /**
     * The owner's workspace removal: {@link #removeAtProviders}, then the purge. The workspace carries the request
     * from the first step on, so {@link #finishStoppedDeletion} ends a removal that failed or whose server stopped in
     * between. A first request that is refused at the start changes nothing. A repeated one cannot be refused, because the
     * job goes on in any case.
     *
     * @param actingAccountId the person who asks, who must be an owner at the time of the first request
     * @return whether the workspace is purged: false when a step after the first request failed, so that the job goes on
     *     with it
     */
    public boolean purgeWorkspace(WorkspaceContext workspaceContext, long actingAccountId) {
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
            boolean started = startRemoval(
                    workspaceId, workspace -> ownerDeletes(workspace, actingAccountId), this::requestDeletion);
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

    /**
     * Refuses a first request of a person who is no owner. Call it with the workspace that the transaction locked for
     * update: a change of a role takes the same lock, so it waits until the request is stored.
     */
    private boolean ownerDeletes(Workspace workspace, long actingAccountId) {
        if (workspace.getDeletionRequestedAt() == null
                && memberships
                                .findStandingRole(workspace.getId(), actingAccountId)
                                .orElse(null)
                        != WorkspaceRole.OWNER)
            throw new InsufficientWorkspacePermissionsException(
                    workspace.getWorkspaceSlug(), "Only an owner can delete this workspace.");
        return true;
    }

    private void requestDeletion(Workspace workspace) {
        var target = Map.<String, Object>of("workspaceId", workspace.getId());
        var before = WorkspaceAuditSnapshots.DeletionSnapshot.of(workspace);
        if (!transitions.requestDeletion(workspace, Instant.now())) {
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
     * Finishes an owner's deletion that started before {@code time} and did not end.
     *
     * @return whether it erased the workspace
     */
    public boolean finishStoppedDeletion(long workspaceId, Instant time) {
        return eraseWhile(workspaceId, workspace -> workspace.deletionStartedBefore(time));
    }

    /**
     * Erases a closed workspace whose erasure date has passed, as {@link #purgeWorkspace(WorkspaceContext, long)} does.
     *
     * @return whether it erased the workspace
     */
    public boolean eraseClosedWorkspace(long workspaceId, Instant now) {
        return eraseWhile(workspaceId, workspace -> workspace.dueForErasure(now));
    }

    /** The organization passed its cancellation deadline. Close the workspace before removing provider access. */
    public boolean eraseForOrganization(long workspaceId) {
        return eraseWhile(
                workspaceId, workspace -> workspace.getStatus() != WorkspaceStatus.PURGED, this::requestDeletion);
    }

    /** Erases the workspace if {@code due} holds before each removal at a provider and again under the workspace lock. */
    private boolean eraseWhile(long workspaceId, Predicate<Workspace> due) {
        return eraseWhile(workspaceId, due, workspace -> {});
    }

    /** A job visits the workspaces of an organization, so each erasure selects its workspace before its transactions. */
    private boolean eraseWhile(long workspaceId, Predicate<Workspace> due, Consumer<Workspace> onStart) {
        return OrganizationJobs.workspace(workspaceId).call(() -> eraseSelected(workspaceId, due, onStart));
    }

    private boolean eraseSelected(long workspaceId, Predicate<Workspace> due, Consumer<Workspace> onStart) {
        BooleanSupplier stillDue = () -> Boolean.TRUE.equals(transactions.execute(
                status -> workspaceRepository.findById(workspaceId).filter(due).isPresent()));
        if (!stillDue.getAsBoolean()) return false;
        // An owner can cancel while the providers answer, so each removal checks again.
        if (startRemoval(workspaceId, due, onStart)) removeAtProviders(workspaceId, stillDue);
        return purgeTransaction.execute(workspaceId, status -> {
            var workspace = workspaceRepository
                    .findByIdForUpdate(workspaceId)
                    .map(transitions::current)
                    .orElse(null);
            if (workspace == null || !due.test(workspace)) return false;
            requireReadyForPurge(workspaceId);
            purge(workspace);
            return true;
        });
    }

    /**
     * The first step of a workspace removal: it is refused while work still runs, and it does nothing for a purged
     * workspace.
     *
     * <p>An owner's deletion holds the workspace suspended until the purge ({@link Workspace#requestDeletion}). The erasure
     * of a closed workspace adds no pause because its closing already holds it.
     *
     * @param admits asked first, with the locked workspace, because a guard can start work of its own when it refuses
     * @return whether the removal goes on
     */
    private boolean startRemoval(long workspaceId, Predicate<Workspace> admits, Consumer<Workspace> onStart) {
        return Boolean.TRUE.equals(transactions.execute(status -> workspaceRepository
                .findByIdForUpdate(workspaceId)
                .map(transitions::current)
                .filter(workspace -> workspace.getStatus() != WorkspaceStatus.PURGED && admits.test(workspace))
                .map(workspace -> {
                    requireReadyForPurge(workspaceId);
                    onStart.accept(workspace);
                    workspaceRepository.save(workspace);
                    return true;
                })
                .orElse(false)));
    }

    /**
     * The provider half of a workspace removal. Provider calls cannot run inside the purge's transaction, and the purge
     * erases the credentials they need, so a caller runs this first, with no transaction open: the connections
     * disconnect and send their removals at a provider, each in its own transaction. The workspace is suspended by then,
     * so the look for its unsettled comments starts no new one. A purge without it
     * ({@link #purgeWorkspace(String)}) leaves each removal recorded for authorization instead.
     */
    private void removeAtProviders(long workspaceId, BooleanSupplier stillRemoving) {
        // First, because a look needs the connection.
        for (var comments : unsettledComments) {
            if (!stillRemoving.getAsBoolean()) return;
            try {
                comments.lookOnce(workspaceId);
            } catch (RuntimeException failure) {
                log.warn(
                        "Could not look for unsettled comments before the erasure: workspaceId={}, errorType={}",
                        workspaceId,
                        failure.getClass().getName());
            }
        }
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
    public Workspace updateStatus(WorkspaceContext workspaceContext, WorkspaceStatus targetStatus) {
        String workspaceSlug = requireSlug(workspaceContext);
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
     * An owner confirms that the closed workspace may be erased {@link Workspace#ERASURE_GRACE} from now. A
     * repeated confirmation keeps the first date.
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
        recordStatusChange(workspace, from, new StatusSnapshot(to.name()));
    }

    private void recordStatusChange(Workspace workspace, WorkspaceStatus from, StatusSnapshot to) {
        configAudit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_STATUS,
                workspace.getId(),
                workspace.getId(),
                new StatusSnapshot(from == null ? null : from.name()),
                to));
    }
}
