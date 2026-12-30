package de.tum.cit.aet.hephaestus.work.integrations.outline.domain;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.integrations.outline.documentation.OutlineReaders;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.NullMarked;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.support.TransactionTemplate;

@NullMarked
public final class OutlineTestFixtures {
    private OutlineTestFixtures() {}

    public static Connection connection(ConnectionRepository connections, Workspace workspace) {
        return connection(connections, workspace, "https://wiki.example.com");
    }

    public static Connection connection(ConnectionRepository connections, Workspace workspace, String serverUrl) {
        var connection = new Connection(
                workspace.getId(),
                IntegrationKind.OUTLINE,
                new OutlineConfig(serverUrl, UUID.randomUUID().toString()));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return connections.saveAndFlush(connection);
    }

    /** A current listing proves that this account can read this revision through the connection. */
    public static OutlineDocument listed(
            ApplicationContext beans, Connection connection, long accountId, OutlineDocument document) {
        // An imported roster entry cannot read documents until the person signs in.
        var accounts = beans.getBean(AccountRepository.class);
        var account = accounts.findById(accountId).orElseThrow();
        if (account.getStatus() == Account.Status.UNCLAIMED) {
            account.claim();
            accounts.saveAndFlush(account);
        }
        var subject = readerSubject(beans, connection, accountId);
        var collections = beans.getBean(OutlineCollectionRepository.class);
        var documents = beans.getBean(OutlineDocumentRepository.class);
        long workspace = connection.getWorkspaceId();
        long source = connection.getId();
        var place = collections
                .findByWorkspaceIdAndConnectionIdAndCollectionId(workspace, source, document.getCollectionId())
                .orElseGet(() -> {
                    var registration = new OutlineCollection();
                    registration.setWorkspaceId(workspace);
                    registration.setConnectionId(source);
                    registration.setCollectionId(document.getCollectionId());
                    return collections.saveAndFlush(registration);
                });
        var now = collections.databaseNow();
        place.recordTeamAccess(place.selection(), now.minusSeconds(30), "read");
        var listing = place.selection();
        assertThat(place.confirmReader(
                        listing, subject, connection.getLifecycleGeneration(), connection.getCredentialsGeneration()))
                .isTrue();
        collections.saveAndFlush(place);
        document.setPublishedAt(now.minusSeconds(3600));
        document.setOutlineUpdatedAt(now.minusSeconds(60));
        document.setOutlineRevision(1L);
        document.setContentHash(CanonicalDigest.sha256Hex(Objects.requireNonNull(document.getBodyMarkdown())));
        var saved = documents.saveAndFlush(document);
        beans.getBean(TransactionTemplate.class)
                .executeWithoutResult(status -> assertThat(documents.confirmListed(
                                workspace, source, listing, new Long[] {saved.getId()}, new Long[] {saved.getVersion()
                                }))
                        .containsExactly(saved.getId()));
        var reader = beans.getBean(OutlineReaders.class);
        var active = beans.getBean(Outline.class).active(workspace).stream()
                .filter(server -> server.connectionId() == source)
                .findFirst()
                .orElseThrow();
        var viewer = reader.viewer(workspace, accountId, active).orElseThrow();
        assertThat(documents.readableIds(workspace, active, viewer, List.of(saved.getId())))
                .containsExactly(saved.getId());
        return documents.findById(saved.getId()).orElseThrow();
    }

    private static String readerSubject(ApplicationContext beans, Connection connection, long accountId) {
        var providers = beans.getBean(IdentityProviderRepository.class);
        var identities = beans.getBean(IdentityRepository.class);
        var origin = Objects.requireNonNull(connection.getOrigin());
        var team = Objects.requireNonNull(connection.getProviderAccountId());
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.OUTLINE, origin)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.OUTLINE, origin)));
        return identities.findActiveByAccountId(accountId).stream()
                .filter(link -> link.getProviderId().equals(provider.getId()) && team.equals(link.getProviderTeamId()))
                .map(Identity::getProviderUserKey)
                .findFirst()
                .orElseGet(() -> {
                    var link = new Identity();
                    link.setAccount(beans.getBean(AccountRepository.class)
                            .findById(accountId)
                            .orElseThrow());
                    link.setProviderId(Objects.requireNonNull(provider.getId()));
                    link.setProviderUserKey(UUID.randomUUID().toString());
                    link.setProviderTeamId(team);
                    link.setLinkedVia(Identity.LinkedVia.ROSTER);
                    return identities.saveAndFlush(link).getProviderUserKey();
                });
    }

    /** A document that is alone in its collection, so the removal of the collection erases only this document. */
    public static OutlineDocument document(OutlineDocumentRepository documents, Connection connection) {
        var document = new OutlineDocument();
        document.setWorkspaceId(connection.getWorkspaceId());
        document.setConnectionId(connection.getId());
        document.setDocumentId(UUID.randomUUID().toString());
        document.setCollectionId(UUID.randomUUID().toString());
        document.setBodyMarkdown("The document's words.");
        return documents.saveAndFlush(document);
    }
}
