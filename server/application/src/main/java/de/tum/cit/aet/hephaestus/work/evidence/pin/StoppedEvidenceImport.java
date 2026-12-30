package de.tum.cit.aet.hephaestus.work.evidence.pin;

import de.tum.cit.aet.hephaestus.platform.persistence.MaintenanceBarrier;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stopped migration only. The caller owns the session and S3 client. Inspect each workspace on the migration
 * session after import ownership is resolved, before retiring any legacy rows. Each reservation commits before PUT.
 * The archived bytes have no runtime authority. Only the original ids and disposition survive missing history.
 */
public final class StoppedEvidenceImport {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final Connection session;
    private final JdbcTemplate jdbc;
    private final EvidenceObjects objects;

    public StoppedEvidenceImport(Connection session, S3Client client, String bucket) {
        this(session, new S3EvidenceObjects(client, bucket));
    }

    StoppedEvidenceImport(Connection session, EvidenceObjects objects) {
        this.session = session;
        this.jdbc = new JdbcTemplate(new SingleConnectionDataSource(session, true));
        this.objects = objects;
    }

    /** Counts of records, never excerpts or identity values. Backup-only counts do not include intentional erasures. */
    public record Report(
            long workspace,
            int copies,
            int ready,
            int expired,
            int erased,
            int missingBytes,
            int unresolved,
            long orphanFiles,
            long orphanResults,
            long orphanSteps,
            String digest) {
        public long backupOnly() {
            return missingBytes + unresolved + orphanFiles + orphanResults + orphanSteps;
        }
    }

    public Report inspect(long workspace) throws SQLException {
        return scan(workspace, false);
    }

    public Report transfer(long workspace, Report inspected) throws SQLException {
        if (!inspect(workspace).equals(inspected)) throw changed();
        var result = scan(workspace, true);
        if (!result.equals(inspected)) throw changed();
        return result;
    }

