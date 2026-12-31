package de.tum.cit.aet.hephaestus.work.evidence.pin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.StoppedConnections;
import de.tum.cit.aet.hephaestus.platform.persistence.MaintenanceBarrier;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.adapter.StoppedReviewEvidence;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.evidence.LegacyReviewEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.json.JsonMapper;

@Tag("database")
class StoppedEvidenceImportTest {
    /** The import runs after the schema update. The other tests build their tables, so only this one finds a renamed column. */
    @Test
    void shouldReadTheOldRowsUnderTheNamesOfTheMigratedSchema() throws SQLException {
        var db = PostgreSQLTestContainer.createMigratedDatabase("hephaestus_evidence_schema");
        try (var connection = DriverManager.getConnection(db.jdbcUrl(), db.username(), db.password())) {
            long workspace = 987_654;
            var reviews = new StoppedReviewEvidence(connection, Duration.ofDays(3));
            var copy = new LegacyReviewEvidence.Copy(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    Instant.now(),
                    "READY",
                    42,
                    "sha",
                    11,
                    false,
                    JsonMapper.builder().build().readTree("{\"copiedJobs\":[]}"));

            assertThat(reviews.copies(workspace)).isEmpty();
            assertThat(reviews.owners(workspace, copy).accounts()).isEmpty();
            assertThat(reviews.files(workspace, copy, 1)).isEmpty();
            assertThat(reviews.orphans(workspace)).isEqualTo(new LegacyReviewEvidence.Orphans(0, 0, 0));
            assertThat(new StoppedConnections(connection).sources(workspace)).isEmpty();
            assertThatThrownBy(() -> reviews.trace(workspace, copy, 1))
                    .isInstanceOf(EmptyResultDataAccessException.class);
        }
    }

