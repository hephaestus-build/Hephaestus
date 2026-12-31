package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A scope without a transaction holds no connection between its reads, so a transaction inside it needs no second one.
 * The pool has one connection here: a scope that kept it would wait for itself until the pool gives up.
 */
class ConnectionPerScopeIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final int READERS = 6;

    @Autowired
    private DataSource pooled;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private WorkspaceRepository workspaces;

    private HikariDataSource pool;
    private int connections;

    @BeforeEach
    void findThePool() throws SQLException {
        pool = pooled.unwrap(HikariDataSource.class);
        connections = pool.getMaximumPoolSize();
    }

    @AfterEach
    void restoreThePool() {
        pool.setMaximumPoolSize(connections);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PROPAGATION_NEVER", "PROPAGATION_SUPPORTS", "PROPAGATION_NOT_SUPPORTED"})
    void shouldServeEachReaderItsOwnWorkspaceAlsoAfterARollbackWhenThePoolHasOneConnection(String propagation)
            throws Exception {
        var scope = new TransactionTemplate(transactionManager);
        scope.setPropagationBehaviorName(propagation);
        var inside = new TransactionTemplate(transactionManager);
        var reads = new ArrayList<Callable<List<String>>>();
        var expected = new ArrayList<List<String>>();
        for (int reader = 0; reader < READERS; reader++) {
            String slug = "one-connection-" + reader;
            String name = "Team " + reader;
            createWorkspace(slug, name, slug, AccountType.ORG, persistUser("owner-" + reader));
            expected.add(List.of(name, name, name));
            reads.add(() -> scope.execute(outside -> {
                String first = displayName(slug);
                String second = inside.execute(status -> {
                    var own = workspaces.findByWorkspaceSlug(slug).orElseThrow();
                    String stored = own.getDisplayName();
                    own.setDisplayName("Never stored");
                    workspaces.saveAndFlush(own);
                    status.setRollbackOnly();
                    return stored;
                });
                return List.of(first, second, displayName(slug));
            }));
        }
        pool.setMaximumPoolSize(1);
        pool.getHikariPoolMXBean().softEvictConnections();

        var answers = new ArrayList<List<String>>();
        try (var readers = Executors.newFixedThreadPool(READERS)) {
            for (Future<List<String>> answer : readers.invokeAll(reads, 30, TimeUnit.SECONDS))
                answers.add(answer.get());
        }

        assertThat(answers).isEqualTo(expected);
    }

    private String displayName(String slug) {
        return workspaces.findByWorkspaceSlug(slug).orElseThrow().getDisplayName();
    }
}
