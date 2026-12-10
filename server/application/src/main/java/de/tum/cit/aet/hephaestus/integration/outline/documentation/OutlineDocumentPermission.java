package de.tum.cit.aet.hephaestus.integration.outline.documentation;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.core.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.outline.domain.OutlineDocumentRepository;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@Transactional(readOnly = true)
public class OutlineDocumentPermission {
    private final OutlineDocumentRepository documents;
    private final ConnectionService connections;
    private final GitProviderRegistry providers;
    private final PersonIdentityResolver identities;
    private final AccountDirectory accounts;
    private final PersonProcessingSuppression suppression;
    private final OutlineOriginPolicy origins;

    public OutlineDocumentPermission(
            OutlineDocumentRepository documents,
            ConnectionService connections,
            GitProviderRegistry providers,
            PersonIdentityResolver identities,
            AccountDirectory accounts,
            PersonProcessingSuppression suppression,
            OutlineOriginPolicy origins) {
        this.documents = documents;
        this.connections = connections;
        this.providers = providers;
        this.identities = identities;
        this.accounts = accounts;
        this.suppression = suppression;
        this.origins = origins;
    }

    /**
     * The check for every read of a document: its connection and erasure. A document is the team's knowledge, so no
     * contributor's AI choice or blocked account closes it. The AI choice of the person a review is about is checked
     * for the review.
     */
    public boolean permits(long workspaceId, long documentId) {
        var source = context(workspaceId, documentId);
        if (source.isEmpty()) return false;
        var connection = source.get().connection();
        if (connection.getState() != IntegrationState.ACTIVE
                || !(connection.getConfig() instanceof ConnectionConfig.OutlineConfig config)
                || config.serverUrl() == null
                || !origins.allows(config.serverUrl())) return false;
        return source.get().people().stream().noneMatch(this::erased);
    }

    /**
     * Whether no person the document names was erased, is suppressed, or has an account that is being or was deleted.
     * It does not check the connection: a label of a paused connection's document stays readable.
     */
    public boolean namesNoErasedPerson(long workspaceId, long documentId) {
        return identities(workspaceId, documentId).stream().noneMatch(this::erased);
    }

    /**
     * Whether the person was erased, or any account that the identity links to is suppressed, missing, or being or
     * already deleted. An identity linked to several accounts is refused when any of them refuses.
     */
    private boolean erased(PersonIdentity identity) {
        if (suppression.isSuppressed(identity.providerId(), identity.subject(), identity.teamId())) return true;
        for (long account : identities.linkedAccounts(identity)) {
            if (suppression.isAccountSuppressed(account)) return true;
            boolean deleted = accounts.find(account)
                    .map(profile ->
                            profile.status() == Account.Status.DELETING || profile.status() == Account.Status.DELETED)
                    .orElse(true);
            if (deleted) return true;
        }
        return false;
    }

    public boolean workspaceReadable(long workspaceId) {
        return connections.findActiveConnections(workspaceId, IntegrationKind.OUTLINE).stream()
                .map(Connection::getConfig)
                .filter(ConnectionConfig.OutlineConfig.class::isInstance)
                .map(ConnectionConfig.OutlineConfig.class::cast)
                .anyMatch(config -> config.serverUrl() != null && origins.allows(config.serverUrl()));
    }

    /** Identity attribution stays available when current permission is withdrawn. */
    public List<PersonIdentity> identities(long workspaceId, long documentId) {
        return context(workspaceId, documentId).map(Context::people).orElse(List.of());
    }

    private Optional<Context> context(long workspaceId, long documentId) {
        return documents
                .findAccess(workspaceId, documentId)
                .filter(access -> access.workspaceId() == workspaceId && access.id() == documentId)
                .flatMap(access -> connections
                        .findInWorkspace(workspaceId, access.connectionId())
                        .filter(connection -> connection.getKind() == IntegrationKind.OUTLINE)
                        .flatMap(connection -> {
                            if (!(connection.getConfig() instanceof ConnectionConfig.OutlineConfig config)
                                    || config.serverUrl() == null
                                    || config.serverUrl().isBlank()) return Optional.empty();
                            return providers
                                    .findProviderId("OUTLINE", config.serverUrl())
                                    .map(providerId -> new Context(
                                            connection,
                                            access.subjects().stream()
                                                    .map(subject -> new PersonIdentity(
                                                            providerId, subject, connection.getInstanceKey()))
                                                    .toList()));
                        }));
    }

    private record Context(Connection connection, List<PersonIdentity> people) {}
}
