package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.execute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackQueryRepository;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.List;
import java.util.Objects;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.LiquibaseException;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@Tag("database")
class CommentPlacementMigrationTest {
    private static final String PREVIOUS = """
        SELECT c.external_ref AS externalRef,c.external_url AS url
        FROM feedback_copy c JOIN feedback f ON f.id=c.feedback_id AND f.workspace_id=c.workspace_id
        WHERE c.state IN (:states) AND c.external_ref IS NOT NULL
        """;
    private static final String CHANGE = "-feat-comment-placements.xml";
    private static final String COPY = "00000000-0000-0000-0000-000000992171";

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldCarryEachCommentOnceAndKeepItsReceipt(String context) throws Exception {
        var database = PracticeMigrationFixture.historyBefore(context, CHANGE);
        var administrator = PostgreSQLTestContainer.administrator();
        execute(new TestDatabase(database.jdbcUrl(), administrator.username(), administrator.password()), seed("seed"));
        execute(database, "UPDATE feedback_copy SET removal_asked_at=now() WHERE id='" + COPY + "'");
        var before = column(database, "SELECT id::text FROM feedback_copy WHERE kind <> 'CHAT_TURN' ORDER BY id");
        try (var liquibase = open(database)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, context, CHANGE);
            execute(database, seed("expect"));
            assertThat(column(database, """
                    SELECT column_name FROM information_schema.columns WHERE table_schema='public'
                      AND table_name='feedback_copy'
                      AND column_name IN ('state','readback','last_error','write_started_at','write_sent_at',
                        'write_key','write_marker','external_ref','external_url','thread_ref','posted_at',
                        'edited_ref','edited_url')
                    """)).isEmpty();
            assertThatThrownBy(() -> execute(database, """
                    INSERT INTO comment_placement(copy_id,workspace_id,owner_id,wanted,seen,state,posted_at,external_ref)
                    VALUES(gen_random_uuid(),984100,'00000000-0000-0000-0000-000000984101','PRESENT','PRESENT',
                           'POSTED',now(),'provider:1')
                    """))
                    .isInstanceOf(DataAccessException.class)
                    .hasStackTraceContaining("uk_comment_placement_external");
            assertThat(column(database, "SELECT count(*) FROM feedback_copy WHERE workspace_id=984100"))
                    .containsExactly("6");
            assertThat(column(database, "SELECT copy_id::text FROM comment_placement ORDER BY copy_id"))
                    .containsExactlyElementsOf(before);
            assertThat(column(
                            database,
                            "SELECT wanted||'|'||seen||'|'||external_ref FROM comment_placement WHERE copy_id='" + COPY
                                    + "'"))
                    .containsExactly("GONE|PRESENT|provider:123");
            assertThat(column(
                            database,
                            "SELECT count(*) FROM agent_action WHERE workspace_id=984100 AND state='ADMITTED'"))
                    .containsExactly("1");
            assertThatThrownBy(() -> execute(
                            database, "UPDATE comment_placement SET wanted='ADMITTED' WHERE copy_id='" + COPY + "'"))
                    .isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> execute(
                            database,
                            "UPDATE comment_placement SET external_ref='another' WHERE copy_id='" + COPY + "'"))
                    .isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, context, CHANGE))
                    .isInstanceOf(LiquibaseException.class)
                    .hasStackTraceContaining("verified pre-upgrade database backup");
        }
    }

    @Test
    void shouldRecognizeOnlySummaryReceiptsOnAnIssueBeforeAndAfterTheUpgrade() throws Exception {
        var database = PracticeMigrationFixture.historyBefore("prod", CHANGE);
        execute(database, """
            INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,delivered_at)
            VALUES ('00000000-0000-0000-0000-000000984151',992101,'00000000-0000-0000-0000-000000992111',
                    3,'scm.issue',992106,'ON_WORK','DELIVERED',now());
            INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,path,state,posted_at,external_ref,external_url)
            SELECT gen_random_uuid(),992101,'00000000-0000-0000-0000-000000984151',kind,n,path,state,now(),ref,url
              FROM (VALUES (0,'SUMMARY',NULL,'RETRACTED','issue-1','https://example.test/1'),
                           (1,'SUMMARY',NULL,'POSTED','issue-2',NULL),
                           (2,'FILE_NOTE','src/a','POSTED','file',NULL)) AS data(n,kind,path,state,ref,url);
            """);
        var query = client(database)
                .sql(FeedbackQueryRepository.ISSUE_RECEIPTS.replace(FeedbackQueryRepository.RECEIPTS, PREVIOUS))
                .param("itemIds", new Long[] {3L})
                .param("summaryKind", "SUMMARY")
                .param("states", List.of("POSTED", "RETRACTED"));
        var before = query.query((row, index) -> row.getString("externalRef") + "|" + row.getString("url"))
                .list();
        assertThat(before).containsExactlyInAnyOrder("issue-1|https://example.test/1", "issue-2|null");
        try (var liquibase = open(database)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGE);
        }
        assertThat(client(database)
                        .sql(FeedbackQueryRepository.ISSUE_RECEIPTS)
                        .param("itemIds", new Long[] {3L})
                        .param("summaryKind", "SUMMARY")
                        .param("states", List.of("POSTED", "RETRACTED"))
                        .query((row, index) -> row.getString("externalRef") + "|" + row.getString("url"))
                        .list())
                .containsExactlyInAnyOrderElementsOf(before);
    }

    @Test
    void shouldRecognizeReceiptsOfEveryFormOnAPullRequestBeforeAndAfterTheUpgrade() throws Exception {
        var database = PracticeMigrationFixture.historyBefore("prod", CHANGE);
        execute(database, """
            INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,path,start_line,end_line,state,
                                      posted_at,external_ref,external_url)
            SELECT gen_random_uuid(),992101,'00000000-0000-0000-0000-000000992161',kind,n,path,line,line,state,
                   CASE WHEN state<>'PLANNED' THEN now() END,'pr-'||n,'https://example.test/#'||anchor||n
              FROM (VALUES (984151,'FILE_NOTE','src/a',NULL,'POSTED','issuecomment-'),
                           (984152,'LINE_NOTE','src/b',1,'RETRACTED','discussion_r'),
                           (984153,'FILE_NOTE','src/c',NULL,'PLANNED','issuecomment-'),
                           (984154,'SUMMARY',NULL,NULL,'POSTED','pullrequestreview-')) AS data(n,kind,path,line,state,anchor);
            """);
        var query = client(database)
                .sql(FeedbackQueryRepository.PULL_REQUEST_RECEIPTS.replace(FeedbackQueryRepository.RECEIPTS, PREVIOUS))
                .param("workspaceId", 992101L)
                .param("itemId", 4L)
                .param("states", List.of("POSTED", "RETRACTED"));
        var before = query.query((row, index) -> row.getString("externalRef") + "|" + row.getString("url"))
                .list();
        assertThat(before)
                .contains(
                        "pr-984151|https://example.test/#issuecomment-984151",
                        "pr-984152|https://example.test/#discussion_r984152",
                        "pr-984154|https://example.test/#pullrequestreview-984154")
                .doesNotContain("pr-984153|https://example.test/#issuecomment-984153");
        try (var liquibase = open(database)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGE);
        }
        assertThat(client(database)
                        .sql(FeedbackQueryRepository.PULL_REQUEST_RECEIPTS)
                        .param("workspaceId", 992101L)
                        .param("itemId", 4L)
                        .param("states", List.of("POSTED", "RETRACTED"))
                        .query((row, index) -> row.getString("externalRef") + "|" + row.getString("url"))
                        .list())
                .containsExactlyInAnyOrderElementsOf(before);
    }

    private static JdbcClient client(TestDatabase database) {
        return JdbcClient.create(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
    }

    @Test
    void shouldKeepAnObservedCommentAndSkipCopiesAlreadyErased() throws Exception {
        var database = PracticeMigrationFixture.historyBefore("prod", CHANGE);
        var administrator = PostgreSQLTestContainer.administrator();
        execute(new TestDatabase(database.jdbcUrl(), administrator.username(), administrator.password()), seed("seed"));
        execute(database, """
            INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,state)
            VALUES ('00000000-0000-0000-0000-000000984117',984100,'00000000-0000-0000-0000-000000984101','SUMMARY',1,'PLANNED');
            UPDATE feedback SET composition=jsonb_set(composition,'{restoreProvisional}',
              '{"00000000-0000-0000-0000-000000984117":{"nativeRef":"provider:7","key":"key7","marker":"marker7"}}')
             WHERE id='00000000-0000-0000-0000-000000984101';
            UPDATE feedback SET composition=jsonb_set(composition,'{restoreProvisional}',
              '{"00000000-0000-0000-0000-000000984116":{"nativeRef":"provider:6","key":"key6","marker":"marker6"}}')
             WHERE id='00000000-0000-0000-0000-000000984106';
            DELETE FROM feedback_copy WHERE id='00000000-0000-0000-0000-000000984116';
            """);
        try (var liquibase = open(database)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGE);
        }
        assertThat(column(database, """
            SELECT observed_key||'|'||observed_marker||'|'||edited_ref||'|'||(composition->>'adopted')
             FROM comment_placement p JOIN feedback f ON f.workspace_id=p.workspace_id AND f.id=p.owner_id
             WHERE p.workspace_id=984100 AND observed_key IS NOT NULL
            """)).containsExactly("key7|marker7|provider:7|true");
        assertThat(
                        column(
                                database,
                                "SELECT count(*) FROM feedback WHERE workspace_id=984100 AND jsonb_exists(composition,'restoreProvisional')"))
                .containsExactly("0");
        assertThat(
                        column(
                                database,
                                "SELECT count(*) FROM comment_placement WHERE workspace_id=984100 AND owner_id='00000000-0000-0000-0000-000000984106'"))
                .containsExactly("0");
        assertThat(column(database, """
            SELECT c.stop_reason FROM feedback_copy c JOIN comment_placement p ON p.workspace_id=c.workspace_id AND p.copy_id=c.id
             WHERE c.workspace_id=984100 AND p.external_ref='provider:5' AND p.stop_reason IS NULL
            """)).containsExactly("ITEM_NOT_VISIBLE");
    }

    @Test
    void shouldStopIfAnInsertLosesAComment() throws Exception {
        var database = PracticeMigrationFixture.historyBefore("prod", CHANGE);
        var administrator = PostgreSQLTestContainer.administrator();
        execute(new TestDatabase(database.jdbcUrl(), administrator.username(), administrator.password()), """
           SET session_replication_role=replica;
           UPDATE feedback_copy SET feedback_id=gen_random_uuid() WHERE id='00000000-0000-0000-0000-000000992171';
           RESET session_replication_role;
           """);
        refuses(database, "comment migration lost a comment or its receipt");
    }

    @Test
    void shouldStopIfAnObservationNamesAnotherReviewsComment() throws Exception {
        var database = PracticeMigrationFixture.historyBefore("prod", CHANGE);
        execute(database, """
                UPDATE feedback SET composition=jsonb_set(composition,'{restoreProvisional}',
                  '{"00000000-0000-0000-0000-000000992171":{"nativeRef":"provider:123","key":"key","marker":"marker"}}')
                 WHERE id='00000000-0000-0000-0000-000000992231'
                """);
        refuses(database, "a provider observation has no unique comment");
    }

    private static void refuses(TestDatabase database, String message) throws Exception {
        try (var liquibase = open(database)) {
            assertThatThrownBy(() -> PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGE))
                    .isInstanceOf(LiquibaseException.class)
                    .hasStackTraceContaining(message);
        }
        assertThat(column(database, "SELECT external_ref FROM feedback_copy WHERE id='" + COPY + "'"))
                .containsExactly("provider:123");
        assertThat(column(database, "SELECT to_regclass('comment_placement') IS NULL"))
                .containsExactly("t");
    }

    private static Liquibase open(TestDatabase database) throws Exception {
        var connection = DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
    }

    private static String seed(String step) throws Exception {
        try (var input = Objects.requireNonNull(CommentPlacementMigrationTest.class.getResourceAsStream(
                "/db/cutover-seeds/comment-placements." + step + ".sql"))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
