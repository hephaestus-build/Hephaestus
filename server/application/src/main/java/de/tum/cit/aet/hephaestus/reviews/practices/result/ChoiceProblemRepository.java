package de.tum.cit.aet.hephaestus.reviews.practices.result;

import de.tum.cit.aet.hephaestus.reviews.practices.model.Result;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The problems of a workspace by id, with the ids of their results and practices. */
interface ChoiceProblemRepository extends Repository<Result, UUID> {

    @NativeQuery("""
        SELECT p.id AS problemId, r.id AS resultId, r.practice_id AS practiceId
        FROM problem p
        JOIN result r ON r.id = p.result_id AND r.workspace_id = p.workspace_id
        WHERE p.workspace_id = :workspaceId AND p.id IN (:problemIds)
        """)
    List<Row> findIn(@Param("workspaceId") long workspaceId, @Param("problemIds") Collection<UUID> problemIds);

    record Row(UUID problemId, UUID resultId, long practiceId) {}
}
