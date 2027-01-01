package de.tum.cit.aet.hephaestus.work.integrations.gitlab.project;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The projects that a workspace takes from GitLab. Every read names the workspace. */
@Transactional(readOnly = true)
public interface ConnectedProjectRepository extends JpaRepository<ConnectedProject, Long> {
    List<ConnectedProject> findAllByWorkspaceId(long workspaceId);

    List<ConnectedProject> findAllByWorkspaceIdAndConnectionId(long workspaceId, long connectionId);

    Optional<ConnectedProject> findByWorkspaceIdAndId(long workspaceId, long id);

    Optional<ConnectedProject> findByWorkspaceIdAndConnectionIdAndNativeId(
            long workspaceId, long connectionId, long nativeId);

    /** The workspace's row for a stored project, while it names the path at which GitLab last reported the project. */
    @Query("""
            SELECT c.id FROM ConnectedProject c JOIN Project p ON p.providerId = c.providerId AND p.nativeId = c.nativeId
                AND p.pathWithNamespace = c.pathWithNamespace
            WHERE c.workspaceId = :workspaceId AND c.connectionId = :connectionId AND p.id = :projectId
            """)
    Optional<Long> findIdCovering(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("projectId") long projectId);

    /** The stored projects that this connection covers at the path that GitLab reported last. */
    @Query("""
            SELECT p FROM ConnectedProject c JOIN Project p ON p.providerId = c.providerId AND p.nativeId = c.nativeId
                AND p.pathWithNamespace = c.pathWithNamespace
            WHERE c.workspaceId = :workspaceId AND c.connectionId = :connectionId ORDER BY p.pathWithNamespace
            """)
    List<Project> findProjects(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    /**
     * Puts the stored work of the project that lacks its title, or the words of a note, on the list that the next sync
     * reads by number. A sync by time does not name it, because it did not change at GitLab.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            INSERT INTO gitlab.item_retry (workspace_id, connected_project_id, kind, iid, last_attempt_at)
            SELECT c.workspace_id, c.id, w.kind, w.iid, CAST('epoch' AS timestamptz)
            FROM gitlab.connected_project c
            JOIN gitlab.project p ON p.provider_id = c.provider_id AND p.native_id = c.native_id
            JOIN (SELECT i.project_id, 'ISSUE' AS kind, i.iid FROM gitlab.issue i
                  WHERE i.deleted_at IS NULL AND NOT i.authored_text_erased AND (i.title IS NULL OR EXISTS (
                      SELECT FROM gitlab.note n WHERE n.issue_id = i.id AND n.body IS NULL AND NOT n.authored_text_erased))
                  UNION ALL
                  SELECT m.project_id, 'MERGE_REQUEST', m.iid FROM gitlab.merge_request m
                  WHERE m.deleted_at IS NULL AND NOT m.authored_text_erased AND (m.title IS NULL OR EXISTS (
                      SELECT FROM gitlab.note n WHERE n.merge_request_id = m.id AND n.body IS NULL
                          AND NOT n.authored_text_erased))) w ON w.project_id = p.id
            WHERE c.workspace_id = :workspaceId AND c.id = :id
            ON CONFLICT DO NOTHING
            """)
    void readIncompleteWorkFirst(@Param("workspaceId") long workspaceId, @Param("id") long id);

    boolean existsByWorkspaceIdAndConnectionIdAndNativeId(long workspaceId, long connectionId, long nativeId);

    Optional<ConnectedProject> findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
            long workspaceId, long connectionId, String pathWithNamespace);

    /** The projects of this connection while it is the current source of its server. */
    @NativeQuery("""
            SELECT m.* FROM gitlab.connected_project m
            JOIN public.workspace_source_provider s USING (workspace_id, connection_id, provider_id)
            WHERE m.workspace_id = :workspaceId AND m.connection_id = :connectionId
            """)
    List<ConnectedProject> findActive(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    interface KeptRow {
        long getItemId();

        long getProjectId();

        long getNativeId();

        String getPath();

        String getServerUrl();
    }

    /** The projects whose work the workspace keeps on this current source though it no longer takes them from it. */
    @NativeQuery("""
            SELECT i.id AS item_id, p.id AS project_id, p.native_id, p.path_with_namespace AS path, server.server_url
            FROM public.item_connection c
            JOIN public.item i ON i.workspace_id = c.workspace_id AND i.id = c.item_id
            JOIN gitlab.project p ON p.provider_id=i.server_id AND CAST(p.native_id AS text)=i.native_id
            JOIN public.integration_server_view server ON server.id = p.provider_id
            JOIN public.workspace_source_provider s ON s.workspace_id = c.workspace_id
                AND s.connection_id = c.connection_id AND s.provider_id = p.provider_id
            WHERE c.workspace_id = :workspaceId AND c.connection_id = :connectionId
                AND i.kind='gitlab.project' AND c.parent_item_id IS NULL
                AND i.removed_at IS NULL
                AND NOT EXISTS (SELECT FROM gitlab.connected_project m WHERE m.workspace_id = c.workspace_id
                    AND m.connection_id = c.connection_id AND m.provider_id = p.provider_id
                    AND m.native_id = p.native_id)
            ORDER BY p.path_with_namespace, i.id
            """)
    List<KeptRow> findKept(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    @WorkspaceAgnostic("A correction of a commit reaches every workspace that connects its project, by GitLab's id")
    @NativeQuery("""
            SELECT m.* FROM gitlab.connected_project m
            JOIN public.workspace_source_provider s USING (workspace_id, connection_id, provider_id)
            WHERE m.provider_id = :providerId AND m.native_id IN (:nativeIds)
            """)
    List<ConnectedProject> findActiveByNativeIds(
            @Param("providerId") long providerId, @Param("nativeIds") Collection<Long> nativeIds);

    interface CoveredRow {
        long getConnectedProjectId();

        long getConnectionId();

        long getId();

        long getNativeId();

        long getProviderId();

        String getPath();

        @Nullable
        String getDefaultBranch();

        @Nullable
        String getVisibility();

        @Nullable
        Instant getReadersListedAt();

        @Nullable
        String getIssuesAccess();

        @Nullable
        String getMergeRequestsAccess();

        @Nullable
        String getRepositoryAccess();

        @Nullable
        Instant getFeatureAccessReadAt();
    }

    /** The stored projects that the workspace's current sources cover at the path that GitLab reported last. */
    @NativeQuery("""
            SELECT m.id AS "connectedProjectId", m.connection_id AS "connectionId", p.id AS "id",
                p.native_id AS "nativeId", p.provider_id AS "providerId", p.path_with_namespace AS "path",
                p.default_branch AS "defaultBranch", p.visibility AS "visibility",
                p.readers_listed_at AS "readersListedAt", p.issues_access AS "issuesAccess",
                p.merge_requests_access AS "mergeRequestsAccess", p.repository_access AS "repositoryAccess",
                p.feature_access_read_at AS "featureAccessReadAt"
            FROM gitlab.connected_project m
            JOIN public.workspace_source_provider s USING (workspace_id, connection_id, provider_id)
            JOIN gitlab.project p ON p.provider_id = m.provider_id AND p.native_id = m.native_id
                AND p.path_with_namespace = m.path_with_namespace
            WHERE m.workspace_id = :workspaceId
            """)
    List<CoveredRow> findCovered(@Param("workspaceId") long workspaceId);

    /** The workspaces with a proof that this project is public, in id order. */
    @WorkspaceAgnostic("One provider-wide observation can end the public access of several workspaces")
    @NativeQuery("""
            SELECT DISTINCT c.workspace_id FROM gitlab.connections_of_project(:providerId, :nativeId) c
            WHERE c.has_public_proof ORDER BY c.workspace_id
            """)
    List<Long> findWorkspaceIdsWithPublicProof(@Param("providerId") long providerId, @Param("nativeId") long nativeId);

    /** Also through a connection that ended. */
    @WorkspaceAgnostic(
            "An exclusion and a review command ask which workspaces share the project, so the answer names all")
    @NativeQuery("""
            SELECT DISTINCT c.workspace_id FROM gitlab.connections_of_project(:providerId, :nativeId) c
            ORDER BY c.workspace_id
            """)
    List<Long> findWorkspaceIds(@Param("providerId") long providerId, @Param("nativeId") long nativeId);

    @WorkspaceAgnostic("The receiver fans out a verified event to each workspace that connects its project")
    @NativeQuery("""
            SELECT DISTINCT m.workspace_id FROM gitlab.connected_project m
            JOIN public.workspace_source_provider s USING (workspace_id, connection_id, provider_id)
            WHERE m.path_with_namespace = :path ORDER BY m.workspace_id
            """)
    List<Long> findActiveWorkspaceIdsAt(@Param("path") String path);

    /** The path does not count: a project can move before its row records the move. */
    @WorkspaceAgnostic("A stored project is deleted only when no workspace connects it, so the deletion counts all")
    @NativeQuery("""
            SELECT count(*) FROM gitlab.project p
            CROSS JOIN LATERAL gitlab.connections_of_project(p.provider_id, p.native_id) c
            WHERE p.id = :projectId
            """)
    long countForProject(@Param("projectId") long projectId);

    @WorkspaceAgnostic("Keyed by a connected project that the caller already holds from its own workspace")
    @NativeQuery("""
            SELECT p.id FROM gitlab.connected_project m
            JOIN public.workspace_source_provider s USING (workspace_id, connection_id, provider_id)
            JOIN gitlab.project p ON p.provider_id = m.provider_id AND p.native_id = m.native_id
                AND p.path_with_namespace = m.path_with_namespace
            WHERE m.id = :id
            """)
    Optional<Long> findCoveredProjectId(@Param("id") long id);

    /** As {@link #findCoveredProjectId}, also at another path and after the connection ended. */
    @WorkspaceAgnostic("Keyed by the connected project that is being removed")
    @Query("""
            SELECT p.id FROM ConnectedProject c JOIN Project p
                ON p.providerId = c.providerId AND p.nativeId = c.nativeId
            WHERE c.id = :id
            """)
    Optional<Long> findProjectId(@Param("id") long id);

    @Query("""
            SELECT DISTINCT p.id FROM ConnectedProject c JOIN Project p
                ON p.providerId = c.providerId AND p.nativeId = c.nativeId
            WHERE c.workspaceId = :workspaceId AND (:connectionId IS NULL OR c.connectionId = :connectionId)
            """)
    List<Long> findProjectIds(
            @Param("workspaceId") long workspaceId, @Param("connectionId") @Nullable Long connectionId);

    interface ReachRow {
        long getProjectId();

        String getPath();

        long getConnectionId();

        boolean getChosen();
    }

    /** The first row of each project is the connection that reviews and writes there. */
    @NativeQuery("""
            SELECT * FROM (
                SELECT p.id AS "projectId", p.path_with_namespace AS "path", m.connection_id AS "connectionId",
                    m.chosen_to_act AS "chosen", count(*) OVER (PARTITION BY p.id) AS connections
                FROM gitlab.connected_project m
                JOIN public.workspace_source_provider s USING (workspace_id, connection_id, provider_id)
                JOIN gitlab.project p ON p.provider_id = m.provider_id AND p.native_id = m.native_id
                WHERE m.workspace_id = :workspaceId
            ) reached WHERE connections > 1
            ORDER BY "path", "projectId", "chosen" DESC, "connectionId"
            """)
    List<ReachRow> findReachedBySeveral(@Param("workspaceId") long workspaceId);

    /** Also clears the choice of a connection that ended. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @NativeQuery("""
            UPDATE gitlab.connected_project m SET chosen_to_act = false FROM gitlab.project p
            WHERE m.workspace_id = :workspaceId AND p.id = :projectId
                AND m.provider_id = p.provider_id AND m.native_id = p.native_id AND m.chosen_to_act
            """)
    int clearChosenToAct(@Param("workspaceId") long workspaceId, @Param("projectId") long projectId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @NativeQuery("""
            UPDATE gitlab.connected_project m SET chosen_to_act = true FROM gitlab.project p
            WHERE m.workspace_id = :workspaceId AND m.connection_id = :connectionId AND p.id = :projectId
                AND m.provider_id = p.provider_id AND m.native_id = p.native_id
            """)
    int chooseToAct(
            @Param("workspaceId") long workspaceId,
            @Param("projectId") long projectId,
            @Param("connectionId") long connectionId);

    // Lock before dirtying any row. Hibernate flushes in primary key order, which can oppose the native id order of
    // connection changes and reader removal.
    @NativeQuery("""
            SELECT m.* FROM gitlab.connected_project m WHERE m.workspace_id = :workspaceId AND m.id IN (:ids)
            ORDER BY m.native_id, m.id FOR NO KEY UPDATE
            """)
    List<ConnectedProject> lockForGeneratedPaths(@Param("workspaceId") long workspaceId, @Param("ids") Set<Long> ids);

    /** As {@link #findIdCovering}, of a project that is available now and whose readers have a current proof. */
    @Query(value = """
            SELECT EXISTS (SELECT FROM gitlab.connected_project c
                JOIN gitlab.project p ON p.provider_id = c.provider_id AND p.native_id = c.native_id
                    AND p.path_with_namespace = c.path_with_namespace
                JOIN gitlab.project_proof proof ON proof.monitor_id = c.id AND proof.workspace_id = c.workspace_id
                WHERE c.workspace_id = :workspaceId AND c.connection_id = :connectionId AND p.id = :projectId
                    AND c.unavailable_since IS NULL AND proof.is_current)
            """, nativeQuery = true)
    boolean existsAvailable(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("projectId") long projectId);
}
