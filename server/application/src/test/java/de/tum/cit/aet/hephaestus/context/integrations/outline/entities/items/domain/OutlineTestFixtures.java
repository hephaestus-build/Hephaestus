package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineReaders;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.NullMarked;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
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
        return OrganizationJobs.workspace(connection.getWorkspaceId())
                .call(() -> listForReader(beans, connection, accountId, document));
    }

    private static OutlineDocument listForReader(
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
        var saved =
                Objects.requireNonNull(beans.getBean(TransactionTemplate.class).execute(status -> {
                    beans.getBean(OwnerScope.class).ofWorkspaceJob(workspace);
                    var place = collections
                            .findByWorkspaceIdAndConnectionIdAndCollectionId(
                                    workspace, source, document.getCollectionId())
                            .orElseGet(() -> {
                                var registration = new OutlineCollection();
                                registration.setWorkspaceId(workspace);
                                registration.setConnectionId(source);
                                registration.setCollectionId(document.getCollectionId());
                                return collections.saveAndFlush(registration);
                            });
                    var now = collections.databaseNow();
                    place.recordAccess(place.selection(), now.minusSeconds(30), "read");
                    var listing = place.selection();
                    assertThat(place.confirmAccess(
                                    listing,
                                    connection.getLifecycleGeneration(),
                                    connection.getCredentialsGeneration()))
                            .isTrue();
                    collections.saveAndFlush(place);
                    document.setPublishedAt(now.minusSeconds(3600));
                    document.setOutlineUpdatedAt(now.minusSeconds(60));
                    document.setOutlineRevision(1L);
                    document.setContentHash(
                            CanonicalDigest.sha256Hex(Objects.requireNonNull(document.getBodyMarkdown())));
                    var row = documents.saveAndFlush(document);
                    assertThat(documents.confirmListed(
                                    workspace, source, listing, new Long[] {row.getId()}, new Long[] {row.getVersion()
                                    }))
                            .containsExactly(row.getId());
                    allow(beans.getBean(JdbcTemplate.class), connection, row, subject);
                    return row;
                }));
        var reader = beans.getBean(OutlineReaders.class);
        var active = beans.getBean(Outline.class).active(workspace).stream()
                .filter(server -> server.connectionId() == source)
                .findFirst()
                .orElseThrow();
        var viewer = reader.viewer(workspace, accountId, active).orElseThrow();
        assertThat(documents.readableIds(workspace, active, viewer, List.of(saved.getId())))
                .containsExactly(saved.getId());
        return documents
                .findByWorkspaceIdAndId(saved.getWorkspaceId(), saved.getId())
                .orElseThrow();
    }

    public static void allow(JdbcTemplate jdbc, Connection connection, OutlineDocument doc, String user) {
        assertThat(jdbc.update(
                        """
          INSERT INTO outline.document_user(workspace_id,connection_id,document_id,identity_id,revision,checked_at,guest)
          SELECT ?,?,?,i.id,?,now()-interval '30 seconds',false FROM identity i
          JOIN integration_server p ON p.id=i.server_id AND p.organization_id=i.organization_id AND p.type='OUTLINE'
          JOIN workspace w ON w.organization_id=p.organization_id AND w.id=?
          WHERE i.disabled_at IS NULL AND i.provider_team_id=? AND i.provider_user_key=? AND p.server_url=?
          """,
                        connection.getWorkspaceId(),
                        connection.getId(),
                        doc.getId(),
                        doc.getOutlineRevision(),
                        connection.getWorkspaceId(),
                        connection.getProviderAccountId(),
                        user,
                        connection.getOrigin()))
                .isOne();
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
                .filter(link -> link.getServerId().equals(provider.getId()) && team.equals(link.getProviderTeamId()))
                .map(Identity::getProviderUserKey)
                .findFirst()
                .orElseGet(() -> {
                    var link = new Identity();
                    link.setAccount(beans.getBean(AccountRepository.class)
                            .findById(accountId)
                            .orElseThrow());
                    link.setServerId(Objects.requireNonNull(provider.getId()));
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
        document.setItemId(WorkFixtures.supply(
                        document.getWorkspaceId(),
                        document.getConnectionId(),
                        DocumentEvents.DOCUMENT,
                        document.getDocumentId(),
                        null)
                .itemId());
        document.setCollectionId(UUID.randomUUID().toString());
        document.setBodyMarkdown("The document's words.");
        return OrganizationJobs.workspace(connection.getWorkspaceId()).call(() -> documents.saveAndFlush(document));
    }
}
