package de.tum.cit.aet.hephaestus.work.evidence.pin;

import de.tum.cit.aet.hephaestus.connections.contract.HistoricalConnections;
import de.tum.cit.aet.hephaestus.platform.persistence.MaintenanceBarrier;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.evidence.ArchivedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.LegacyReviewEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.LegacyReviewEvidence.Copy;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedEvidence;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.modulith.NamedInterface;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stopped migration only. The caller owns the session. Closing the import closes its store. Inspect each workspace on
 * the migration session after import ownership is resolved, before retiring any legacy rows. Each reservation commits before PUT.
 * The archived bytes have no runtime authority. Only the original ids and disposition survive missing history.
 */
@NamedInterface(name = "stopped-upgrade", propagate = false)
public final class StoppedEvidenceImport implements ArchivedEvidence, AutoCloseable {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();
    private final Connection session;
    private final JdbcTemplate jdbc;
    private final EvidenceObjects objects;
    private final LegacyReviewEvidence reviews;
    private final HistoricalConnections connections;

    public static StoppedEvidenceImport open(
            Connection session,
            Environment environment,
            LegacyReviewEvidence reviews,
            HistoricalConnections connections) {
        var objects = new S3EvidenceObjects(
                environment.getRequiredProperty("HEPHAESTUS_EVIDENCE_BUCKET"),
                environment.getRequiredProperty("HEPHAESTUS_EVIDENCE_ENDPOINT", URI.class),
                environment.getRequiredProperty("HEPHAESTUS_EVIDENCE_REGION"),
                environment.getRequiredProperty("HEPHAESTUS_EVIDENCE_ACCESS_KEY"),
                environment.getRequiredProperty("HEPHAESTUS_EVIDENCE_SECRET_KEY"));
        return new StoppedEvidenceImport(session, objects, reviews, connections);
    }

    StoppedEvidenceImport(
            Connection session,
            EvidenceObjects objects,
            LegacyReviewEvidence reviews,
            HistoricalConnections connections) {
        this.reviews = reviews;
        this.connections = connections;
        this.session = session;
        this.jdbc = new JdbcTemplate(new SingleConnectionDataSource(session, true));
        this.objects = objects;
    }

    @Override
    public void close() {
        objects.close();
    }

