package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.workurl.ReviewedWorkUrls.WorkAddress;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

public interface ScmItemQueryRepository extends Repository<Item, Long>, ItemOrigins {
    @Query(value = """
        SELECT i.id, work.provider_id AS providerId, p.type AS tool
        FROM item i JOIN issue work ON work.id=i.source_id AND work.issue_type='PULL_REQUEST'
        JOIN identity_provider_view p ON p.id=work.provider_id
        JOIN workspace_source_provider s ON s.workspace_id=i.workspace_id AND s.connection_id=i.connection_id AND s.provider_id=work.provider_id
        WHERE i.workspace_id=:workspaceId AND i.kind=:kind AND i.source_id=:pullRequestId AND p.type=i.source_tool
        """, nativeQuery = true)
    List<PullRequestItem> pullRequestItems(long workspaceId, String kind, long pullRequestId);

    interface PullRequestItem {
        long getId();

        long getProviderId();

        String getTool();
    }

    @Query(value = """
        WITH target AS (
            SELECT source_id FROM item WHERE workspace_id=:workspaceId AND id=:itemId
        )
        SELECT 'general' AS kind, native_id AS nativeId, CASE WHEN strpos(body, :marker) > 0 THEN body END AS body
        FROM issue_comment WHERE issue_id=(SELECT source_id FROM target) AND provider_id=:providerId
        UNION ALL
        SELECT 'inline', native_id, CASE WHEN strpos(body, :marker) > 0 THEN body END
        FROM pull_request_review_comment WHERE pull_request_id=(SELECT source_id FROM target) AND provider_id=:providerId
        UNION ALL
        SELECT 'review', native_id, NULL
        FROM pull_request_review WHERE pull_request_id=(SELECT source_id FROM target) AND provider_id=:providerId
          AND native_id=ANY(CAST(:reviews AS bigint[]))
        """, nativeQuery = true)
    List<PullRequestComment> pullRequestComments(
            long workspaceId, long itemId, long providerId, String marker, Long[] reviews);

    interface PullRequestComment {
        @Nullable
        String getBody();

        String getKind();

        long getNativeId();
    }

    @Override
    @Nullable
    @Query(value = """
        SELECT i.kind, i.source_tool AS tool FROM item i
        WHERE i.workspace_id=:workspaceId AND i.id=:itemId
        """, nativeQuery = true)
    Origin origin(long workspaceId, long itemId);

    String ACTIVE_MONITORS = """
        (SELECT m.id, m.workspace_id, m.connection_id, m.name_with_owner, m.native_id, s.provider_id
         FROM repository_to_monitor m JOIN workspace_source_provider s USING (workspace_id, connection_id, provider_id))
        """;

    interface ActingRow {
        boolean getItself();

        @Nullable
        Long getActingItemId();
    }

    /** The connection that acts comes first: the chosen one, or else the one that was made first. */
    @NativeQuery("""
        SELECT acting.connection_id=work.connection_id AS itself, peer.id AS acting_item_id
        FROM item work
        LEFT JOIN item parent ON parent.workspace_id=work.workspace_id AND parent.id=work.parent_id
        JOIN item root ON root.workspace_id=work.workspace_id AND root.kind=:repositoryKind
            AND root.id IN (work.id, parent.id, parent.parent_id)
        JOIN repository r ON r.id=root.source_id
        CROSS JOIN LATERAL (
            SELECT m.connection_id FROM repository_to_monitor m
            JOIN workspace_source_provider s USING (workspace_id,connection_id,provider_id)
            WHERE m.workspace_id=work.workspace_id AND m.provider_id=r.provider_id AND m.native_id=r.native_id
            ORDER BY m.chosen_to_act DESC, m.connection_id LIMIT 1
        ) acting
        LEFT JOIN item peer ON peer.workspace_id=work.workspace_id AND peer.connection_id=acting.connection_id
            AND peer.kind=work.kind AND peer.source_id=work.source_id AND peer.removed_at IS NULL
        WHERE work.workspace_id=:workspaceId AND work.id=:itemId AND work.connection_id IS NOT NULL
        """)
    Optional<ActingRow> acting(long workspaceId, long itemId, String repositoryKind);

    interface ReplacedRow {
        long getItemId();

        long getActingItemId();
    }

