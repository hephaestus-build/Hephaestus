package de.tum.cit.aet.hephaestus.work.outline.documentation;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentServers;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.DocumentHistory;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.DocumentServer;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.spi.SourceReadAudience;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Component
@ConditionalOnServerRole
@Transactional(readOnly = true)
public class OutlineDocumentPermission {
    private final OutlineDocumentRepository documents;
    private final DocumentServers activeServers;
    private final DocumentHistory connections;
    private final GitProviderRegistry providers;
    private final PersonIdentityResolver identities;
    private final People accounts;
    private final Removals removals;
    private final OutlineOriginPolicy origins;

    public OutlineDocumentPermission(
            OutlineDocumentRepository documents,
            DocumentServers activeServers,
            DocumentHistory connections,
            GitProviderRegistry providers,
            PersonIdentityResolver identities,
            People accounts,
            Removals removals,
            OutlineOriginPolicy origins) {
        this.documents = documents;
        this.activeServers = activeServers;
        this.connections = connections;
        this.providers = providers;
        this.identities = identities;
        this.accounts = accounts;
        this.removals = removals;
        this.origins = origins;
    }

    /** The check for every read by or for AI: capture, context and delivery. */
    public boolean permits(long workspaceId, long documentId) {
        return permitted(workspaceId, documentId, SourceReadAudience.PROCESSING);
    }

    /** The check for one audience; only a human recorded standing reads past an author's AI choice. */
    public boolean permits(long workspaceId, long documentId, SourceReadAudience audience) {
        return permitted(workspaceId, documentId, Objects.requireNonNull(audience));
    }

    private boolean permitted(long workspaceId, long documentId, SourceReadAudience audience) {
        var source = context(workspaceId, documentId);
        if (source.isEmpty()) return false;
        var connection = source.get().connection();
        if (!connection.active() || connection.serverUrl() == null || !origins.allows(connection.serverUrl()))
            return false;
        for (var identity : source.get().people()) {
            if (removals.isRemoved(identity.providerId(), identity.subject(), identity.teamId())) return false;
            final Optional<Long> account;
            try {
                account = identities.accountFor(identity);
            } catch (ResponseStatusException conflict) {
                if (conflict.getStatusCode().value() == HttpStatus.CONFLICT.value()) return false;
                throw conflict;
            }
            if (account.isPresent()) {
                if (removals.removedAccounts(Set.of(account.get())).contains(account.get())) return false;
                var profile = accounts.find(account.get());
                if (profile.isEmpty()
                        || (audience == SourceReadAudience.PROCESSING
                                && profile.get().aiChoice() == AiChoice.NO_AI)
                        || (profile.get().status() != Account.Status.ACTIVE
                                && profile.get().status() != Account.Status.UNCLAIMED)) return false;
            }
            // Only the choice counts across the addresses of a team: another account's status says nothing about this
            // one.
            if (audience == SourceReadAudience.PROCESSING
                    && identities.accountsAtOtherAddresses(identity).stream().anyMatch(this::refusesAi)) return false;
        }
        return true;
    }

    private boolean refusesAi(long accountId) {
        return accounts.find(accountId)
                .filter(profile -> profile.aiChoice() == AiChoice.NO_AI)
                .isPresent();
    }

    public boolean workspaceReadable(long workspaceId) {
        return activeServers.findActive(workspaceId).stream()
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
                        .find(workspaceId, access.connectionId())
                        .flatMap(connection -> {
                            if (connection.serverUrl() == null
                                    || connection.serverUrl().isBlank()) return Optional.empty();
                            return providers
                                    .findProviderId("OUTLINE", connection.serverUrl())
                                    .map(providerId -> new Context(
                                            connection,
                                            access.subjects().stream()
                                                    .map(subject -> new PersonIdentity(
                                                            providerId, subject, connection.teamId()))
                                                    .toList()));
                        }));
    }

    private record Context(DocumentServer connection, List<PersonIdentity> people) {}
}
