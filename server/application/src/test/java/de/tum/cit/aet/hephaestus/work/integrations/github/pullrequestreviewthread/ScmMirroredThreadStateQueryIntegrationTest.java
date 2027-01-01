package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewthread;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.spi.MirroredThreadStateQuery;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The thread state that a thread ref names, read from the stored work of each tool: a GitHub
 * review thread by its node id, a GitLab discussion by its global id. Only the threads of the workspace's own items
 * are read.
 */
class ScmMirroredThreadStateQueryIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private List<MirroredThreadStateQuery> threads;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Test
    void shouldReadGitHubThreadsByTheirNodeIdWhenTheMirrorHoldsThem() {
        var work = work(IdentityProviderType.GITHUB);
        String open = "PRRT_" + UUID.randomUUID();
        String resolved = "PRRT_" + UUID.randomUUID();
        String unsynced = "PRRT_" + UUID.randomUUID();
        thread(work, open, "UNRESOLVED");
        thread(work, resolved, "RESOLVED");
        // The review-comment webhook stores a thread without its node id until a thread event or a sync names it.
        thread(work, null, "RESOLVED");

        assertThat(resolved(work.workspaceId(), List.of(work.itemId()), List.of(open, resolved, unsynced)))
                .isEqualTo(Map.of(open, false, resolved, true));
    }

    @Test
    void shouldReadAGitLabDiscussionByItsGlobalId() {
        var work = work(IdentityProviderType.GITLAB);
        String discussion =
                "gid://gitlab/Discussion/" + UUID.randomUUID().toString().replace("-", "");
        thread(work, discussion, "RESOLVED");

        assertThat(resolved(work.workspaceId(), List.of(work.itemId()), List.of(discussion)))
                .isEqualTo(Map.of(discussion, true));
    }

    @Test
    void shouldNotReadAThreadOfAnotherWorkspace() {
        var mine = work(IdentityProviderType.GITHUB);
        var theirs = work(IdentityProviderType.GITHUB);
        String theirThread = "PRRT_" + UUID.randomUUID();
        thread(theirs, theirThread, "RESOLVED");

        assertThat(resolved(mine.workspaceId(), List.of(mine.itemId(), theirs.itemId()), List.of(theirThread)))
                .isEmpty();
        assertThat(resolved(theirs.workspaceId(), List.of(theirs.itemId()), List.of(theirThread)))
                .isEqualTo(Map.of(theirThread, true));
    }

    /** What both tools answer together, as the page of the feedback asks them. */
    private Map<String, Boolean> resolved(long workspaceId, List<Long> itemIds, List<String> refs) {
        var answer = new HashMap<String, Boolean>();
        for (var tool : threads) answer.putAll(tool.resolved(workspaceId, itemIds, refs));
        return answer;
    }

    /** A pull or merge request in its own repository, indexed as an item of a new workspace. */
    private record Work(long workspaceId, long itemId, StoredWorkFixtures.Work stored) {}

    private Work work(IdentityProviderType type) {
        String unique = UUID.randomUUID().toString();
        var workspace = new Workspace();
        workspace.setWorkspaceSlug("threads-" + unique);
        workspace.setDisplayName("Thread state");
        workspace.setAccountLogin("threads");
        workspace.setAccountType(AccountType.ORG);
        long workspaceId =
                Objects.requireNonNull(workspaces.saveAndFlush(workspace).getId());
        var server = type == IdentityProviderType.GITHUB ? "https://github.com" : "https://" + unique + ".example.com";
        var provider = providers
                .findByTypeAndServerUrl(type, server)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(type, server)));
        if (type == IdentityProviderType.GITHUB)
            WorkspaceTestFixtures.connectGitHubApp(
                    connections, workspace, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        else WorkspaceTestFixtures.connectGitLab(connections, workspace, server);
        var place = StoredWorkFixtures.place(jdbc, provider, "threads/" + unique, 1, "PUBLIC");
        var stored = StoredWorkFixtures.work(jdbc, place, true, 1, "Work", null);
        long connection = WorkspaceTestFixtures.sourceId(workspaceId);
        StoredWorkFixtures.connect(jdbc, workspaceId, connection, place);
        long itemId = stored.select(workspaceId, connection).itemId();
        return new Work(workspaceId, itemId, stored);
    }

    private void thread(Work work, @Nullable String ref, String state) {
        if (work.stored().place().gitHub())
            fixtureRows.update(
                    "INSERT INTO github.review_thread(native_id,provider_id,pull_request_id,node_id,state)"
                            + " VALUES (?,?,?,?,?)",
                    ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                    work.stored().place().providerId(),
                    work.stored().id(),
                    ref,
                    state);
        else
            fixtureRows.update(
                    "INSERT INTO gitlab.discussion(provider_id,merge_request_id,native_id,resolved) VALUES (?,?,?,?)",
                    work.stored().place().providerId(),
                    work.stored().id(),
                    ref,
                    state.equals("RESOLVED"));
    }
}