    @NativeQuery("""
        SELECT own.id AS item_id, acting.id AS acting_item_id FROM (
            SELECT m.workspace_id, m.connection_id, r.id AS repository_id,
                first_value(m.connection_id) OVER (PARTITION BY r.id ORDER BY m.chosen_to_act DESC, m.connection_id)
                    AS acting_connection_id
            FROM repository_to_monitor m
            JOIN workspace_source_provider s USING (workspace_id,connection_id,provider_id)
            JOIN repository r ON r.provider_id=m.provider_id AND r.native_id=m.native_id
            WHERE m.workspace_id=:workspaceId
        ) reached
        JOIN item own ON own.workspace_id=reached.workspace_id AND own.connection_id=reached.connection_id
            AND own.kind=:repositoryKind AND own.source_id=reached.repository_id AND own.removed_at IS NULL
        JOIN item acting ON acting.workspace_id=reached.workspace_id
            AND acting.connection_id=reached.acting_connection_id
            AND acting.kind=:repositoryKind AND acting.source_id=reached.repository_id AND acting.removed_at IS NULL
        WHERE reached.connection_id<>reached.acting_connection_id
        """)
    List<ReplacedRow> replacedRepositories(long workspaceId, String repositoryKind);

    @Query(value = """
        SELECT i.id, i.source_id AS sourceId, i.parent_id AS parentId
        FROM item i
        JOIN issue work ON work.id=i.source_id AND work.issue_type=CASE :#{#address.kind().value()} WHEN 'scm.pull_request' THEN 'PULL_REQUEST' ELSE 'ISSUE' END
          AND work.deleted_at IS NULL
        JOIN repository r ON r.id=work.repository_id AND r.provider_id=work.provider_id
        JOIN identity_provider_view provider ON provider.id=r.provider_id
        JOIN item parent ON parent.id=i.parent_id AND parent.workspace_id=i.workspace_id
          AND parent.kind='scm.repository' AND parent.source_id=r.id AND parent.removed_at IS NULL
          AND parent.connection_id=i.connection_id AND parent.source_tool=i.source_tool
        WHERE i.workspace_id=:workspaceId AND i.kind=:#{#address.kind().value()} AND i.removed_at IS NULL
          AND i.connection_id=:connectionId AND i.source_tool=:providerType
          AND provider.type=:providerType AND provider.server_url=:serverUrl
          AND r.name_with_owner=:#{#address.repositoryName()} AND work.number=:#{#address.number()}
          AND EXISTS (SELECT 1 FROM
        """ + ACTIVE_MONITORS + """
            monitor WHERE monitor.workspace_id=i.workspace_id AND monitor.connection_id=i.connection_id
              AND monitor.name_with_owner=r.name_with_owner
              AND monitor.provider_id=r.provider_id AND monitor.native_id=r.native_id)
        ORDER BY i.id
        LIMIT 2
        """, nativeQuery = true)
    List<AddressRow> atAddress(
            long workspaceId, long connectionId, String providerType, String serverUrl, WorkAddress address);

    interface AddressRow {
        long getId();

        long getSourceId();

        long getParentId();
    }

