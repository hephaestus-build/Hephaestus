package de.tum.cit.aet.hephaestus.work.evidence.pin;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.ArtifactsRetiring;
import de.tum.cit.aet.hephaestus.work.evidence.ArtifactsRetiring.Reason;
import de.tum.cit.aet.hephaestus.work.evidence.CopiedItems;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Repository
@Transactional
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
class ArtifactRecords implements ArtifactIndex, CopiedItems {
    private record Details(String requestDigest, String authority, JsonNode pin, int bytes) {}

    private Metadata metadata(ResultSet row, String json) throws SQLException {
        var details = mapper.readValue(json, Details.class);
        var sources = (String[]) Objects.requireNonNull(row.getArray("sources")).getArray();
        var people = (Long[]) Objects.requireNonNull(row.getArray("people")).getArray();
        return new Metadata(
                details.requestDigest(),
                details.authority(),
                details.pin(),
                details.bytes(),
                List.of(people),
                List.of(sources),
                row.getObject("review_id", UUID.class));
    }

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final OwnerScope owners;
    private final ApplicationEventPublisher events;

    // A board transaction already carries its workspace. Keep that narrower binding and never switch owners.
    private void bind(long workspaceId) {
        if (workspaceId <= 0) throw new SecurityException();
        if (!Long.valueOf(workspaceId)
                .equals(jdbc.queryForObject("SELECT public.current_owner_workspace()", Long.class)))
            owners.ofWorkspaceJob(workspaceId);
    }

    /** Keep the caller's account transaction suspended, with its binding intact. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public <T> T inWorkspace(long workspaceId, Supplier<T> action) {
        bind(workspaceId);
        return action.get();
    }

    @Override
    public Optional<Stored> find(long workspaceId, String request) {
        bind(workspaceId);
        return jdbc
                .query(
                        """
                SELECT a.id,a.expires_at,a.state,a.object_version,a.metadata,a.review_id,
                  ARRAY(SELECT d.source_key FROM artifact_dependency d
                        WHERE d.workspace_id=a.workspace_id AND d.artifact_id=a.id AND d.source_key IS NOT NULL
                        ORDER BY d.ordinal) AS sources,
                  ARRAY(SELECT d.account_id FROM artifact_dependency d
                        WHERE d.workspace_id=a.workspace_id AND d.artifact_id=a.id AND d.account_id IS NOT NULL
                        ORDER BY d.ordinal DESC) AS people
                FROM artifact a WHERE a.workspace_id=? AND a.request_key=?
                """,
                        (rs, row) -> {
                            var metadata = rs.getString("metadata");
                            return new Stored(
                                    Objects.requireNonNull(rs.getObject("id", UUID.class)),
                                    Objects.requireNonNull(rs.getTimestamp("expires_at"))
                                            .toInstant(),
                                    Objects.requireNonNull(rs.getString("state")),
                                    rs.getString("object_version"),
                                    metadata == null ? null : metadata(rs, metadata));
                        },
                        workspaceId,
                        request)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<String> requestFor(long workspaceId, UUID id) {
        bind(workspaceId);
        return jdbc
                .query(
                        "SELECT request_key FROM artifact WHERE workspace_id=? AND id=?",
                        (rs, row) -> Objects.requireNonNull(rs.getString(1)),
                        workspaceId,
                        id)
                .stream()
                .findFirst();
    }

    /** The caller can hold the binding of an account, so this read has its own transaction. */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Set<UUID> without(long workspaceId, Set<UUID> copies, Collection<Long> itemIds) {
        if (copies.isEmpty()) return Set.of();
        bind(workspaceId);
        record Source(UUID copy, String key) {}
        var sources = jdbc.query(
                """
                SELECT artifact_id,source_key FROM artifact_dependency
                WHERE workspace_id=? AND artifact_id=ANY(?) AND source_key IS NOT NULL
                """,
                (rs, row) -> new Source(
                        Objects.requireNonNull(rs.getObject(1, UUID.class)), Objects.requireNonNull(rs.getString(2))),
                workspaceId,
                new SqlArrayValue("uuid", copies.toArray()));
        // A key is a digest, so it names its item only when the item is known.
        var keys = itemIds.stream()
                .map(id -> SourceDependencies.item(workspaceId, id))
                .collect(Collectors.toSet());
        var proven = new HashSet<UUID>();
        sources.forEach(source -> proven.add(source.copy()));
        sources.stream().filter(source -> keys.contains(source.key())).forEach(source -> proven.remove(source.copy()));
        return proven;
    }

