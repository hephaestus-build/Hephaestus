package de.tum.cit.aet.hephaestus.practices.catalog;

import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** The practices and practice versions of one research export, by the ids that its results and reviews name. */
@Transactional(readOnly = true)
public interface ResearchPracticeRepository extends Repository<Practice, Long> {
    @Query(value = """
        SELECT pr.id, pr.catalog_slug AS catalogSlug FROM practice pr
         WHERE pr.workspace_id = :workspaceId AND pr.id = ANY(CAST(:practiceIds AS bigint[]))
        """, nativeQuery = true)
    List<PracticeRow> practices(long workspaceId, Long[] practiceIds);

    @Query(value = """
        SELECT v.id, v.practice_id AS practiceId, v.review_digest AS reviewDigest,
            v.workflow_practice_key AS practiceKey, w.digest AS workflowDigest
          FROM practice_version v
          LEFT JOIN public.practice_workflows(:workspaceId, ARRAY(
              SELECT named.workflow_version_id FROM practice_version named
               WHERE named.workspace_id = :workspaceId AND named.id = ANY(CAST(:versionIds AS bigint[]))
                 AND named.workflow_version_id IS NOT NULL)) w ON w.id = v.workflow_version_id
         WHERE v.workspace_id = :workspaceId AND v.id = ANY(CAST(:versionIds AS bigint[]))
        """, nativeQuery = true)
    List<PracticeVersionRow> versions(long workspaceId, Long[] versionIds);

    interface PracticeRow {
        long getId();

        @Nullable
        String getCatalogSlug();
    }

    interface PracticeVersionRow {
        long getId();

        long getPracticeId();

        String getReviewDigest();

        @Nullable
        String getPracticeKey();

        @Nullable
        String getWorkflowDigest();
    }
}
