package de.tum.cit.aet.hephaestus.context.evidence.pin;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecordedScmWork;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The rows of {@link ArtifactRecords}, which binds the owner of each call before it. */
@Transactional(readOnly = true)
interface ArtifactRepository extends Repository<Artifact, Artifact.Key> {

    interface StoredRow extends CandidateRow {

        @Nullable
        Instant getExpiresAt();

        String getState();

        @Nullable
        String getObjectVersion();

        @Nullable
        String getMetadata();

        byte @Nullable [] getObjectKey();

        boolean getRetained();

        String[] getSources();

        Long[] getPeople();
    }

    interface ErasableRow extends StoredRow {
        String[] getMembers();
    }

    interface CandidateRow {
        UUID getId();

        @Nullable
        UUID getReviewId();

        String getRequestKey();
    }

    interface WorkRow {
        long getItemId();

        Instant getSince();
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
            @Nullable Instant expiresAt,
            String metadata,
            @Nullable UUID reviewId) {}

    /** What {@link RecordedScmWork} does not know. No look at a document was before Hephaestus stored it. */
    @NativeQuery("""
            SELECT work.item AS itemId, min(work.first) AS since FROM (
                SELECT i.id AS item, i.created_at AS first FROM item i
                WHERE i.workspace_id=:workspaceId AND i.id=ANY(CAST(:documents AS bigint[]))
                UNION ALL SELECT e.item_id, e.recorded_at FROM item_event e
                WHERE e.workspace_id=:workspaceId AND e.actor_user_id=ANY(CAST(:users AS bigint[]))
                UNION ALL SELECT i.id, v.captured_at FROM captured_version v
                    JOIN item i ON i.workspace_id=v.workspace_id AND i.submission_id=v.work_id
                WHERE v.workspace_id=:workspaceId AND v.account_id=:account
                UNION ALL SELECT shown.item, a.created_at FROM artifact a
                    CROSS JOIN LATERAL (
                        SELECT r.item_id AS item FROM review r WHERE r.workspace_id=a.workspace_id AND r.id=a.review_id
                        UNION SELECT CAST(f.address->'address'->>'item' AS bigint) FROM artifact_reference f
                        WHERE f.workspace_id=a.workspace_id AND f.artifact_id=a.id
                          AND jsonb_typeof(f.address->'address')='object') shown
                WHERE a.workspace_id=:workspaceId AND shown.item IS NOT NULL
                  AND EXISTS (SELECT 1 FROM artifact_dependency d
                    WHERE d.workspace_id=a.workspace_id AND d.artifact_id=a.id
                      AND (d.account_id=:account OR d.source_key=ANY(CAST(:writers AS text[]))))
            ) work GROUP BY work.item
            """)
    List<WorkRow> work(long workspaceId, @Nullable Long account, Long[] users, Long[] documents, String[] writers);

    String FIELDS = """
            SELECT a.id,a.request_key AS requestKey,a.expires_at AS expiresAt,a.state,a.object_version AS objectVersion,
              CAST(a.metadata AS text) AS metadata,a.review_id AS reviewId,a.object_key AS objectKey,
              EXISTS (SELECT FROM artifact_reference r WHERE r.workspace_id=a.workspace_id AND r.artifact_id=a.id) AS retained,
              ARRAY(SELECT d.source_key FROM artifact_dependency d
                    WHERE d.workspace_id=a.workspace_id AND d.artifact_id=a.id AND d.source_key IS NOT NULL
                      AND d.ordinal<""" + ArtifactDependency.FIRST_ADDED + """
                    ORDER BY d.ordinal) AS sources,
              ARRAY(SELECT d.account_id FROM artifact_dependency d
                    WHERE d.workspace_id=a.workspace_id AND d.artifact_id=a.id AND d.account_id IS NOT NULL
                      AND d.ordinal<0
                    ORDER BY d.ordinal DESC) AS people
            """;
    String FROM_WORKSPACE = " FROM artifact a WHERE a.workspace_id=:workspaceId ";
    String STORED = FIELDS + FROM_WORKSPACE;

