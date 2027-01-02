package de.tum.cit.aet.hephaestus.context.integrations.git.queries;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.evidence.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryLockManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryProperties;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitTransportFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitTreeSnapshots;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewLookupData;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Work;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.Ref;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class PullRequestTreeFingerprintIntegrationTest extends BaseIntegrationTest {

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewLookupData lookup;

    @Autowired
    ProductItemQuery items;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @TempDir
    Path root;

    private record Scope(ItemRef item, Work work) {
        RepositoryKey key() {
            return new RepositoryKey(item.workspaceId(), work.place().id());
        }
    }

    private Scope scope(IdentityProviderType provider) {
        var scenario = data.scenario();
        var mirrored = lookup.mirror(scenario.workspace(), provider, true);
        return new Scope(lookup.register(scenario.workspace(), mirrored), mirrored.work());
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldKeepAPracticeCurrentWhenAnotherBranchOrATagOfItsRepositoryMoves(IdentityProviderType provider)
            throws Exception {
        var scope = scope(provider);
        var upstreamPath = root.resolve("upstream");
        try (var upstream = Git.init()
                .setInitialBranch("main")
                .setDirectory(upstreamPath.toFile())
                .call()) {
            Files.writeString(upstreamPath.resolve("README.md"), "Repository evidence.\n");
            upstream.add().addFilepattern(".").call();
            String base = commit(upstream, "Initial source");
            upstream.checkout().setCreateBranch(true).setName("topic").call();
            Files.writeString(upstreamPath.resolve("change.txt"), "The reviewed change.\n");
            upstream.add().addFilepattern(".").call();
            String head = commit(upstream, "The reviewed change");
            var worker = mirror("worker");
            worker.manager().ensureRepository(scope.key(), upstreamPath.toUri().toString(), null);
            StoredWorkFixtures.change(jdbc, scope.work(), Map.of("head_sha", head, "base_sha", base));
            try (var capture = worker.snapshots().readTreeSnapshot(scope.key(), head, base)) {
                var captured =
                        inWorkspace(scope, () -> items.pin(scope.item(), null).version());
                var otherHost = mirror("other-host").manager();
                assertThat(otherHost.isRepositoryCloned(scope.key())).isFalse();
                assertThat(inWorkspace(scope, () -> items.compareRevision(scope.item(), captured)))
                        .isEqualTo(Currentness.CURRENT);

                // Another developer pushes to another branch, and a release tag moves, while the practice waits.
                upstream.checkout()
                        .setCreateBranch(true)
                        .setName("unrelated-work")
                        .call();
                Files.writeString(upstreamPath.resolve("unrelated.txt"), "Another developer's work.\n");
                upstream.add().addFilepattern(".").call();
                commit(upstream, "Unrelated work");
                upstream.tag()
                        .setName("v1")
                        .setMessage("A release")
                        .setTagger(new PersonIdent("Synthetic author", "author@example.test"))
                        .setSigned(false)
                        .call();
                otherHost.ensureRepository(scope.key(), upstreamPath.toUri().toString(), null);

                assertThat(inWorkspace(scope, () -> items.compareRevision(scope.item(), captured)))
                        .isEqualTo(Currentness.CURRENT);
                try (var checkout = Git.open(capture.stagingDir().toFile())) {
                    assertThat(checkout.getRepository().getRefDatabase().getRefs())
                            .extracting(Ref::getName)
                            .containsExactly(Constants.HEAD);
                }
            }
        }
    }

    /** A review pins and compares its work in the workspace of the work. */
    private static <T> T inWorkspace(Scope scope, ScopedValue.CallableOp<T, RuntimeException> read) {
        return OrganizationJobs.workspace(scope.item().workspaceId()).call(read);
    }

    private static String commit(Git git, String message) throws Exception {
        return git.commit()
                .setMessage(message)
                .setAuthor("Synthetic author", "author@example.test")
                .setCommitter("Synthetic author", "author@example.test")
                .setSign(false)
                .call()
                .name();
    }

    /** One role's mirrors and the snapshots that share their lock and their root. */
    private record Mirror(GitRepositoryManager manager, GitTreeSnapshots snapshots) {}

    private Mirror mirror(String role) {
        var properties = new GitRepositoryProperties(true, 2, 1L << 28, 1L << 40);
        var locks = new GitRepositoryLockManager();
        var layout = new FabricLayout(root.resolve(role).toString());
        var transports = GitTransportFixtures.guarded();
        var manager = new GitRepositoryManager(properties, locks, layout, transports, new SimpleMeterRegistry());
        return new Mirror(
                manager,
                new GitTreeSnapshots(manager, properties, locks, layout, transports, GitTransportFixtures.copyFence()));
    }
}
