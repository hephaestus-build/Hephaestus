package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceProperties;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.NewWorkspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Creates a workspace that a person asks for. It starts without a connection. The workspace, its owner and its practices
 * commit together or not at all.
 */
@ConditionalOnServerRole
@Service
public class WorkspaceCreationService {

    private final NewWorkspaces workspaces;
    private final WorkspaceTokens source;
    private final PersonDataCopyFence copies;
    private final WorkspaceProperties settings;
    private final TransactionTemplate transactions;

    WorkspaceCreationService(
            NewWorkspaces workspaces,
            WorkspaceTokens source,
            PersonDataCopyFence copies,
            WorkspaceProperties settings,
            PlatformTransactionManager transactionManager) {
        this.workspaces = workspaces;
        this.source = source;
        this.copies = copies;
        this.settings = settings;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /** The code hosts that a workspace can connect now, and who may create a workspace. */
    InstanceToolsDTO tools() {
        return new InstanceToolsDTO(source.available(), settings.creationPolicy());
    }

    public long create(CreateWorkspaceRequestDTO request) {
        long owner = SecurityUtils.getCurrentAccountId().orElseThrow();
        return Objects.requireNonNull(transactions.execute(status -> {
            copies.holdForCapture();
            return workspaces.createForPerson(
                    Objects.requireNonNull(request.workspaceSlug()),
                    Objects.requireNonNull(request.displayName()),
                    owner);
        }));
    }
}
