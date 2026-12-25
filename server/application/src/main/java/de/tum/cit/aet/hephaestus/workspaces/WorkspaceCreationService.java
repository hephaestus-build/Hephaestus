package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountRoleHold;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountRoleHold.HeldRole;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.dto.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.FirstSource;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * Creates a workspace that a person asks for, with its first source. The source is confirmed before the transaction
 * opens, so no request to a tool holds it open. The workspace, its owner, its connection and its practices then commit
 * together or not at all.
 */
@ConditionalOnServerRole
@Service
class WorkspaceCreationService {

    private final WorkspaceService workspaces;
    private final FirstSource source;
    private final PersonDataCopyFence copies;
    private final Removals removals;
    private final AccountRoleHold roles;
    private final TransactionTemplate transactions;

    public WorkspaceCreationService(
            WorkspaceService workspaces,
            FirstSource source,
            PersonDataCopyFence copies,
            Removals removals,
            AccountRoleHold roles,
            PlatformTransactionManager transactionManager) {
        this.workspaces = workspaces;
        this.source = source;
        this.copies = copies;
        this.removals = removals;
        this.roles = roles;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /**
     * The signed-in account owns the new workspace.
     *
     * @param instanceAdminOnly whether the account must still be an instance admin after the tool answered
     */
    public Workspace create(CreateWorkspaceRequestDTO request, boolean instanceAdminOnly) {
        if (!request.hasConsistentRepositorySelection()) {
            throw badRequest(
                    "Choose all projects without project IDs, or choose SELECTED with at least one project ID.");
        }
        IntegrationKind tool = request.kind();
        if (!source.canStartWorkspace(tool)) {
            throw badRequest("A new workspace cannot start with " + tool.displayName() + ".");
        }
        if (request.repositorySelection() != null && !source.choosesRepositories(tool)) {
            throw badRequest("A new " + tool.displayName() + " workspace does not choose its projects.");
        }
        if (request.accountId() != null && !source.findsAccountById(tool)) {
            throw badRequest("A new " + tool.displayName() + " workspace does not name its account by ID.");
        }
        List<Long> repositoryIds = request.selectedProjectIds();
        source.requireLinkedPerson(tool, request.serverUrl());
        FirstSource.Confirmed confirmed = source.confirm(new FirstSource.Request(
                tool,
                Objects.requireNonNull(request.accountLogin(), "accountLogin is required"),
                request.accountId(),
                request.serverUrl(),
                Objects.requireNonNull(request.accessToken(), "accessToken is required"),
                repositoryIds == null ? null : new LinkedHashSet<>(repositoryIds)));
        long owner = SecurityUtils.getCurrentAccountId().orElseThrow();
        return Objects.requireNonNull(transactions.execute(status -> {
            // The activation of the connection waits for the copy fence, which comes before every row
            // (ProviderSyncLocks).
            copies.holdForCapture();
            // The account can be erased while the tool answers. An erased account must not own a new workspace.
            if (!removals.holdForAccount(owner, Removals.AccountWrite.CONTENT)) {
                throw new AccessForbiddenException("This account cannot create a workspace. Sign in again.");
            }
            if (instanceAdminOnly && roles.hold(owner) != HeldRole.INSTANCE_ADMIN) {
                throw new AccessForbiddenException("An instance admin must create workspaces on this deployment.");
            }
            Workspace workspace = workspaces.createWithSource(
                    Objects.requireNonNull(request.workspaceSlug(), "workspaceSlug is required"),
                    Objects.requireNonNull(request.displayName(), "displayName is required"),
                    confirmed,
                    owner);
            confirmed.attach(workspace.getId());
            return workspace;
        }));
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}
