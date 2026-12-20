package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.util.Objects;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

@Tag("database")
class ReviewThreadRootCommentMigrationTest {

    @Test
    void shouldAllowRootDeletionOnAPopulatedUpgradeAndRestoreTheRestrictionOnRollback() throws Exception {
        var fixture = PostgreSQLTestContainer.createDatabase("review_thread_root_comment");
        var files = new PathMatchingResourcePatternResolver()
                .getResources("classpath*:db/changelog/next/*-fix-review-thread-root-comment-delete.xml");
        assertThat(files).hasSize(1);
        String changelog = "db/changelog/next/" + Objects.requireNonNull(files[0].getFilename());
        try (var connection = DriverManager.getConnection(fixture.jdbcUrl(), fixture.username(), fixture.password());
                var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("""
                CREATE TABLE pull_request_review_thread (
                    id bigint PRIMARY KEY,
                    root_comment_id bigint UNIQUE
                );
                CREATE TABLE pull_request_review_comment (
                    id bigint PRIMARY KEY,
                    thread_id bigint NOT NULL REFERENCES pull_request_review_thread (id) ON DELETE CASCADE,
                    in_reply_to_id bigint REFERENCES pull_request_review_comment (id) ON DELETE SET NULL
                );
                ALTER TABLE pull_request_review_thread
                    ADD CONSTRAINT fk_pr_review_thread_root_comment FOREIGN KEY (root_comment_id)
                        REFERENCES pull_request_review_comment (id);
                INSERT INTO pull_request_review_thread (id) VALUES (1), (2);
                INSERT INTO pull_request_review_comment (id, thread_id, in_reply_to_id)
                    VALUES (10, 1, NULL), (11, 1, 10), (20, 2, NULL);
                UPDATE pull_request_review_thread SET root_comment_id = 10 WHERE id = 1;
                UPDATE pull_request_review_thread SET root_comment_id = 20 WHERE id = 2;
                """);
            connection.commit();
            assertThatThrownBy(() -> statement.executeUpdate("DELETE FROM pull_request_review_comment WHERE id = 10"))
                    .hasMessageContaining("fk_pr_review_thread_root_comment");
            connection.rollback();

            var database =
                    DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection));
            try (var liquibase = new Liquibase(changelog, new ClassLoaderResourceAccessor(), database)) {
                var contexts = new Contexts("prod");
                var labels = new LabelExpression();
                liquibase.update(contexts, labels);

                try (var constraint = statement.executeQuery("""
                    SELECT convalidated FROM pg_constraint
                    WHERE conrelid = 'public.pull_request_review_thread'::regclass
                      AND conname = 'fk_pr_review_thread_root_comment'
                    """)) {
                    assertThat(constraint.next()).isTrue();
                    assertThat(constraint.getBoolean("convalidated")).isTrue();
                }
                assertThat(statement.executeUpdate("DELETE FROM pull_request_review_comment WHERE id = 10"))
                        .isEqualTo(1);
                try (var reply = statement.executeQuery("""
                    SELECT t.root_comment_id, c.in_reply_to_id
                    FROM pull_request_review_comment c JOIN pull_request_review_thread t ON t.id = c.thread_id
                    WHERE c.id = 11 AND t.id = 1
                    """)) {
                    assertThat(reply.next()).isTrue();
                    assertThat(reply.getObject("root_comment_id")).isNull();
                    assertThat(reply.getObject("in_reply_to_id")).isNull();
                }
                connection.commit();

                liquibase.rollback(2, contexts, labels);

                assertThatThrownBy(
                                () -> statement.executeUpdate("DELETE FROM pull_request_review_comment WHERE id = 20"))
                        .hasMessageContaining("fk_pr_review_thread_root_comment");
                connection.rollback();
            }
        }
    }
}