    @Query(value = """
        WITH selected AS (SELECT * FROM item WHERE workspace_id=:workspaceId AND id IN (:ids))
        SELECT idx.id,
          CASE idx.kind WHEN :#{#kinds.repository()} THEN repository.name_with_owner
            WHEN :#{#kinds.file()} THEN idx.path
            ELSE work.title END AS title,
          idx.kind,
          work.number, repository.name_with_owner AS container, provider.type AS provider_type,
          CASE WHEN idx.removed_at IS NOT NULL OR work.deleted_at IS NOT NULL THEN NULL
            WHEN idx.kind=:#{#kinds.repository()} THEN repository.html_url
            WHEN idx.kind=:#{#kinds.file()} THEN NULL
            WHEN idx.kind=:#{#kinds.review()} THEN review.html_url
            ELSE work.html_url END AS url
        FROM selected idx
        LEFT JOIN item holder ON holder.workspace_id=idx.workspace_id AND holder.id=idx.parent_id AND holder.connection_id=idx.connection_id AND holder.source_tool=idx.source_tool
        LEFT JOIN pull_request_review review ON idx.kind=:#{#kinds.review()} AND review.id=idx.source_id
        LEFT JOIN issue work ON work.id=CASE WHEN idx.kind=:#{#kinds.review()} THEN review.pull_request_id
          WHEN idx.kind IN (:#{#kinds.issue()},:#{#kinds.pullRequest()}) THEN idx.source_id END
        JOIN item root ON root.workspace_id=idx.workspace_id AND root.kind=:#{#kinds.repository()}
          AND root.parent_id IS NULL AND root.connection_id=idx.connection_id AND root.source_tool=idx.source_tool
          AND root.id=CASE idx.kind WHEN :#{#kinds.repository()} THEN idx.id
              WHEN :#{#kinds.review()} THEN holder.parent_id ELSE idx.parent_id END
        JOIN repository ON repository.id=root.source_id
        JOIN identity_provider_view provider ON provider.id=repository.provider_id
        JOIN workspace_source_provider source ON source.workspace_id=idx.workspace_id
            AND source.connection_id=idx.connection_id AND source.provider_id=repository.provider_id
        WHERE provider.type IN (:providers) AND provider.type=idx.source_tool
          AND (work.id IS NULL OR (work.provider_id=repository.provider_id AND work.repository_id=repository.id))
          AND (review.id IS NULL OR review.provider_id=repository.provider_id)
          AND (
          (idx.kind=:#{#kinds.issue()} AND work.issue_type='ISSUE')
          OR (idx.kind=:#{#kinds.pullRequest()} AND work.issue_type='PULL_REQUEST')
          OR (idx.kind=:#{#kinds.review()} AND holder.kind=:#{#kinds.pullRequest()} AND holder.source_id=review.pull_request_id)
          OR idx.kind=:#{#kinds.repository()} OR (idx.kind=:#{#kinds.file()} AND holder.kind=:#{#kinds.repository()}))
        """, nativeQuery = true)
    List<LabelRow> labels(
            @Param("workspaceId") long workspaceId,
            @Param("ids") List<Long> ids,
            @Param("kinds") KindNames kinds,
            @Param("providers") List<String> providers);

    record ClosingLink(long itemId, long sourceId, @Nullable Long peerId) {}

    /** A stored edge names two mirror rows. Each must still have its own active import on this connection. */
    @NativeQuery("""
        SELECT root.id AS item_id,root.source_id,peer.id AS peer_id
        FROM item root
        LEFT JOIN LATERAL (
            SELECT link.issue_id AS target, :issue AS kind
            FROM pull_request_closing_issue link
            WHERE root.kind=:pull AND link.pull_request_id=root.source_id
            UNION ALL
            SELECT link.pull_request_id, :pull
            FROM pull_request_closing_issue link
            WHERE root.kind=:issue AND link.issue_id=root.source_id
        ) edge ON true
        LEFT JOIN item peer ON peer.workspace_id=root.workspace_id AND peer.connection_id=root.connection_id
            AND peer.source_tool=root.source_tool AND peer.kind=edge.kind AND peer.source_id=edge.target
            AND peer.removed_at IS NULL
        WHERE root.workspace_id=:workspaceId AND root.source_id=ANY(CAST(:ids AS bigint[]))
            AND root.kind IN (:pull,:issue) AND root.removed_at IS NULL AND root.connection_id IS NOT NULL
        ORDER BY root.id,peer.id DESC
        """)
    List<ClosingLink> closingLinks(long workspaceId, Long[] ids, String pull, String issue);