    @Test
    void shouldRequireTheBarrierAndRecoverTheExactVersionAfterALostReply() throws SQLException {
        var db = PostgreSQLTestContainer.createDatabase("hephaestus_evidence_transfer");
        try (var connection = DriverManager.getConnection(db.jdbcUrl(), db.username(), db.password())) {
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            var objects = mock(EvidenceObjects.class);
            var importer = new StoppedEvidenceImport(
                    connection,
                    objects,
                    new StoppedReviewEvidence(connection, Duration.ofDays(3)),
                    new StoppedConnections(connection));
            assertThatThrownBy(() -> importer.inspect(7)).isInstanceOf(IllegalStateException.class);
            jdbc.execute("SELECT pg_advisory_lock(" + MaintenanceBarrier.MIGRATION_LOCK + ")");
            seed(jdbc);
            var copy = new UUID(0, 1);
            // The previous server could keep a saved case for longer than this store keeps any copy.
            jdbc.update(
                    "UPDATE person_evidence_copy SET payload=jsonb_set(payload,'{copy,expiresAt}',to_jsonb(?::text)) WHERE workspace_id=7 AND id=?",
                    Instant.now().plus(Duration.ofDays(365)).toString(),
                    copy);
            var report = importer.inspect(7);
            assertThat(report.copies()).isEqualTo(5);
            assertThat(report.ready()).isEqualTo(1);
            assertThat(report.expired()).isEqualTo(1);
            assertThat(report.erased()).isEqualTo(1);
            assertThat(report.missingBytes()).isEqualTo(1);
            assertThat(report.unresolved()).isEqualTo(1);
            assertThat(report.orphanResults()).isEqualTo(1);
            assertThat(report.orphanSteps()).isEqualTo(1);
            assertThat(report.orphanFiles()).isEqualTo(1);
            assertThat(report.backupOnly()).isEqualTo(5);
            verifyNoInteractions(objects);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM artifact", Long.class))
                    .isZero();

            var uploaded = new AtomicReference<byte[]>();
            when(objects.put(anyLong(), any(), any())).thenAnswer(call -> {
                assertThat(jdbc.queryForObject(
                                "SELECT state FROM artifact WHERE workspace_id=7 AND id=?", String.class, copy))
                        .isEqualTo("pending");
                assertThat(jdbc.queryForList(
                                "SELECT account_id FROM artifact_dependency WHERE workspace_id=7 AND artifact_id=? AND account_id IS NOT NULL",
                                Long.class,
                                copy))
                        .containsExactlyInAnyOrder(11L, 12L, 13L, 14L);
                uploaded.set(call.getArgument(2));
                throw new IllegalStateException("reply lost");
            });
            assertThatThrownBy(() -> importer.transfer(7, report)).hasMessage("reply lost");
            when(objects.recover(7, copy)).thenReturn(Optional.of("stored"));
            when(objects.get(anyLong(), any(), anyString(), anyInt()))
                    .thenReturn(new byte[] {1})
                    .thenAnswer(_ -> uploaded.get());
            assertThatThrownBy(() -> importer.transfer(7, report)).isInstanceOf(IllegalStateException.class);
            assertThat(jdbc.queryForObject(
                            "SELECT state FROM artifact WHERE workspace_id=7 AND id=?", String.class, copy))
                    .isEqualTo("pending");
            assertThat(importer.transfer(7, report)).isEqualTo(report);
            assertThat(importer.transfer(7, report)).isEqualTo(report);
            verify(objects, times(1)).put(anyLong(), any(), any());
            assertThat(jdbc.queryForObject(
                            "SELECT object_version FROM artifact WHERE workspace_id=7 AND id=?", String.class, copy))
                    .isEqualTo("stored");
            assertThat(jdbc.queryForObject(
                            "SELECT expires_at-created_at=interval '720 hours' FROM artifact WHERE workspace_id=7 AND id=?",
                            Boolean.class,
                            copy))
                    .isTrue();
            assertThat(jdbc.queryForList(
                            "SELECT source_key FROM artifact_dependency WHERE workspace_id=7 AND artifact_id=? AND source_key IS NOT NULL",
                            String.class,
                            copy))
                    .containsExactlyInAnyOrder(
                            SourceDependencies.item(7, 42), SourceDependencies.connection(7, 18, "GITHUB"));
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM artifact WHERE state='expired' AND metadata IS NULL AND review_id IS NOT NULL",
                            Long.class))
                    .isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM artifact WHERE workspace_id=8", Long.class))
                    .isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM person_evidence_copy", Long.class))
                    .isEqualTo(6);
            jdbc.update("UPDATE review_attempt_input SET content='tampered' WHERE workspace_id=7 AND copy_id=?", copy);
            assertThatThrownBy(() -> importer.transfer(7, report)).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void shouldBindCalibrationFilesAndSubmittedBoardsToTheExactAccountAndOrigin() throws SQLException {
        var db = PostgreSQLTestContainer.createDatabase("hephaestus_evidence_owners");
        try (var connection = DriverManager.getConnection(db.jdbcUrl(), db.username(), db.password())) {
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            var objects = mock(EvidenceObjects.class);
            var importer = new StoppedEvidenceImport(
                    connection,
                    objects,
                    new StoppedReviewEvidence(connection, Duration.ofDays(3)),
                    new StoppedConnections(connection));
            jdbc.execute("SELECT pg_advisory_lock(" + MaintenanceBarrier.MIGRATION_LOCK + ")");
            seed(jdbc);
            jdbc.execute("""
                CREATE TEMP TABLE captured_version(workspace_id bigint,id uuid,work_id bigint,account_id bigint);
                INSERT INTO item VALUES(9,43,123,NULL,NULL,'captured.board'),(9,42,99,'GITHUB',NULL,'scm.issue');
                INSERT INTO item_connection VALUES(9,42,19,'GITHUB',NULL);
                INSERT INTO connection VALUES(9,19,'GITHUB');
                """);
            UUID board = UUID.randomUUID();
            UUID job = UUID.randomUUID();
            UUID review = UUID.randomUUID();
            UUID copy = UUID.randomUUID();
            UUID calibration = UUID.randomUUID();
            jdbc.update("INSERT INTO review VALUES(9,?,43,?,22,'BOARD')", review, board.toString());
            jdbc.update("INSERT INTO review_job VALUES(9,?,?)", job, review);
            jdbc.update("INSERT INTO captured_version VALUES(9,?,123,22)", board);
            jdbc.update(
                    "INSERT INTO person_evidence_copy SELECT 9,?,?,created_at,state,payload FROM person_evidence_copy WHERE workspace_id=7 AND id=?",
                    copy,
                    job,
                    new UUID(0, 1));
            jdbc.update(
                    "INSERT INTO review_attempt_input SELECT 9,?,?,path,sha256,permissions,content FROM review_attempt_input WHERE workspace_id=7 AND copy_id=?",
                    job,
                    copy,
                    new UUID(0, 1));
            jdbc.update("""
              INSERT INTO calibration_capture
              SELECT 9,?,23,42,'doc',payload->'copy'->>'digest',created_at,now()+interval '1 hour',
                '{"identities":[],"writers":[],"roles":[],"repositories":[],"sourceRepositories":[],"connection":19}'::jsonb
              FROM person_evidence_copy WHERE workspace_id=7 AND id=?
              """, calibration, new UUID(0, 1));
            jdbc.update(
                    "INSERT INTO calibration_file SELECT 9,?,23,path,sha256,permissions,content FROM review_attempt_input WHERE workspace_id=9",
                    calibration);
            UUID boardCase = UUID.randomUUID();
            jdbc.update("""
                INSERT INTO calibration_capture
                SELECT 9,?,23,43,?,digest,captured_at,expires_at,dependencies-'connection'
                FROM calibration_capture WHERE workspace_id=9 AND id=?
                """, boardCase, board.toString(), calibration);
            jdbc.update(
                    "INSERT INTO calibration_file SELECT 9,?,23,path,sha256,permissions,content FROM calibration_file WHERE workspace_id=9 AND capture_id=?",
                    boardCase,
                    calibration);
            var report = importer.inspect(9);
            assertThat(report.ready()).isEqualTo(3);
            var bytes = new HashMap<UUID, byte[]>();
            when(objects.put(anyLong(), any(), any())).thenAnswer(call -> {
                bytes.put(call.getArgument(1), call.getArgument(2));
                return "fixed";
            });
            when(objects.get(anyLong(), any(), anyString(), anyInt()))
                    .thenAnswer(call -> bytes.get(call.getArgument(1, UUID.class)));
            importer.transfer(9, report);
            assertThat(jdbc.queryForList(
                            "SELECT account_id FROM artifact_dependency WHERE workspace_id=9 AND artifact_id=? AND account_id IS NOT NULL",
                            Long.class,
                            boardCase))
                    .containsExactlyInAnyOrder(22L, 23L);
            assertThat(jdbc.queryForList(
                            "SELECT account_id FROM artifact_dependency WHERE workspace_id=9 AND artifact_id=? AND account_id IS NOT NULL",
                            Long.class,
                            calibration))
                    .containsExactly(23L);
            assertThat(jdbc.queryForList(
                            "SELECT source_key FROM artifact_dependency WHERE workspace_id=9 AND artifact_id=? AND source_key IS NOT NULL",
                            String.class,
                            copy))
                    .contains(SourceDependencies.boardSender(9, 123, 22));
            assertThat(jdbc.queryForObject(
                            "SELECT review_id FROM artifact WHERE workspace_id=9 AND id=?", UUID.class, calibration))
                    .isNull();
            jdbc.update(
                    "UPDATE calibration_capture SET dependencies=jsonb_set(dependencies,'{connection}','18') WHERE workspace_id=9");
            jdbc.update("UPDATE captured_version SET account_id=25 WHERE workspace_id=9");
            assertThat(importer.inspect(9).unresolved()).isEqualTo(3);
            assertThatThrownBy(() -> importer.transfer(9, report)).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void shouldPreserveTheJobDeadlineSeparatelyFromEachCopyAndVerifyRetainedWords() throws SQLException {
        var db = PostgreSQLTestContainer.createDatabase("hephaestus_evidence_trace");
        try (var connection = DriverManager.getConnection(db.jdbcUrl(), db.username(), db.password())) {
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            var objects = mock(EvidenceObjects.class);
            var reviews = new StoppedReviewEvidence(connection, Duration.ofDays(3));
            var importer = new StoppedEvidenceImport(connection, objects, reviews, new StoppedConnections(connection));
            jdbc.execute("SELECT pg_advisory_lock(" + MaintenanceBarrier.MIGRATION_LOCK + ")");
            seed(jdbc);
            var first = new UUID(0, 1);
            var current = new UUID(0, 2);
            var step = UUID.randomUUID();
            var job = Objects.requireNonNull(jdbc.queryForObject("SELECT id FROM review_job", UUID.class));
            var review = Objects.requireNonNull(jdbc.queryForObject("SELECT review_id FROM review_job", UUID.class));
            var completed = Instant.now().minus(Duration.ofDays(1)).truncatedTo(ChronoUnit.SECONDS);
            jdbc.update("""
                UPDATE review_job SET evidence_copy_id=?,completed_at=?,output='{"out":1}',
                    capture='{"sourceSummary":{"sources":[{"kind":"test.source","state":{"availability":"UNAVAILABLE"}}]},
                        "feedbackReaders":{"reader":{"person":15}}}'
                """, current, Timestamp.from(completed));
            jdbc.update("""
                INSERT INTO review_step VALUES(7,?,?,?,'{"retained":true}',15,NULL,NULL),
                (7,gen_random_uuid(),?,?,NULL,0,NULL,NULL)
                """, step, job, current, job, current);
            jdbc.update(
                    "UPDATE person_evidence_copy SET payload=jsonb_set(payload,'{repositories}','[3]') WHERE workspace_id=7");
            var copy = reviews.copies(7).stream()
                    .filter(row -> row.id().equals(current))
                    .findFirst()
                    .orElseThrow();
            int jobBytes = Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT octet_length(output::text) + octet_length(capture::text) FROM review_job", Integer.class));
            assertThatThrownBy(() -> reviews.trace(7, copy, jobBytes - 1)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> reviews.trace(7, copy, jobBytes)).isInstanceOf(IllegalArgumentException.class);
            var bytes = new HashMap<UUID, byte[]>();
            when(objects.put(anyLong(), any(), any())).thenAnswer(call -> {
                bytes.put(call.getArgument(1), call.getArgument(2));
                return "fixed";
            });
            when(objects.get(anyLong(), any(), anyString(), anyInt()))
                    .thenAnswer(call -> bytes.get(call.getArgument(1, UUID.class)));
            var report = importer.inspect(7);
            assertThat(report.unresolved()).isEqualTo(1);
            importer.transfer(7, report);
            assertThat(report.retainedSteps()).isEqualTo(2);
            assertThat(report.retainedOutputs()).isOne();
            assertThat(report.retainedCaptures()).isOne();
            assertThat(importer.transfer(7, report)).isEqualTo(report);
            assertThat(bytes).hasSize(3);
            assertThat(new String(bytes.get(first), StandardCharsets.UTF_8)).doesNotContain("feedbackReader", "steps");
            assertThat(importer.receipt(7, review, first).orElseThrow().ready()).isTrue();
            assertThat(importer.receipt(7, review, current).orElseThrow().ready())
                    .isFalse();
            var oldTrace = importer.trace(7, review, job, first).orElseThrow();
            assertThat(oldTrace.output()).isNull();
            assertThat(oldTrace.capture()).isNull();
            assertThat(oldTrace.steps()).hasSize(1);
            var retained = importer.trace(7, review, job, current).orElseThrow();
            assertThat(retained.steps()).containsExactlyEntriesOf(Map.of(step, "{\"retained\": true}"));
            assertThat(retained.expiresAt()).isEqualTo(completed.plus(Duration.ofDays(3)));
            assertThat(retained.output()).isEqualTo("{\"out\": 1}");
            assertThat(retained.capture())
                    .isEqualTo(jdbc.queryForObject("SELECT capture::text FROM review_job", String.class));
            assertThat(importer.trace(8, review, job, current)).isEmpty();
            assertThat(importer.trace(7, UUID.randomUUID(), job, current)).isEmpty();
            assertThat(importer.trace(7, review, UUID.randomUUID(), current)).isEmpty();
            assertThat(importer.trace(7, review, job, new UUID(0, 3))).isEmpty();
            assertThat(importer.receipt(7, review, new UUID(0, 5))).isEmpty();
            var traceId = jdbc.queryForObject(
                    "SELECT id FROM artifact WHERE workspace_id=7 AND request_key=?",
                    UUID.class,
                    "history-trace:" + current);
            assertThat(jdbc.queryForList("""
                SELECT artifact_id FROM artifact_dependency WHERE workspace_id=7 AND account_id=15
                """, UUID.class))
                    .containsExactlyInAnyOrder(current, Objects.requireNonNull(traceId));
            assertThat(jdbc.queryForList("""
                SELECT source_key FROM artifact_dependency WHERE workspace_id=7 AND artifact_id=? AND source_key IS NOT NULL
                """, String.class, traceId))
                    .containsExactlyInAnyOrder(
                            SourceDependencies.item(7, 42), SourceDependencies.connection(7, 18, "GITHUB"));
            var stored = Objects.requireNonNull(bytes.get(Objects.requireNonNull(traceId)));
            stored[0] ^= 1;
            assertThatThrownBy(() -> importer.trace(7, review, job, current)).isInstanceOf(IllegalStateException.class);
            stored[0] ^= 1;
            jdbc.update(
                    "UPDATE artifact SET expires_at=now()-interval '1 second' WHERE workspace_id=7 AND id=?", traceId);
            assertThat(importer.trace(7, review, job, current)).isEmpty();
            jdbc.update("UPDATE review_job SET completed_at=now()-interval '5 days'");
            var expired = importer.inspect(7);
            assertThat(expired.retainedSteps()).isZero();
            assertThat(expired.retainedOutputs()).isZero();
            assertThat(expired.retainedCaptures()).isZero();
            assertThatThrownBy(() -> importer.transfer(7, report)).isInstanceOf(IllegalStateException.class);
            jdbc.update("UPDATE item_connection SET ended_at=NULL WHERE connection_id=19 AND workspace_id=7");
            assertThat(importer.inspect(7).unresolved()).isEqualTo(4);
            jdbc.execute("SELECT pg_advisory_unlock(" + MaintenanceBarrier.MIGRATION_LOCK + ")");
            assertThatThrownBy(() -> importer.trace(7, review, job, first)).isInstanceOf(IllegalStateException.class);
        }
    }

    private static void seed(JdbcTemplate jdbc) {
        jdbc.execute("""
                CREATE TEMP TABLE artifact(workspace_id bigint,id uuid,request_key text,state text,created_at timestamptz,expires_at timestamptz,metadata jsonb,review_id uuid,object_version text,erased_at timestamptz,PRIMARY KEY(workspace_id,id), UNIQUE(workspace_id,request_key));
                CREATE TEMP TABLE artifact_dependency(workspace_id bigint,artifact_id uuid,ordinal int,source_key text,account_id bigint,PRIMARY KEY(workspace_id,artifact_id,ordinal));
                CREATE TEMP TABLE person_evidence_copy(workspace_id bigint,id uuid,job_id uuid,created_at timestamptz,state text,payload jsonb);
                CREATE TEMP TABLE review_job(workspace_id bigint,id uuid,review_id uuid,evidence_copy_id uuid,completed_at timestamptz,output jsonb,capture jsonb);
                CREATE TEMP TABLE review(workspace_id bigint,id uuid,item_id bigint,item_version text,requested_by_id bigint,audience text);
                CREATE TEMP TABLE review_person(workspace_id bigint,review_id uuid,account_id bigint);
                CREATE TEMP TABLE review_item_copied_identity(workspace_id bigint,review_id uuid,item_id bigint,provider_type text,provider_origin text,subject text,team_id text);
                CREATE TEMP TABLE result(workspace_id bigint,id uuid,review_id uuid,evidence_copy_id uuid,about_account_id bigint);
                CREATE TEMP TABLE review_attempt_input(workspace_id bigint,job_id uuid,copy_id uuid,path text,sha256 text,permissions text,content bytea);
                CREATE TEMP TABLE review_step(workspace_id bigint,id uuid,job_id uuid,evidence_copy_id uuid,content jsonb,content_bytes int,reader_id bigint,reader_key uuid);
                CREATE TEMP TABLE item(workspace_id bigint,id bigint,source_id bigint,source_tool text,removed_at timestamptz,kind text);
                CREATE TEMP TABLE item_connection(workspace_id bigint,item_id bigint,connection_id bigint,source_tool text,ended_at timestamptz);
                CREATE TEMP VIEW item_source AS SELECT item_id,workspace_id,connection_id FROM item_connection WHERE ended_at IS NULL;
                CREATE TEMP TABLE connection(workspace_id bigint,id bigint,kind text,origin text);
                CREATE TEMP TABLE identity_provider_view(id bigint,type text,server_url text);
                CREATE TEMP TABLE identity(account_id bigint,provider_id bigint,provider_user_key text,provider_team_id text);
                CREATE TEMP TABLE calibration_capture(workspace_id bigint,id uuid,account_id bigint,item_id bigint,item_version text,digest text,captured_at timestamptz,expires_at timestamptz,dependencies jsonb);
                CREATE TEMP TABLE calibration_file(workspace_id bigint,capture_id uuid,account_id bigint,path text,sha256 text,permissions text,content bytea);
                INSERT INTO item VALUES(7,42,99,'GITHUB',NULL,'scm.issue'),(8,42,99,'GITHUB',NULL,'scm.issue'),(7,41,3,'GITHUB',NULL,'scm.repository');
                INSERT INTO item_connection VALUES(7,42,18,'GITHUB',NULL),(8,42,28,'GITHUB',NULL),(7,41,18,'GITHUB',NULL),(7,41,19,'GITHUB',now());
                INSERT INTO connection VALUES(7,18,'GITHUB','https://example.test'),(7,19,'GITHUB','https://other.test'),(8,28,'GITHUB','https://example.test');
                INSERT INTO identity_provider_view VALUES(61,'GITHUB','https://example.test/'),(62,'GITHUB','https://other.test');
                INSERT INTO identity VALUES(13,61,'99',''),(88,62,'99','');
                """);
        var job = UUID.randomUUID();
        var review = UUID.randomUUID();
        jdbc.update("INSERT INTO review VALUES(7,?,42,'sha',11,'PERSONAL')", review);
        jdbc.update("INSERT INTO review_job VALUES(7,?,?)", job, review);
        jdbc.update("INSERT INTO review_person VALUES(7,?,12)", review);
        var hash = CanonicalDigest.sha256Hex("file");
        var digest = CanonicalDigest.sha256Hex("item/description.md\0" + hash + "\0r--------\n");
        for (int i = 1; i <= 5; i++) {
            jdbc.update(
                    """
                INSERT INTO person_evidence_copy VALUES(7,?,?,now()-interval '2 days',?,
                  jsonb_build_object('dependencies','COMPLETE','identities','[]'::jsonb,
                  'repositories','[]'::jsonb,'copiedJobs','[]'::jsonb,
                  'writers',jsonb_build_array(jsonb_build_object('providerType','GITHUB','providerOrigin','https://example.test','subject',?::text)),
                  'copy',jsonb_build_object('digest',?::text,'expiresAt',?::text)))
                """,
                    new UUID(0, i),
                    job,
                    i == 3 ? "ERASED" : "READY",
                    i == 5 ? "unknown" : "99",
                    digest,
                    Instant.now().plusSeconds(i == 2 ? -60 : 3600).toString());
        }
        var copy = new UUID(0, 1);
        jdbc.update(
                "INSERT INTO person_evidence_copy SELECT 8,id,job_id,created_at,state,payload FROM person_evidence_copy WHERE id=?",
                copy);
        jdbc.update(
                "INSERT INTO review_attempt_input VALUES(7,?,?,'item/description.md',?,'r--------','file'),(7,?,gen_random_uuid(),'lost',?,'r--------','lost')",
                job,
                copy,
                hash,
                job,
                hash);
        jdbc.update(
                "INSERT INTO result VALUES(7,gen_random_uuid(),?,?,12),(7,gen_random_uuid(),?,gen_random_uuid(),12)",
                review,
                copy,
                review);
        jdbc.update(
                "INSERT INTO review_step VALUES(7,gen_random_uuid(),?,?,jsonb_build_object('feedbackReader',jsonb_build_object('person',14)),32,NULL,gen_random_uuid()),(7,gen_random_uuid(),?,gen_random_uuid(),NULL,0,NULL,NULL)",
                job,
                copy,
                job);
    }
}
