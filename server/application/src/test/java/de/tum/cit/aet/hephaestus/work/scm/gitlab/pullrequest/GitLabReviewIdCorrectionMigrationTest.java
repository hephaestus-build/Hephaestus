package de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestDiffBase;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabMergeRequestProcessor.SyncUserData;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.user.GitLabUserService;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Objects;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

@Tag("database")
class GitLabReviewIdCorrectionMigrationTest {
    private static final long APPROVAL_ID = (777L << 32) + 4242;

    @Test
    void shouldInstallTheWholeChangelogOnAnEmptyDatabase() throws Exception {
        var fixture = PostgreSQLTestContainer.createDatabase("gitlab_review_id_fresh_install");
        try (var connection = DriverManager.getConnection(fixture.jdbcUrl(), fixture.username(), fixture.password());
                var sql = connection.createStatement()) {
            var database =
                    DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection));
            try (var liquibase = new Liquibase("db/master.xml", new ClassLoaderResourceAccessor(), database)) {
                liquibase.update(new Contexts("prod"), new LabelExpression());
                assertThat(number(sql, """
                    SELECT count(*) FROM databasechangelog WHERE filename LIKE '%-e5278e-item4-6209.xml'
                    """)).isEqualTo(1L);
                assertThat(number(sql, """
                    SELECT count(*) FROM pg_trigger WHERE tgname='require_gitlab_review_author'
                    """)).isEqualTo(1L);
            }
        }
    }

    @Test
    void shouldCorrectOnlyErasedGitLabReviewsAndFenceTheirRetainedCopies() throws Exception {
        var administrator = PostgreSQLTestContainer.createDatabase("gitlab_review_id_correction");
        PostgreSQLTestContainer.applyDatabaseRoles("gitlab_review_id_correction");
        try (var connection = DriverManager.getConnection(
                        administrator.jdbcUrl(), administrator.username(), administrator.password());
                var sql = connection.createStatement()) {
            sql.execute("REVOKE TEMPORARY ON DATABASE gitlab_review_id_correction FROM hephaestus_owner");
        }
        var fixture = PostgreSQLTestContainer.asOwner(administrator);
        var files = new PathMatchingResourcePatternResolver()
                .getResources("classpath*:db/changelog/next/*-e5278e-item4-6209.xml");
        assertThat(files).hasSize(1);
        var changelog = "db/changelog/next/" + Objects.requireNonNull(files[0].getFilename());
        try (var connection = DriverManager.getConnection(fixture.jdbcUrl(), fixture.username(), fixture.password());
                var sql = connection.createStatement()) {
            assertThat(number(sql, "SELECT has_database_privilege(current_database(), 'TEMP')::int"))
                    .isZero();
            seed(sql);
            var database =
                    DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection));
            try (var liquibase = new Liquibase(changelog, new ClassLoaderResourceAccessor(), database)) {
                liquibase.update(new Contexts("prod"), new LabelExpression());
                connection.setAutoCommit(true);

                assertThat(number(sql, "SELECT native_id FROM pull_request_review WHERE id=101"))
                        .isEqualTo(-101L);
                assertThat(number(sql, "SELECT native_id FROM pull_request_review WHERE id=102"))
                        .isEqualTo(-102L);
                assertThat(number(sql, "SELECT native_id FROM pull_request_review WHERE id=103"))
                        .isEqualTo(-103L);
                // GitLab's resolved Ghost User is an attributed reviewer. GitHub allows a missing author.
                assertThat(number(sql, "SELECT native_id FROM pull_request_review WHERE id=104"))
                        .isEqualTo(61L);
                assertThat(number(sql, "SELECT native_id FROM pull_request_review WHERE id=105"))
                        .isEqualTo(62L);
                assertThat(number(sql, "SELECT native_id FROM pull_request_review WHERE id=106"))
                        .isEqualTo(63L);
                checkCopies(sql);
                assertNoSyncChange(sql);
                assertThatThrownBy(() -> sql.executeUpdate("""
                    INSERT INTO pull_request_review VALUES (200, 1, 200, NULL, 'COMMENTED', false)
                    """))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("requires a resolved author");
                assertThatThrownBy(
                                () -> sql.executeUpdate("UPDATE pull_request_review SET author_id=NULL WHERE id=104"))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("requires a resolved author");
                assertThat(sql.executeUpdate(
                                "UPDATE pull_request_review SET author_id=NULL,native_id=-id WHERE id=104"))
                        .isEqualTo(1);
            }
        }
    }

    private static void assertNoSyncChange(Statement sql) throws SQLException {
        var gitLab = new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.example.test");
        gitLab.setId(1L);
        var pull = new PullRequest();
        pull.setId(10L);
        pull.setNativeId(777L);
        pull.setProviderId(Objects.requireNonNull(gitLab.getId()));
        var erased = new PullRequestReview();
        erased.setId(101L);
        erased.setProviderId(Objects.requireNonNull(gitLab.getId()));
        erased.setPullRequest(pull);
        try (var row = sql.executeQuery("SELECT native_id,state,is_dismissed FROM pull_request_review WHERE id=101")) {
            assertThat(row.next()).isTrue();
            erased.setNativeId(row.getLong("native_id"));
            erased.setState(PullRequestReview.State.valueOf(row.getString("state")));
            erased.setDismissed(row.getBoolean("is_dismissed"));
        }
        pull.addReview(erased);
        var reviews = mock(PullRequestReviewRepository.class);
        var users = mock(GitLabUserService.class);
        var events = mock(ApplicationEventPublisher.class);
        var suppression = mock(PersonProcessingSuppression.class);
        when(suppression.isSuppressed(1L, "4242", null)).thenReturn(true);
        var sync = new GitLabMergeRequestReadiness(
                mock(PullRequestRepository.class),
                reviews,
                users,
                events,
                mock(PullRequestDiffBase.class),
                suppression);
        var context = ProcessingContext.forSync(1L, pull.getProviderId(), IdentityProviderType.GITLAB);
        var approver = new SyncUserData("gid://gitlab/User/4242", "erased", null, null, null, null, false);

        sync.reconcileApprovals(List.of(approver), pull, 1L, context, null);
        sync.reconcileApprovals(List.of(), pull, 1L, context, null);

        assertThat(pull.getReviews()).containsExactly(erased);
        assertThat(erased.getState()).isEqualTo(PullRequestReview.State.APPROVED);
        assertThat(erased.isDismissed()).isFalse();
        verifyNoInteractions(reviews, users, events);
    }

    private static void checkCopies(Statement sql) throws SQLException {
        assertThat(number(sql, "SELECT count(*) FROM review_attempt_input")).isEqualTo(1L);
        assertThat(number(sql, "SELECT count(*) FROM person_evidence_copy WHERE state='ERASED'"))
                .isEqualTo(1L);
        assertThat(number(sql, "SELECT count(*) FROM review_job WHERE capture->>'inputsErased'='true'"))
                .isEqualTo(1L);
        assertThat(number(sql, "SELECT count(*) FROM review_composition_basis WHERE payload->'files'='{}'"))
                .isEqualTo(1L);
        assertThat(number(sql, "SELECT count(*) FROM review_item WHERE staged_payload#>'{evidence,files}'='{}'"))
                .isEqualTo(1L);
        assertThat(number(sql, "SELECT count(*) FROM review_item WHERE staged_payload->'candidate' IS NOT NULL"))
                .isEqualTo(1L);
    }

    private static long number(Statement sql, String query) throws SQLException {
        try (var row = sql.executeQuery(query)) {
            assertThat(row.next()).isTrue();
            return row.getLong(1);
        }
    }

    private static void seed(Statement sql) throws SQLException {
        sql.execute("""
            CREATE TABLE identity_provider (id bigint PRIMARY KEY, type text);
            CREATE TABLE "user" (id bigint PRIMARY KEY, login text);
            CREATE TABLE pull_request_review (id bigint PRIMARY KEY, provider_id bigint, native_id bigint,
                author_id bigint REFERENCES "user" (id), state text, is_dismissed boolean,
                UNIQUE (provider_id, native_id));
            CREATE TABLE issue (id bigint PRIMARY KEY, provider_id bigint);
            CREATE TABLE item (id bigint PRIMARY KEY, workspace_id bigint, parent_id bigint, kind text, source_id bigint);
            CREATE TABLE review (id uuid PRIMARY KEY, workspace_id bigint, item_id bigint);
            CREATE TABLE review_job (id uuid PRIMARY KEY, workspace_id bigint, review_id uuid,
                status text, admission_digest text, capture jsonb);
            CREATE TABLE review_attempt_input (job_id uuid, workspace_id bigint, attempt int,
                run_id uuid, path text, content bytea);
            CREATE TABLE review_composition_basis (job_id uuid, workspace_id bigint, admission_attempt int,
                copy_id uuid, payload jsonb);
            CREATE TABLE person_evidence_copy (id uuid, job_id uuid, workspace_id bigint, state text, payload jsonb);
            CREATE TABLE review_item (job_id uuid, workspace_id bigint, staged_attempt int, review_id uuid,
                practice_id bigint, item_id bigint, staged_payload jsonb);
            INSERT INTO identity_provider VALUES (1, 'GITLAB'), (2, 'GITHUB');
            INSERT INTO "user" VALUES (8, 'ghost'), (9, 'live-reviewer');
            INSERT INTO pull_request_review VALUES (101, 1, %d, NULL, 'APPROVED', false),
                (102, 1, 51, NULL, 'COMMENTED', false), (103, 1, 52, NULL, 'CHANGES_REQUESTED', false),
                (104, 1, 61, 8, 'COMMENTED', false), (105, 1, 62, 9, 'APPROVED', false),
                (106, 2, 63, NULL, 'APPROVED', false);
            INSERT INTO issue VALUES (10, 1), (20, 2);
            INSERT INTO item VALUES (10, 1, NULL, 'scm.pull_request', 10), (20, 1, NULL, 'scm.pull_request', 20);
            INSERT INTO review VALUES ('00000000-0000-0000-0000-000000000001', 1, 10),
                ('00000000-0000-0000-0000-000000000002', 1, 20);
            INSERT INTO review_job SELECT id, workspace_id, id, 'RUNNING', NULL, NULL FROM review;
            INSERT INTO person_evidence_copy SELECT id, id, 1, 'READY', '{"attempt":0}' FROM review;
            INSERT INTO review_attempt_input SELECT id, 1, 0, id, 'context/review_threads.json',
                convert_to('{"reviewDecisions":[{"nativeId":%d}]}','UTF8') FROM review;
            INSERT INTO review_composition_basis SELECT id, 1, 0, id,
                jsonb_build_object('files',jsonb_build_object('context/review_threads.json',
                    encode(convert_to('{"reviewDecisions":[{"nativeId":%d}]}','UTF8'),'base64')))
                FROM review WHERE item_id=10;
            INSERT INTO review_item SELECT id, 1, 0, id, 7, item_id,
                jsonb_build_object('candidate','{}'::jsonb,'evidence',jsonb_build_object('copyId',id,'files',
                    jsonb_build_object('context/staged/source.txt',encode(convert_to(
                        '{"reviewDecisions":[{"nativeId":%d,"authorId":4242}]}','UTF8'),'base64')),
                    'citableTexts', jsonb_build_array(jsonb_build_object('source','scm.review-threads',
                        'path','context/review_threads.json','stagedPath','context/staged/source.txt'))))
                FROM review WHERE item_id=10;
            """.formatted(APPROVAL_ID, APPROVAL_ID, APPROVAL_ID, APPROVAL_ID));
    }
}