    /** A removed index row alone proves no deletion. Only a source tombstone can identify removed work. */
    @Query(value = """
        SELECT i.id, i.kind, i.source_id, root.connection_id, r.id AS repository_id, r.provider_id, r.name_with_owner AS path, r.html_url AS repository_url,
            CASE WHEN i.kind=:#{#kinds.file()} THEN i.path ELSE w.title END AS title,
            w.number, CASE WHEN i.kind=:#{#kinds.pullRequest()} THEN coalesce(w.is_draft,false) ELSE false END AS draft,
            CASE WHEN i.kind=:#{#kinds.review()} THEN review.html_url ELSE w.html_url END AS url,
            w.deleted_at IS NOT NULL AS deleted,
            coalesce(w.authored_text_erased,false) OR coalesce(review.authored_text_erased,false) AS erased,
            CASE i.kind WHEN :#{#kinds.repository()} THEN coalesce(r.updated_at,r.created_at)
                WHEN :#{#kinds.review()} THEN review.submitted_at
                ELSE coalesce(w.updated_at,w.created_at) END AS activity_at,
            CASE i.kind WHEN :#{#kinds.review()} THEN 'SUBMITTED'
                WHEN :#{#kinds.repository()} THEN CASE WHEN r.updated_at IS NULL THEN 'CREATED' ELSE 'UPDATED' END
                ELSE CASE WHEN w.updated_at IS NULL THEN 'CREATED' ELSE 'UPDATED' END END AS activity_kind,
            CASE i.kind WHEN :#{#kinds.review()} THEN review.commit_id
                WHEN :#{#kinds.pullRequest()} THEN w.head_ref_oid END AS revision
        FROM item i
        LEFT JOIN item parent ON parent.workspace_id=i.workspace_id AND parent.id=i.parent_id AND parent.removed_at IS NULL AND parent.source_tool=i.source_tool
        LEFT JOIN pull_request_review review ON i.kind=:#{#kinds.review()} AND review.id=i.source_id
            AND parent.kind=:#{#kinds.pullRequest()} AND parent.source_id=review.pull_request_id
            AND parent.connection_id=i.connection_id
        LEFT JOIN issue w ON w.id=CASE WHEN i.kind=:#{#kinds.review()} THEN review.pull_request_id
            WHEN i.kind IN (:#{#kinds.issue()},:#{#kinds.pullRequest()}) THEN i.source_id END
        JOIN item root ON root.workspace_id=i.workspace_id AND root.kind=:#{#kinds.repository()}
            AND root.parent_id IS NULL AND root.removed_at IS NULL
            AND root.id=CASE i.kind WHEN :#{#kinds.repository()} THEN i.id
                WHEN :#{#kinds.review()} THEN parent.parent_id ELSE i.parent_id END
            AND root.connection_id=i.connection_id AND root.source_tool=i.source_tool
        JOIN repository r ON r.id=root.source_id
        JOIN identity_provider_view provider ON provider.id=r.provider_id AND provider.type=i.source_tool
        JOIN
        """ + ACTIVE_MONITORS + """
        monitor ON monitor.workspace_id=root.workspace_id AND monitor.connection_id=root.connection_id
            AND monitor.provider_id=r.provider_id AND monitor.native_id=r.native_id AND monitor.name_with_owner=r.name_with_owner
        WHERE i.workspace_id=:workspaceId AND i.id IN (:ids) AND (i.removed_at IS NULL OR w.deleted_at IS NOT NULL)
            AND (i.kind=:#{#kinds.repository()} OR (i.kind=:#{#kinds.file()} AND i.path IS NOT NULL)
              OR (w.provider_id=r.provider_id AND w.repository_id=r.id AND NOT w.hidden_as_confidential AND (
                (i.kind=:#{#kinds.issue()} AND w.issue_type='ISSUE')
                OR (i.kind=:#{#kinds.pullRequest()} AND w.issue_type='PULL_REQUEST')
                OR (i.kind=:#{#kinds.review()} AND w.issue_type='PULL_REQUEST' AND w.deleted_at IS NULL
                    AND review.provider_id=w.provider_id))))
        """, nativeQuery = true)
    List<ReferenceRow> references(long workspaceId, List<Long> ids, KindNames kinds);

    interface ReferenceRow {
        @Nullable
        Instant getActivityAt();

        String getActivityKind();

        @Nullable
        String getRevision();

        boolean getErased();

        long getConnectionId();

        long getId();

        String getKind();

        long getSourceId();

        long getRepositoryId();

        long getProviderId();

        @Nullable
        String getRepositoryUrl();

        String getPath();

        String getTitle();

        int getNumber();

        boolean getDraft();

        @Nullable
        String getUrl();

        boolean getDeleted();
    }

    record KindNames(String repository, String file, String review, String pullRequest, String issue) {}

