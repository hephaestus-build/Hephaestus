package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.practices.model.Practice;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** Native reads include drafts. Reviews checks who may read each recorded assignment, including a trial. */
interface ReviewPracticeFilterRepository extends Repository<Practice, Long> {
    @Query(value = """
        SELECT p.id FROM practice p
        LEFT JOIN practice_group g ON g.workspace_id=p.workspace_id AND g.id=p.group_id
        WHERE p.workspace_id=:workspaceId
          AND (CAST(:practiceSlug AS text) IS NULL OR p.slug=:practiceSlug)
          AND (CAST(:groupSlug AS text) IS NULL OR g.slug=:groupSlug)
        """, nativeQuery = true)
    List<Long> matchingPracticeIds(long workspaceId, @Nullable String practiceSlug, @Nullable String groupSlug);

    @Query(value = """
        SELECT v.id FROM practice_version v
        JOIN practice p ON p.workspace_id=v.workspace_id AND p.id=v.practice_id
        JOIN practice_version cv ON cv.workspace_id=p.workspace_id AND cv.practice_id=p.id AND cv.id=p.current_version_id
        WHERE v.workspace_id=:workspaceId AND v.id=ANY(CAST(:ids AS bigint[])) AND v.review_digest=cv.review_digest
        """, nativeQuery = true)
    List<Long> versionsWithCurrentDigest(long workspaceId, Long[] ids);
}
