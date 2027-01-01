package de.tum.cit.aet.hephaestus.work.evidence.pin;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The rows of {@link ArtifactRecords}, which binds the owner of each call before it. */
interface ArtifactRepository extends Repository<Artifact, Artifact.Key> {

    interface StoredRow {
        UUID getId();

        Instant getExpiresAt();

        String getState();

        @Nullable
        String getObjectVersion();

        @Nullable
        String getMetadata();

        @Nullable
        UUID getReviewId();

        byte @Nullable [] getObjectKey();

        String[] getSources();

        Long[] getPeople();
    }

    interface CandidateRow {
        UUID getId();

        @Nullable
        UUID getReviewId();

        String getRequestKey();
    }

    interface SourceRow {
        UUID getArtifactId();

        String getSourceKey();
    }

    interface AddedRow {
        @Nullable
        String getSourceKey();

        @Nullable
        Long getAccountId();
    }

    @SuppressWarnings("ArrayRecordComponent") // The byte array is a PostgreSQL parameter for a single insert.
    record Reservation(
            UUID id,
            String requestKey,
            Instant expiresAt,
            String metadata,
            @Nullable UUID reviewId,
            byte[] objectKey,
            boolean receipt) {}

    @NativeQuery("""
            SELECT a.id,a.expires_at AS expiresAt,a.state,a.object_version AS objectVersion,
              CAST(a.metadata AS text) AS metadata,a.review_id AS reviewId,a.object_key AS objectKey,
              ARRAY(SELECT d.source_key FROM artifact_dependency d
                    WHERE d.workspace_id=a.workspace_id AND d.artifact_id=a.id AND d.source_key IS NOT NULL
                      AND d.ordinal<""" + ArtifactDependency.FIRST_ADDED + """
                    ORDER BY d.ordinal) AS sources,
              ARRAY(SELECT d.account_id FROM artifact_dependency d
                    WHERE d.workspace_id=a.workspace_id AND d.artifact_id=a.id AND d.account_id IS NOT NULL
                      AND d.ordinal<0
                    ORDER BY d.ordinal DESC) AS people
            FROM artifact a WHERE a.workspace_id=:workspaceId AND a.request_key=:requestKey
            """)
    Optional<StoredRow> find(@Param("workspaceId") long workspaceId, @Param("requestKey") String requestKey);

    @NativeQuery("SELECT request_key FROM artifact WHERE workspace_id=:workspaceId AND id=:id")
    Optional<String> requestKey(@Param("workspaceId") long workspaceId, @Param("id") UUID id);

