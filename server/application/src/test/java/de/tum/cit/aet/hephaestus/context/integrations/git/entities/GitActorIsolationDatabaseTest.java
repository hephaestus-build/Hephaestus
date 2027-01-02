package de.tum.cit.aet.hephaestus.context.integrations.git.entities;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.signin.oauth.OrganizationProject;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.sql.SQLException;
import java.util.Objects;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("database")
@ExtendWith(TestDatabaseCleanup.class)
class GitActorIsolationDatabaseTest {
    private static final String HISTORY =
            "INSERT INTO git.actor_account(actor_id,server_id,user_id,source,since,until) VALUES (?,?,?,'HOST',now(),now())";

    @Test
    void shouldKeepActorsAndBothEndsOfTheirLinksInTheOrganizationThatOwnsTheRepository() {
        var database = TestDatabaseCleanup.createMigratedDatabase("git_actor_isolation");
        var owner = PostgreSQLTestContainer.ownerJdbc(database);
        var first = seed(owner, "first.example.test");
        var second = seed(owner, "second.example.test");
        var app = PostgreSQLTestContainer.asApplication(database);
        try (var source = new SingleConnectionDataSource(app.jdbcUrl(), app.username(), app.password(), true)) {
            var jdbc = new JdbcTemplate(source);
            var tx = new TransactionTemplate(new JdbcTransactionManager(source));
            check(jdbc, tx, first, second);
            check(jdbc, tx, second, first);
        }

        // The schema owner bypasses row policies. A historical link must still obey the same boundary.
        reject("23503", () -> owner.update(HISTORY, first.actor(), first.server(), second.user()));

        // Neither the host repository nor its actors may change servers. Use a server without a duplicate native ID.
        long destination = insert(owner, """
                INSERT INTO integration_server(organization_id,type,server_url)
                VALUES (?,'GITHUB','https://other.example.test') RETURNING id
                """, second.organization());
        reject(
                "23503",
                () -> owner.update(
                        "UPDATE git.repository SET server_id=? WHERE id=?", destination, first.repository()));

        owner.update("DELETE FROM provider_user WHERE id=?", first.user());
        owner.execute("SET hephaestus.organization_id = " + second.organization()
                + "; DELETE FROM github.repository WHERE id = " + second.repository());
        assertThat(owner.queryForList("SELECT id FROM git.actor_account", Long.class))
                .isEmpty();
        assertThat(owner.queryForList("SELECT id FROM git.actor", Long.class)).containsExactly(first.actor());
    }

    private static void check(JdbcTemplate jdbc, TransactionTemplate tx, Copy own, Copy other) {
        tx.executeWithoutResult(status -> {
            bind(jdbc, own);
            // No repository predicate: the application role itself must see only this organization's copy.
            assertThat(jdbc.queryForList("SELECT id FROM provider_user", Long.class))
                    .containsExactly(own.user());
            assertThat(jdbc.queryForList("SELECT id FROM git.actor", Long.class))
                    .containsExactly(own.actor());
            assertThat(jdbc.queryForList("SELECT actor_id FROM git.commit_actor", Long.class))
                    .containsExactly(own.actor());
            assertThat(jdbc.queryForList("SELECT actor_id FROM git.account_question", Long.class))
                    .containsExactly(own.actor());
            assertThat(jdbc.queryForList("SELECT user_id FROM git.actor_account", Long.class))
                    .containsExactly(own.user());
            assertThat(jdbc.update("UPDATE git.actor SET name='Changed' WHERE id=?", other.actor()))
                    .isZero();
            assertThat(jdbc.update("DELETE FROM git.actor_account WHERE actor_id=?", other.actor()))
                    .isZero();
            assertThat(jdbc.queryForList("SELECT connection_id FROM root_actor WHERE acting", Long.class))
                    .containsExactly(own.connection());
            assertThat(jdbc.queryForList("SELECT connection_id FROM item_actor WHERE acting", Long.class))
                    .containsExactly(own.connection());
        });

        // A visible end of a link must not authorize its other end, even when both native user IDs match.
        String actor =
                "INSERT INTO git.actor(repository_id,server_id,name,email) VALUES (?,?,'Other','other@example.test')";
        rejectAs(jdbc, tx, own, "42501", actor, other.repository(), other.server());
        rejectAs(jdbc, tx, own, "23503", actor, other.repository(), own.server());
        rejectAs(
                jdbc,
                tx,
                own,
                "23503",
                "UPDATE git.actor_account SET user_id=? WHERE actor_id=?",
                other.user(),
                own.actor());
        rejectAs(jdbc, tx, own, "23503", HISTORY, other.actor(), own.server(), own.user());
    }