    /** Counts of records, never excerpts or identity values. Backup-only counts do not include intentional erasures. */
    @NamedInterface(name = "stopped-upgrade", propagate = false)
    public record Report(
            long workspace,
            int copies,
            int ready,
            int expired,
            int erased,
            int missingBytes,
            int unresolved,
            int retainedSteps,
            int retainedOutputs,
            int retainedCaptures,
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

    private void requireBarrier(long workspace) {
        if (workspace <= 0
                || !Boolean.TRUE.equals(
                        jdbc.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM pg_catalog.pg_locks
              WHERE pid=pg_backend_pid() AND locktype='advisory' AND mode='ExclusiveLock' AND granted
              AND (classid::int,objid::int)=(%s) AND objsubid=2)
            AND NOT row_security_active('artifact') AND NOT row_security_active('artifact_dependency')
            """.formatted(MaintenanceBarrier.MIGRATION_LOCK), Boolean.class)))
            throw new IllegalStateException("Evidence import requires the stopped migration session");
    }

    private Report scan(long workspace, boolean write) throws SQLException {
        requireBarrier(workspace);
        if (!session.getAutoCommit() || !reviews.readableOn(session))
            throw new IllegalStateException("Cannot inspect the stopped source rows");
        var legacy = new LegacyEvidence(jdbc, workspace, reviews, connections.sources(workspace));
        var copies = reviews.copies(workspace);
        int steps = 0, outputs = 0, captures = 0;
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
                var last = copy.created().plus(PinnedEvidence.LONGEST);
                if (expiry.isAfter(last)) expiry = last;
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
                    throw new IllegalStateException("Historical evidence failed verification", invalid);
                }
                if (body == null) missing++;
                else ready++;
            }
            byte[] bytes = encode(body);
            String digest = input.addNullable(body).hex();
            fingerprint.add(digest);
            if (write && (body != null || copy.review() != null))
                store(workspace, copy, proof, expiry, digest, bytes, false);

            var retained = reviews.trace(workspace, copy, EvidenceObjects.MAX_BYTES);
            if (retained.isPresent()) {
                var trace = retained.orElseThrow();
                steps += trace.steps().size();
                if (trace.output() != null) outputs++;
                if (trace.capture() != null) captures++;
                String text = JSON.writeValueAsString(trace);
                byte[] traceBytes = encode(text);
                String hash = traceDigest(
                        workspace,
                        Objects.requireNonNull(copy.review()),
                        Objects.requireNonNull(copy.job()),
                        copy.id(),
                        text);
                fingerprint.add(hash);
                if (write) store(workspace, copy, proof, trace.expiresAt(), hash, traceBytes, true);
            }
        }
        var orphans = reviews.orphans(workspace);
        return new Report(
                workspace,
                copies.size(),
                ready,
                expired,
                erased,
                missing,
                unresolved,
                steps,
                outputs,
                captures,
                orphans.files(),
                orphans.results(),
                orphans.steps(),
                fingerprint.hex());
    }

    private static byte[] encode(@Nullable String body) {
        byte[] bytes = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > EvidenceObjects.MAX_BYTES)
            throw new IllegalStateException("Historical evidence is too large");
        return bytes;
    }

    private static String traceKey(UUID copy) {
        return "history-trace:" + copy;
    }

    private static String traceDigest(long workspace, UUID review, UUID job, UUID copy, String text) {
        return new CanonicalDigest()
                .add(Long.toString(workspace))
                .add(review.toString())
                .add(job.toString())
                .add(copy.toString())
                .add(text)
                .hex();
    }

    @Override
    public Optional<Receipt> receipt(long workspace, UUID review, UUID copy) {
        requireBarrier(workspace);
        return jdbc
                .query(
                        """
            SELECT expires_at,state='ready' AND expires_at>clock_timestamp() AND object_version IS NOT NULL
            FROM artifact WHERE workspace_id=? AND review_id=? AND id=? AND request_key=? AND state IN ('ready','expired')
            """,
                        (rs, n) -> new Receipt(
                                Objects.requireNonNull(rs.getTimestamp(1)).toInstant(), rs.getBoolean(2)),
                        workspace,
                        review,
                        copy,
                        ArtifactRecords.historyKey(copy))
                .stream()
                .findFirst();
    }

    private record Address(UUID id, Instant expiry, String version, int bytes, String digest) {}

    @Override
    public Optional<Trace> trace(long workspace, UUID review, UUID job, UUID copy) {
        if (receipt(workspace, review, copy).isEmpty()) return Optional.empty();
        var rows = jdbc.query(
                """
            SELECT id,expires_at,object_version,(metadata->>'bytes')::int,metadata->>'requestDigest'
            FROM artifact WHERE workspace_id=? AND request_key=? AND state='ready' AND expires_at>clock_timestamp()
            AND metadata->'pin'->>'job'=? AND metadata->>'authority'='history-trace'
            """,
                (rs, n) -> new Address(
                        Objects.requireNonNull(rs.getObject(1, UUID.class)),
                        Objects.requireNonNull(rs.getTimestamp(2)).toInstant(),
                        Objects.requireNonNull(rs.getString(3)),
                        rs.getInt(4),
                        Objects.requireNonNull(rs.getString(5))),
                workspace,
                traceKey(copy),
                job.toString());
        if (rows.isEmpty()) return Optional.empty();
        var address = rows.getFirst();
        byte[] bytes = objects.get(workspace, address.id(), address.version(), address.bytes());
        if (bytes.length != address.bytes()
                || !traceDigest(workspace, review, job, copy, new String(bytes, StandardCharsets.UTF_8))
                        .equals(address.digest())) throw changed();
        var trace = JSON.readValue(bytes, Trace.class);
        if (!address.expiry().equals(trace.expiresAt())) throw changed();
        return trace.expiresAt().isAfter(Instant.now()) ? Optional.of(trace) : Optional.empty();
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
            Copy copy,
            LegacyEvidence.Proof proof,
            Instant expiry,
            String digest,
            byte[] bytes,
            boolean trace) {
        String key = trace ? traceKey(copy.id()) : ArtifactRecords.historyKey(copy.id());
        UUID id = trace
                ? jdbc
                        .query(
                                "SELECT id FROM artifact WHERE workspace_id=? AND request_key=?",
                                (rs, n) -> Objects.requireNonNull(rs.getObject(1, UUID.class)),
                                workspace,
                                key)
                        .stream()
                        .findFirst()
                        .orElseGet(UUID::randomUUID)
                : copy.id();
        // Only the original receipt links to results. The trace has the same owners and its own expiry.
        UUID review = trace ? null : copy.review();
        var pin = JSON.createObjectNode().put("id", copy.id().toString());
        if (trace) pin.put("job", Objects.requireNonNull(copy.job()).toString());
        boolean gap = bytes.length == 0;
        var details = new ArtifactIndex.Metadata(
                digest,
                trace ? "history-trace" : "history",
                pin,
                bytes.length,
                proof.accounts(),
                proof.sources(),
                review);
        boolean inserted = reserve(jdbc, JSON, workspace, key, id, copy.created(), expiry, details, gap);
        var saved = jdbc.queryForObject(
                """
            SELECT a.state,a.object_version,a.metadata->>'requestDigest',a.review_id,
              ARRAY(SELECT d.source_key FROM artifact_dependency d WHERE d.workspace_id=a.workspace_id AND d.artifact_id=a.id AND source_key IS NOT NULL ORDER BY ordinal),
              ARRAY(SELECT d.account_id FROM artifact_dependency d WHERE d.workspace_id=a.workspace_id AND d.artifact_id=a.id AND account_id IS NOT NULL ORDER BY ordinal DESC)
            FROM artifact a WHERE a.workspace_id=? AND a.id=? AND a.request_key=? AND a.expires_at=?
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
                key,
                Timestamp.from(expiry));
        if (saved == null
                || !Objects.equals(saved.review(), review)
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

    private static boolean reserve(
            JdbcTemplate jdbc,
            JsonMapper mapper,
            long workspaceId,
            String request,
            UUID id,
            @Nullable Instant created,
            Instant expires,
            ArtifactIndex.Metadata metadata,
            boolean unavailable) {
        var details = new ArtifactRecords.Details(
                metadata.requestDigest(), metadata.authority(), metadata.pin(), metadata.bytes());
        // One statement makes the copy discoverable by all its contributors before the object write can start.
        return jdbc.update(
                        """
                WITH inserted AS (
                    INSERT INTO artifact(workspace_id,id,request_key,state,created_at,expires_at,metadata,review_id,erased_at)
                    VALUES (?,?,?,?,coalesce(?,now()),?,CAST(? AS jsonb),?,CASE WHEN ? THEN now() END)
                    ON CONFLICT (workspace_id,request_key) DO NOTHING
                    RETURNING workspace_id,id
                )
                INSERT INTO artifact_dependency(workspace_id,artifact_id,ordinal,source_key,account_id)
                SELECT i.workspace_id,i.id,s.n,s.source_key,NULL
                FROM inserted i CROSS JOIN unnest(CAST(? AS text[])) WITH ORDINALITY s(source_key,n)
                UNION ALL
                SELECT i.workspace_id,i.id,-p.n,NULL,p.account_id
                FROM inserted i CROSS JOIN unnest(CAST(? AS bigint[])) WITH ORDINALITY p(account_id,n)
                """,
                        workspaceId,
                        id,
                        request,
                        unavailable ? "expired" : "pending",
                        created == null ? null : Timestamp.from(created),
                        Timestamp.from(expires),
                        unavailable ? null : mapper.writeValueAsString(details),
                        metadata.reviewId(),
                        unavailable,
                        new SqlArrayValue("text", metadata.dependencies().toArray()),
                        new SqlArrayValue("bigint", metadata.accounts().toArray()))
                > 0;
    }
}
