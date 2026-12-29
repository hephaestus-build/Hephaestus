package de.tum.cit.aet.hephaestus.work.outline.documentation;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentServers;
import de.tum.cit.aet.hephaestus.connections.connection.DocumentServer;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.DocumentHistory;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemReadRule;
import de.tum.cit.aet.hephaestus.work.spi.ItemReadRule.DocumentWriter;
import de.tum.cit.aet.hephaestus.work.spi.ItemReadRule.Identity;
import de.tum.cit.aet.hephaestus.work.spi.SourceReadAudience;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
    public static final ItemReadRule READS =
            new ItemReadRule(Map.of(DocumentEvents.DOCUMENT, ItemReadRule.Kind.DOCUMENT));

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
        var context = context(workspaceId, documentId);
        if (context.isEmpty()) return false;
        var source = context.get();
        var connection = source.connection();
        var url = connection.serverUrl();
        var document = new ItemReadRule.DocumentSource(
                source.header(), url, connection.active(), connection.active() && url != null && origins.allows(url));
        if (ItemReadRule.connectionRefusal(document).isPresent()) return false;
        var writers = new ArrayList<DocumentWriter>();
        for (var identity : source.people()) {
            var primary = writer(identity);
            if (ItemReadRule.writerRefusal(primary, audience).isPresent()) return false;
            // Another address of the team contributes only its choice, even for an unlinked writer.
            var addresses = audience == SourceReadAudience.PROCESSING
                    ? identities.accountsAtOtherAddresses(identity)
                    : List.<Long>of();
            var choices = new ArrayList<Optional<AiChoice>>();
            for (long account : addresses) {
                var choice = accounts.find(account).map(People.AccountView::aiChoice);
                if (ItemReadRule.choiceRefusal(choice.orElse(null), audience).isPresent()) return false;
                choices.add(choice);
            }
            writers.add(new DocumentWriter(primary, addresses.size(), choices));
        }
        return READS.decide(new ItemReadRule.Document(
                        document, audience, source.people().size(), writers))
                .allowed();
    }

    private ItemReadRule.Writer writer(PersonIdentity identity) {
        if (removals.isRemoved(identity.providerId(), identity.subject(), identity.teamId())) return Identity.REMOVED;
        final Optional<Long> account;
        try {
            account = identities.accountFor(identity);
        } catch (ResponseStatusException conflict) {
            if (conflict.getStatusCode().value() == HttpStatus.CONFLICT.value()) return Identity.CONFLICT;
            throw conflict;
        }
        if (account.isEmpty()) return Identity.UNLINKED;
        if (removals.removedAccounts(Set.of(account.get())).contains(account.get())) return Identity.REMOVED;
        return accounts.find(account.get())
                .<ItemReadRule.Writer>map(profile -> new ItemReadRule.Profile(profile.status(), profile.aiChoice()))
                .orElse(Identity.MISSING_ACCOUNT);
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
        var stored = documents.findAccess(workspaceId, documentId);
        if (stored.isEmpty()) return Optional.empty();
        var access = stored.get();
        var header = new ItemReadRule.Header(workspaceId, documentId, access.workspaceId(), access.id());
        if (ItemReadRule.headerRefusal(header).isPresent()) return Optional.empty();
        return connections.find(workspaceId, access.connectionId()).flatMap(connection -> {
            var url = connection.serverUrl();
            if (ItemReadRule.serverRefusal(url).isPresent()) return Optional.empty();
            return providers
                    .findProviderId("OUTLINE", Objects.requireNonNull(url))
                    .map(providerId -> new Context(
                            header,
                            connection,
                            access.subjects().stream()
                                    .map(subject -> new PersonIdentity(providerId, subject, connection.teamId()))
                                    .toList()));
        });
    }

    private record Context(ItemReadRule.Header header, DocumentServer connection, List<PersonIdentity> people) {}
}
