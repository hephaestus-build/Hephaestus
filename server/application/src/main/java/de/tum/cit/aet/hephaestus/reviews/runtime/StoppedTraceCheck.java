package de.tum.cit.aet.hephaestus.reviews.runtime;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.evidence.ArchivedEvidence;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;

/** Compare the old payload with Work's verified archive without holding a transaction during object reads. */
final class StoppedTraceCheck {
    private record Copy(UUID review, UUID job, @Nullable UUID copy, Instant expiry) {}

    private static final class Contents {
        final Map<UUID, String> steps = new HashMap<>();

        @Nullable
        String output;

        @Nullable
        String capture;

        long size() {
            return (long) steps.size() + (output == null ? 0 : 1) + (capture == null ? 0 : 1);
        }

        boolean matches(ArchivedEvidence.Trace trace) {
            return steps.size() == trace.steps().size()
                    && trace.steps().entrySet().stream()
                            .allMatch(entry ->
                                    CanonicalDigest.sha256Hex(entry.getValue()).equals(steps.get(entry.getKey())))
                    && Objects.equals(output, hash(trace.output()))
                    && Objects.equals(capture, hash(trace.capture()));
        }

        private static @Nullable String hash(@Nullable String value) {
            return value == null ? null : CanonicalDigest.sha256Hex(value);
        }
    }

    private final Map<Copy, Contents> copies = new LinkedHashMap<>();
    private final long workspace;
    private final String digest;
    private final long unowned;

    StoppedTraceCheck(JdbcTemplate jdbc, long workspace, Duration retention) {
        this.workspace = workspace;
        // Payloads without a completed owner have no provable retention deadline.
        unowned = Objects.requireNonNull(jdbc.queryForObject("""
            SELECT (SELECT count(*) FROM review_step s LEFT JOIN review_job j
                    ON j.workspace_id=s.workspace_id AND j.id=s.job_id
                    WHERE s.workspace_id=? AND s.content IS NOT NULL AND j.completed_at IS NULL)
                 + (SELECT count(output)+count(capture) FROM review_job
                    WHERE workspace_id=? AND completed_at IS NULL)
            """, Long.class, workspace, workspace));
        var source = new CanonicalDigest().add(Long.toString(unowned));
        jdbc.query(
                """
                SELECT j.review_id,j.id,j.completed_at,b.copy_id,b.step_id,b.content,b.output,b.capture
                FROM review_job j CROSS JOIN LATERAL (
                    SELECT j.evidence_copy_id AS copy_id,NULL::uuid AS step_id,NULL::text AS content,
                           encode(sha256(convert_to(j.output::text,'UTF8')),'hex') AS output,
                           encode(sha256(convert_to(j.capture::text,'UTF8')),'hex') AS capture
                    UNION ALL
                    SELECT s.evidence_copy_id,s.id,encode(sha256(convert_to(s.content::text,'UTF8')),'hex'),NULL,NULL
                    FROM review_step s WHERE s.workspace_id=j.workspace_id AND s.job_id=j.id
                ) b
                WHERE j.workspace_id=? AND j.completed_at IS NOT NULL
                ORDER BY j.id,b.copy_id,b.step_id
                """,
                rs -> {
                    var key = new Copy(
                            Objects.requireNonNull(rs.getObject(1, UUID.class)),
                            Objects.requireNonNull(rs.getObject(2, UUID.class)),
                            rs.getObject(4, UUID.class),
                            Objects.requireNonNull(rs.getTimestamp(3))
                                    .toInstant()
                                    .plus(retention));
                    var contents = copies.computeIfAbsent(key, ignored -> new Contents());
                    var step = rs.getObject(5, UUID.class);
                    var content = rs.getString(6);
                    if (step == null) {
                        contents.output = rs.getString(7);
                        contents.capture = rs.getString(8);
                    } else if (content != null) contents.steps.put(step, content);
                    source.add(key.toString())
                            .addNullable(Objects.toString(step, null))
                            .addNullable(content)
                            .addNullable(rs.getString(7))
                            .addNullable(rs.getString(8));
                },
                workspace);
        digest = source.hex();
    }

    String digest() {
        return digest;
    }

    StoppedReviewHistory.Details counts(@Nullable ArchivedEvidence archive) {
        long steps = 0, outputs = 0, captures = 0, expired = 0, missing = unowned, mismatches = 0;
        var now = Instant.now();
        for (var entry : copies.entrySet()) {
            var key = entry.getKey();
            var expected = entry.getValue();
            UUID copy = key.copy();
            var trace = copy == null || archive == null
                    ? Optional.<ArchivedEvidence.Trace>empty()
                    : archive.trace(workspace, key.review(), key.job(), copy);
            if (!key.expiry().isAfter(now) || expected.size() == 0) {
                expired += expected.size();
                if (trace.isPresent()) mismatches++;
                continue;
            }
            if (copy == null || (archive != null && trace.isEmpty())) {
                missing += expected.size();
            } else if (trace.isPresent()
                    && (!key.expiry().equals(trace.get().expiresAt()) || !expected.matches(trace.get()))) {
                mismatches++;
            } else {
                steps += expected.steps.size();
                if (expected.output != null) outputs++;
                if (expected.capture != null) captures++;
            }
        }
        return new StoppedReviewHistory.Details(steps, outputs, captures, expired, missing, mismatches, digest);
    }
}
