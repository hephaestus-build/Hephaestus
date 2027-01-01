package de.tum.cit.aet.hephaestus.context.queries.activity.overview;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReaderListing;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Looking up work by row or by page must not read the entire workspace. */
class WorkListCostIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final int REPOSITORIES = 60;
    private static final int ISSUES = 1_200;
    /** A page that sorts all the items reads more than 400,000 blocks. */
    private static final long MOST_BLOCKS = 60_000;

    private static final WorkItemRowRepository.Filter ALL = new WorkItemRowRepository.Filter(
            new WorkItemQuery(new TreeMap<>()), null, null, null, null, null, null, null, false, false);

    @Autowired
    private WorkItemRowRepository rows;

    @Autowired
    private ScmItemQueryRepository items;

    @Autowired
    private SyncTargetProvider syncTargets;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Test
    void shouldBoundReadsForPagesAndWorkLookupsInALargeWorkspace() {
        var provider = ensureGitHubProvider();
        var reader = userRepository.save(TestUserFactory.createUser(610_000L, "page-reader", provider));
        var workspace = createWorkspace("large-list", "Large list", "large-list", AccountType.ORG, reader);
        connectActivitySource(workspace, provider);
        long space = Objects.requireNonNull(workspace.getId());
        long connection = WorkspaceTestFixtures.sourceId(space);
        long account = accountId(reader);
        for (int index = 0; index < REPOSITORIES; index++) {
            long nativeId = 620_000L + index;
            var place = StoredWorkFixtures.place(jdbc, provider, "large/repository-" + index, nativeId, "PRIVATE");
            long connected = StoredWorkFixtures.connect(jdbc, space, connection, place);
            syncTargets.recordRepositoryReaders(
                    syncTargets.beginReadersProof(space, connected, nativeId, place.serverId()),
                    new ReaderListing.Listed(Set.of(reader.getNativeId())));
            long root = StoredWorkFixtures.selectPlace(space, connection, place.id())
                    .itemId();
            long first = 630_000_000L + index * 10_000L;
            jdbc.update("""
                    INSERT INTO github.issue(server_id,native_id,repository_id,number,title,state,html_url,author_id,created_at,updated_at)
                    SELECT ?,?+n,?,n,'Issue '||n,'OPEN',?||n,?,now()-make_interval(mins=>n),now()-make_interval(mins=>n)
                    FROM generate_series(1,?) n
                    """, place.serverId(), first, place.id(), place.url() + "/issues/", reader.getId(), ISSUES);
            jdbc.update(
                    """
                    WITH stored AS (
                        INSERT INTO item(workspace_id,kind,server_id,source_tool,native_id,acting_connection_id)
                        SELECT ?,'github.issue',?,'GITHUB',CAST(?+n AS text),? FROM generate_series(1,?) n RETURNING id
                    ) INSERT INTO item_connection(workspace_id,connection_id,item_id,source_tool,server_id,parent_item_id)
                    SELECT ?,?,id,'GITHUB',?,? FROM stored
                    """, space, place.serverId(), first, connection, ISSUES, space, connection, place.serverId(), root);
        }
        // The planner must know the size of the tables, as in a running system. Only their owner can tell it.
        PostgreSQLTestContainer.ownerJdbc()
                .execute("ANALYZE item,item_connection,github.issue,github.repository,connection,workspace");

        OrganizationJobs.workspace(space).run(() -> {
            var ids = jdbc.query(
                    "SELECT id FROM github.issue WHERE native_id BETWEEN 630000001 AND 630000010 ORDER BY id",
                    (row, index) -> row.getLong(1));
            assertThat(ids).hasSize(10);
            transactions.executeWithoutResult(status -> {
                long before = fetched();
                var nodes = items.ofWork(space, ids.toArray(Long[]::new));
                long blocks = fetched() - before;
                assertThat(nodes)
                        .extracting(ScmItemQueryRepository.Node::getRowId)
                        .containsExactlyInAnyOrderElementsOf(ids);
                assertThat(blocks).as("lookup by stored row").isBetween(1L, MOST_BLOCKS);
            });
            for (boolean oldestFirst : new boolean[] {false, true}) {
                var first = blocks(() -> rows.page(space, account, ALL, oldestFirst, null, 30));
                assertThat(first.page().content()).hasSize(30);
                assertThat(first.blocks()).as("oldest first: %s", oldestFirst).isBetween(1L, MOST_BLOCKS);
                var next = blocks(() ->
                        rows.page(space, account, ALL, oldestFirst, first.page().next(), 30));
                assertThat(next.page().content())
                        .hasSize(30)
                        .doesNotContainAnyElementsOf(first.page().content());
                assertThat(next.blocks())
                        .as("second page, oldest first: %s", oldestFirst)
                        .isBetween(1L, MOST_BLOCKS);
            }
        });
    }

    private record Measured(WorkItemRowRepository.Listed page, long blocks) {}

    private Measured blocks(Supplier<WorkItemRowRepository.Listed> read) {
        return Objects.requireNonNull(transactions.execute(status -> {
            long before = fetched();
            var page = read.get();
            return new Measured(page, fetched() - before);
        }));
    }

    /** What this database session asked for, whether the block was in memory or not. */
    private long fetched() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT CAST(sum(pg_stat_get_xact_blocks_fetched(oid)) AS bigint) FROM pg_class WHERE relnamespace<>CAST('pg_catalog' AS regnamespace)",
                Long.class));
    }
}
