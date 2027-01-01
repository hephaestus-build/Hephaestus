package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project;

import de.tum.cit.aet.hephaestus.context.queries.workspace.MonitoredReadersProof;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** Who reads the connected projects. {@link ProjectReaders} is the only reader. */
@Transactional(readOnly = true)
interface ProjectReaderQueries extends Repository<ConnectedProject, Long> {

    interface AvailableRow {
        long getId();

        long getNativeId();

        boolean getConfirmedPublic();

        long getConnectionId();

        long getGeneration();

        @Nullable
        Instant getPublicAt();

        @Nullable
        Instant getReadersAt();
    }

    /** {@code PublicRepositoryVisibility} has the rule for how recent a confirmation must be. */
    @NativeQuery("""
            SELECT m.id AS "id", m.native_id AS "nativeId", m.connection_id AS "connectionId",
                m.proof_generation AS "generation", m.repository_visibility_confirmed_at AS "publicAt",
                m.readers_synced_at AS "readersAt",
                coalesce(m.repository_visibility_confirmed_at = m.public_observation_at
                    AND m.repository_visibility_confirmed_at > statement_timestamp() - make_interval(secs => :maxAgeSeconds)
                    AND m.repository_visibility_confirmed_at <= statement_timestamp(), false) AS "confirmedPublic"
            FROM gitlab.connected_project m
            JOIN gitlab.project_proof proof ON proof.monitor_id = m.id AND proof.workspace_id = m.workspace_id
            WHERE m.workspace_id = :workspaceId AND m.unavailable_since IS NULL AND proof.is_current
            """)
    List<AvailableRow> findAvailable(
            @Param("workspaceId") long workspaceId, @Param("maxAgeSeconds") double maxAgeSeconds);

    /** The transaction must have bound the workspace, or row security hides every reader. */
    @NativeQuery("""
            SELECT m.id FROM gitlab.connected_project m
            JOIN gitlab.project_proof proof ON proof.monitor_id = m.id
            JOIN gitlab.project_access r ON r.connected_project_id = m.id AND r.workspace_id = m.workspace_id
            WHERE m.workspace_id = :workspaceId AND m.id IN (:monitors) AND m.unavailable_since IS NULL
              AND proof.visibility_class = 'RESTRICTED' AND proof.proof_state = 'PROVEN'
              AND m.readers_synced_at > statement_timestamp() - make_interval(secs => :maxAgeSeconds)
              AND m.readers_synced_at <= statement_timestamp()
              AND r.server_id = :serverId AND r.reader_native_id IN (:readers)
            GROUP BY m.id HAVING count(*) = :readerCount
            """)
    List<Long> findListingEveryReader(
            @Param("workspaceId") long workspaceId,
            @Param("serverId") long serverId,
            @Param("monitors") Collection<Long> monitors,
            @Param("readers") Collection<Long> readers,
            @Param("readerCount") int readerCount,
            @Param("maxAgeSeconds") double maxAgeSeconds);

    /**
     * The projects where GitLab gives every reader Reporter or more. A row of unknown origin proves nothing here: no list
     * has said yet what gave the access, so it can stand for a group that the person left.
     */
    @WorkspaceAgnostic("RepositoryReadAccess passes project ids that it took from the workspace's connected projects")
    @NativeQuery("""
            SELECT m.project_id FROM gitlab.project_member m JOIN public.provider_user u ON u.id = m.user_id
            WHERE m.project_id IN (:projectIds) AND u.server_id = :serverId AND u.native_number IN (:readers)
              AND m.origin <> 'UNKNOWN' AND m.access_level IN ('REPORTER', 'DEVELOPER', 'MAINTAINER', 'OWNER')
            GROUP BY m.project_id HAVING count(DISTINCT u.native_number) = :readerCount
            """)
    List<Long> findReadByEveryMember(
            @Param("projectIds") Collection<Long> projectIds,
            @Param("serverId") long serverId,
            @Param("readers") Collection<Long> readers,
            @Param("readerCount") int readerCount);

    @WorkspaceAgnostic(
            "Bounded by the connected projects: one row with the proof of each, for the instance-wide operator gauges,"
                    + " which expose only counts and the longest wait")
    @NativeQuery("""
            SELECT m.workspace_id, m.connection_id, m.path_with_namespace, proof.visibility_class, proof.proof_state,
                proof.proof_reason, proof.proof_changed_at, proof.readers_synced_at
            FROM gitlab.connected_project m JOIN gitlab.project_proof proof ON proof.monitor_id = m.id
            """)
    List<MonitoredReadersProof> findProofs();

    @NativeQuery("SELECT gitlab.settle_project_proofs(:workspaceId, NULL, :connectionId)")
    int settleProofs(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);
}
