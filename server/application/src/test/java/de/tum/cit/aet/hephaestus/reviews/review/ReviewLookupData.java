package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Work;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.Objects;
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
    private final ItemIndexService index;

    @Transactional
    public ItemRef work(Workspace workspace, IdentityProviderType type, boolean pullRequest) {
        return register(workspace, mirror(workspace, type, pullRequest));
    }

    public String url(ItemRef item) {
        return StoredWorkFixtures.workUrl(jdbc, Objects.requireNonNull(item.sourceId()));
    }

    /** The same stored work, taken and indexed by another workspace with its own connection to the provider. */
    @Transactional
    public ItemRef monitorToo(Workspace workspace, IdentityProviderType type, Mirrored mirrored) {
        long connectionId = connect(workspace, type);
        StoredWorkFixtures.connect(
                jdbc, workspace.getId(), connectionId, mirrored.work().place());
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
        connections.saveAndFlush(connection);
    }

    /** Indexes stored work as the workspace's item, as the events of a sync do. */
    @Transactional
    public ItemRef register(Workspace workspace, Mirrored mirrored) {
        return register(workspace, mirrored, mirrored.connectionId());
    }

    private ItemRef register(Workspace workspace, Mirrored mirrored, long connectionId) {
        var work = mirrored.work();
        var parent = index.importRoot(
                new ItemRegistration(
                        workspace.getId(),
                        ScmItemEvents.REPOSITORY,
                        work.place().id(),
                        null),
                connectionId);
        return index.upsert(new ItemRegistration(
                workspace.getId(),
                work.change() ? ScmItemEvents.PULL_REQUEST : ScmItemEvents.ISSUE,
                work.id(),
                parent.itemId()));
    }

    private static String server(IdentityProviderType type) {
        return type == IdentityProviderType.GITHUB ? "https://github.com" : "https://gitlab.example.test";
    }

    private long connect(Workspace workspace, IdentityProviderType type) {
        String server = server(type);
        var kind = IntegrationKind.fromName(type.name());
        ConnectionConfig config = type == IdentityProviderType.GITHUB
                ? new GitHubAppConfig(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), null, server)
                : new GitLabConfig(server, 42L, null);
        var connection = new Connection(workspace.getId(), kind, config);

        ReflectionTestUtils.setField(connection, "state", ConnectionState.ACTIVE);
        return connections.saveAndFlush(connection).getId();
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
        long connectedId = StoredWorkFixtures.connect(jdbc, workspace.getId(), connectionId, place);
        return new Mirrored(
                connectedId,
                connectionId,
                StoredWorkFixtures.work(jdbc, place, pullRequest, 5, "Reviewed work", "Description"));
    }

    /** @param connectedId the row that says that the workspace takes the repository or project */
    public record Mirrored(long connectedId, long connectionId, Work work) {
        public String url() {
            return work.url();
        }
    }
}