    private Report scan(long workspace, boolean write) throws SQLException {
        if (workspace <= 0
                || !session.getAutoCommit()
                || !Boolean.TRUE.equals(
                        jdbc.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM pg_catalog.pg_locks
              WHERE pid=pg_backend_pid() AND locktype='advisory' AND mode='ExclusiveLock' AND granted
              AND (classid::int,objid::int)=(%s) AND objsubid=2)
            AND NOT row_security_active('review_step') AND NOT row_security_active('review_person')
            AND NOT row_security_active('calibration_capture') AND NOT row_security_active('calibration_file')
            AND NOT row_security_active('artifact') AND NOT row_security_active('artifact_dependency')
            """.formatted(MaintenanceBarrier.MIGRATION_LOCK), Boolean.class)))
            throw new IllegalStateException("Evidence import requires the stopped migration session");
        var legacy = new LegacyEvidence(jdbc, workspace);
        var copies = legacy.copies();
        var fingerprint = new CanonicalDigest().add(Long.toString(workspace));
        int ready = 0, expired = 0, erased = 0, missing = 0, unresolved = 0;
        for (var copy : copies) {
            fingerprint.add(copy.id().toString()).add(copy.state());
            if (copy.state().equals("ERASED")) {
                erased++;
                continue;
            }
            if (!copy.state().equals("READY")) {
                unresolved++;
                continue;
            }
            LegacyEvidence.Proof proof;
            Instant expiry;
            try {
                proof = legacy.proof(copy);
                expiry = Instant.parse(copy.receipt().at("/copy/expiresAt").asString(""));
                if (!expiry.isAfter(copy.created())) throw new IllegalArgumentException();
            } catch (IllegalArgumentException | DateTimeParseException invalid) {
                unresolved++;
                continue;
            }
            var input = new CanonicalDigest().add(JSON.writeValueAsString(copy)).add(JSON.writeValueAsString(proof));
            String body = null;
            if (!expiry.isAfter(Instant.now())) expired++;
            else {
                try {
                    body = legacy.archive(copy);
                } catch (IllegalArgumentException invalid) {
                    throw new IllegalStateException("Historical evidence failed verification");
                }
                if (body == null) missing++;
                else ready++;
            }
            byte[] bytes = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > EvidenceObjects.MAX_BYTES)
                throw new IllegalStateException("Historical evidence is too large");
            String digest = input.addNullable(body).hex();
            fingerprint.add(digest);
            if (write && (body != null || copy.review() != null)) store(workspace, copy, proof, expiry, digest, bytes);
        }
        long files = count("""
            SELECT count(*) FROM review_attempt_input f WHERE f.workspace_id=? AND NOT EXISTS(
              SELECT 1 FROM person_evidence_copy c WHERE c.workspace_id=f.workspace_id AND c.job_id=f.job_id AND c.id=f.copy_id)
            """, workspace) + count("""
            SELECT count(*) FROM calibration_file f WHERE f.workspace_id=? AND NOT EXISTS(
              SELECT 1 FROM calibration_capture c WHERE c.workspace_id=f.workspace_id AND c.account_id=f.account_id AND c.id=f.capture_id)
            """, workspace);
        long results = count("""
            SELECT count(*) FROM result r WHERE r.workspace_id=? AND r.evidence_copy_id IS NOT NULL AND NOT EXISTS(
              SELECT 1 FROM person_evidence_copy c JOIN review_job j ON j.workspace_id=c.workspace_id AND j.id=c.job_id
              WHERE c.workspace_id=r.workspace_id AND c.id=r.evidence_copy_id AND j.review_id=r.review_id)
            """, workspace);
        long steps = count("""
            SELECT count(*) FROM review_step s WHERE s.workspace_id=? AND NOT EXISTS(
              SELECT 1 FROM person_evidence_copy c WHERE c.workspace_id=s.workspace_id AND c.job_id=s.job_id AND c.id=s.evidence_copy_id)
            """, workspace);
        return new Report(
                workspace,
                copies.size(),
                ready,
                expired,
                erased,
                missing,
                unresolved,
                files,
                results,
                steps,
                fingerprint.hex());
    }

    private long count(String sql, long workspace) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, workspace));
    }

    private record Stored(
            String state,
            @Nullable String version,
            @Nullable String digest,
            @Nullable UUID review,
            List<String> sources,
            List<Long> people) {}

    private void store(
            long workspace,
            LegacyEvidence.Copy copy,
            LegacyEvidence.Proof proof,
            Instant expiry,
            String digest,
            byte[] bytes) {
        UUID id = copy.id();
        String key = ArtifactRecords.historyKey(id);
        boolean gap = bytes.length == 0;
        var details = new ArtifactIndex.Metadata(
                digest,
                "history",
                JSON.createObjectNode().put("id", id.toString()),
                bytes.length,
                proof.accounts(),
                proof.sources(),
                copy.review());
        boolean inserted =
                ArtifactRecords.reserve(jdbc, JSON, workspace, key, id, copy.created(), expiry, details, gap);
        var saved = jdbc.queryForObject(
                """
            SELECT a.state,a.object_version,a.metadata->>'requestDigest',a.review_id,
              ARRAY(SELECT d.source_key FROM artifact_dependency d WHERE d.workspace_id=a.workspace_id AND d.artifact_id=a.id AND source_key IS NOT NULL ORDER BY ordinal),
              ARRAY(SELECT d.account_id FROM artifact_dependency d WHERE d.workspace_id=a.workspace_id AND d.artifact_id=a.id AND account_id IS NOT NULL ORDER BY ordinal DESC)
            FROM artifact a WHERE a.workspace_id=? AND a.id=? AND a.request_key=?
            """,
                (rs, n) -> new Stored(
                        Objects.requireNonNull(rs.getString(1)),
                        rs.getString(2),
                        rs.getString(3),
                        rs.getObject(4, UUID.class),
                        List.of((String[])
                                Objects.requireNonNull(rs.getArray(5)).getArray()),
                        List.of((Long[]) Objects.requireNonNull(rs.getArray(6)).getArray())),
                workspace,
                id,
                key);
        if (saved == null
                || !Objects.equals(saved.review(), copy.review())
                || !saved.people().equals(proof.accounts())
                || !saved.sources().equals(proof.sources())) throw changed();
        if (gap) {
            if (!saved.state().equals("expired")) throw changed();
            return;
        }
        if (!digest.equals(saved.digest())) throw changed();
        String version;
        if (saved.state().equals("ready")) version = Objects.requireNonNull(saved.version());
        else if (saved.state().equals("pending")) {
            var recovered = inserted ? Optional.<String>empty() : objects.recover(workspace, id);
            version = recovered.orElseGet(() -> objects.put(workspace, id, bytes));
        } else throw changed();
        if (!Arrays.equals(bytes, objects.get(workspace, id, version, bytes.length))) throw changed();
        if (saved.state().equals("pending") && jdbc.update("""
            UPDATE artifact SET state='ready',object_version=? WHERE workspace_id=? AND id=? AND request_key=?
            AND state='pending' AND expires_at>clock_timestamp()
            """, version, workspace, id, key) != 1) throw changed();
    }

    private static IllegalStateException changed() {
        return new IllegalStateException("Historical evidence changed during import");
    }
}
