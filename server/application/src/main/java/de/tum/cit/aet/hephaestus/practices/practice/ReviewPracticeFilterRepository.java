package de.tum.cit.aet.hephaestus.practices.practice;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Native reads include drafts. Reviews checks who may read each recorded assignment, including a trial. */
@Transactional(readOnly = true)
interface ReviewPracticeFilterRepository extends Repository<Practice, Long> {
    @Query(value = """
        SELECT p.id FROM practice p
        LEFT JOIN practice_group g ON g.workspace_id=p.workspace_id AND g.id=p.group_id
        WHERE p.workspace_id=:workspaceId
          AND (CAST(:practiceSlug AS text) IS NULL OR p.slug=:practiceSlug)
          AND (CAST(:groupSlug AS text) IS NULL OR g.slug=:groupSlug)
        """, nativeQuery = true)
    List<Long> matchingPracticeIds(long workspaceId, @Nullable String practiceSlug, @Nullable String groupSlug);
}
