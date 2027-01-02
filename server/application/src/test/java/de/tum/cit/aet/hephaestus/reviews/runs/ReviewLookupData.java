package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Work;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.concurrent.ThreadLocalRandom;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

@TestComponent
@RequiredArgsConstructor
public class ReviewLookupData {
    private final ConnectionRepository connections;
    private final IdentityProviderRepository providers;
    private final JdbcTemplate jdbc;

    @Transactional
    public ItemRef work(Workspace workspace, IdentityProviderType type, boolean pullRequest) {
        return register(workspace, mirror(workspace, type, pullRequest));
    }

    @Transactional(readOnly = true)
    public String url(ItemRef item) {
        return StoredWorkFixtures.workUrl(jdbc, StoredWorkFixtures.mirrorId(jdbc, item.workspaceId(), item.itemId()));
    }

    /** The same stored work, taken and indexed by another workspace with its own connection to the provider. */
    @Transactional
    public ItemRef monitorToo(Workspace workspace, IdentityProviderType type, Mirrored mirrored) {
        long connectionId = connect(workspace, type);
        connectPublic(workspace, connectionId, mirrored.work().place());
        return register(workspace, mirrored, connectionId);
    }

    /** A workspace whose only active connection is an Outline server, so no source provider answers for it. */
    @Transactional
    public void connectOutline(Workspace workspace) {
        var connection = new Connection(
                workspace.getId(),
                IntegrationKind.OUTLINE,
                new OutlineConfig("https://docs.example.test", "https://docs.example.test"));
        ReflectionTestUtils.setField(connection, "state", ConnectionState.ACTIVE);
        WorkFixtures.inWorkspace(workspace.getId(), () -> connections.saveAndFlush(connection));
    }

    /** Indexes stored work as the workspace's item, as the events of a sync do. */
    @Transactional
    public ItemRef register(Workspace workspace, Mirrored mirrored) {
        return register(workspace, mirrored, mirrored.connectionId());
    }

    private ItemRef register(Workspace workspace, Mirrored mirrored, long connectionId) {
        return mirrored.work().select(workspace.getId(), connectionId);
    }

    private static String server(IdentityProviderType type) {
        return type == IdentityProviderType.GITHUB ? "https://github.com" : "https://gitlab.example.test";
    }

    private long connect(Workspace workspace, IdentityProviderType type) {
        String server = server(type);
        var kind = IntegrationKind.fromName(type.name());
        ConnectionConfig config = type == IdentityProviderType.GITHUB
                ? new GitHubAppConfig(
                        ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), null, ServerAddress.of(server))
                : new GitLabConfig(server, 42L, null);
        var connection = new Connection(workspace.getId(), kind, config);

        ReflectionTestUtils.setField(connection, "state", ConnectionState.ACTIVE);
        return WorkFixtures.inWorkspace(workspace.getId(), () -> connections.saveAndFlush(connection))
                .getId();
    }

    /** Connected, stored work that no event has indexed yet, as a sync leaves work that another workspace stored. */
    @Transactional
    public Mirrored mirror(Workspace workspace, IdentityProviderType type, boolean pullRequest) {
        String server = server(type);
        long connectionId = connect(workspace, type);
        var provider = providers
                .findByTypeAndServerUrl(type, server)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(type, server)));
        var place = StoredWorkFixtures.place(
                jdbc,
                provider,
                workspace.getWorkspaceSlug() + "/project",
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                "PUBLIC");
        // A sync also reads which features of a project are on. Without them nobody is shown its work.
        if (type == IdentityProviderType.GITLAB) WorkspaceTestFixtures.enabledGitLabFeatures(jdbc, place.id());
        long connectedId = connectPublic(workspace, connectionId, place);
        return new Mirrored(
                connectedId,
                connectionId,
                StoredWorkFixtures.work(jdbc, place, pullRequest, 5, "Reviewed work", "Description"));
    }

    /** The first sync also records that the provider shows the repository or project to everybody. */
    private long connectPublic(Workspace workspace, long connectionId, Place place) {
        long id = StoredWorkFixtures.connect(jdbc, workspace.getId(), connectionId, place);
        String connected = place.connectedTable();
        int proven = jdbc.update("""
                UPDATE %s SET visibility_class = 'WORKSPACE', proof_state = 'PROVEN',
                    proof_reason = 'PUBLIC_ON_PROVIDER', repository_visibility_confirmed_at = statement_timestamp(),
                    public_observation_at = statement_timestamp(), %s
                WHERE id = ?
                """.formatted(connected, WorkspaceTestFixtures.withCurrentAccess(connected)), id);
        if (proven != 1) throw new IllegalStateException("The connected repository is missing: " + id);
        return id;
    }

    /** @param connectedId the row that says that the workspace takes the repository or project */
    public record Mirrored(long connectedId, long connectionId, Work work) {
        public String url() {
            return work.url();
        }
    }
}