    @Query(value = """
                SELECT i.id, work.id AS pull_id, work.issue_type, work.merged_at, work.repository_id,
                    repository_item.id AS repository_item_id
                FROM item i
                LEFT JOIN item parent ON parent.id=i.parent_id AND parent.workspace_id=i.workspace_id AND parent.connection_id=i.connection_id AND parent.source_tool=i.source_tool
                LEFT JOIN pull_request_review review ON i.kind=:reviewKind
                    AND review.id=i.source_id AND parent.kind=:pullKind
                    AND parent.source_id=review.pull_request_id
                LEFT JOIN issue work ON work.id=CASE WHEN i.kind=:pullKind THEN i.source_id
                    WHEN i.kind=:reviewKind THEN review.pull_request_id END
                    AND (review.id IS NULL OR review.provider_id=work.provider_id)
                LEFT JOIN item repository_item ON repository_item.workspace_id=i.workspace_id
                    AND repository_item.connection_id=i.connection_id AND repository_item.source_tool=i.source_tool
                    AND repository_item.kind=:repositoryKind AND repository_item.source_id=work.repository_id
                    AND repository_item.id=CASE WHEN i.kind=:pullKind THEN i.parent_id ELSE parent.parent_id END
                WHERE i.workspace_id=:workspaceId AND i.id IN (:ids)
        """, nativeQuery = true)
    List<MergeRow> mergeFacts(
            @Param("workspaceId") long workspaceId,
            @Param("ids") List<Long> ids,
            @Param("repositoryKind") String repositoryKind,
            @Param("reviewKind") String reviewKind,
            @Param("pullKind") String pullKind);

    @Query(value = """
                SELECT i.id AS item_id, m.id AS monitor_id, r.name_with_owner, p.server_url
                FROM item i JOIN repository r ON r.id=i.source_id
                JOIN identity_provider_view p ON p.id=r.provider_id
                JOIN
        """ + ACTIVE_MONITORS + """
                m ON m.workspace_id=i.workspace_id AND m.connection_id=i.connection_id
                  AND m.name_with_owner=r.name_with_owner
                  AND m.provider_id=r.provider_id AND m.native_id=r.native_id
                WHERE i.workspace_id=:workspaceId AND i.connection_id=:connectionId
                  AND i.kind=:repositoryKind AND i.parent_id IS NULL
                  AND i.removed_at IS NULL AND i.source_tool=p.type AND p.type=:providerType ORDER BY i.id
        """, nativeQuery = true)
    List<MonitorRow> monitored(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("repositoryKind") String repositoryKind,
            @Param("providerType") String providerType);

    /** Repository items of the active connection that it no longer monitors, also after a rename. */
    @Query(value = """
                SELECT i.id AS item_id, r.id AS repository_id, r.native_id, r.name_with_owner, p.server_url
                FROM item i JOIN repository r ON r.id=i.source_id
                JOIN identity_provider_view p ON p.id=r.provider_id
                JOIN workspace_source_provider s ON s.workspace_id=i.workspace_id
                  AND s.connection_id=i.connection_id AND s.provider_id=r.provider_id
                WHERE i.workspace_id=:workspaceId AND i.connection_id=:connectionId
                  AND i.kind=:repositoryKind AND i.parent_id IS NULL
                  AND i.removed_at IS NULL AND i.source_tool=p.type AND p.type=:providerType
                  AND NOT EXISTS (SELECT 1 FROM
        """ + ACTIVE_MONITORS + """
                    m WHERE m.workspace_id=i.workspace_id AND m.connection_id=i.connection_id
                      AND m.provider_id=r.provider_id AND m.native_id=r.native_id)
                ORDER BY r.name_with_owner, i.id
        """, nativeQuery = true)
    List<UnmonitoredRow> unmonitored(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("repositoryKind") String repositoryKind,
            @Param("providerType") String providerType);

    @WorkspaceAgnostic("Reads native SCM mirror facts after the container repository passes workspace authorization")
    @Query(value = """
        SELECT id AS source_id, NULL::bigint AS parent_source_id, repository_id
        FROM issue WHERE repository_id=:repositoryId AND deleted_at IS NULL
          AND issue_type=:discriminator ORDER BY created_at,id
        """, nativeQuery = true)
    List<WorkRow> listWork(@Param("repositoryId") long repositoryId, @Param("discriminator") String discriminator);

    @Query(value = """
        SELECT work.id AS source_id, NULL::bigint AS parent_source_id, work.repository_id
        FROM issue work WHERE work.repository_id=:repositoryId AND work.deleted_at IS NULL
          AND work.issue_type=:discriminator
          AND NOT EXISTS (SELECT 1 FROM item i WHERE i.workspace_id=:workspaceId AND i.kind=:kind
            AND i.source_id=work.id AND i.parent_id=:parentId AND i.removed_at IS NULL)
        ORDER BY work.created_at,work.id
        """, nativeQuery = true)
    List<WorkRow> unindexedWork(
            @Param("workspaceId") long workspaceId,
            @Param("parentId") long parentId,
            @Param("repositoryId") long repositoryId,
            @Param("kind") String kind,
            @Param("discriminator") String discriminator);

