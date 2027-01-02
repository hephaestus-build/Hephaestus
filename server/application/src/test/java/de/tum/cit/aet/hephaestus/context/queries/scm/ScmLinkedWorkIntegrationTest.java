package de.tum.cit.aet.hephaestus.context.queries.scm;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemReferences;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.queries.WorkRelationDTO.WorkRelationKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Work;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** A change and the issue that it closes, as a person who may read both sees the link. */
class ScmLinkedWorkIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ScmLinkedWork linked;

    @Autowired
    private ScmItemReferences references;

    @Autowired
    private ItemIndexService writer;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ProviderUserRepository users;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRequireBothImportsForTheClosingLinkAndTheActivityFlag(IdentityProviderType type) {
        var fixture = fixture(type);
        var pull = recordedPullRequest(fixture);
        long workspace = pull.workspaceId();
        long pullId = StoredWorkFixtures.mirrorId(pull);
        var issue = work(fixture, false, 74);
        long issueId = issue.id();
        var target =
                StoredWorkFixtures.selectWork(workspace, writer.parentId(pull).orElseThrow(), issueId);
        confirmPublic(workspace);
        OrganizationJobs.workspace(workspace).run(() -> {
            var names = references.references(workspace, 73L, List.of(pull, target));
            var change = (ProviderReference.Visible) Objects.requireNonNull(names.get(pull.itemId()));
            var task = (ProviderReference.Visible) Objects.requireNonNull(names.get(target.itemId()));
            Map<Long, ProviderReference> requested = Map.of(pullId, change, issueId, task);
            assertThat(linked.resolve(workspace, 73L, requested))
                    .containsEntry(pullId, new ScmLinkedWork.Resolved(pull.itemId(), false));
            StoredWorkFixtures.closes(workspace, pullId, issueId);
            var both = linked.resolve(workspace, 73L, requested);
            assertThat(both)
                    .containsEntry(pullId, new ScmLinkedWork.Resolved(pull.itemId(), true))
                    .containsEntry(issueId, new ScmLinkedWork.Resolved(target.itemId(), true));
            var edges = linked.related(pull, 73L, change, "e".repeat(40), 10);
            assertThat(edges).singleElement().satisfies(edge -> {
                assertThat(edge.kind()).isEqualTo(WorkRelationKind.CLOSES);
                assertThat(edge.item().id()).isEqualTo(Long.toString(target.itemId()));
            });
            assertThat(linked.related(target, 73L, task, null, 10))
                    .singleElement()
                    .satisfies(edge -> assertThat(edge.kind()).isEqualTo(WorkRelationKind.CLOSED_BY));
            assertThat(linked.related(pull, 73L, change, "d".repeat(40), 10)).isEmpty();
            assertThat(WorkFixtures.withdraw(
                            target.workspaceId(), Objects.requireNonNull(target.connectionId()), target.itemId()))
                    .isTrue();
            assertThat(linked.related(pull, 73L, change, "e".repeat(40), 10)).isEmpty();
            assertThat(linked.resolve(workspace, 73L, requested))
                    .containsExactlyEntriesOf(Map.of(pullId, new ScmLinkedWork.Resolved(pull.itemId(), false)));
        });
    }

    private record Fixture(Workspace workspace, Place repository, long author) {}

    private Fixture fixture(IdentityProviderType type) {
        boolean gitHub = type == IdentityProviderType.GITHUB;
        String slug = "linked-work-" + UUID.randomUUID();
        String url = gitHub ? "https://github.com" : "https://gitlab.example.test";
        var provider = providers
                .findByTypeAndServerUrl(type, url)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(type, url)));
        Workspace workspace = gitHub
                ? WorkspaceTestFixtures.persistInstallationWorkspace(
                        workspaces,
                        connections,
                        WorkspaceTestFixtures.installationWorkspace(nativeId(), slug),
                        nativeId())
                : WorkspaceTestFixtures.persistGitLabWorkspace(
                        workspaces,
                        connections,
                        WorkspaceTestFixtures.gitLabPatWorkspace(slug).withSlug(slug),
                        url);
        var repository = StoredWorkFixtures.place(jdbc, provider, slug + "/source", nativeId(), "PUBLIC");
        if (!gitHub) WorkspaceTestFixtures.enabledGitLabFeatures(jdbc, repository.id());
        StoredWorkFixtures.connect(
                jdbc, workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), repository);
        var author = users.saveAndFlush(TestUserFactory.createUser(nativeId(), slug + "-author", provider));
        return new Fixture(workspace, repository, author.getId());
    }

    private ItemRef recordedPullRequest(Fixture fixture) {
        var pull = work(fixture, true, 41);
        jdbc.update(
                "UPDATE " + pull.table() + " SET base_sha=?, head_sha=? WHERE id=?",
                "f".repeat(40),
                "e".repeat(40),
                pull.id());
        long workspace = fixture.workspace().getId();
        var root = StoredWorkFixtures.selectPlace(
                workspace,
                WorkspaceTestFixtures.sourceId(workspace),
                fixture.repository().id());
        return StoredWorkFixtures.selectWork(workspace, root.itemId(), pull.id());
    }

    private Work work(Fixture fixture, boolean change, int number) {
        return StoredWorkFixtures.work(
                jdbc,
                fixture.repository(),
                change,
                number,
                "Tracked work " + number,
                "The requested work.",
                fixture.author(),
                Instant.now());
    }

    private void confirmPublic(long workspace) {
        for (String connected : List.of("github.connected_repository", "gitlab.connected_project"))
            jdbc.update(
                    "UPDATE " + connected
                            + " SET repository_visibility_confirmed_at=now(), public_observation_at=now(), "
                            + WorkspaceTestFixtures.withCurrentAccess(connected) + " WHERE workspace_id=?",
                    workspace);
    }

    private static long nativeId() {
        return ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    }
}