    private static void rejectAs(
            JdbcTemplate jdbc, TransactionTemplate tx, Copy own, String state, String sql, Object... args) {
        reject(
                state,
                () -> tx.executeWithoutResult(status -> {
                    bind(jdbc, own);
                    jdbc.update(sql, args);
                }));
    }

    private static void reject(String sqlState, ThrowingCallable write) {
        assertThatThrownBy(write)
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class,
                        error -> assertThat(error.getSQLState()).isEqualTo(sqlState));
    }

    private record Copy(
            long organization, long workspace, long connection, long server, long repository, long actor, long user) {}

    private static void bind(JdbcTemplate jdbc, Copy copy) {
        jdbc.queryForObject(
                "SELECT set_config('hephaestus.organization_id', ?, true)",
                String.class,
                Long.toString(copy.organization()));
        jdbc.queryForObject(
                "SELECT set_config('hephaestus.owner_workspace', ?, true)",
                String.class,
                Long.toString(copy.workspace()));
    }

    private static Copy seed(JdbcTemplate owner, String host) {
        long organization = insert(owner, "INSERT INTO organization(name,host) VALUES ('Course',?) RETURNING id", host);
        var project = OrganizationProject.create(owner, organization);
        long connection = insert(owner, """
                INSERT INTO connection(workspace_id,server_id,kind,credentials_associated_data,state,config,origin,server_url)
                VALUES (?,?,'GITHUB',gen_random_uuid()::text,'ACTIVE','{"mode":"GITHUB_PAT"}','https://github.com','https://github.com')
                RETURNING id
                """, project.workspace(), project.server());
        long item = insert(owner, """
                INSERT INTO item(workspace_id,kind,server_id,source_tool,native_id)
                VALUES (?,'github.repository',?,'GITHUB','123') RETURNING id
                """, project.workspace(), project.server());
        owner.update("""
                INSERT INTO item_connection(workspace_id,connection_id,item_id,source_tool,server_id)
                VALUES (?,?,?,'GITHUB',?)
                """, project.workspace(), connection, item, project.server());
        long user = insert(
                owner,
                "INSERT INTO provider_user(server_id,provider_user_key) VALUES (?,'321') RETURNING id",
                project.server());
        long actor = insert(
                owner,
                "INSERT INTO git.actor(repository_id,server_id,name,email) VALUES (?,?,'Sam','sam@example.test') RETURNING id",
                project.repository(),
                project.server());
        long commit = insert(owner, """
                INSERT INTO git.commit(repository_id,sha,message,authored_at,committed_at,additions,deletions,changed_files)
                VALUES (?,repeat('a',40),'Work',now(),now(),0,0,0) RETURNING id
                """, project.repository());
        owner.update(
                "INSERT INTO git.commit_actor(repository_id,commit_id,actor_id,role,ordinal) VALUES (?,?,?,'AUTHOR',0)",
                project.repository(),
                commit,
                actor);
        owner.update(
                "INSERT INTO git.actor_account(actor_id,server_id,user_id,source,since) VALUES (?,?,?,'HOST',now())",
                actor,
                project.server(),
                user);
        owner.update(
                "INSERT INTO git.account_question(repository_id,commit_id,actor_id,state,attempts) VALUES (?,?,?,'RESOLVED',0)",
                project.repository(),
                commit,
                actor);
        return new Copy(
                organization, project.workspace(), connection, project.server(), project.repository(), actor, user);
    }

    private static long insert(JdbcTemplate jdbc, String sql, Object... args) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, args));
    }
}