    @WorkspaceAgnostic("Reads native SCM mirror facts after the container repository passes workspace authorization")
    @Query(value = """
        SELECT review.id AS source_id, review.pull_request_id AS parent_source_id, work.repository_id
        FROM pull_request_review review JOIN issue work ON work.id=review.pull_request_id
        WHERE work.repository_id=:repositoryId AND work.deleted_at IS NULL
          AND review.submitted_at IS NOT NULL ORDER BY review.submitted_at,review.id
        """, nativeQuery = true)
    List<WorkRow> listReviews(@Param("repositoryId") long repositoryId);

    @WorkspaceAgnostic("Reads native SCM mirror facts after the container repository passes workspace authorization")
    @Query(value = """
        SELECT work.id AS source_id, NULL::bigint AS parent_source_id, work.repository_id
        FROM issue work WHERE NOT :reviews AND work.id IN (:sourceIds)
        UNION ALL
        SELECT review.id AS source_id, review.pull_request_id AS parent_source_id, work.repository_id
        FROM pull_request_review review JOIN issue work ON work.id=review.pull_request_id
        WHERE :reviews AND review.id IN (:sourceIds)
        """, nativeQuery = true)
    List<WorkRow> owners(@Param("sourceIds") List<Long> sourceIds, @Param("reviews") boolean reviews);

    /**
     * The stored facts of one issue or pull request that its version and its source relation read, without loading
     * the work: a stored pull request can leave fields outside them, such as its line counts, empty.
     */
    @WorkspaceAgnostic("Reads the native SCM mirror row of an indexed item; its repository is authorized before use")
    @Query(value = """
        SELECT work.repository_id AS repository_id, work.deleted_at IS NOT NULL AS deleted,
          work.base_ref_oid AS base_ref_oid, work.head_ref_oid AS head_ref_oid, work.title, work.body
        FROM issue work WHERE work.id=:sourceId
          AND work.issue_type=CASE :kind WHEN 'scm.pull_request' THEN 'PULL_REQUEST' WHEN 'scm.issue' THEN 'ISSUE' END
        """, nativeQuery = true)
    Optional<WorkFacts> work(@Param("kind") String kind, @Param("sourceId") long sourceId);

    /** Every issue the stored pull request closes, as its entity's closing issues hold them. */
    @WorkspaceAgnostic("Reads the native SCM mirror rows linked to an indexed pull request after its authorization")
    @Query("SELECT DISTINCT i FROM PullRequest p JOIN p.closingIssues i WHERE p.id = :pullRequestId")
    List<Issue> closingIssues(@Param("pullRequestId") long pullRequestId);

    @Query(value = """
        SELECT parent.id FROM item parent JOIN pull_request_review review ON review.pull_request_id=parent.source_id
        WHERE parent.workspace_id=:workspaceId AND parent.parent_id=:repositoryItemId AND parent.kind=:pullKind AND review.id=:reviewId
        """, nativeQuery = true)
    List<Long> reviewParents(
            @Param("workspaceId") long workspaceId,
            @Param("repositoryItemId") long repositoryItemId,
            @Param("pullKind") String pullKind,
            @Param("reviewId") long reviewId);

    interface LabelRow {
        long getId();

        String getTitle();

        String getKind();

        @Nullable
        Integer getNumber();

        String getContainer();

        @Nullable
        String getUrl();

        String getProviderType();
    }

    interface MergeRow {
        long getId();

        @Nullable
        Long getPullId();

        @Nullable
        String getIssueType();

        @Nullable
        Long getRepositoryItemId();

        @Nullable
        Instant getMergedAt();

        @Nullable
        Long getRepositoryId();
    }

    interface MonitorRow {
        long getItemId();

        long getMonitorId();

        String getNameWithOwner();

        String getServerUrl();
    }

    interface UnmonitoredRow {
        long getItemId();

        long getRepositoryId();

        long getNativeId();

        String getNameWithOwner();

        String getServerUrl();
    }

    interface WorkFacts {
        @Nullable
        Long getRepositoryId();

        boolean getDeleted();

        @Nullable
        String getBaseRefOid();

        @Nullable
        String getHeadRefOid();

        @Nullable
        String getTitle();

        @Nullable
        String getBody();
    }

    interface WorkRow {
        long getSourceId();

        @Nullable
        Long getParentSourceId();

        long getRepositoryId();
    }
}