    @Override
    public boolean hold(long workspaceId, UUID id) {
        bind(workspaceId);
        return !jdbc.query("""
                SELECT id FROM artifact WHERE workspace_id=? AND id=? AND state='ready'
                AND expires_at>clock_timestamp() FOR SHARE
                """, (rs, row) -> rs.getObject(1, UUID.class), workspaceId, id)
                .isEmpty();
    }

    @Override
    public boolean begin(long workspaceId, String request, UUID id, Instant expires, Metadata metadata) {
        bind(workspaceId);
        return reserve(jdbc, mapper, workspaceId, request, id, null, expires, metadata, false);
    }

    static boolean reserve(
            JdbcTemplate jdbc,
            ObjectMapper mapper,
            long workspaceId,
            String request,
            UUID id,
            @Nullable Instant created,
            Instant expires,
            Metadata metadata,
            boolean unavailable) {
        var details = new Details(metadata.requestDigest(), metadata.authority(), metadata.pin(), metadata.bytes());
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

    @Override
    public boolean publish(long workspaceId, UUID id, String version) {
        bind(workspaceId);
        return jdbc.update("""
                UPDATE artifact SET state='ready',object_version=?
                WHERE workspace_id=? AND id=? AND state='pending' AND expires_at>now()
                """, version, workspaceId, id) == 1;
    }

    static String historyKey(UUID id) {
        return "history:" + id;
    }

    private record Candidate(UUID id, @Nullable UUID review, boolean historical) {
        static Candidate of(ResultSet rs, int row) throws SQLException {
            UUID id = Objects.requireNonNull(rs.getObject("id", UUID.class));
            return new Candidate(
                    id, rs.getObject("review_id", UUID.class), historyKey(id).equals(rs.getString("request_key")));
        }
    }

    // Do not lock an artifact while waiting for a Review. Admission already holds the Review when it checks the pin.
    private int retire(long workspaceId, List<Candidate> candidates, Reason reason) {
        if (candidates.isEmpty()) return 0;
        var links = candidates.stream()
                .filter(c -> c.review() != null)
                .map(c -> new ArtifactsRetiring.Link(Objects.requireNonNull(c.review()), c.id(), c.historical()))
                .toList();
        if (!links.isEmpty()) events.publishEvent(new ArtifactsRetiring(workspaceId, links, reason));
        return jdbc.update(
                """
                WITH due AS (
                  SELECT workspace_id,id,(? AND state='ready' AND review_id IS NOT NULL) AS keep_link
                  FROM artifact WHERE workspace_id=? AND id=ANY(?)
                  AND (metadata IS NOT NULL OR (? AND review_id IS NOT NULL))
                  ORDER BY id FOR UPDATE
                ), removed AS (
                  DELETE FROM artifact_dependency d USING due
                  WHERE NOT due.keep_link AND d.workspace_id=due.workspace_id AND d.artifact_id=due.id
                )
                UPDATE artifact a SET state=?,metadata=NULL,object_version=NULL,
                       review_id=CASE WHEN due.keep_link THEN a.review_id END
                FROM due WHERE a.workspace_id=due.workspace_id AND a.id=due.id
                """,
                reason == Reason.EXPIRED,
                workspaceId,
                new SqlArrayValue("uuid", candidates.stream().map(Candidate::id).toArray()),
                reason != Reason.EXPIRED,
                reason == Reason.EXPIRED ? "expired" : "deleted");
    }

    public int retire(long workspaceId, String dependency, @Nullable Long account) {
        bind(workspaceId);
        return retire(
                workspaceId,
                jdbc.query("""
                SELECT a.id,a.review_id,a.request_key FROM artifact a
                WHERE a.workspace_id=? AND EXISTS (
                  SELECT 1 FROM artifact_dependency d
                  WHERE d.workspace_id=a.workspace_id AND d.artifact_id=a.id AND d.source_key=?
                )
                AND (CAST(? AS bigint) IS NULL OR EXISTS (
                  SELECT 1 FROM artifact_dependency person
                  WHERE person.workspace_id=a.workspace_id AND person.artifact_id=a.id AND person.account_id=?
                ))
                """, Candidate::of, workspaceId, dependency, account, account),
                Reason.WITHDRAWN);
    }

    public int retirePerson(long workspaceId, @Nullable Long account, List<String> writers, List<UUID> frozen) {
        bind(workspaceId);
        return retire(
                workspaceId,
                jdbc.query(
                        """
                SELECT a.id,a.review_id,a.request_key FROM artifact a
                WHERE a.workspace_id=? AND a.id=ANY(?) AND EXISTS (
                  SELECT 1 FROM artifact_dependency d
                  WHERE d.workspace_id=a.workspace_id AND d.artifact_id=a.id
                    AND (d.account_id=? OR d.source_key=ANY(?))
                )
                """,
                        Candidate::of,
                        workspaceId,
                        new SqlArrayValue("uuid", frozen.toArray()),
                        account,
                        new SqlArrayValue("text", writers.toArray())),
                Reason.WITHDRAWN);
    }

    public void purge(long workspaceId) {
        bind(workspaceId);
        retire(
                workspaceId,
                jdbc.query(
                        "SELECT id,review_id,request_key FROM artifact WHERE workspace_id=? AND (metadata IS NOT NULL OR review_id IS NOT NULL)",
                        Candidate::of,
                        workspaceId),
                Reason.PURGED);
    }

    @Override
    public void retireDetails(long workspaceId, List<UUID> reviews) {
        bind(workspaceId);
        retire(
                workspaceId,
                jdbc.query("""
                SELECT id,review_id,request_key FROM artifact
                WHERE workspace_id=? AND review_id=ANY(?) AND metadata->>'authority'=?
                """, Candidate::of, workspaceId, new SqlArrayValue("uuid", reviews.toArray()), DETAIL),
                Reason.PURGED);
    }

    @Override
    public void retireRequests(long workspaceId, List<String> requests) {
        bind(workspaceId);
        retire(
                workspaceId,
                jdbc.query("""
                SELECT id,review_id,request_key FROM artifact
                WHERE workspace_id=? AND request_key=ANY(?) AND metadata IS NOT NULL
                """, Candidate::of, workspaceId, new SqlArrayValue("text", requests.toArray())),
                Reason.PURGED);
    }

    record Address(long workspaceId, UUID id) {}

    /**
     * Invalidate before any network call, including after a crash between PUT and publication.
     * The run repeats the write of a detail until it is published, so a pending detail waits for its expiry.
     */
    public List<Address> due(long workspaceId, int limit) {
        bind(workspaceId);
        var candidates = jdbc.query("""
                  SELECT id,request_key,CASE WHEN state='ready' THEN review_id END AS review_id FROM artifact
                  WHERE workspace_id=? AND erased_at IS NULL AND (state IN ('deleted','expired') OR expires_at<=now()
                    OR (state='pending' AND created_at<now()-interval '5 minutes'
                      AND metadata->>'authority' IS DISTINCT FROM ?))
                  ORDER BY expires_at,id LIMIT ?
                """, Candidate::of, workspaceId, DETAIL, limit);
        retire(workspaceId, candidates, Reason.EXPIRED);
        return candidates.stream().map(c -> new Address(workspaceId, c.id())).toList();
    }

    public void removed(Address address) {
        bind(address.workspaceId());
        jdbc.update("""
                UPDATE artifact SET erased_at=now()
                WHERE workspace_id=? AND id=? AND metadata IS NULL
                """, address.workspaceId(), address.id());
    }
}
