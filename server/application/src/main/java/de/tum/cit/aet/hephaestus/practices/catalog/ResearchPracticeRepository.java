package de.tum.cit.aet.hephaestus.practices.catalog;

import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** The practices and practice versions of one research export, by the ids that its results and reviews name. */
public interface ResearchPracticeRepository extends Repository<Practice, Long> {
    @Query(value = """
        SELECT pr.id, pr.catalog_slug AS catalogSlug FROM practice pr
         WHERE pr.workspace_id = :workspaceId AND pr.id = ANY(CAST(:practiceIds AS bigint[]))
        """, nativeQuery = true)
    List<PracticeRow> practices(long workspaceId, Long[] practiceIds);

    @Query(value = """
        SELECT v.id, v.practice_id AS practiceId, v.review_digest AS reviewDigest FROM practice_version v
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
    }
}