    @NativeQuery("""
            SELECT artifact_id AS artifactId,source_key AS sourceKey FROM artifact_dependency
            WHERE workspace_id=:workspaceId AND artifact_id=ANY(CAST(:ids AS uuid[])) AND source_key IS NOT NULL
            """)
    List<SourceRow> sources(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    @NativeQuery("""
            SELECT id FROM artifact WHERE workspace_id=:workspaceId AND id=:id AND state='ready'
            AND expires_at>clock_timestamp() FOR SHARE
            """)
    Optional<UUID> lockReady(@Param("workspaceId") long workspaceId, @Param("id") UUID id);

    /** One statement makes the copy discoverable by all its contributors before the object write can start. */
    @Modifying
    @NativeQuery("""
            WITH inserted AS (
                INSERT INTO artifact(workspace_id,id,request_key,state,created_at,expires_at,metadata,review_id,object_key)
                VALUES (:workspaceId,:#{#copy.id()},:#{#copy.requestKey()},
                        CASE WHEN :#{#copy.receipt()} THEN 'ready' ELSE 'pending' END,now(),:#{#copy.expiresAt()},
                        CAST(:#{#copy.metadata()} AS jsonb),CAST(:#{#copy.reviewId()} AS uuid),:#{#copy.objectKey()})
                ON CONFLICT (workspace_id,request_key) DO NOTHING
                RETURNING workspace_id,id
            )
            INSERT INTO artifact_dependency(workspace_id,artifact_id,ordinal,source_key,account_id)
            SELECT i.workspace_id,i.id,s.n,s.source_key,NULL
            FROM inserted i CROSS JOIN unnest(CAST(:sources AS text[])) WITH ORDINALITY s(source_key,n)
            UNION ALL
            SELECT i.workspace_id,i.id,-p.n,NULL,p.account_id
            FROM inserted i CROSS JOIN unnest(CAST(:accounts AS bigint[])) WITH ORDINALITY p(account_id,n)
            """)
    int reserve(
            @Param("workspaceId") long workspaceId,
            @Param("copy") Reservation copy,
            @Param("sources") String[] sources,
            @Param("accounts") Long[] accounts);

    @NativeQuery("""
            SELECT CAST(metadata->'pin' AS text) FROM artifact WHERE workspace_id=:workspaceId
              AND state='ready' AND metadata->>'authority'=:authority AND expires_at>clock_timestamp()
            ORDER BY created_at,id
            """)
    List<String> reads(@Param("workspaceId") long workspaceId, @Param("authority") String authority);

    /** Adds people to the copy whom it does not name yet. */
    @Modifying
    @NativeQuery("""
            INSERT INTO artifact_dependency(workspace_id,artifact_id,ordinal,source_key,account_id)
            SELECT a.workspace_id,a.id,row_number() OVER (ORDER BY p.source_key,p.account_id)
                +GREATEST(""" + (ArtifactDependency.FIRST_ADDED - 1) + """
            ,(SELECT max(d.ordinal) FROM artifact_dependency d
                    WHERE d.workspace_id=a.workspace_id AND d.artifact_id=a.id)),p.source_key,p.account_id
            FROM artifact a CROSS JOIN (
              SELECT DISTINCT source_key,CAST(NULL AS bigint) AS account_id
              FROM unnest(CAST(:writers AS text[])) w(source_key)
              UNION ALL
              SELECT DISTINCT NULL,account_id FROM unnest(CAST(:accounts AS bigint[])) w(account_id)
            ) p
            WHERE a.workspace_id=:workspaceId AND a.id=:id AND a.metadata IS NOT NULL AND NOT EXISTS (
              SELECT 1 FROM artifact_dependency d WHERE d.workspace_id=a.workspace_id AND d.artifact_id=a.id
                AND (d.source_key=p.source_key OR d.account_id=p.account_id))
            """)
    int addPeople(
            @Param("workspaceId") long workspaceId,
            @Param("id") UUID id,
            @Param("writers") String[] writers,
            @Param("accounts") Long[] accounts);

    @NativeQuery("""
            SELECT source_key AS sourceKey,account_id AS accountId FROM artifact_dependency
            WHERE workspace_id=:workspaceId AND artifact_id=ANY(CAST(:ids AS uuid[]))
              AND ordinal>=""" + ArtifactDependency.FIRST_ADDED)
    List<AddedRow> added(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    @Modifying
    @NativeQuery("""
            UPDATE artifact SET state='ready',object_version=:version
            WHERE workspace_id=:workspaceId AND id=:id AND state='pending' AND object_key IS NOT NULL AND expires_at>clock_timestamp()
            """)
    int publish(@Param("workspaceId") long workspaceId, @Param("id") UUID id, @Param("version") String version);

    /** An expired copy that a review names keeps its people and its link, so that its removal can still be told. */
    @Modifying
    @NativeQuery("""
            WITH due AS (
              SELECT workspace_id,id,(:expired AND state='ready' AND review_id IS NOT NULL) AS keep_link
              FROM artifact WHERE workspace_id=:workspaceId AND id=ANY(CAST(:ids AS uuid[]))
              AND (metadata IS NOT NULL OR (NOT :expired AND review_id IS NOT NULL))
              ORDER BY id FOR UPDATE
            ), removed AS (
              DELETE FROM artifact_dependency d USING due
              WHERE NOT due.keep_link AND d.workspace_id=due.workspace_id AND d.artifact_id=due.id
            )
            UPDATE artifact a SET state=CASE WHEN :expired THEN 'expired' ELSE 'deleted' END,
                   erased_at=CASE WHEN a.object_version IS NULL AND a.state='ready' THEN now() ELSE a.erased_at END,
                   metadata=NULL,object_version=NULL,object_key=NULL,
                   review_id=CASE WHEN due.keep_link THEN a.review_id END
            FROM due WHERE a.workspace_id=due.workspace_id AND a.id=due.id
            """)
    int retire(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids, @Param("expired") boolean expired);

    @NativeQuery("""
            SELECT a.id,a.review_id AS reviewId,a.request_key AS requestKey FROM artifact a
            WHERE a.workspace_id=:workspaceId AND EXISTS (
              SELECT 1 FROM artifact_dependency d
              WHERE d.workspace_id=a.workspace_id AND d.artifact_id=a.id AND d.source_key=:source
            )
            AND (CAST(:account AS bigint) IS NULL OR EXISTS (
              SELECT 1 FROM artifact_dependency person
              WHERE person.workspace_id=a.workspace_id AND person.artifact_id=a.id
                AND person.account_id=CAST(:account AS bigint)
            ))
            """)
    List<CandidateRow> ofSource(
            @Param("workspaceId") long workspaceId,
            @Param("source") String source,
            @Param("account") @Nullable Long account);

    @NativeQuery("""
            SELECT a.id,a.review_id AS reviewId,a.request_key AS requestKey FROM artifact a
            WHERE a.workspace_id=:workspaceId AND a.id=ANY(CAST(:ids AS uuid[])) AND EXISTS (
              SELECT 1 FROM artifact_dependency d
              WHERE d.workspace_id=a.workspace_id AND d.artifact_id=a.id
                AND (d.account_id=CAST(:account AS bigint) OR d.source_key=ANY(CAST(:writers AS text[])))
            )
            """)
    List<CandidateRow> ofPerson(
            @Param("workspaceId") long workspaceId,
            @Param("ids") UUID[] ids,
            @Param("account") @Nullable Long account,
            @Param("writers") String[] writers);

    @NativeQuery("""
            SELECT id,review_id AS reviewId,request_key AS requestKey FROM artifact
            WHERE workspace_id=:workspaceId AND (metadata IS NOT NULL OR review_id IS NOT NULL)
            """)
    List<CandidateRow> ofWorkspace(@Param("workspaceId") long workspaceId);

    @NativeQuery("""
            SELECT id,review_id AS reviewId,request_key AS requestKey FROM artifact
            WHERE workspace_id=:workspaceId AND review_id=ANY(CAST(:reviews AS uuid[]))
              AND (CAST(:authority AS text) IS NULL OR metadata->>'authority'=:authority)
            """)
    List<CandidateRow> ofReviews(
            @Param("workspaceId") long workspaceId,
            @Param("reviews") UUID[] reviews,
            @Nullable @Param("authority") String authority);

    @NativeQuery("""
            SELECT id,review_id AS reviewId,request_key AS requestKey FROM artifact
            WHERE workspace_id=:workspaceId AND request_key=ANY(CAST(:requests AS text[])) AND metadata IS NOT NULL
            """)
    List<CandidateRow> ofRequests(@Param("workspaceId") long workspaceId, @Param("requests") String[] requests);

    /** The run repeats the write of a detail until it is published, so a pending detail waits for its expiry. */
    @NativeQuery("""
            SELECT id,request_key AS requestKey,CASE WHEN state='ready' THEN review_id END AS reviewId FROM artifact
            WHERE workspace_id=:workspaceId AND erased_at IS NULL
              AND (state IN ('deleted','expired') OR expires_at<=now()
                OR (state='pending' AND created_at<now()-interval '5 minutes'
                  AND metadata->>'authority' IS DISTINCT FROM :detail))
            ORDER BY expires_at,id LIMIT :limit
            """)
    List<CandidateRow> due(
            @Param("workspaceId") long workspaceId, @Param("detail") String detail, @Param("limit") int limit);

    @Modifying
    @NativeQuery("""
            UPDATE artifact SET erased_at=now()
            WHERE workspace_id=:workspaceId AND id=:id AND metadata IS NULL
            """)
    int removed(@Param("workspaceId") long workspaceId, @Param("id") UUID id);
}
