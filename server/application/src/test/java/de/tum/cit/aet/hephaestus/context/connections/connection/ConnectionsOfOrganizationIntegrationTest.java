package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.connection.TokenHolders.Holder;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.quillroom.QuillroomConnection;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

/** One token in two workspaces of an organization and in one of another. */
class ConnectionsOfOrganizationIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private TokenHolders holders;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private TransactionTemplate transactions;

    @PersistenceContext
    private @Nullable EntityManager entities;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    @UnboundEntryPoint
    @Test
    void shouldFindASharedTokenInTheOrganizationAndNeverInAnother() {
        var home = fixtureSql.first();
        String host = "shared-token-" + UUID.randomUUID() + ".example.test";
        long second = Objects.requireNonNull(owner.queryForObject(
                "INSERT INTO organization(host,name) VALUES (?,'Course') RETURNING id", Long.class, host));
        var mine = workspace(home.id());
        var besides = workspace(home.id());
        var foreign = workspace(second);
        long asked = connect(home, mine);
        long sharing = connect(home, besides);
        connect(new OrganizationContext(second, host, false), foreign);

        home.bind()
                .run(() -> OrganizationJobs.workspace(mine)
                        .run(() -> transactions.executeWithoutResult(status -> {
                            var before = connections
                                    .findByIdAndWorkspaceId(asked, mine)
                                    .orElseThrow();

                            var found = holders.findActive(QuillroomConnection.KIND);

                            assertThat(found)
                                    .extracting(holder -> holder.fencingToken().connectionId())
                                    .containsExactlyInAnyOrder(asked, sharing);
                            assertThat(found)
                                    .extracting(Holder::token)
                                    .containsOnly(found.getFirst().token());
                            // The caller is in its own workspace again, and it holds no row of the other one.
                            assertThat(connections.findById(asked)).contains(before);
                            assertThat(connections.findById(sharing)).isEmpty();
                            assertThat(Objects.requireNonNull(entities)
                                            .createNativeQuery("SELECT public.required_workspace()", Long.class)
                                            .getSingleResult())
                                    .isEqualTo(mine);
                        })));
    }

    private long workspace(long organization) {
        String slug = "shared-token-" + UUID.randomUUID();
        return Objects.requireNonNull(owner.queryForObject("""
                INSERT INTO workspace(organization_id,display_name,slug,status,created_at)
                VALUES (?,'Shared token',?,'ACTIVE',now()) RETURNING id
                """, Long.class, organization, slug));
    }

    /** As the migration leaves it: the token is stored and nothing names it. */
    private long connect(OrganizationContext organization, long workspace) {
        return organization
                .bind()
                .call(() -> OrganizationJobs.workspace(workspace)
                        .call(() -> Objects.requireNonNull(transactions.execute(status -> {
                            var connection = new Connection(
                                    workspace,
                                    QuillroomConnection.KIND,
                                    new QuillroomConnection.Settings(QuillroomConnection.SERVER, "team-" + workspace));
                            ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
                            connection.setCredentials(new BearerToken("shared-token", null), converter);
                            ReflectionTestUtils.setField(connection, "tokenDigest", null);
                            return Objects.requireNonNull(
                                    connections.saveAndFlush(connection).getId());
                        }))));
    }
}