    /** Deleting a case must still work when its stored content cannot be opened. */
    @NativeQuery("SELECT EXISTS(SELECT 1 FROM artifact WHERE workspace_id=:workspaceId AND request_key=:requestKey)")
    boolean hasRequest(@Param("workspaceId") long workspaceId, @Param("requestKey") String requestKey);

    @NativeQuery(STORED + " AND a.request_key=:requestKey")
    Optional<StoredRow> find(@Param("workspaceId") long workspaceId, @Param("requestKey") String requestKey);

    @NativeQuery("""
            SELECT a.id FROM artifact a
            WHERE a.workspace_id=:workspaceId AND a.metadata->'pin'->>'identity'=:identity
              AND a.metadata->'pin'->'excerpt' IS NULL
              AND a.state='ready' AND EXISTS (
                SELECT FROM artifact_reference r WHERE r.workspace_id=a.workspace_id AND r.artifact_id=a.id
                  AND r.owner_kind<>'SAVING')
            LIMIT 2
            """)
    List<UUID> version(long workspaceId, String identity);

    @NativeQuery("SELECT request_key FROM artifact WHERE workspace_id=:workspaceId AND id=:id")
    Optional<String> requestKey(@Param("workspaceId") long workspaceId, @Param("id") UUID id);

    @NativeQuery("""
            SELECT artifact_id AS artifactId,source_key AS sourceKey FROM artifact_dependency
            WHERE workspace_id=:workspaceId AND artifact_id=ANY(CAST(:ids AS uuid[])) AND source_key IS NOT NULL
            """)
    List<SourceRow> sources(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    @NativeQuery("""
            SELECT id FROM artifact WHERE workspace_id=:workspaceId AND id=:id AND state='ready'
            AND (expires_at IS NULL OR expires_at>clock_timestamp()) FOR SHARE
            """)
    Optional<UUID> lockReady(@Param("workspaceId") long workspaceId, @Param("id") UUID id);

    /** One statement makes the copy discoverable by all its contributors before the object write can start. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            WITH inserted AS (
                INSERT INTO artifact(workspace_id,id,request_key,state,created_at,expires_at,metadata,review_id,object_key,unreferenced_at)
                VALUES (:workspaceId,:#{#copy.id()},:#{#copy.requestKey()},
                        CASE WHEN CAST(:#{#copy.metadata()} AS jsonb)->'pin'->>'ciphertext' IS NULL
                             THEN 'pending' ELSE 'ready' END, now(),:#{#copy.expiresAt()},
                        CAST(:#{#copy.metadata()} AS jsonb),CAST(:#{#copy.reviewId()} AS uuid),:sealed,now())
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
            @Param("sealed") byte[] sealed,
            @Param("sources") String[] sources,
            @Param("accounts") Long[] accounts);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            UPDATE artifact SET unreferenced_at=NULL WHERE workspace_id=:workspaceId AND id=:id AND state='ready'
            """)
    int retain(@Param("workspaceId") long workspaceId, @Param("id") UUID id);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            INSERT INTO artifact_trace(workspace_id,owner_id,ended_at)
            VALUES (:workspaceId,:owner,now())
            ON CONFLICT (workspace_id,owner_id) DO NOTHING
            """)
    void endTrace(@Param("workspaceId") long workspaceId, @Param("owner") UUID owner);

    /**
     * A cancellation can precede the first provider response. Keep one end time for the owner, even then.
     * The sweep holds the exclusive copy fence. Each read holds the shared fence until its reference commits.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @NativeQuery("""
            WITH due AS (
                SELECT owner_id FROM artifact_trace
                WHERE workspace_id=:workspaceId AND ended_at<=:cutoff
                ORDER BY ended_at,owner_id LIMIT :limit FOR UPDATE
            ), expired AS (
                DELETE FROM artifact_trace t USING due
                WHERE t.workspace_id=:workspaceId AND t.owner_id=due.owner_id
                RETURNING t.owner_id
            )
            SELECT count(*) FROM expired
            CROSS JOIN LATERAL public.release_artifacts(:workspaceId,'TRACE',expired.owner_id)
            """)
    int releaseEndedTraces(
            @Param("workspaceId") long workspaceId, @Param("cutoff") Instant cutoff, @Param("limit") int limit);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            UPDATE artifact_reference SET owner_kind='CASE'
            WHERE workspace_id=:workspaceId AND owner_kind='SAVING' AND owner_id=:owner
            """)
    int commitCase(long workspaceId, UUID owner);

    @NativeQuery("""
            SELECT DISTINCT owner_id FROM artifact_reference
            WHERE workspace_id=:workspaceId AND owner_kind='SAVING' ORDER BY owner_id LIMIT :limit
            """)
    List<UUID> abandonedCases(long workspaceId, int limit);

    /** Copy only the references of the verified inputs, never the text or the trace deadline. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            INSERT INTO artifact_reference(workspace_id,artifact_id,owner_kind,owner_id,authority,read_at,address)
            SELECT workspace_id,artifact_id,:kind,:owner,:authority,read_at,address
            FROM artifact_reference WHERE workspace_id=:workspaceId AND owner_kind='TRACE' AND owner_id=:review
              AND artifact_id=ANY(CAST(:parts AS uuid[]))
            """)
    int keepInputs(
            @Param("workspaceId") long workspaceId,
            @Param("review") UUID review,
            @Param("kind") String kind,
            @Param("owner") UUID owner,
            @Param("authority") String authority,
            @Param("parts") UUID[] parts);

    interface FirstRead {
        UUID getCheckId();

        Instant getReadAt();
    }

    @NativeQuery("""
            SELECT owner_id AS "checkId", min(read_at) AS "readAt"
            FROM artifact_reference
            WHERE workspace_id=:workspaceId AND owner_kind='CHECK' AND owner_id=ANY(CAST(:checks AS uuid[]))
            GROUP BY owner_id
            """)
    List<FirstRead> times(@Param("workspaceId") long workspaceId, @Param("checks") UUID[] checks);

    @NativeQuery("""
            SELECT artifact_id FROM artifact_reference
            WHERE workspace_id=:workspaceId AND owner_kind='CHECK' AND owner_id=:checkId
            """)
    List<UUID> receipts(@Param("workspaceId") long workspaceId, @Param("checkId") UUID checkId);

    /** Serialize the decision about a first read, never object I/O. */
    @NativeQuery("""
            SELECT true FROM pg_advisory_xact_lock(
              hashtextextended('part-read:' || CAST(:workspaceId AS text) || ':' || :authority, 0))
            """)
    boolean lockReader(@Param("workspaceId") long workspaceId, @Param("authority") String authority);

    @NativeQuery("""
            SELECT CAST(jsonb_build_object('object',artifact_id,'address',address->'address') AS text)
            FROM artifact_reference
            WHERE workspace_id=:workspaceId AND authority=:authority
              AND CASE WHEN jsonb_typeof(address->'address')='object' THEN
                     (address->'address') - 'version' = CAST(:address AS jsonb) - 'version' ELSE false END
            LIMIT 2
            """)
    List<String> previous(
            @Param("workspaceId") long workspaceId,
            @Param("authority") String authority,
            @Param("address") String address);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            INSERT INTO artifact_reference(workspace_id,artifact_id,owner_kind,owner_id,authority,read_at,address,connection_id,item_id)
            VALUES (:workspaceId,:object,:kind,:owner,:authority,now(),CAST(:address AS jsonb),:connectionId,
                    CASE WHEN :kind='WORK' THEN CAST(CAST(:address AS jsonb)->'address'->>'item' AS bigint) END)
            ON CONFLICT (workspace_id,artifact_id,owner_kind,owner_id)
            DO UPDATE SET address=excluded.address
            WHERE artifact_reference.authority=excluded.authority AND artifact_reference.address->'address'=excluded.address->'address'
            """)
    int recordRead(
            @Param("workspaceId") long workspaceId,
            @Param("object") UUID object,
            @Param("kind") String kind,
            @Param("owner") UUID owner,
            @Param("authority") String authority,
            @Param("address") String address,
            @Param("connectionId") @Nullable Long connectionId);

    @Transactional(propagation = Propagation.MANDATORY)
    @NativeQuery("SELECT true FROM public.release_artifacts(:workspaceId,:kind,:owner)")
    boolean release(@Param("workspaceId") long workspaceId, @Param("kind") String kind, @Param("owner") UUID owner);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            UPDATE artifact a SET unreferenced_at=now() WHERE a.workspace_id=:workspaceId
              AND a.id=ANY(CAST(:ids AS uuid[])) AND NOT EXISTS (
                SELECT 1 FROM artifact_reference r WHERE r.workspace_id=a.workspace_id AND r.artifact_id=a.id)
            """)
    int unreferenced(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    @NativeQuery("""
            SELECT CAST(jsonb_build_object('object',artifact_id,'address',address->'address') AS text)
            FROM artifact_reference WHERE workspace_id=:workspaceId AND authority=:authority ORDER BY read_at,artifact_id
            """)
    List<String> reads(@Param("workspaceId") long workspaceId, @Param("authority") String authority);

    @NativeQuery("""
            SELECT artifact_id FROM artifact_reference
            WHERE workspace_id=:workspaceId AND owner_kind=:kind AND owner_id=:owner
              AND jsonb_typeof(address->'address')='object'
            """)
    List<UUID> opened(@Param("workspaceId") long workspaceId, @Param("kind") String kind, @Param("owner") UUID owner);

    @NativeQuery("""
            SELECT DISTINCT CAST(jsonb_build_object('object',a.id,'connectionId',r.address->'connectionId',
                       'address',r.address->'address','identity',a.metadata->'pin'->>'identity') AS text)
            FROM artifact a JOIN artifact_reference r ON r.workspace_id=a.workspace_id AND r.artifact_id=a.id
            WHERE a.workspace_id=:workspaceId AND a.id=ANY(CAST(:ids AS uuid[]))
              AND a.state='ready' AND a.metadata->>'authority'='part'
            """)
    List<String> projections(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /** Adds people to the copy whom it does not name yet. */
    @Transactional(propagation = Propagation.MANDATORY)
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
            SELECT DISTINCT d.source_key AS sourceKey,d.account_id AS accountId FROM artifact_dependency d
            JOIN artifact a ON a.workspace_id=d.workspace_id AND a.id=d.artifact_id
            WHERE d.workspace_id=:workspaceId AND d.artifact_id=ANY(CAST(:ids AS uuid[]))
              AND (a.metadata->>'authority'='part' OR d.ordinal>=""" + ArtifactDependency.FIRST_ADDED + ")")
    List<AddedRow> added(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            UPDATE artifact SET state='ready',object_version=:version
            WHERE workspace_id=:workspaceId AND id=:id AND state='pending' AND object_key IS NOT NULL AND (expires_at IS NULL OR expires_at>clock_timestamp())
            """)
    int publish(@Param("workspaceId") long workspaceId, @Param("id") UUID id, @Param("version") String version);

    /** An expired copy that a review names keeps its people and its link, so that its removal can still be told. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            WITH due AS (
              SELECT workspace_id,id,(:expired AND state='ready' AND review_id IS NOT NULL) AS keep_link
              FROM artifact WHERE workspace_id=:workspaceId AND id=ANY(CAST(:ids AS uuid[]))
              AND (metadata IS NOT NULL OR (NOT :expired AND review_id IS NOT NULL))
              ORDER BY id FOR UPDATE
            ), detached AS (
              DELETE FROM artifact_reference r USING due
              WHERE r.workspace_id=due.workspace_id AND r.artifact_id=due.id
            ), removed AS (
              DELETE FROM artifact_dependency d USING due
              WHERE NOT due.keep_link AND d.workspace_id=due.workspace_id AND d.artifact_id=due.id
            )
            UPDATE artifact a SET state=CASE WHEN :expired THEN 'expired' ELSE 'deleted' END,
                   metadata=NULL,object_version=NULL,object_key=NULL,
                   erased_at=CASE WHEN a.metadata->'pin'->>'ciphertext' IS NOT NULL THEN now() ELSE a.erased_at END,
                   request_key=CASE WHEN :expired AND a.metadata->>'authority' IN ('part','inventory','receipt')
                                    THEN CAST(a.id AS text) ELSE a.request_key END,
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
                OR (state='ready' AND expires_at IS NULL AND unreferenced_at<=now()-interval '1 day'
                    AND NOT EXISTS (SELECT 1 FROM artifact_reference r
                        WHERE r.workspace_id=artifact.workspace_id AND r.artifact_id=artifact.id))
                OR (state='pending' AND created_at<now()-interval '5 minutes'))
            ORDER BY expires_at,id LIMIT :limit
            """)
    List<CandidateRow> due(@Param("workspaceId") long workspaceId, @Param("limit") int limit);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            UPDATE artifact SET erased_at=now()
            WHERE workspace_id=:workspaceId AND id=:id AND metadata IS NULL
            """)
    int removed(@Param("workspaceId") long workspaceId, @Param("id") UUID id);

    @NativeQuery(FIELDS + """
              ,ARRAY(SELECT DISTINCT r.address->'address'->>'partKey' FROM artifact_reference r
                     WHERE r.workspace_id=a.workspace_id AND r.artifact_id=a.id
                       AND r.address->'address'->>'partKey' IS NOT NULL) AS members
            """ + FROM_WORKSPACE + """
              AND a.id>CAST(:after AS uuid) AND a.state='ready'
              AND (a.expires_at IS NULL OR a.expires_at>clock_timestamp())
              AND (a.metadata->>'authority' IN ('part','run-detail','receipt','inventory') OR
                   a.metadata->'pin'->'manifest'->>'id'=CAST(a.id AS text))
              AND :own = EXISTS (SELECT 1 FROM artifact_dependency writer
                    WHERE writer.workspace_id=:workspaceId AND writer.artifact_id=a.id
                      AND writer.source_key=ANY(CAST(:writers AS text[])))
            ORDER BY a.id LIMIT 100
            """)
    List<ErasableRow> page(
            @Param("workspaceId") long workspaceId,
            @Param("after") UUID after,
            @Param("writers") String[] writers,
            @Param("own") boolean own);

    @NativeQuery("""
            SELECT id,request_key AS requestKey,review_id AS reviewId FROM artifact
            WHERE workspace_id=:workspaceId AND (id=:id OR metadata->'pin'->'manifest'->>'id'=CAST(:id AS text))
            """)
    List<CandidateRow> family(@Param("workspaceId") long workspaceId, @Param("id") UUID id);

    @NativeQuery("""
            SELECT owner_id FROM artifact_reference
            WHERE workspace_id=:workspaceId AND artifact_id=:id AND owner_kind=:kind
            """)
    List<UUID> owners(@Param("workspaceId") long workspaceId, @Param("id") UUID id, @Param("kind") String kind);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            INSERT INTO artifact_reference(workspace_id,artifact_id,owner_kind,owner_id,authority,read_at,address,connection_id,item_id)
            SELECT workspace_id,:replacement,owner_kind,owner_id,authority,read_at,address,connection_id,item_id FROM artifact_reference
            WHERE workspace_id=:workspaceId AND artifact_id=:id AND owner_kind IN ('WORK','CASE')
            ON CONFLICT (workspace_id,artifact_id,owner_kind,owner_id) DO NOTHING
            """)
    int move(@Param("workspaceId") long workspaceId, @Param("id") UUID id, @Param("replacement") UUID replacement);

    interface KeyRow {
        UUID getId();

        byte[] getObjectKey();
    }

    @NativeQuery("""
            SELECT id,object_key AS objectKey FROM artifact
            WHERE workspace_id=:workspaceId AND object_key IS NOT NULL AND id>:after
            ORDER BY id LIMIT 256 FOR UPDATE
            """)
    List<KeyRow> lockKeys(@Param("workspaceId") long workspaceId, @Param("after") UUID after);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery(
            "UPDATE artifact SET object_key=:sealed WHERE workspace_id=:workspaceId AND id=:id AND object_key IS NOT NULL")
    int reseal(@Param("workspaceId") long workspaceId, @Param("id") UUID id, @Param("sealed") byte[] sealed);
}
