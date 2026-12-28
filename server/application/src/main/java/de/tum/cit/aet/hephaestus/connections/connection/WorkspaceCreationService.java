package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceProperties;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceProvidersDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.NewWorkspaces;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * Creates a workspace that a person asks for, with or without a first source. The source is confirmed before the transaction
 * opens, so no request to a tool holds it open. The workspace, its owner, its connection and its practices then commit
 * together or not at all.
 */
@ConditionalOnServerRole
@Service
public class WorkspaceCreationService {

    private final NewWorkspaces workspaces;
    private final WorkspaceTokens source;
    private final PersonDataCopyFence copies;
    private final ConnectedRepositories followed;
    private final WorkspaceProperties settings;
    private final TransactionTemplate transactions;

    WorkspaceCreationService(
            NewWorkspaces workspaces,
            WorkspaceTokens source,
            PersonDataCopyFence copies,
            ConnectedRepositories followed,
            WorkspaceProperties settings,
            PlatformTransactionManager transactionManager) {
        this.workspaces = workspaces;
        this.source = source;
        this.copies = copies;
        this.followed = followed;
        this.settings = settings;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /** The tools that a new workspace can start with now, and who may create one. */
    WorkspaceProvidersDTO providers() {
        return new WorkspaceProvidersDTO(source.available(), settings.creationPolicy());
    }

    public long createWithoutSource(CreateWorkspaceWithoutSourceRequestDTO request) {
        long owner = SecurityUtils.getCurrentAccountId().orElseThrow();
        return Objects.requireNonNull(transactions.execute(status -> {
            copies.holdForCapture();
            return workspaces.createForPerson(
                    Objects.requireNonNull(request.workspaceSlug()),
                    Objects.requireNonNull(request.displayName()),
                    null,
                    null,
                    owner);
        }));
    }

    public long create(CreateWorkspaceRequestDTO request) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Workspace creation cannot hold a transaction across provider reads");
        }
        if (!request.hasConsistentRepositorySelection()) {
            throw badRequest(
                    "Choose all projects without project IDs, or choose SELECTED with at least one project ID.");
        }
        IntegrationKind tool = request.kind();
        if (!source.canStartWorkspace(tool)) {
            throw badRequest("A new workspace cannot start with " + tool.displayName() + ".");
        }
        if (request.hasRepositorySelection() && !source.choosesRepositories(tool)) {
            throw badRequest("A new " + tool.displayName() + " workspace does not choose its projects.");
        }
        if (request.accountId() != null && !source.findsAccountById(tool)) {
            throw badRequest("A new " + tool.displayName() + " workspace does not name its account by ID.");
        }
        List<Long> repositoryIds = request.selectedProjectIds();
        source.requireLinkedPerson(tool, request.serverUrl());
        WorkspaceTokens.Confirmed confirmed = source.confirm(new WorkspaceTokens.Request(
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
            long id = workspaces.createForPerson(
                    Objects.requireNonNull(request.workspaceSlug(), "workspaceSlug is required"),
                    Objects.requireNonNull(request.displayName(), "displayName is required"),
                    confirmed.account(),
                    confirmed.accountType(),
                    owner);
            var choice = confirmed.selection();
            if (choice != null) {
                followed.followFirst(id, choice.all(), choice.repositories());
            }
            confirmed.attach(id);
            return id;
        }));
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}
