package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.work.evidence.ArchivedEvidence.Trace;
import de.tum.cit.aet.hephaestus.work.evidence.LegacyReviewEvidence;
import java.nio.ByteBuffer;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.modulith.NamedInterface;
import tools.jackson.databind.json.JsonMapper;

/** Reads the original jobs and captures before the stopped conversion retires them. */
@NamedInterface(name = "stopped-upgrade", propagate = false)
public final class StoppedReviewEvidence implements LegacyReviewEvidence {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final Connection session;
    private final JdbcTemplate jdbc;
    private final Duration payloadRetention;

    public StoppedReviewEvidence(Connection session, Duration payloadRetention) {
        if (payloadRetention.isZero() || payloadRetention.isNegative()) throw new IllegalArgumentException();
        this.payloadRetention = payloadRetention;
        this.session = session;
        this.jdbc = new JdbcTemplate(new SingleConnectionDataSource(session, true));
    }

    @Override
    public boolean readableOn(Connection connection) {
        return session.equals(connection) && Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT NOT row_security_active('review_step') AND NOT row_security_active('review_person')
            AND NOT row_security_active('calibration_capture') AND NOT row_security_active('calibration_file')
            """, Boolean.class));
    }

    @Override
    public List<Copy> copies(long workspace) {
        return jdbc.query(
                """
            SELECT c.id,c.job_id,r.id AS review_id,c.created_at,c.state,r.item_id,r.item_version,
                   r.requested_by_id,r.audience='BOARD',c.payload
            FROM person_evidence_copy c
            LEFT JOIN review_job j ON j.workspace_id=c.workspace_id AND j.id=c.job_id
            LEFT JOIN review r ON r.workspace_id=j.workspace_id AND r.id=j.review_id
            WHERE c.workspace_id=?
            UNION ALL
            SELECT id,NULL,NULL,captured_at,'READY',item_id,item_version,account_id,false,
                   jsonb_build_object('copy',jsonb_build_object('digest',digest,'expiresAt',expires_at),'proof',dependencies)
            FROM calibration_capture WHERE workspace_id=? ORDER BY 1
            """,
                (rs, row) -> new Copy(
                        Objects.requireNonNull(rs.getObject(1, UUID.class)),
                        rs.getObject(2, UUID.class),
                        rs.getObject(3, UUID.class),
                        Objects.requireNonNull(rs.getTimestamp(4)).toInstant(),
                        Objects.requireNonNull(rs.getString(5)),
                        rs.getLong(6),
                        rs.getString(7),
                        rs.getLong(8),
                        rs.getBoolean(9),
                        JSON.readTree(Objects.requireNonNull(rs.getString(10)))),
                workspace,
                workspace);
    }

    @Override
    public Owners owners(long workspace, Copy copy) {
        var people = new ArrayList<Long>();
        var copied = new ArrayList<Origin>();
        people.addAll(jdbc.query(
                """
                SELECT account_id FROM review_person WHERE workspace_id=? AND review_id=?
                UNION SELECT person_account_id FROM result WHERE workspace_id=? AND review_id=?
                    AND evidence_copy_id=? AND person_account_id IS NOT NULL
                """, (rs, n) -> rs.getLong(1), workspace, copy.review(), workspace, copy.review(), copy.id()));
        // A work feedback reader can have no reader_id. The step still names the account in its content.
        people.addAll(jdbc.query(
                """
                SELECT reader_id,content->'feedbackReader'->>'person' FROM review_step
                WHERE workspace_id=? AND job_id=? AND evidence_copy_id=? AND (reader_key IS NOT NULL OR reader_id IS NOT NULL OR content->'feedbackReader' IS NOT NULL) AND content IS NOT NULL
                """,
                (rs, n) -> {
                    String person = rs.getString(2);
                    Long reader = rs.getObject(1, Long.class);
                    require(person != null
                            && (reader == null || reader.toString().equals(person)));
                    return Long.parseLong(Objects.requireNonNull(person));
                },
                workspace,
                copy.job(),
                copy.id()));

        people.addAll(jdbc.query(
                """
            SELECT p.value->>'person' FROM review_job j CROSS JOIN LATERAL jsonb_each(j.capture->'feedbackReaders') p
            WHERE j.workspace_id=? AND j.id=? AND j.review_id=? AND j.evidence_copy_id=?
            """, (rs, n) -> Long.parseLong(rs.getString(1)), workspace, copy.job(), copy.review(), copy.id()));
        var writers = jdbc.query(
                """
                SELECT provider_type,provider_origin,subject,team_id FROM review_item_copied_identity
                WHERE workspace_id=? AND review_id=? AND item_id=?
                """,
                (rs, n) -> new PersonCopyIdentity(
                        Objects.requireNonNull(rs.getString(1)),
                        Objects.requireNonNull(rs.getString(2)),
                        Objects.requireNonNull(rs.getString(3)),
                        rs.getString(4)),
                workspace,
                copy.review(),
                copy.item());
        var jobs = copy.receipt().path("copiedJobs");
        require(jobs.isArray());
        for (var job : jobs) {
            var origins = jdbc.query(
                    """
                    SELECT r.item_id,r.item_version,r.requested_by_id,r.audience='BOARD'
                    FROM review_job j JOIN review r ON r.workspace_id=j.workspace_id AND r.id=j.review_id
                    WHERE j.workspace_id=? AND j.id=?
                    """,
                    (rs, n) -> new Origin(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getBoolean(4)),
                    workspace,
                    UUID.fromString(job.asString()));
            require(origins.size() == 1);
            copied.add(origins.getFirst());
        }
        return new Owners(people, writers, copied);
    }

    @Override
    public List<Input> files(long workspace, Copy copy, int limit) {
        String query = copy.calibration()
                ? "SELECT path,sha256,permissions,content FROM calibration_file WHERE workspace_id=? AND account_id=? AND capture_id=?"
                : "SELECT path,sha256,permissions,content FROM review_attempt_input WHERE workspace_id=? AND job_id=? AND copy_id=?";
        return jdbc.query(
                """
            SELECT path,sha256,permissions,
                   CASE WHEN sum(octet_length(content)) OVER ()<=? THEN content END,octet_length(content)
            FROM (
            """ + query + ") inputs",
                (rs, n) -> {
                    var bytes = rs.getBytes(4);
                    require(bytes != null && bytes.length == rs.getLong(5));
                    return new Input(
                            Objects.requireNonNull(rs.getString(1)),
                            Objects.requireNonNull(rs.getString(2)),
                            Objects.requireNonNull(rs.getString(3)),
                            ByteBuffer.wrap(Objects.requireNonNull(bytes)).asReadOnlyBuffer());
                },
                limit,
                workspace,
                copy.calibration() ? copy.requester() : copy.job(),
                copy.id());
    }

    private record Job(
            Instant expiry,
            int remaining,
            @Nullable String output,
            @Nullable String capture) {}

    @Override
    public Optional<Trace> trace(long workspace, Copy copy, int limit) {
        if (copy.calibration()) return Optional.empty();
        var job = jdbc.queryForObject(
                """
            SELECT completed_at, bytes,
                   CASE WHEN bytes<=? THEN output END, CASE WHEN bytes<=? THEN capture END
            FROM (
                SELECT completed_at,output,capture,
                       coalesce(octet_length(output),0)::bigint + coalesce(octet_length(capture),0) AS bytes
                FROM (
                    SELECT completed_at, CASE WHEN evidence_copy_id=? THEN output::text END AS output,
                           CASE WHEN evidence_copy_id=? THEN capture::text END AS capture
                    FROM review_job WHERE workspace_id=? AND id=? AND review_id=?
                ) current_copy
            ) bounded
            """,
                (rs, n) -> {
                    var completed = rs.getTimestamp(1);
                    if (completed == null) return null;
                    var expiry = completed.toInstant().plus(payloadRetention);
                    if (!expiry.isAfter(Instant.now())) return null;
                    long bytes = rs.getLong(2);
                    require(bytes <= limit);
                    return new Job(expiry, limit - Math.toIntExact(bytes), rs.getString(3), rs.getString(4));
                },
                limit,
                limit,
                copy.id(),
                copy.id(),
                workspace,
                copy.job(),
                copy.review());
        if (job == null) return Optional.empty();
        var steps = new TreeMap<UUID, String>();
        jdbc.query(
                """
            SELECT id,CASE WHEN sum(octet_length(content::text)) OVER ()<=? THEN content::text END
            FROM review_step WHERE workspace_id=? AND job_id=? AND evidence_copy_id=? AND content IS NOT NULL
            """,
                rs -> {
                    String content = rs.getString(2);
                    require(content != null);
                    require(steps.put(
                                    Objects.requireNonNull(rs.getObject(1, UUID.class)),
                                    Objects.requireNonNull(content))
                            == null);
                },
                job.remaining(),
                workspace,
                copy.job(),
                copy.id());
        if (steps.isEmpty() && job.output() == null && job.capture() == null) return Optional.empty();
        return Optional.of(new Trace(job.expiry(), steps, job.output(), job.capture()));
    }

    @Override
    public Orphans orphans(long workspace) {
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

        return new Orphans(files, results, steps);
    }

    private long count(String sql, long workspace) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, workspace));
    }

    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Unverified historical evidence");
    }
}
